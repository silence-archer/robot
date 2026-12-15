package com.silence.robot.agent;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.ai.document.Document;
import org.springframework.ai.embedding.Embedding;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.embedding.EmbeddingRequest;
import org.springframework.ai.embedding.EmbeddingResponse;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.beans.factory.ObjectProvider;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class KnowledgeBaseServiceTest {

    @TempDir
    Path tempDir;

    private Path knowledgeDir;

    private RagProperties properties;

    private KeywordEmbeddingModel embeddingModel;

    @BeforeEach
    void setUp() throws IOException {
        knowledgeDir = tempDir.resolve("knowledge");
        Files.createDirectories(knowledgeDir.resolve("sub"));
        write(knowledgeDir.resolve("a2a.md"), "A2A 协议使用 JSON-RPC 传输，通过 AgentCard 暴露能力。");
        write(knowledgeDir.resolve("sub/rag.md"), "RAG 向量检索功能使用 Embedding 模型检索知识库文档。");
        write(knowledgeDir.resolve("member.txt"), "会员管理功能支持会员新增、修改和查询。");
        write(knowledgeDir.resolve("ignore.png"), "图片内容不应被索引");

        properties = new RagProperties();
        properties.setLocalDirectories(List.of(knowledgeDir.toString()));
        properties.setStoreFile(tempDir.resolve("store/vector-store.json").toString());
        properties.setChunkSize(200);
        properties.setChunkOverlap(20);
        properties.setMinChunkSizeChars(10);
        properties.setTopK(2);
        properties.setSimilarityThreshold(0.0);
        properties.setMaxContextChars(1000);
        embeddingModel = new KeywordEmbeddingModel();
    }

    @Test
    void indexesAndSearchesDocuments() {
        KnowledgeBaseService service = createService(properties);

        KnowledgeBaseService.IndexResult result = service.reindex();

        assertEquals(3, result.files());
        assertTrue(result.chunks() >= 3);
        assertEquals(0, result.skipped());
        assertTrue(Files.exists(Path.of(properties.getStoreFile())));

        List<KnowledgeBaseService.KnowledgeMatch> a2aMatches = service.search("A2A 协议 JSON-RPC", 2);
        assertFalse(a2aMatches.isEmpty());
        assertTrue(a2aMatches.get(0).source().endsWith("a2a.md"));
        assertTrue(a2aMatches.get(0).content().contains("JSON-RPC"));
        assertNotNull(a2aMatches.get(0).score());

        List<KnowledgeBaseService.KnowledgeMatch> ragMatches = service.search("RAG 向量检索", 2);
        assertFalse(ragMatches.isEmpty());
        assertTrue(ragMatches.get(0).source().endsWith("rag.md"));

        List<KnowledgeBaseService.KnowledgeMatch> memberMatches = service.search("会员管理", 2);
        assertFalse(memberMatches.isEmpty());
        assertTrue(memberMatches.get(0).source().endsWith("member.txt"));
    }

    @Test
    void loadsSnapshotAfterSourceFilesRemoved() throws IOException {
        KnowledgeBaseService service = createService(properties);
        service.reindex();
        deleteRecursively(knowledgeDir);

        KnowledgeBaseService reloaded = createService(properties);
        List<KnowledgeBaseService.KnowledgeMatch> matches = reloaded.search("A2A 协议", 2);

        assertFalse(matches.isEmpty());
        assertTrue(matches.get(0).source().endsWith("a2a.md"));
    }

    @Test
    void exposesSearchKnowledgeTool() {
        KnowledgeBaseService service = createService(properties);

        ToolCallback[] callbacks = service.getToolCallbacks();

        assertEquals(1, callbacks.length);
        String result = callbacks[0].call("{\"query\":\"会员管理\"}");
        assertTrue(result.contains("知识库检索结果"));
        assertTrue(result.contains("member.txt"));
    }

    @Test
    void returnsNothingWhenDisabled() {
        properties.setEnabled(false);
        KnowledgeBaseService service = createService(properties);

        assertEquals(0, service.getToolCallbacks().length);
        assertTrue(service.search("A2A 协议", null).isEmpty());
    }

    @Test
    void rejectsBlankQuery() {
        KnowledgeBaseService service = createService(properties);

        assertThrows(IllegalArgumentException.class, () -> service.search("  ", null));
    }

    private KnowledgeBaseService createService(RagProperties props) {
        @SuppressWarnings("unchecked")
        ObjectProvider<EmbeddingModel> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(embeddingModel);
        return new KnowledgeBaseService(props, provider, "test-key");
    }

    private void write(Path file, String content) throws IOException {
        Files.writeString(file, content, StandardCharsets.UTF_8);
    }

    private void deleteRecursively(Path directory) throws IOException {
        try (var stream = Files.walk(directory)) {
            stream.sorted(Comparator.reverseOrder()).forEach(path -> {
                try {
                    Files.deleteIfExists(path);
                } catch (IOException e) {
                    throw new IllegalStateException(e);
                }
            });
        }
    }

    private static final class KeywordEmbeddingModel implements EmbeddingModel {

        @Override
        public EmbeddingResponse call(EmbeddingRequest request) {
            List<Embedding> embeddings = new ArrayList<>();
            List<String> instructions = request.getInstructions();
            for (int i = 0; i < instructions.size(); i++) {
                embeddings.add(new Embedding(vectorize(instructions.get(i)), i));
            }
            return new EmbeddingResponse(embeddings);
        }

        @Override
        public float[] embed(Document document) {
            return vectorize(document == null ? null : document.getText());
        }

        @Override
        public int dimensions() {
            return 3;
        }

        private float[] vectorize(String text) {
            String content = text == null ? "" : text.toLowerCase(Locale.ROOT);
            float[] vector = new float[] {
                    count(content, "a2a") + count(content, "json-rpc") + 0.1f,
                    count(content, "rag") + count(content, "向量") + 0.1f,
                    count(content, "会员") + count(content, "管理") + 0.1f
            };
            double norm = 0;
            for (float value : vector) {
                norm += value * value;
            }
            norm = Math.sqrt(norm);
            for (int i = 0; i < vector.length; i++) {
                vector[i] = (float) (vector[i] / norm);
            }
            return vector;
        }

        private int count(String content, String keyword) {
            int count = 0;
            int index = content.indexOf(keyword);
            while (index >= 0) {
                count++;
                index = content.indexOf(keyword, index + keyword.length());
            }
            return count;
        }
    }
}
