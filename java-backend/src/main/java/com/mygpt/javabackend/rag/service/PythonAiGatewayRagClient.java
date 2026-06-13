package com.mygpt.javabackend.rag.service;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mygpt.javabackend.file.entity.FileRecord;
import com.mygpt.javabackend.model.service.PythonAiGatewayProperties;
import com.mygpt.javabackend.openai.service.OpenAiConfigService;
import com.mygpt.javabackend.rag.dto.EmbeddingConnectionTestResponse;
import com.mygpt.javabackend.rag.dto.RagRuntimeConfig;
import com.mygpt.javabackend.rag.dto.RetrievalQueryResultItemResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/**
 * 调用 Python AI Gateway 的 LlamaIndex RAG 内部接口。
 * Java 仍保留权限、文件和知识库元数据的权威边界；chunking、embedding、Qdrant
 * 写入/删除和基础向量检索迁移到 Python。
 */
@Service
@Slf4j
public class PythonAiGatewayRagClient {

    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {
    };

    private final PythonAiGatewayProperties properties;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;
    private final OpenAiConfigService openAiConfigService;

    public PythonAiGatewayRagClient(
            PythonAiGatewayProperties properties,
            ObjectMapper objectMapper,
            OpenAiConfigService openAiConfigService
    ) {
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.openAiConfigService = openAiConfigService;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(Math.max(1000, properties.getConnectTimeoutMs())))
                .build();
    }

    public boolean isConfigured() {
        return StringUtils.hasText(properties.getBaseUrl());
    }

    public RagIndexFileResult indexFile(
            String userId,
            String knowledgeId,
            FileRecord fileRecord,
            String extractedText,
            RagRuntimeConfig runtimeConfig
    ) {
        if (!isConfigured()) {
            throw new IllegalStateException("Python AI 网关未配置 base-url");
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("userId", userId);
        payload.put("knowledgeId", knowledgeId);
        payload.put("fileId", fileRecord.getId());
        payload.put("filename", fileRecord.getFilename());
        payload.put("contentType", fileRecord.getContentType());
        payload.put("extractedText", extractedText);
        payload.put("metadata", fileRecord.getMetadataJson() == null ? Collections.emptyMap() : fileRecord.getMetadataJson());
        payload.put("runtime", runtimePayload(runtimeConfig));
        Map<String, Object> response = post("/internal/rag/index-file", userId, null, payload);
        return RagIndexFileResult.fromPayload(response);
    }

    public Map<String, Object> deleteFile(
            String userId,
            String knowledgeId,
            String fileId,
            RagRuntimeConfig runtimeConfig
    ) {
        if (!isConfigured()) {
            return Collections.emptyMap();
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("userId", userId);
        payload.put("knowledgeId", knowledgeId);
        payload.put("fileId", fileId);
        payload.put("runtime", runtimePayload(runtimeConfig));
        try {
            return post("/internal/rag/delete-file", userId, null, payload);
        } catch (Exception exception) {
            log.warn("Python RAG 删除向量失败: knowledgeId={}, fileId={}, message={}",
                    knowledgeId, fileId, exception.getMessage());
            return Collections.emptyMap();
        }
    }

    public List<RetrievalQueryResultItemResponse> query(
            String userId,
            String query,
            List<String> knowledgeIds,
            List<String> fileIds,
            int topK,
            double scoreThreshold,
            RagRuntimeConfig runtimeConfig
    ) {
        if (!isConfigured()) {
            throw new IllegalStateException("Python AI 网关未配置 base-url");
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("userId", userId);
        payload.put("query", query);
        payload.put("knowledgeIds", knowledgeIds == null ? List.of() : knowledgeIds);
        payload.put("fileIds", fileIds == null ? List.of() : fileIds);
        payload.put("topK", topK);
        payload.put("scoreThreshold", scoreThreshold);
        payload.put("runtime", runtimePayload(runtimeConfig));
        Map<String, Object> response = post("/internal/rag/query", userId, null, payload);
        return mapQueryItems(response.get("items"));
    }

    public EmbeddingConnectionTestResponse testEmbeddingConnection(
            String userId,
            String sampleText,
            RagRuntimeConfig runtimeConfig
    ) {
        if (!isConfigured()) {
            throw new IllegalStateException("Python AI 网关未配置 base-url");
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("userId", userId);
        payload.put("sampleText", sampleText);
        payload.put("runtime", runtimePayload(runtimeConfig));
        Map<String, Object> response = post("/internal/rag/embedding-test", userId, null, payload);
        return EmbeddingConnectionTestResponse.builder()
                .success(booleanValue(response.get("success")))
                .message(stringValue(response.get("message")))
                .sourceType(stringValue(response.get("sourceType")))
                .resolvedBaseUrl(stringValue(response.get("resolvedBaseUrl")))
                .upstreamId(stringValue(response.get("upstreamId")))
                .upstreamName(stringValue(response.get("upstreamName")))
                .model(stringValue(response.get("model")))
                .vectorDimension(intValueObject(response.get("vectorDimension")))
                .build();
    }

    private Map<String, Object> runtimePayload(RagRuntimeConfig runtimeConfig) {
        Map<String, Object> runtime = new LinkedHashMap<>();
        runtime.put("provider", runtimeConfig.getProvider());
        runtime.put("enabled", runtimeConfig.getEnabled());
        runtime.put("chunkSize", runtimeConfig.getChunkSize());
        runtime.put("chunkOverlap", runtimeConfig.getChunkOverlap());
        runtime.put("topK", runtimeConfig.getTopK());
        runtime.put("candidatePoolSize", runtimeConfig.getCandidatePoolSize());
        runtime.put("scoreThreshold", runtimeConfig.getScoreThreshold());
        runtime.put("collectionName", runtimeConfig.getCollectionName());
        runtime.put("embeddingEngine", runtimeConfig.getEmbeddingEngine());
        runtime.put("embeddingModel", StringUtils.hasText(runtimeConfig.getEmbeddingModel())
                ? runtimeConfig.getEmbeddingModel().trim()
                : "text-embedding-3-small");
        runtime.put("openaiConfig", runtimeConfig.getOpenaiConfig() == null
                ? Collections.emptyMap()
                : new LinkedHashMap<>(runtimeConfig.getOpenaiConfig()));
        runtime.put("gatewayOpenaiConfig", objectMapper.convertValue(
                openAiConfigService.getEffectiveGatewayConfig(),
                MAP_TYPE
        ));
        runtime.put("qdrantUrl", runtimeConfig.getQdrantUrl());
        runtime.put("qdrantApiKey", runtimeConfig.getQdrantApiKey());
        runtime.put("rerankingProvider", runtimeConfig.getRerankingProvider());
        runtime.put("rerankingModel", runtimeConfig.getRerankingModel());
        runtime.put("rerankingBaseUrl", runtimeConfig.getRerankingBaseUrl());
        runtime.put("rerankingApiKey", runtimeConfig.getRerankingApiKey());
        return runtime;
    }

    private Map<String, Object> post(
            String path,
            String userId,
            String chatId,
            Map<String, Object> payload
    ) {
        try {
            HttpRequest httpRequest = baseRequest(path, userId, chatId, UUID.randomUUID().toString())
                    .header("Accept", "application/json")
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(payload), StandardCharsets.UTF_8))
                    .build();
            HttpResponse<String> response = httpClient.send(httpRequest, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() >= 400) {
                throw new IllegalStateException("Python RAG 请求失败: status=" + response.statusCode() + ", body=" + response.body());
            }
            return objectMapper.readValue(response.body(), MAP_TYPE);
        } catch (IllegalStateException exception) {
            throw exception;
        } catch (Exception exception) {
            throw new IllegalStateException("Python RAG 请求失败", exception);
        }
    }

    private HttpRequest.Builder baseRequest(String path, String userId, String chatId, String requestId) {
        HttpRequest.Builder builder = HttpRequest.newBuilder()
                .uri(URI.create(normalizeBaseUrl(properties.getBaseUrl()) + path))
                .version(HttpClient.Version.HTTP_1_1)
                .timeout(Duration.ofMillis(Math.max(1000, properties.getReadTimeoutMs())))
                .header("X-Request-Id", requestId)
                .header("X-User-Id", userId)
                .header("X-Model-Gateway-Source", "java-backend");
        if (StringUtils.hasText(chatId)) {
            builder.header("X-Chat-Id", chatId);
        }
        if (StringUtils.hasText(properties.getApiKey())) {
            builder.header("Authorization", "Bearer " + properties.getApiKey());
        }
        return builder;
    }

    private String normalizeBaseUrl(String baseUrl) {
        String value = baseUrl == null ? "" : baseUrl.trim();
        while (value.endsWith("/")) {
            value = value.substring(0, value.length() - 1);
        }
        return value;
    }

    @SuppressWarnings("unchecked")
    private List<RetrievalQueryResultItemResponse> mapQueryItems(Object itemsObject) {
        if (!(itemsObject instanceof List<?> items)) {
            return List.of();
        }
        List<RetrievalQueryResultItemResponse> responses = new ArrayList<>();
        for (Object item : items) {
            if (!(item instanceof Map<?, ?> map)) {
                continue;
            }
            Map<String, Object> raw = new LinkedHashMap<>((Map<String, Object>) map);
            responses.add(RetrievalQueryResultItemResponse.builder()
                    .content(stringValue(raw.get("content")))
                    .score(doubleValue(raw.get("score")))
                    .metadata(mapValue(raw.get("metadata")))
                    .build());
        }
        return responses;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> mapValue(Object value) {
        if (!(value instanceof Map<?, ?> map)) {
            return Collections.emptyMap();
        }
        return new LinkedHashMap<>((Map<String, Object>) map);
    }

    private String stringValue(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    private Double doubleValue(Object value) {
        if (value instanceof Number number) {
            return number.doubleValue();
        }
        try {
            return value == null ? null : Double.parseDouble(String.valueOf(value));
        } catch (NumberFormatException exception) {
            return null;
        }
    }

    private Boolean booleanValue(Object value) {
        if (value instanceof Boolean bool) {
            return bool;
        }
        if (value == null) {
            return null;
        }
        return Boolean.parseBoolean(String.valueOf(value));
    }

    private Integer intValueObject(Object value) {
        if (value instanceof Number number) {
            return number.intValue();
        }
        try {
            return value == null ? null : Integer.parseInt(String.valueOf(value));
        } catch (NumberFormatException exception) {
            return null;
        }
    }

    public record RagIndexFileResult(
            String status,
            String provider,
            String collectionName,
            int chunkCount,
            List<RagChunkPayload> chunks
    ) {
        @SuppressWarnings("unchecked")
        private static RagIndexFileResult fromPayload(Map<String, Object> payload) {
            Object chunksObject = payload.get("chunks");
            List<RagChunkPayload> chunks = new ArrayList<>();
            if (chunksObject instanceof List<?> items) {
                for (Object item : items) {
                    if (!(item instanceof Map<?, ?> map)) {
                        continue;
                    }
                    Map<String, Object> raw = new LinkedHashMap<>((Map<String, Object>) map);
                    chunks.add(new RagChunkPayload(
                            stringValue(raw.get("chunkId")),
                            intValue(raw.get("chunkNo")),
                            stringValue(raw.get("content")),
                            stringValue(raw.get("embeddingRef")),
                            mapValue(raw.get("metadata"))
                    ));
                }
            }
            return new RagIndexFileResult(
                    stringValue(payload.get("status")),
                    stringValue(payload.get("provider")),
                    stringValue(payload.get("collectionName")),
                    intValue(payload.get("chunkCount")),
                    chunks
            );
        }

        @SuppressWarnings("unchecked")
        private static Map<String, Object> mapValue(Object value) {
            if (!(value instanceof Map<?, ?> map)) {
                return Collections.emptyMap();
            }
            return new LinkedHashMap<>((Map<String, Object>) map);
        }

        private static String stringValue(Object value) {
            return value == null ? null : String.valueOf(value);
        }

        private static int intValue(Object value) {
            if (value instanceof Number number) {
                return number.intValue();
            }
            try {
                return value == null ? 0 : Integer.parseInt(String.valueOf(value));
            } catch (NumberFormatException exception) {
                return 0;
            }
        }
    }

    public record RagChunkPayload(
            String chunkId,
            Integer chunkNo,
            String content,
            String embeddingRef,
            Map<String, Object> metadata
    ) {
    }
}
