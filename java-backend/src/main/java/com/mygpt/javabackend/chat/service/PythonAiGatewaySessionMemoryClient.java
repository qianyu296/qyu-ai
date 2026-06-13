package com.mygpt.javabackend.chat.service;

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
import com.mygpt.javabackend.model.service.PythonAiGatewayProperties;
import com.mygpt.javabackend.openai.service.OpenAiConfigService;
import com.mygpt.javabackend.rag.dto.RagRuntimeConfig;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/**
 * 调用 Python AI Gateway 的会话长记忆内部接口。
 * Java 保留权威聊天记录和索引状态表；语义索引、检索和向量删除统一转交 Python。
 */
@Service
public class PythonAiGatewaySessionMemoryClient {

    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {
    };

    private final PythonAiGatewayProperties properties;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;
    private final OpenAiConfigService openAiConfigService;

    public PythonAiGatewaySessionMemoryClient(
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

    public SessionMemoryIndexResult index(
            String userId,
            String chatId,
            List<SessionMemoryIndexPayload> messages,
            RagRuntimeConfig runtimeConfig
    ) {
        if (!isConfigured()) {
            throw new IllegalStateException("Python AI 网关未配置 base-url");
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("userId", userId);
        payload.put("chatId", chatId);
        payload.put("messages", messages == null ? List.of() : messages.stream().map(SessionMemoryIndexPayload::toMap).toList());
        payload.put("runtime", runtimePayload(runtimeConfig));
        return SessionMemoryIndexResult.fromPayload(post("/internal/session-memory/index", userId, chatId, payload));
    }

    public SessionMemoryQueryResult query(
            String userId,
            String chatId,
            String query,
            int topK,
            double scoreThreshold,
            List<String> excludedMessageIds,
            RagRuntimeConfig runtimeConfig
    ) {
        if (!isConfigured()) {
            throw new IllegalStateException("Python AI 网关未配置 base-url");
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("userId", userId);
        payload.put("chatId", chatId);
        payload.put("query", query);
        payload.put("topK", topK);
        payload.put("scoreThreshold", scoreThreshold);
        payload.put("excludedMessageIds", excludedMessageIds == null ? List.of() : excludedMessageIds);
        payload.put("runtime", runtimePayload(runtimeConfig));
        return SessionMemoryQueryResult.fromPayload(post("/internal/session-memory/query", userId, chatId, payload));
    }

    public Map<String, Object> purge(
            String userId,
            String chatId,
            RagRuntimeConfig runtimeConfig
    ) {
        if (!isConfigured()) {
            return Collections.emptyMap();
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("userId", userId);
        payload.put("chatId", chatId);
        payload.put("runtime", runtimePayload(runtimeConfig));
        return post("/internal/session-memory/purge", userId, chatId, payload);
    }

    private Map<String, Object> runtimePayload(RagRuntimeConfig runtimeConfig) {
        Map<String, Object> runtime = new LinkedHashMap<>();
        runtime.put("provider", runtimeConfig.getProvider());
        runtime.put("enabled", runtimeConfig.getEnabled());
        runtime.put("chunkSize", runtimeConfig.getChunkSize());
        runtime.put("chunkOverlap", runtimeConfig.getChunkOverlap());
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
                throw new IllegalStateException("Python session memory 请求失败: status=" + response.statusCode() + ", body=" + response.body());
            }
            return objectMapper.readValue(response.body(), MAP_TYPE);
        } catch (IllegalStateException exception) {
            throw exception;
        } catch (Exception exception) {
            throw new IllegalStateException("Python session memory 请求失败", exception);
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

    private static String stringValue(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    private static Integer intValue(Object value) {
        if (value instanceof Number number) {
            return number.intValue();
        }
        try {
            return value == null ? null : Integer.parseInt(String.valueOf(value));
        } catch (NumberFormatException exception) {
            return null;
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> mapValue(Object value) {
        if (!(value instanceof Map<?, ?> map)) {
            return Collections.emptyMap();
        }
        return new LinkedHashMap<>((Map<String, Object>) map);
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> listOfMaps(Object value) {
        if (!(value instanceof List<?> items)) {
            return List.of();
        }
        List<Map<String, Object>> results = new ArrayList<>();
        for (Object item : items) {
            if (item instanceof Map<?, ?> map) {
                results.add(new LinkedHashMap<>((Map<String, Object>) map));
            }
        }
        return results;
    }

    public record SessionMemoryIndexPayload(
            String messageId,
            String role,
            String content,
            Long messageTs,
            String contentHash,
            String embeddingRef,
            Map<String, Object> metadata
    ) {
        Map<String, Object> toMap() {
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("messageId", messageId);
            payload.put("role", role);
            payload.put("content", content);
            payload.put("messageTs", messageTs);
            payload.put("contentHash", contentHash);
            payload.put("embeddingRef", embeddingRef);
            payload.put("metadata", metadata == null ? Collections.emptyMap() : metadata);
            return payload;
        }
    }

    public record SessionMemoryIndexedItem(
            String messageId,
            String embeddingRef,
            String contentHash,
            String role,
            Long messageTs,
            Integer vectorDimension,
            Map<String, Object> metadata
    ) {
    }

    public record SessionMemoryIndexResult(
            String status,
            String provider,
            String collectionName,
            Integer indexedCount,
            List<SessionMemoryIndexedItem> items
    ) {
        @SuppressWarnings("unchecked")
        private static SessionMemoryIndexResult fromPayload(Map<String, Object> payload) {
            List<SessionMemoryIndexedItem> items = new ArrayList<>();
            Object itemsObject = payload.get("items");
            if (itemsObject instanceof List<?> rawItems) {
                for (Object item : rawItems) {
                    if (!(item instanceof Map<?, ?> map)) {
                        continue;
                    }
                    Map<String, Object> raw = new LinkedHashMap<>((Map<String, Object>) map);
                    items.add(new SessionMemoryIndexedItem(
                            stringValue(raw.get("messageId")),
                            stringValue(raw.get("embeddingRef")),
                            stringValue(raw.get("contentHash")),
                            stringValue(raw.get("role")),
                            raw.get("messageTs") instanceof Number number ? number.longValue() : null,
                            intValue(raw.get("vectorDimension")),
                            mapValue(raw.get("metadata"))
                    ));
                }
            }
            return new SessionMemoryIndexResult(
                    stringValue(payload.get("status")),
                    stringValue(payload.get("provider")),
                    stringValue(payload.get("collectionName")),
                    intValue(payload.get("indexedCount")),
                    items
            );
        }
    }

    public record SessionMemoryQueryResult(
            String status,
            String provider,
            String collectionName,
            Double scoreThreshold,
            List<Map<String, Object>> candidates
    ) {
        private static SessionMemoryQueryResult fromPayload(Map<String, Object> payload) {
            Double threshold = payload.get("scoreThreshold") instanceof Number number ? number.doubleValue() : null;
            return new SessionMemoryQueryResult(
                    stringValue(payload.get("status")),
                    stringValue(payload.get("provider")),
                    stringValue(payload.get("collectionName")),
                    threshold,
                    listOfMaps(payload.get("candidates"))
            );
        }
    }
}
