package com.mygpt.javabackend.rag.service;

import java.util.ArrayList;
import java.util.List;

import com.mygpt.javabackend.common.exception.BusinessException;
import com.mygpt.javabackend.rag.dto.RagRuntimeConfig;
import com.mygpt.javabackend.rag.dto.RetrievalDebugQueryRequest;
import com.mygpt.javabackend.rag.dto.RetrievalDebugQueryResponse;
import com.mygpt.javabackend.rag.dto.RetrievalQueryCollectionRequest;
import com.mygpt.javabackend.rag.dto.RetrievalQueryDocRequest;
import com.mygpt.javabackend.rag.dto.RetrievalQueryResultItemResponse;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/**
 * 负责基于 Qdrant 的向量检索。
 */
@Service
public class RetrievalService {

    private final RetrievalConfigService retrievalConfigService;
    private final PythonAiGatewayRagClient pythonAiGatewayRagClient;

    public RetrievalService(
            RetrievalConfigService retrievalConfigService,
            PythonAiGatewayRagClient pythonAiGatewayRagClient
    ) {
        this.retrievalConfigService = retrievalConfigService;
        this.pythonAiGatewayRagClient = pythonAiGatewayRagClient;
    }

    public List<RetrievalQueryResultItemResponse> queryDoc(String userId, RetrievalQueryDocRequest request) {
        int limit = resolveLimit(request.getK());
        return queryKnowledgeIds(userId, List.of(request.getCollectionName()), request.getQuery(), limit);
    }

    public List<RetrievalQueryResultItemResponse> queryCollection(String userId, RetrievalQueryCollectionRequest request) {
        int limit = resolveLimit(request.getK());
        List<String> knowledgeIds = new ArrayList<>();
        for (String item : request.getCollectionNames().split(",")) {
            if (StringUtils.hasText(item)) {
                knowledgeIds.add(item.trim());
            }
        }
        if (knowledgeIds.isEmpty()) {
            throw new BusinessException("collection_names不能为空");
        }
        return queryKnowledgeIds(userId, knowledgeIds, request.getQuery(), limit);
    }

    public List<RetrievalQueryResultItemResponse> queryKnowledgeContext(
            List<String> knowledgeIds,
            String query,
            Integer k
    ) {
        return queryKnowledgeIds("chat_context", knowledgeIds, query, resolveLimit(k));
    }

    public RetrievalDebugQueryResponse debugQuery(String userId, RetrievalDebugQueryRequest request) {
        List<RetrievalQueryResultItemResponse> items = queryKnowledgeIds(
                userId,
                List.of(request.getKnowledgeId().trim()),
                request.getQuery(),
                resolveLimit(request.getK())
        );
        return RetrievalDebugQueryResponse.builder()
                .knowledgeId(request.getKnowledgeId().trim())
                .query(request.getQuery().trim())
                .requestedK(request.getK())
                .resultCount(items.size())
                .items(items)
                .build();
    }

    private List<RetrievalQueryResultItemResponse> queryKnowledgeIds(
            String userId,
            List<String> knowledgeIds,
            String query,
            int limit
    ) {
        if (!StringUtils.hasText(query)) {
            throw new BusinessException("query不能为空");
        }

        RagRuntimeConfig runtimeConfig = retrievalConfigService.getRuntimeConfig();
        double scoreThreshold = runtimeConfig.getScoreThreshold() == null ? 0.35D : runtimeConfig.getScoreThreshold();
        return pythonAiGatewayRagClient.query(
                userId,
                query.trim(),
                knowledgeIds,
                List.of(),
                limit,
                scoreThreshold,
                runtimeConfig
        );
    }

    private int resolveLimit(Integer requestedK) {
        if (requestedK != null && requestedK > 0) {
            return Math.min(requestedK, 20);
        }
        Integer configuredTopK = retrievalConfigService.getRuntimeConfig().getTopK();
        return Math.min(configuredTopK == null ? 4 : configuredTopK, 20);
    }

}
