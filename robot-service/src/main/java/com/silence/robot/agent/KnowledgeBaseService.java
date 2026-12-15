package com.silence.robot.agent;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.document.Document;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.support.ToolCallbacks;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.ToolCallbackProvider;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.transformer.splitter.TokenTextSplitter;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.SimpleVectorStore;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

@Service
public class KnowledgeBaseService implements ToolCallbackProvider {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeBaseService.class);

    private static final String PLACEHOLDER_API_KEY = "not-configured";

    private static final List<Character> PUNCTUATION_MARKS = List.of(
            '.', '?', '!', '\n', ';', ':', '。', '？', '！', '；', '：');

    private final RagProperties properties;

    private final ObjectProvider<EmbeddingModel> embeddingModelProvider;

    private final String embeddingApiKey;

    private volatile SimpleVectorStore vectorStore;

    private volatile boolean initialized;

    private volatile boolean storeEmpty = true;

    public KnowledgeBaseService(RagProperties properties,
            ObjectProvider<EmbeddingModel> embeddingModelProvider,
            @Value("${spring.ai.openai.embedding.api-key:${spring.ai.openai.api-key:}}") String embeddingApiKey) {
        this.properties = properties;
        this.embeddingModelProvider = embeddingModelProvider;
        this.embeddingApiKey = embeddingApiKey;
    }

    public boolean isEnabled() {
        return properties.isEnabled();
    }

    public List<KnowledgeMatch> search(String query, Integer topK) {
        if (!StringUtils.hasText(query)) {
            throw new IllegalArgumentException("query 不能为空");
        }
        if (!properties.isEnabled()) {
            return List.of();
        }
        ensureInitialized();
        SimpleVectorStore store = this.vectorStore;
        if (store == null || storeEmpty) {
            return List.of();
        }
        checkEmbeddingApiKey(requireEmbeddingModel());
        SearchRequest request = SearchRequest.builder()
                .query(query.trim())
                .topK(resolveTopK(topK))
                .similarityThreshold(resolveThreshold())
                .build();
        List<Document> documents = store.similaritySearch(request);
        if (documents == null || documents.isEmpty()) {
            return List.of();
        }
        return documents.stream().map(this::toMatch).toList();
    }

    public synchronized IndexResult reindex() {
        if (!properties.isEnabled()) {
            return new IndexResult(0, 0, 0, Instant.now().toString());
        }
        return rebuildIndex();
    }

    @Tool(name = "searchKnowledge",
            description = "搜索本地知识库文档，输入查询问题，返回与问题最相关的文档片段及来源")
    public String searchKnowledge(String query) {
        try {
            List<KnowledgeMatch> matches = search(query, null);
            String context = formatContext(matches);
            return StringUtils.hasText(context) ? "知识库检索结果：\n\n" + context : "知识库中未找到相关文档。";
        } catch (Exception e) {
            log.warn("searchKnowledge 工具调用失败", e);
            String message = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            return "知识库检索失败: " + message;
        }
    }

    @Override
    public ToolCallback[] getToolCallbacks() {
        if (!properties.isEnabled()) {
            return new ToolCallback[0];
        }
        return ToolCallbacks.from(this);
    }

    public String formatContext(List<KnowledgeMatch> matches) {
        if (matches == null || matches.isEmpty()) {
            return "";
        }
        int maxChars = properties.getMaxContextChars();
        StringBuilder builder = new StringBuilder();
        int index = 1;
        for (KnowledgeMatch match : matches) {
            if (match == null || !StringUtils.hasText(match.content())) {
                continue;
            }
            String source = StringUtils.hasText(match.source()) ? match.source() : "unknown";
            String block = "[" + index + "] 来源: " + source + "\n" + match.content().trim() + "\n\n";
            if (maxChars > 0 && builder.length() + block.length() > maxChars) {
                int remaining = maxChars - builder.length();
                if (remaining > 0) {
                    builder.append(block, 0, remaining);
                }
                break;
            }
            builder.append(block);
            index++;
        }
        return builder.toString().trim();
    }

    private void ensureInitialized() {
        if (initialized) {
            return;
        }
        synchronized (this) {
            if (initialized) {
                return;
            }
            Path snapshot = storePath();
            if (snapshot != null && Files.isRegularFile(snapshot)) {
                try {
                    EmbeddingModel model = requireEmbeddingModel();
                    SimpleVectorStore loaded = SimpleVectorStore.builder(model).build();
                    loaded.load(snapshot.toFile());
                    this.vectorStore = loaded;
                    this.storeEmpty = false;
                    this.initialized = true;
                    log.info("已加载知识库向量快照: {}", snapshot);
                    return;
                } catch (Exception e) {
                    log.warn("加载知识库向量快照失败，将尝试重新索引: {}", snapshot, e);
                }
            }
            if (properties.isAutoIndex() && !collectFiles().isEmpty()) {
                rebuildIndex();
                return;
            }
            this.vectorStore = null;
            this.storeEmpty = true;
            this.initialized = true;
        }
    }

    private IndexResult rebuildIndex() {
        EmbeddingModel model = requireEmbeddingModel();
        checkEmbeddingApiKey(model);
        List<Path> files = collectFiles();
        List<Document> sourceDocuments = new ArrayList<>();
        int skipped = 0;
        for (Path file : files) {
            try {
                String text = Files.readString(file, StandardCharsets.UTF_8);
                if (!StringUtils.hasText(text)) {
                    continue;
                }
                Map<String, Object> metadata = new HashMap<>();
                metadata.put("source", resolveSource(file));
                metadata.put("fileName", file.getFileName().toString());
                sourceDocuments.add(new Document(text, metadata));
            } catch (Exception e) {
                skipped++;
                log.warn("读取知识库文件失败，已跳过: {}", file, e);
            }
        }
        List<Document> chunks = sourceDocuments.isEmpty() ? List.of() : splitDocuments(sourceDocuments);
        SimpleVectorStore newStore = SimpleVectorStore.builder(model).build();
        if (!chunks.isEmpty()) {
            newStore.add(chunks);
        }
        saveSnapshot(newStore);
        this.vectorStore = newStore;
        this.storeEmpty = chunks.isEmpty();
        this.initialized = true;
        String indexedAt = Instant.now().toString();
        log.info("知识库索引完成: 文件数={}, 分块数={}, 跳过={}", sourceDocuments.size(), chunks.size(), skipped);
        return new IndexResult(sourceDocuments.size(), chunks.size(), skipped, indexedAt);
    }

    private List<Document> splitDocuments(List<Document> documents) {
        int chunkSize = Math.max(1, properties.getChunkSize());
        int overlap = Math.max(0, Math.min(properties.getChunkOverlap(), chunkSize - 1));
        TokenTextSplitter splitter = TokenTextSplitter.builder()
                .withChunkSize(chunkSize)
                .withChunkOverlap(overlap)
                .withMinChunkSizeChars(Math.max(1, properties.getMinChunkSizeChars()))
                .withPunctuationMarks(PUNCTUATION_MARKS)
                .build();
        return splitter.apply(documents);
    }

    private List<Path> collectFiles() {
        Set<String> extensions = new HashSet<>();
        if (properties.getFileExtensions() != null) {
            for (String extension : properties.getFileExtensions()) {
                if (!StringUtils.hasText(extension)) {
                    continue;
                }
                String normalized = extension.trim().toLowerCase(Locale.ROOT);
                if (!normalized.startsWith(".")) {
                    normalized = "." + normalized;
                }
                extensions.add(normalized);
            }
        }
        List<Path> files = new ArrayList<>();
        if (properties.getLocalDirectories() == null) {
            return files;
        }
        for (String directory : properties.getLocalDirectories()) {
            if (!StringUtils.hasText(directory)) {
                continue;
            }
            Path root = Path.of(directory.trim());
            if (!Files.isDirectory(root)) {
                log.warn("知识库目录不存在，已跳过: {}", directory);
                continue;
            }
            try (Stream<Path> stream = Files.walk(root)) {
                stream.filter(Files::isRegularFile)
                        .filter(file -> matchesExtension(file, extensions))
                        .forEach(files::add);
            } catch (IOException e) {
                log.warn("扫描知识库目录失败，已跳过: {}", directory, e);
            }
        }
        files.sort(Path::compareTo);
        return files;
    }

    private boolean matchesExtension(Path file, Set<String> extensions) {
        String fileName = file.getFileName().toString().toLowerCase(Locale.ROOT);
        return extensions.stream().anyMatch(fileName::endsWith);
    }

    private String resolveSource(Path file) {
        Path absolute = file.toAbsolutePath().normalize();
        Path current = Path.of("").toAbsolutePath().normalize();
        if (absolute.startsWith(current)) {
            return current.relativize(absolute).toString().replace('\\', '/');
        }
        return absolute.toString().replace('\\', '/');
    }

    private void saveSnapshot(SimpleVectorStore store) {
        Path target = storePath();
        if (target == null) {
            return;
        }
        try {
            Path parent = target.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Path tempFile = Files.createTempFile(parent == null ? Path.of(".") : parent,
                    "knowledge-vector-store-", ".json");
            try {
                store.save(tempFile.toFile());
                try {
                    Files.move(tempFile, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                } catch (AtomicMoveNotSupportedException e) {
                    Files.move(tempFile, target, StandardCopyOption.REPLACE_EXISTING);
                }
            } finally {
                Files.deleteIfExists(tempFile);
            }
        } catch (Exception e) {
            log.warn("保存知识库向量快照失败: {}", target, e);
        }
    }

    private Path storePath() {
        String storeFile = properties.getStoreFile();
        if (!StringUtils.hasText(storeFile)) {
            return null;
        }
        return Path.of(storeFile.trim()).toAbsolutePath().normalize();
    }

    private EmbeddingModel requireEmbeddingModel() {
        EmbeddingModel model = embeddingModelProvider.getIfAvailable();
        if (model == null) {
            throw new IllegalStateException("未配置可用的 EmbeddingModel，无法进行知识库检索");
        }
        return model;
    }

    private void checkEmbeddingApiKey(EmbeddingModel model) {
        if (model.getClass().getName().startsWith("org.springframework.ai.openai")
                && (!StringUtils.hasText(embeddingApiKey) || PLACEHOLDER_API_KEY.equals(embeddingApiKey.trim()))) {
            throw new IllegalStateException("未配置 Embedding 模型 API Key，请设置 SILENCE_AGENT_LLM_API_KEY");
        }
    }

    private int resolveTopK(Integer topK) {
        int defaultTopK = properties.getTopK() <= 0 ? 4 : properties.getTopK();
        int value = topK == null ? defaultTopK : topK;
        return Math.max(1, Math.min(20, value));
    }

    private double resolveThreshold() {
        double threshold = properties.getSimilarityThreshold();
        if (Double.isNaN(threshold) || threshold < 0) {
            return 0.0;
        }
        return Math.min(1.0, threshold);
    }

    private KnowledgeMatch toMatch(Document document) {
        Object source = document.getMetadata() == null ? null : document.getMetadata().get("source");
        return new KnowledgeMatch(document.getText(), source == null ? null : source.toString(), document.getScore());
    }

    public record KnowledgeMatch(String content, String source, Double score) {
    }

    public record IndexResult(int files, int chunks, int skipped, String indexedAt) {
    }
}
