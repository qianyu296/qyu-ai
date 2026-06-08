package com.mygpt.javabackend.mcp.service;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mygpt.javabackend.common.logging.LogPayloadSanitizer;
import com.mygpt.javabackend.mcp.dto.McpServerItem;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

@Slf4j
@Component
public class McpHttpClient {

    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {
    };
    private static final String PROTOCOL_VERSION = "2025-03-26";

    private final ObjectMapper objectMapper;
    private final LogPayloadSanitizer logPayloadSanitizer;
    private final HttpClient httpClient;

    public McpHttpClient(ObjectMapper objectMapper, LogPayloadSanitizer logPayloadSanitizer) {
        this.objectMapper = objectMapper;
        this.logPayloadSanitizer = logPayloadSanitizer;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(15))
                .build();
    }

    public List<Map<String, Object>> listTools(McpServerItem server) {
        McpSession session = initialize(server);
        Map<String, Object> response = sendRpc(server, session.sessionId(), "tools/list", Map.of());
        Object result = response.get("result");
        if (!(result instanceof Map<?, ?> resultMap)) {
            return List.of();
        }
        Object tools = resultMap.get("tools");
        if (!(tools instanceof List<?> items)) {
            return List.of();
        }
        return items.stream()
                .filter(Map.class::isInstance)
                .<Map<String, Object>>map(item -> new LinkedHashMap<>((Map<String, Object>) item))
                .toList();
    }

    public Map<String, Object> callTool(McpServerItem server, String toolName, Map<String, Object> arguments) {
        McpSession session = initialize(server);
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("name", toolName);
        params.put("arguments", arguments == null ? Map.of() : arguments);

        Map<String, Object> response = sendRpc(server, session.sessionId(), "tools/call", params);
        Object result = response.get("result");
        if (result instanceof Map<?, ?> resultMap) {
            return new LinkedHashMap<>((Map<String, Object>) resultMap);
        }
        Map<String, Object> wrapped = new LinkedHashMap<>();
        wrapped.put("value", result);
        return wrapped;
    }

    private McpSession initialize(McpServerItem server) {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("protocolVersion", PROTOCOL_VERSION);
        params.put("capabilities", Map.of());
        params.put("clientInfo", Map.of(
                "name", "QYU.AI Java MCP Client",
                "version", "0.1.0"
        ));

        Map<String, Object> payload = rpcRequest("initialize", params);
        McpHttpResponse response = postJson(server, null, payload, true);
        ensureNoRpcError(response.body());

        String sessionId = response.sessionId();
        if (StringUtils.hasText(sessionId)) {
            postJson(server, sessionId, rpcNotification("notifications/initialized", Map.of()), false);
        }
        return new McpSession(sessionId);
    }

    private Map<String, Object> sendRpc(
            McpServerItem server,
            String sessionId,
            String method,
            Map<String, Object> params
    ) {
        McpHttpResponse response = postJson(server, sessionId, rpcRequest(method, params), true);
        Map<String, Object> body = response.body();
        ensureNoRpcError(body);
        return body;
    }

    private McpHttpResponse postJson(
            McpServerItem server,
            String sessionId,
            Map<String, Object> payload,
            boolean expectBody
    ) {
        Instant startedAt = Instant.now();
        String method = String.valueOf(payload.getOrDefault("method", "unknown"));
        logMcpRequest(server, sessionId, method, payload, expectBody);
        try {
            HttpRequest.Builder builder = HttpRequest.newBuilder()
                    .uri(URI.create(server.getBaseUrl().trim()))
                    .timeout(Duration.ofSeconds(timeoutSeconds(server)))
                    .header("Content-Type", "application/json")
                    .header("Accept", "application/json, text/event-stream")
                    .header("MCP-Protocol-Version", PROTOCOL_VERSION)
                    .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(payload), StandardCharsets.UTF_8));

            if (StringUtils.hasText(sessionId)) {
                builder.header("Mcp-Session-Id", sessionId);
            }
            if ("bearer".equalsIgnoreCase(server.getAuthType()) && StringUtils.hasText(server.getBearerToken())) {
                builder.header("Authorization", normalizeBearerToken(server.getBearerToken()));
            }
            if (server.getHeaders() != null) {
                for (Map.Entry<String, String> entry : server.getHeaders().entrySet()) {
                    if (StringUtils.hasText(entry.getKey()) && StringUtils.hasText(entry.getValue())) {
                        builder.header(entry.getKey().trim(), entry.getValue().trim());
                    }
                }
            }

            HttpResponse<String> response = httpClient.send(builder.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            logMcpResponse(server, method, response.statusCode(), response.body(), startedAt);
            if (response.statusCode() >= 400) {
                throw new McpClientException("MCP HTTP " + response.statusCode() + ": " + response.body());
            }

            String nextSessionId = response.headers()
                    .firstValue("Mcp-Session-Id")
                    .orElse(response.headers().firstValue("mcp-session-id").orElse(sessionId));
            Map<String, Object> body = expectBody ? parseRpcBody(response.body()) : Map.of();
            return new McpHttpResponse(nextSessionId, body);
        } catch (McpClientException exception) {
            logMcpFailure(server, method, exception, startedAt);
            throw exception;
        } catch (Exception exception) {
            logMcpFailure(server, method, exception, startedAt);
            throw new McpClientException("MCP 连接失败: " + rootMessage(exception), exception);
        }
    }

    private void logMcpRequest(
            McpServerItem server,
            String sessionId,
            String method,
            Map<String, Object> payload,
            boolean expectBody
    ) {
        Map<String, Object> event = baseMcpEvent("MCP_HTTP_REQUEST", server, method);
        event.put("sessionId", StringUtils.hasText(sessionId) ? sessionId : "-");
        event.put("timeoutSeconds", timeoutSeconds(server));
        event.put("expectBody", expectBody);
        event.put("payload", payload);
        log.info("MCP请求发送 {}", logPayloadSanitizer.toLogJson(event));
    }

    private void logMcpResponse(
            McpServerItem server,
            String method,
            int status,
            String body,
            Instant startedAt
    ) {
        Map<String, Object> event = baseMcpEvent("MCP_HTTP_RESPONSE", server, method);
        event.put("status", status);
        event.put("elapsedMs", Duration.between(startedAt, Instant.now()).toMillis());
        event.put("body", logPayloadSanitizer.sanitizeText(body));
        log.info("MCP响应接收 {}", logPayloadSanitizer.toLogJson(event));
    }

    private void logMcpFailure(
            McpServerItem server,
            String method,
            Exception exception,
            Instant startedAt
    ) {
        Map<String, Object> event = baseMcpEvent("MCP_HTTP_ERROR", server, method);
        event.put("elapsedMs", Duration.between(startedAt, Instant.now()).toMillis());
        event.put("error", rootMessage(exception));
        log.warn("MCP调用异常 {}", logPayloadSanitizer.toLogJson(event), exception);
    }

    private Map<String, Object> baseMcpEvent(String type, McpServerItem server, String method) {
        Map<String, Object> event = new LinkedHashMap<>();
        event.put("type", type);
        event.put("traceId", StringUtils.hasText(MDC.get("traceId")) ? MDC.get("traceId") : "-");
        event.put("serverId", server.getId());
        event.put("serverName", server.getName());
        event.put("baseUrl", maskBaseUrl(server.getBaseUrl()));
        event.put("method", method);
        return event;
    }

    private String maskBaseUrl(String value) {
        if (!StringUtils.hasText(value)) {
            return "-";
        }
        try {
            URI uri = URI.create(value.trim());
            String scheme = StringUtils.hasText(uri.getScheme()) ? uri.getScheme() : "http";
            String host = StringUtils.hasText(uri.getHost()) ? uri.getHost() : value.trim();
            int port = uri.getPort();
            return port > 0 ? scheme + "://" + host + ":" + port : scheme + "://" + host;
        } catch (Exception ignored) {
            return value.length() > 80 ? value.substring(0, 80) + "..." : value;
        }
    }

    private Map<String, Object> parseRpcBody(String rawBody) throws java.io.IOException {
        if (!StringUtils.hasText(rawBody)) {
            return Map.of();
        }
        String body = rawBody.trim();
        if (body.startsWith("{")) {
            return objectMapper.readValue(body, MAP_TYPE);
        }

        if (body.startsWith("event:") || body.startsWith("data:")) {
            for (String line : body.split("\\R")) {
                String trimmed = line.trim();
                if (!trimmed.startsWith("data:")) {
                    continue;
                }
                String data = trimmed.substring("data:".length()).trim();
                if (!StringUtils.hasText(data) || "[DONE]".equals(data)) {
                    continue;
                }
                Map<String, Object> parsed = objectMapper.readValue(data, MAP_TYPE);
                if (parsed.containsKey("result") || parsed.containsKey("error")) {
                    return parsed;
                }
            }
        }
        throw new McpClientException("MCP 返回体不是可识别的 JSON-RPC 响应");
    }

    private void ensureNoRpcError(Map<String, Object> response) {
        Object error = response.get("error");
        if (error == null) {
            return;
        }
        if (error instanceof Map<?, ?> errorMap) {
            Object message = errorMap.get("message");
            throw new McpClientException(message == null ? "MCP JSON-RPC 调用失败" : String.valueOf(message));
        }
        throw new McpClientException(String.valueOf(error));
    }

    private Map<String, Object> rpcRequest(String method, Map<String, Object> params) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("jsonrpc", "2.0");
        payload.put("id", UUID.randomUUID().toString());
        payload.put("method", method);
        payload.put("params", params == null ? Map.of() : params);
        return payload;
    }

    private Map<String, Object> rpcNotification(String method, Map<String, Object> params) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("jsonrpc", "2.0");
        payload.put("method", method);
        payload.put("params", params == null ? Map.of() : params);
        return payload;
    }

    private int timeoutSeconds(McpServerItem server) {
        Integer timeout = server.getTimeoutSeconds();
        if (timeout == null || timeout < 3) {
            return 30;
        }
        return Math.min(timeout, 300);
    }

    private String normalizeBearerToken(String token) {
        String trimmed = token == null ? "" : token.trim();
        if (trimmed.regionMatches(true, 0, "Bearer ", 0, "Bearer ".length())) {
            return trimmed;
        }
        return "Bearer " + trimmed;
    }

    private String rootMessage(Throwable throwable) {
        Throwable current = throwable;
        while (current.getCause() != null && current.getCause() != current) {
            current = current.getCause();
        }
        return StringUtils.hasText(current.getMessage())
                ? current.getMessage()
                : current.getClass().getSimpleName();
    }

    private record McpSession(String sessionId) {
    }

    private record McpHttpResponse(String sessionId, Map<String, Object> body) {
    }
}
