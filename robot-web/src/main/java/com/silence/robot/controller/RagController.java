package com.silence.robot.controller;

import com.silence.robot.agent.KnowledgeBaseService;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/agent/rag")
public class RagController {

    private final KnowledgeBaseService knowledgeBaseService;

    public RagController(KnowledgeBaseService knowledgeBaseService) {
        this.knowledgeBaseService = knowledgeBaseService;
    }

    @PostMapping("/search")
    public SearchResponse search(@RequestBody SearchRequest request) {
        String query = request == null ? null : request.query();
        Integer topK = request == null ? null : request.topK();
        List<KnowledgeBaseService.KnowledgeMatch> matches = knowledgeBaseService.search(query, topK);
        return new SearchResponse(query, matches);
    }

    @PostMapping("/reindex")
    public KnowledgeBaseService.IndexResult reindex() {
        return knowledgeBaseService.reindex();
    }

    public record SearchRequest(String query, Integer topK) {
    }

    public record SearchResponse(String query, List<KnowledgeBaseService.KnowledgeMatch> matches) {
    }
}
