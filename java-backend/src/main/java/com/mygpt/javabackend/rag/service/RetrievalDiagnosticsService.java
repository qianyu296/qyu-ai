package com.mygpt.javabackend.rag.service;

import java.util.LinkedHashMap;
import java.util.Map;

import com.mygpt.javabackend.rag.dto.EmbeddingConnectionTestRequest;
import com.mygpt.javabackend.rag.dto.EmbeddingConnectionTestResponse;
import com.mygpt.javabackend.rag.dto.RagRuntimeConfig;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/**
 * 提供 RAG 配置诊断与连通性检测能力。
 * 这里当前检测的是 embedding 连接可用性，不负责验证 Python RAG 或 Qdrant 整体链路。
 */
@Service
public class RetrievalDiagnosticsService {

    private final RetrievalConfigService retrievalConfigService;
    private final PythonAiGatewayRagClient pythonAiGatewayRagClient;

    public RetrievalDiagnosticsService(
            RetrievalConfigService retrievalConfigService,
            PythonAiGatewayRagClient pythonAiGatewayRagClient
    ) {
        this.retrievalConfigService = retrievalConfigService;
        this.pythonAiGatewayRagClient = pythonAiGatewayRagClient;
    }

    public EmbeddingConnectionTestResponse testEmbeddingConnection(EmbeddingConnectionTestRequest request) {
        RagRuntimeConfig runtimeConfig = retrievalConfigService.getRuntimeConfig();
        Map<String, Object> openaiConfig = request.getOpenaiConfig() == null
                ? runtimeConfig.getOpenaiConfig() == null ? new LinkedHashMap<>() : new LinkedHashMap<>(runtimeConfig.getOpenaiConfig())
                : new LinkedHashMap<>(request.getOpenaiConfig());

        RagRuntimeConfig testConfig = RagRuntimeConfig.builder()
                .provider(runtimeConfig.getProvider())
                .chunkSize(runtimeConfig.getChunkSize())
                .chunkOverlap(runtimeConfig.getChunkOverlap())
                .topK(runtimeConfig.getTopK())
                .scoreThreshold(runtimeConfig.getScoreThreshold())
                .collectionName(runtimeConfig.getCollectionName())
                .embeddingEngine(request.getEmbeddingEngine() == null ? runtimeConfig.getEmbeddingEngine() : request.getEmbeddingEngine())
                .embeddingModel(request.getEmbeddingModel() == null ? runtimeConfig.getEmbeddingModel() : request.getEmbeddingModel())
                .openaiConfig(openaiConfig)
                .qdrantUrl(runtimeConfig.getQdrantUrl())
                .qdrantApiKey(runtimeConfig.getQdrantApiKey())
                .enabled(request.getEnabled() == null ? runtimeConfig.getEnabled() : request.getEnabled())
                .build();

        try {
            return pythonAiGatewayRagClient.testEmbeddingConnection(
                    "retrieval_diagnostics",
                    request.getSampleText(),
                    testConfig
            );
        } catch (Exception exception) {
            return EmbeddingConnectionTestResponse.builder()
                    .success(false)
                    .message(exception.getMessage())
                    .sourceType(inferSourceType(testConfig))
                    .resolvedBaseUrl(inferBaseUrl(testConfig))
                    .upstreamId(inferUpstreamId(testConfig))
                    .model(resolveModelName(testConfig))
                    .build();
        }
    }

    private String inferSourceType(RagRuntimeConfig config) {
        String baseUrl = inferBaseUrl(config);
        String apiKey = firstString(
                config.getOpenaiConfig() == null ? null : config.getOpenaiConfig().get("apiKey"),
                config.getOpenaiConfig() == null ? null : config.getOpenaiConfig().get("api_key")
        );
        if (StringUtils.hasText(baseUrl) && StringUtils.hasText(apiKey)) {
            return "manual";
        }
        return StringUtils.hasText(inferUpstreamId(config)) ? "upstream" : "default_upstream";
    }

    private String inferBaseUrl(RagRuntimeConfig config) {
        return firstString(
                config.getOpenaiConfig() == null ? null : config.getOpenaiConfig().get("baseUrl"),
                config.getOpenaiConfig() == null ? null : config.getOpenaiConfig().get("base_url")
        );
    }

    private String inferUpstreamId(RagRuntimeConfig config) {
        return firstString(
                config.getOpenaiConfig() == null ? null : config.getOpenaiConfig().get("upstreamId"),
                config.getOpenaiConfig() == null ? null : config.getOpenaiConfig().get("upstream_id")
        );
    }

    private String resolveModelName(RagRuntimeConfig config) {
        return StringUtils.hasText(config.getEmbeddingModel())
                ? config.getEmbeddingModel().trim()
                : "text-embedding-3-small";
    }

    private String firstString(Object... values) {
        if (values == null) {
            return null;
        }
        for (Object value : values) {
            if (value == null) {
                continue;
            }
            String text = String.valueOf(value).trim();
            if (StringUtils.hasText(text)) {
                return text;
            }
        }
        return null;
    }
}
