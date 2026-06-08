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

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mygpt.javabackend.model.service.PythonAiGatewayProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/**
 * 调用 Python AI Gateway 的阶段 4 上下文编排接口。
 *
 * Java 仍只提供已校验的会话窗口、摘要元数据、知识库选择和模型预算；预算计算、
 * 历史窗口选择、摘要覆盖范围与后续 LlamaIndex/RAG 运行时策略统一收敛到 Python。
 */
@Service
@Slf4j
public class PythonAiGatewayContextClient {

    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {
    };

    private final PythonAiGatewayProperties properties;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;

    public PythonAiGatewayContextClient(PythonAiGatewayProperties properties, ObjectMapper objectMapper) {
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(Math.max(1000, properties.getConnectTimeoutMs())))
                .build();
    }

    public boolean isConfigured() {
        return StringUtils.hasText(properties.getBaseUrl());
    }

    public ContextAssemblyResult assemble(ContextAssemblyRequest request) {
        if (!isConfigured()) {
            throw new IllegalStateException("Python AI 网关未配置 base-url");
        }

        try {
            HttpRequest httpRequest = baseRequest("/internal/context/assemble", request)
                    .header("Accept", "application/json")
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(request.payload()), StandardCharsets.UTF_8))
                    .build();
            HttpResponse<String> response = httpClient.send(httpRequest, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() >= 400) {
                throw new IllegalStateException("Python 上下文编排失败: status=" + response.statusCode() + ", body=" + response.body());
            }
            Map<String, Object> payload = objectMapper.readValue(response.body(), MAP_TYPE);
            return ContextAssemblyResult.fromPayload(payload);
        } catch (Exception exception) {
            log.warn("Python 上下文编排请求失败: chatId={}, model={}, message={}",
                    request.chatId(), request.model(), exception.getMessage());
            throw new IllegalStateException("Python 上下文编排请求失败", exception);
        }
    }

    /**
     * 清理 Python 侧派生上下文缓存。
     * Redis 是可重建加速层，清理失败只记录日志，不能影响 Java 权威数据删除。
     */
    public Map<String, Object> purgeChatCache(String userId, String chatId, String reason) {
        if (!isConfigured() || !StringUtils.hasText(userId) || !StringUtils.hasText(chatId)) {
            return Collections.emptyMap();
        }

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("userId", userId);
        payload.put("chatId", chatId);
        payload.put("reason", reason);
        try {
            HttpRequest httpRequest = baseRequest("/internal/context/cache/purge", userId, chatId)
                    .header("Accept", "application/json")
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(payload), StandardCharsets.UTF_8))
                    .build();
            HttpResponse<String> response = httpClient.send(httpRequest, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() >= 400) {
                log.warn("Python 上下文缓存清理失败: chatId={}, status={}, body={}", chatId, response.statusCode(), response.body());
                return Collections.emptyMap();
            }
            return objectMapper.readValue(response.body(), MAP_TYPE);
        } catch (Exception exception) {
            log.warn("Python 上下文缓存清理请求失败: chatId={}, message={}", chatId, exception.getMessage());
            return Collections.emptyMap();
        }
    }

    private HttpRequest.Builder baseRequest(String path, ContextAssemblyRequest request) {
        return baseRequest(path, request.userId(), request.chatId(), request.requestId());
    }

    private HttpRequest.Builder baseRequest(String path, String userId, String chatId) {
        return baseRequest(path, userId, chatId, java.util.UUID.randomUUID().toString());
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

    public record ContextAssemblyRequest(
            String requestId,
            String userId,
            String chatId,
            String model,
            Map<String, Object> payload
    ) {
    }

    public record ContextAssemblyResult(
            List<Map<String, Object>> messages,
            Map<String, Object> contextStatus,
            Map<String, Object> memoryPatch,
            Map<String, Object> knowledgeContext,
            Map<String, Object> historyPageRequest,
            Map<String, Object> ragQueryRequest
    ) {
        @SuppressWarnings("unchecked")
        private static ContextAssemblyResult fromPayload(Map<String, Object> payload) {
            Object messagesObject = payload.get("messages");
            List<Map<String, Object>> messages = new ArrayList<>();
            if (messagesObject instanceof List<?> items) {
                for (Object item : items) {
                    if (item instanceof Map<?, ?> map) {
                        messages.add(new LinkedHashMap<>((Map<String, Object>) map));
                    }
                }
            }
            return new ContextAssemblyResult(
                    messages,
                    mapValue(payload.get("contextStatus")),
                    mapValue(payload.get("memoryPatch")),
                    mapValue(payload.get("knowledgeContext")),
                    mapValue(payload.get("historyPageRequest")),
                    mapValue(payload.get("ragQueryRequest"))
            );
        }

        @SuppressWarnings("unchecked")
        private static Map<String, Object> mapValue(Object value) {
            if (!(value instanceof Map<?, ?> map)) {
                return Collections.emptyMap();
            }
            return new LinkedHashMap<>((Map<String, Object>) map);
        }
    }
}
