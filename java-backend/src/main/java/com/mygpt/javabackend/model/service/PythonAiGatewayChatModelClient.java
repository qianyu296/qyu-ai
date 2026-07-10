package com.mygpt.javabackend.model.service;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mygpt.javabackend.chat.dto.ChatCompletionRequest;
import com.mygpt.javabackend.common.security.UserPrincipal;
import com.mygpt.javabackend.file.entity.FileRecord;
import com.mygpt.javabackend.file.service.GeneratedImageArchiveService;
import com.mygpt.javabackend.membership.service.MembershipService;
import com.mygpt.javabackend.mcp.dto.McpServerItem;
import com.mygpt.javabackend.mcp.service.McpService;
import com.mygpt.javabackend.model.entity.ModelConfig;
import com.mygpt.javabackend.model.repository.ModelConfigRepository;
import com.mygpt.javabackend.openai.dto.OpenAiUpstreamItem;
import com.mygpt.javabackend.openai.service.OpenAiConfigService;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * FastAPI Python AI 网关客户端。
 * Java 侧统一把聊天、工具、图片和 Responses API 相关请求转发给 Python；
 * Python 负责模型协议差异、LangChain MCP Agent loop 和工具结果整理。
 */
@Slf4j
@Service
public class PythonAiGatewayChatModelClient implements ChatModelClient {

    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {
    };
    private static final String SOURCE_HEADER_VALUE = "java-backend";
    private static final List<String> PYTHON_PAYLOAD_PARAM_KEYS = List.of(
            "temperature",
            "top_p",
            "max_tokens",
            "presence_penalty",
            "frequency_penalty",
            "stop",
            "tools",
            "tool_choice",
            "upstream_id",
            "upstreamId",
            "base_url",
            "baseUrl",
            "api_key",
            "apiKey",
            "base_model_id",
            "baseModelId",
            "endpoint"
    );
    private static final Set<String> MODEL_ROUTE_PARAM_KEYS = Set.of(
            "model",
            "upstream_id",
            "upstreamId",
            "base_model_id",
            "baseModelId",
            "base_url",
            "baseUrl",
            "api_key",
            "apiKey",
            "endpoint"
    );

    private final PythonAiGatewayProperties properties;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;
    private OpenAiConfigService openAiConfigService;
    private ModelConfigRepository modelConfigRepository;
    private GeneratedImageArchiveService generatedImageArchiveService;
    private MembershipService membershipService;
    private McpService mcpService;

    public PythonAiGatewayChatModelClient(
            PythonAiGatewayProperties properties,
            ObjectMapper objectMapper
    ) {
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(Math.max(1000, properties.getConnectTimeoutMs())))
                .build();
    }

    @Autowired(required = false)
    public void setOpenAiConfigService(OpenAiConfigService openAiConfigService) {
        // Python 进程无法直接读取 Java 数据库中的渠道配置，因此 Java 侧先解析成一次性请求级连接参数。
        this.openAiConfigService = openAiConfigService;
    }

    @Autowired(required = false)
    public void setModelConfigRepository(ModelConfigRepository modelConfigRepository) {
        // Python 网关不读取 Java 数据库；这里合并模型绑定的 base model 与上游参数后再转发。
        this.modelConfigRepository = modelConfigRepository;
    }

    @Autowired(required = false)
    public void setGeneratedImageArchiveService(GeneratedImageArchiveService generatedImageArchiveService) {
        // 生成图归档为 file_record，下一轮“复用上一张图”可继续走 base64 附件链路。
        this.generatedImageArchiveService = generatedImageArchiveService;
    }

    @Autowired(required = false)
    public void setMembershipService(MembershipService membershipService) {
        // 只有真实归档出生成图后才扣减会员每日额度，避免失败请求误扣次数。
        this.membershipService = membershipService;
    }

    @Autowired(required = false)
    public void setMcpService(McpService mcpService) {
        // Python 侧优先消费 Java 数据库里的 MCP 连接配置，避免退回到本地 mcp_config.json。
        this.mcpService = mcpService;
    }

    @Override
    public List<Map<String, Object>> listModels() {
        if (!isPythonGatewayConfigured()) {
            return List.of();
        }
        try {
            HttpRequest request = baseRequest("/v1/models")
                    .header("Accept", "application/json")
                    .GET()
                    .build();
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() >= 400) {
                throw gatewayException("python_models_failed", response.statusCode(), response.body());
            }
            Map<String, Object> payload = objectMapper.readValue(response.body(), MAP_TYPE);
            Object data = payload.get("data");
            if (data instanceof List<?> items) {
                List<Map<String, Object>> models = new ArrayList<>();
                for (Object item : items) {
                    if (item instanceof Map<?, ?> rawMap) {
                        models.add(copyMap(rawMap));
                    }
                }
                return models;
            }
            return List.of();
        } catch (Exception exception) {
            throw toGatewayFailure("python_models_failed", "Python AI 网关模型列表获取失败", exception);
        }
    }

    @Override
    public String generateText(String model, List<Map<String, Object>> messages, Map<String, Object> params, String fallbackText) {
        ChatCompletionRequest request = ChatCompletionRequest.builder()
                .stream(false)
                .model(model)
                .messages(messages == null ? List.of() : messages)
                .params(params == null ? Map.of() : params)
                .build();
        Map<String, Object> response = completeChat(request, fallbackText);
        return resolveAssistantContent(response, fallbackText);
    }

    @Override
    public Map<String, Object> completeChat(ChatCompletionRequest request, String fallbackContent) {
        if (!isPythonGatewayConfigured()) {
            throw new ModelGatewayException("python_gateway_not_configured", "Python AI 网关未配置 base-url");
        }

        try {
            Map<String, Object> payload = buildChatPayload(request, false);
            log.info("Python AI 网关非流式请求开始: requestId={}, chatId={}, model={}",
                    requestId(request), stringValue(request.getChatId()), request.getModel());
            logPythonPayloadRouting(request, payload, false, "complete");
            HttpRequest httpRequest = baseRequest("/v1/chat/completions", request)
                    .header("Accept", "application/json")
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(payload), StandardCharsets.UTF_8))
                    .build();
            HttpResponse<String> response = httpClient.send(httpRequest, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() >= 400) {
                throw gatewayException("python_chat_failed", response.statusCode(), response.body());
            }
            return objectMapper.readValue(response.body(), MAP_TYPE);
        } catch (Exception exception) {
            throw toGatewayFailure("python_chat_failed", "Python AI 网关非流式请求失败", exception);
        }
    }

    @Override
    public SseEmitter streamChat(ChatCompletionRequest request, String fallbackContent, List<Map<String, Object>> initialEvents) {
        if (!isPythonGatewayConfigured()) {
            SseEmitter emitter = new SseEmitter(0L);
            sendStreamErrorAndComplete(
                    emitter,
                    request,
                    new ModelGatewayException("python_gateway_not_configured", "Python AI 网关未配置 base-url")
            );
            return emitter;
        }

        SseEmitter emitter = new SseEmitter(0L);
        Map<String, String> parentMdc = MDC.getCopyOfContextMap();
        String userId = currentUserId();
        Thread streamThread = new Thread(() -> {
            restoreMdc(parentMdc);
            try {
                sendInitialEvents(emitter, initialEvents);
                streamPythonResponseToEmitter(request, emitter, true, userId);
            } catch (Exception exception) {
                log.warn("Python AI 网关流式请求失败: model={}, message={}", request.getModel(), rootMessage(exception), exception);
                sendStreamErrorAndComplete(emitter, request, exception);
            } finally {
                MDC.clear();
            }
        });
        streamThread.setName("python-ai-gateway-sse");
        streamThread.setDaemon(true);
        streamThread.start();
        return emitter;
    }

    @Override
    public void streamChatToEmitter(ChatCompletionRequest request, String fallbackContent, SseEmitter emitter) {
        streamChatToEmitter(request, fallbackContent, emitter, currentUserId());
    }

    @Override
    public void streamChatToEmitter(ChatCompletionRequest request, String fallbackContent, SseEmitter emitter, String userId) {
        if (!isPythonGatewayConfigured()) {
            sendStreamErrorAndComplete(
                    emitter,
                    request,
                    new ModelGatewayException("python_gateway_not_configured", "Python AI 网关未配置 base-url")
            );
            return;
        }
        try {
            streamPythonResponseToEmitter(request, emitter, false, userId);
        } catch (Exception exception) {
            sendStreamErrorAndComplete(emitter, request, exception);
        }
    }

    @Override
    public boolean isRealGatewayEnabled() {
        return isPythonGatewayConfigured();
    }

    @Override
    public boolean ownsMcpAgentLoop() {
        return isPythonGatewayConfigured() && properties.isMcpAgentEnabled();
    }

    @Override
    public String routeName() {
        return "python-ai-gateway";
    }

    public boolean isMcpAgentConfigured() {
        return properties.isMcpAgentEnabled();
    }

    public String configuredBaseUrl() {
        return properties.getBaseUrl();
    }

    private void streamPythonResponseToEmitter(ChatCompletionRequest request, SseEmitter emitter, boolean completeOnDone, String userId) throws Exception {
        Map<String, Object> payload = buildChatPayload(request, true, userId);
        log.info("Python AI 网关流式请求开始: requestId={}, chatId={}, model={}",
                requestId(request), stringValue(request.getChatId()), request.getModel());
        logPythonPayloadRouting(request, payload, true, "stream");
        HttpRequest httpRequest = baseRequest("/v1/chat/completions", request, userId)
                .header("Accept", "text/event-stream")
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(payload), StandardCharsets.UTF_8))
                .build();
        HttpResponse<java.io.InputStream> response = httpClient.send(httpRequest, HttpResponse.BodyHandlers.ofInputStream());
        if (response.statusCode() >= 400) {
            throw gatewayException("python_stream_failed", response.statusCode(), readBodyQuietly(response.body()));
        }

        try (BufferedReader reader = new BufferedReader(new InputStreamReader(response.body(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.isBlank() || !line.startsWith("data:")) {
                    continue;
                }
                String data = line.substring("data:".length()).trim();
                if ("[DONE]".equals(data)) {
                    emitter.send(SseEmitter.event().data("[DONE]"));
                    if (completeOnDone) {
                        emitter.complete();
                    }
                    return;
                }
                Map<String, Object> event = objectMapper.readValue(data, MAP_TYPE);
                attachArchivedGeneratedImageIfPresent(userId, request, event);
                emitter.send(SseEmitter.event().data(event));
            }
        }
        throw new ModelGatewayException("python_gateway_stream_closed", "Python AI 网关流式响应中断，未收到完成标记");
    }

    private void attachArchivedGeneratedImageIfPresent(String userId, ChatCompletionRequest request, Map<String, Object> event) {
        if (generatedImageArchiveService == null || event == null) {
            return;
        }
        FileRecord fileRecord = generatedImageArchiveService.archiveFromMcpEvent(
                userId,
                stringValue(request.getChatId()),
                stringValue(request.getId()),
                event
        );
        if (fileRecord != null) {
            if (membershipService != null) {
                membershipService.recordImageGenerationUsage(userId);
            }
            event.put("archived_file", archivedFilePayload(fileRecord));
        }
    }

    private Map<String, Object> archivedFilePayload(FileRecord fileRecord) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("id", fileRecord.getId());
        payload.put("filename", fileRecord.getFilename());
        payload.put("content_type", fileRecord.getContentType());
        payload.put("size", fileRecord.getSize());
        payload.put("status", fileRecord.getProcessStatus());
        if (fileRecord.getMetadataJson() != null) {
            Object publicUrl = fileRecord.getMetadataJson().get("public_url");
            if (StringUtils.hasText(String.valueOf(publicUrl))) {
                payload.put("url", String.valueOf(publicUrl).trim());
            }
            Object sourceUrl = fileRecord.getMetadataJson().get("source_url");
            if (!StringUtils.hasText(String.valueOf(publicUrl)) && StringUtils.hasText(String.valueOf(sourceUrl))) {
                payload.put("url", String.valueOf(sourceUrl).trim());
            }
            payload.put("source_url", sourceUrl);
        }
        payload.put("source", "generated_image");
        return payload;
    }

    private HttpRequest.Builder baseRequest(String path) {
        return baseRequest(path, currentUserId());
    }

    private HttpRequest.Builder baseRequest(String path, String userId) {
        HttpRequest.Builder builder = HttpRequest.newBuilder()
                .uri(URI.create(normalizeBaseUrl(properties.getBaseUrl()) + path))
                // Uvicorn/FastAPI only accepts HTTP/1.1 on this local gateway.
                // Force the Java client version so it never attempts an h2c upgrade that FastAPI logs as an invalid request.
                .version(HttpClient.Version.HTTP_1_1)
                .timeout(Duration.ofMillis(Math.max(1000, properties.getReadTimeoutMs())))
                .header("X-Request-Id", currentTraceId())
                .header("X-User-Id", StringUtils.hasText(userId) ? userId.trim() : currentUserId())
                .header("X-Model-Gateway-Source", SOURCE_HEADER_VALUE);
        if (StringUtils.hasText(properties.getApiKey())) {
            builder.header("Authorization", "Bearer " + properties.getApiKey());
        }
        return builder;
    }

    private HttpRequest.Builder baseRequest(String path, ChatCompletionRequest request) {
        return baseRequest(path, request, currentUserId());
    }

    private HttpRequest.Builder baseRequest(String path, ChatCompletionRequest request, String userId) {
        HttpRequest.Builder builder = baseRequest(path, userId);
        if (request != null && StringUtils.hasText(request.getChatId())) {
            builder.header("X-Chat-Id", request.getChatId().trim());
        }
        return builder;
    }

    private Map<String, Object> buildChatPayload(ChatCompletionRequest request, boolean stream) {
        return buildChatPayload(request, stream, currentUserId());
    }

    private Map<String, Object> buildChatPayload(ChatCompletionRequest request, boolean stream, String userId) {
        Map<String, Object> payload = new LinkedHashMap<>();
        Map<String, Object> params = resolveEffectiveParams(request);
        payload.put("model", resolveModelName(request, params));
        payload.put("messages", request.getMessages() == null ? List.of() : request.getMessages());
        payload.put("stream", stream);
        copyRequestMetadata(request, payload);

        // Python 网关需要拿到上游路由字段，才能和 native 网关一样按模型绑定选择模型商。
        for (String key : PYTHON_PAYLOAD_PARAM_KEYS) {
            copyIfPresent(params, payload, key);
        }
        resolvePythonUpstreamConnection(params, payload);
        attachUpstreamFailover(request, params, payload, stream);
        boolean webSearchEnabled = Boolean.TRUE.equals(request.getWebSearchEnabled());
        attachRuntimeMcpConfig(payload, userId, webSearchEnabled);
        attachWebSearchConfig(payload, webSearchEnabled);
        if (request.getStreamOptions() != null && !request.getStreamOptions().isEmpty()) {
            payload.put("stream_options", request.getStreamOptions());
        }
        return payload;
    }

    /**
     * 将数据库里的 MCP 服务配置内联到本次请求，让 Python 网关按请求实时生效。
     */
    private void attachRuntimeMcpConfig(Map<String, Object> payload, String userId, boolean webSearchEnabled) {
        if (!properties.isMcpAgentEnabled() || mcpService == null) {
            return;
        }
        payload.put("mcp_config", buildRuntimeMcpConfig(userId, webSearchEnabled));
    }

    /**
     * 将管理员端默认 Web 搜索配置随聊天请求转发给 Python，由 Python 在工具循环中按需调用。
     */
    private void attachWebSearchConfig(Map<String, Object> payload, boolean webSearchEnabled) {
        if (!webSearchEnabled || !properties.isWebSearchEnabled()) {
            return;
        }
        Map<String, Object> webSearchConfig = properties.getWebSearchConfig();
        if (webSearchConfig == null || webSearchConfig.isEmpty()) {
            return;
        }
        payload.put("web_search_config", webSearchConfig);
    }

    private void attachUpstreamFailover(ChatCompletionRequest request, Map<String, Object> params, Map<String, Object> payload, boolean stream) {
        if (modelConfigRepository == null || openAiConfigService == null || !stream) {
            return;
        }
        String logicalModelId = firstString(params, "base_model_id", "baseModelId", "model");
        if (!StringUtils.hasText(logicalModelId)) {
            logicalModelId = stripRoutePrefix(request.getModel());
        }
        List<ModelConfig> candidates = findRouteCandidates(logicalModelId);
        if (candidates.isEmpty()) {
            return;
        }

        String currentUpstreamId = firstString(payload, "upstream_id", "upstreamId");
        List<Map<String, Object>> candidatePayloads = new ArrayList<>();
        for (ModelConfig candidate : candidates) {
            Map<String, Object> candidateParams = candidate.getParamsJson() == null ? Map.of() : candidate.getParamsJson();
            String upstreamId = firstString(candidateParams, "upstream_id", "upstreamId");
            if (!StringUtils.hasText(upstreamId)) {
                upstreamId = resolveUpstreamIdFromProvider(candidate.getProvider());
            }
            if (!StringUtils.hasText(upstreamId)) {
                continue;
            }
            OpenAiUpstreamItem upstream = openAiConfigService.getEnabledUpstreamById(upstreamId);
            if (upstream == null || !StringUtils.hasText(upstream.getBaseUrl()) || !StringUtils.hasText(upstream.getApiKey())) {
                continue;
            }
            String endpoint = firstString(candidateParams, "endpoint");
            if (StringUtils.hasText(endpoint)) {
                String normalizedEndpoint = endpoint.toLowerCase();
                if (!normalizedEndpoint.contains("/chat/completions") && !normalizedEndpoint.contains("/responses")) {
                    continue;
                }
            }
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("upstream_id", upstreamId);
            item.put("model", resolveLogicalModelId(candidate));
            item.put("base_url", upstream.getBaseUrl().trim());
            item.put("api_key", upstream.getApiKey().trim());
            if (StringUtils.hasText(endpoint)) {
                item.put("endpoint", endpoint.trim());
            }
            item.put("route_weight", resolveRouteWeight(candidate));
            candidatePayloads.add(item);
        }
        if (candidatePayloads.isEmpty()) {
            return;
        }
        candidatePayloads.sort((left, right) -> {
            boolean leftCurrent = currentUpstreamId.equalsIgnoreCase(stringValue(left.get("upstream_id")));
            boolean rightCurrent = currentUpstreamId.equalsIgnoreCase(stringValue(right.get("upstream_id")));
            if (leftCurrent != rightCurrent) {
                return leftCurrent ? -1 : 1;
            }
            return Integer.compare(intValue(right.get("route_weight"), 100), intValue(left.get("route_weight"), 100));
        });
        Map<String, Object> failover = new LinkedHashMap<>();
        failover.put("enabled", true);
        failover.put("max_attempts", 2);
        failover.put("current", currentUpstreamId);
        failover.put("candidates", candidatePayloads);
        payload.put("upstream_failover", failover);
    }

    /**
     * 转成 Python MCP Agent 兼容的 mcp_config.json 结构。
     */
    private Map<String, Object> buildRuntimeMcpConfig(String userId, boolean webSearchEnabled) {
        Map<String, Object> mcpServers = new LinkedHashMap<>();
        Set<String> usedKeys = new HashSet<>();
        List<McpServerItem> gatewayServers = mcpService.listEnabledServersForGateway(userId);
        List<String> skippedServerIds = new ArrayList<>();
        boolean imageGenerationAllowed = membershipService == null || membershipService.canRequestImageGeneration(userId);
        boolean imageGenerationBlockedByMembership = false;
        int skippedImageGenerationTools = 0;
        for (McpServerItem server : gatewayServers) {
            if (!StringUtils.hasText(server.getBaseUrl())) {
                skippedServerIds.add(server.getId());
                continue;
            }
            if (!imageGenerationAllowed) {
                int imageToolCount = imageGenerationToolCount(server);
                if (imageToolCount > 0) {
                    imageGenerationBlockedByMembership = true;
                    skippedImageGenerationTools += imageToolCount;
                }
            }
            if (!hasAllowedMcpTools(server, imageGenerationAllowed, webSearchEnabled)) {
                skippedServerIds.add(server.getId());
                continue;
            }
            mcpServers.put(toPythonMcpServerKey(server, usedKeys), toPythonMcpServerConfig(server, imageGenerationAllowed, webSearchEnabled));
        }
        log.info(
                "Python AI 网关 MCP 配置: userId={}, enabledInstalledServers={}, attachedServers={}, imageGenerationAllowed={}, serverKeys={}, serverIds={}, skippedServers={}",
                safeLogValue(userId),
                gatewayServers.size(),
                mcpServers.size(),
                imageGenerationAllowed,
                new ArrayList<>(mcpServers.keySet()),
                gatewayServers.stream().map(McpServerItem::getId).toList(),
                skippedServerIds
        );
        Map<String, Object> config = new LinkedHashMap<>();
        config.put("mcpServers", mcpServers);
        config.put("imageGenerationAllowed", imageGenerationAllowed);
        config.put("imageGenerationBlockedByMembership", imageGenerationBlockedByMembership);
        config.put("skippedImageGenerationTools", skippedImageGenerationTools);
        if (imageGenerationBlockedByMembership) {
            config.put("imageGenerationBlockedMessage", "当前账号没有图像生成会员权益，无法使用已安装的 MCP 图像生成工具。请充值或升级会员后再使用。");
        }
        return config;
    }

    /**
     * 为 Python tool name 生成稳定且尽量可读的服务前缀。
     */
    private String toPythonMcpServerKey(McpServerItem server, Set<String> usedKeys) {
        String rawName = StringUtils.hasText(server.getName()) ? server.getName().trim() : server.getId();
        String normalized = rawName.replaceAll("[^A-Za-z0-9_]+", "_").replaceAll("_+", "_");
        normalized = normalized.replaceAll("^_+|_+$", "");
        if (!StringUtils.hasText(normalized)) {
            normalized = "mcp";
        }
        String candidate = normalized;
        String suffixSource = StringUtils.hasText(server.getId()) ? server.getId().trim() : UUID.randomUUID().toString().replace("-", "");
        while (!usedKeys.add(candidate)) {
            String suffix = suffixSource.length() <= 8 ? suffixSource : suffixSource.substring(Math.max(0, suffixSource.length() - 8));
            candidate = normalized + "_" + suffix;
        }
        return candidate;
    }

    /**
     * 当前数据库只维护远程 MCP 连接，这里转为 Python 侧支持的 HTTP/SSE 配置格式。
     */
    private Map<String, Object> toPythonMcpServerConfig(McpServerItem server, boolean imageGenerationAllowed, boolean webSearchEnabled) {
        Map<String, Object> config = new LinkedHashMap<>();
        String transport = StringUtils.hasText(server.getTransport()) ? server.getTransport().trim() : "streamable_http";
        config.put("transport", "http".equalsIgnoreCase(transport) ? "streamable_http" : transport);
        config.put("url", server.getBaseUrl().trim());

        Map<String, String> headers = new LinkedHashMap<>();
        if (server.getHeaders() != null && !server.getHeaders().isEmpty()) {
            headers.putAll(server.getHeaders());
        }
        if ("bearer".equalsIgnoreCase(server.getAuthType()) && StringUtils.hasText(server.getBearerToken())) {
            headers.putIfAbsent("Authorization", "Bearer " + server.getBearerToken().trim());
        }
        if (!headers.isEmpty()) {
            config.put("headers", headers);
        }
        if (server.getTimeoutSeconds() != null && server.getTimeoutSeconds() > 0) {
            config.put("timeout_seconds", server.getTimeoutSeconds());
        }
        List<Map<String, Object>> toolMetadata = allowedToolMetadata(server, imageGenerationAllowed, webSearchEnabled);
        if (!toolMetadata.isEmpty()) {
            config.put("tools", toolMetadata);
        }
        return config;
    }

    /**
     * 普通会员无图像权益时，优先从 Java 侧减少下发给 Python 的生成类工具。
     * Python Agent 仍会按实际工具 capability 再兜底过滤，避免依赖单一命名规则。
     */
    private boolean hasAllowedMcpTools(McpServerItem server, boolean imageGenerationAllowed, boolean webSearchEnabled) {
        List<Map<String, Object>> metadata = server.getToolMetadata();
        if (metadata == null || metadata.isEmpty()) {
            if (!webSearchEnabled && looksLikeWebSearchServer(server)) {
                return false;
            }
            return imageGenerationAllowed || (!looksLikeImageGenerationText(server.getName()) && !looksLikeImageGenerationText(server.getId()));
        }
        return metadata.stream().anyMatch(item ->
                (imageGenerationAllowed || !isImageGenerationToolMetadata(item))
                        && (webSearchEnabled || !isWebSearchToolMetadata(item))
        );
    }

    private List<Map<String, Object>> allowedToolMetadata(McpServerItem server, boolean imageGenerationAllowed, boolean webSearchEnabled) {
        List<Map<String, Object>> metadata = server.getToolMetadata();
        if (metadata == null || metadata.isEmpty()) {
            return List.of();
        }
        if (imageGenerationAllowed && webSearchEnabled) {
            return metadata;
        }
        return metadata.stream()
                .filter(item -> imageGenerationAllowed || !isImageGenerationToolMetadata(item))
                .filter(item -> webSearchEnabled || !isWebSearchToolMetadata(item))
                .toList();
    }

    private boolean isWebSearchToolMetadata(Map<String, Object> metadata) {
        if (metadata == null || metadata.isEmpty()) {
            return false;
        }
        return looksLikeWebSearchText(firstString(metadata, "capability"))
                || looksLikeWebSearchText(firstString(metadata, "name"))
                || looksLikeWebSearchText(firstString(metadata, "description"))
                || looksLikeWebSearchText(firstNestedString(metadata, "metadata", "category", "description", "source"))
                || looksLikeWebSearchText(firstNestedString(metadata, "task", "capability", "resultCapability", "result_capability"));
    }

    private boolean looksLikeWebSearchServer(McpServerItem server) {
        return looksLikeWebSearchText(server.getName())
                || looksLikeWebSearchText(server.getId())
                || looksLikeWebSearchText(server.getBaseUrl());
    }

    private boolean looksLikeWebSearchText(String value) {
        if (!StringUtils.hasText(value)) {
            return false;
        }
        String normalized = value.toLowerCase();
        String compact = normalized.replaceAll("[^a-z0-9\\u4e00-\\u9fa5]+", "");
        return normalized.contains("web.search")
                || normalized.contains("web.fetch")
                || normalized.contains("search")
                || normalized.contains("browser")
                || normalized.contains("crawl")
                || normalized.contains("tavily")
                || normalized.contains("searx")
                || normalized.contains("serp")
                || normalized.contains("brave")
                || normalized.contains("bing")
                || normalized.contains("google")
                || normalized.contains("duckduckgo")
                || normalized.contains("exa")
                || compact.contains("联网")
                || compact.contains("搜索")
                || compact.contains("检索")
                || compact.contains("网页");
    }

    /**
     * 统计被会员权益隐藏的图像工具数量，供 Python Agent 生成明确的业务提示。
     */
    private int imageGenerationToolCount(McpServerItem server) {
        List<Map<String, Object>> metadata = server.getToolMetadata();
        if (metadata == null || metadata.isEmpty()) {
            return looksLikeImageGenerationText(server.getName()) || looksLikeImageGenerationText(server.getId()) ? 1 : 0;
        }
        return (int) metadata.stream()
                .filter(this::isImageGenerationToolMetadata)
                .count();
    }

    private boolean isImageGenerationToolMetadata(Map<String, Object> metadata) {
        if (metadata == null || metadata.isEmpty()) {
            return false;
        }
        return looksLikeImageGenerationText(firstString(metadata, "capability"))
                || looksLikeImageGenerationText(firstString(metadata, "name"))
                || looksLikeImageGenerationText(firstString(metadata, "description"))
                || looksLikeImageGenerationText(firstString(metadata, "mediaType", "media_type", "outputType", "output_type", "type", "kind"))
                || looksLikeImageGenerationText(firstNestedString(metadata, "metadata", "mediaType", "media_type", "outputType", "output_type", "type", "kind"))
                || looksLikeImageGenerationText(firstNestedString(metadata, "task", "capability", "mediaType", "media_type", "outputType", "output_type", "type", "kind"));
    }

    private String firstNestedString(Map<String, Object> source, String nestedKey, String... keys) {
        Object nested = source == null ? null : source.get(nestedKey);
        if (!(nested instanceof Map<?, ?> map)) {
            return "";
        }
        Map<String, Object> normalized = new LinkedHashMap<>();
        map.forEach((key, value) -> normalized.put(String.valueOf(key), value));
        return firstString(normalized, keys);
    }

    private boolean looksLikeImageGenerationText(String value) {
        if (!StringUtils.hasText(value)) {
            return false;
        }
        String normalized = value.toLowerCase();
        String compact = normalized.replaceAll("[^a-z0-9\\u4e00-\\u9fa5]+", "");
        if (normalized.contains("image.generation")
                || normalized.contains("image_generation")
                || normalized.contains("image.generation.submit")
                || normalized.contains("image.generation.query")
                || normalized.contains("image.edit")
                || normalized.contains("generate_image")
                || normalized.contains("edit_image")
                || normalized.contains("text_to_image")
                || normalized.contains("mcp_image")) {
            return true;
        }
        return compact.contains("generateimage")
                || compact.contains("texttoimage")
                || compact.contains("imagetoimage")
                || compact.contains("editimage")
                || compact.contains("图片生成")
                || compact.contains("生成图片")
                || compact.contains("文生图")
                || compact.contains("图生图");
    }

    private void copyRequestMetadata(ChatCompletionRequest request, Map<String, Object> payload) {
        putIfNotEmpty(payload, "files", request.getFiles());
        putIfNotEmpty(payload, "filter_ids", request.getFilterIds());
        putIfNotEmpty(payload, "tool_ids", request.getToolIds());
        putIfNotEmpty(payload, "skill_ids", request.getSkillIds());
        putIfNotEmpty(payload, "web_search_enabled", request.getWebSearchEnabled());
        putIfNotEmpty(payload, "chat_id", request.getChatId());
        putIfNotEmpty(payload, "session_id", request.getSessionId());
        putIfNotEmpty(payload, "folder_id", request.getFolderId());
        putIfNotEmpty(payload, "id", request.getId());
        putIfNotEmpty(payload, "message_ids", request.getMessageIds());
        putIfNotEmpty(payload, "parent_id", request.getParentId());
        putIfNotEmpty(payload, "user_message", request.getUserMessage());
        putIfNotEmpty(payload, "background_tasks", request.getBackgroundTasks());
        putIfNotEmpty(payload, "variables", request.getVariables());
        putIfNotEmpty(payload, "model_item", request.getModelItem());
    }

    private void putIfNotEmpty(Map<String, Object> payload, String key, Object value) {
        if (value == null) {
            return;
        }
        if (value instanceof String text && !StringUtils.hasText(text)) {
            return;
        }
        if (value instanceof List<?> list && list.isEmpty()) {
            return;
        }
        if (value instanceof Map<?, ?> map && map.isEmpty()) {
            return;
        }
        payload.put(key, value);
    }

    private Map<String, Object> resolveEffectiveParams(ChatCompletionRequest request) {
        Map<String, Object> params = new LinkedHashMap<>();
        ModelConfig modelConfig = resolveActiveRouteModelConfig(request.getModel());
        if (modelConfig != null && modelConfig.getParamsJson() != null) {
            params.putAll(modelConfig.getParamsJson());
        }
        if (request.getParams() != null && !request.getParams().isEmpty()) {
            params.putAll(sanitizeRequestParams(request.getParams(), modelConfig != null));
        }
        if (modelConfig != null
                && StringUtils.hasText(modelConfig.getBaseModelId())
                && !StringUtils.hasText(firstString(params, "base_model_id", "baseModelId"))) {
            params.put("base_model_id", modelConfig.getBaseModelId().trim());
        }
        if (modelConfig != null && !StringUtils.hasText(firstString(params, "upstream_id", "upstreamId"))) {
            String upstreamId = resolveUpstreamIdFromProvider(modelConfig.getProvider());
            if (StringUtils.hasText(upstreamId)) {
                params.put("upstream_id", upstreamId);
            }
        }
        return params;
    }

    /**
     * 运行时参数可以由前端覆盖，但模型池选出的上游路由必须以后端结果为准。
     * 旧会话里可能残留 upstream_id/base_url/api_key，若直接覆盖会绕过权重调度并继续打到错误渠道。
     */
    private Map<String, Object> sanitizeRequestParams(Map<String, Object> requestParams, boolean routeResolved) {
        Map<String, Object> sanitized = new LinkedHashMap<>(requestParams);
        if (routeResolved) {
            for (String key : MODEL_ROUTE_PARAM_KEYS) {
                sanitized.remove(key);
            }
        }
        return sanitized;
    }

    /**
     * 如果前端传入的是内部路由 ID，则固定走这条路由；如果传入逻辑模型 ID，则按 route_weight 加权选择上游。
     */
    private ModelConfig resolveActiveRouteModelConfig(String model) {
        if (modelConfigRepository == null || !StringUtils.hasText(model)) {
            return null;
        }
        try {
            ModelConfig modelConfig = modelConfigRepository.findById(model);
            if (modelConfig != null
                    && Boolean.TRUE.equals(modelConfig.getIsActive())
                    && isFixedRouteRequest(model, modelConfig)) {
                return modelConfig;
            }
            List<ModelConfig> candidates = findRouteCandidates(model.trim());
            ModelConfig selectedRoute = selectWeightedRoute(candidates);
            if (selectedRoute != null) {
                return selectedRoute;
            }
            if (modelConfig != null && Boolean.TRUE.equals(modelConfig.getIsActive())) {
                return modelConfig;
            }
        } catch (Exception exception) {
            log.warn("读取模型配置失败，跳过 Python 网关模型参数合并: model={}, message={}", model, rootMessage(exception));
        }
        return null;
    }

    private boolean isFixedRouteRequest(String requestedModel, ModelConfig modelConfig) {
        if (!StringUtils.hasText(requestedModel) || modelConfig == null) {
            return false;
        }
        boolean requestedRouteId = requestedModel.contains("/");
        boolean upstreamBound = StringUtils.hasText(firstString(modelConfig.getParamsJson(), "upstream_id", "upstreamId"));
        return requestedRouteId || !upstreamBound;
    }

    private List<ModelConfig> findRouteCandidates(String logicalModelId) {
        List<ModelConfig> modelConfigs = modelConfigRepository.findActiveModels();
        if (modelConfigs == null || modelConfigs.isEmpty()) {
            return List.of();
        }
        List<ModelConfig> candidates = new ArrayList<>();
        for (ModelConfig modelConfig : modelConfigs) {
            if (modelConfig == null || !Boolean.TRUE.equals(modelConfig.getIsActive())) {
                continue;
            }
            if (logicalModelId.equalsIgnoreCase(resolveLogicalModelId(modelConfig))) {
                candidates.add(modelConfig);
            }
        }
        return candidates;
    }

    private ModelConfig selectWeightedRoute(List<ModelConfig> candidates) {
        if (candidates == null || candidates.isEmpty()) {
            return null;
        }
        if (candidates.size() == 1) {
            return candidates.get(0);
        }
        int totalWeight = candidates.stream().mapToInt(this::resolveRouteWeight).sum();
        if (totalWeight <= 0) {
            return candidates.get(ThreadLocalRandom.current().nextInt(candidates.size()));
        }
        int cursor = ThreadLocalRandom.current().nextInt(totalWeight);
        for (ModelConfig candidate : candidates) {
            cursor -= resolveRouteWeight(candidate);
            if (cursor < 0) {
                return candidate;
            }
        }
        return candidates.get(candidates.size() - 1);
    }

    private String resolveLogicalModelId(ModelConfig modelConfig) {
        if (modelConfig == null) {
            return "";
        }
        if (StringUtils.hasText(modelConfig.getBaseModelId())) {
            return modelConfig.getBaseModelId().trim();
        }
        String paramsModel = firstString(modelConfig.getParamsJson(), "model", "base_model_id", "baseModelId");
        if (StringUtils.hasText(paramsModel)) {
            return paramsModel;
        }
        return stripRoutePrefix(modelConfig.getId());
    }

    private String stripRoutePrefix(String modelId) {
        if (!StringUtils.hasText(modelId)) {
            return "";
        }
        int separatorIndex = modelId.indexOf('/');
        if (separatorIndex >= 0 && separatorIndex < modelId.length() - 1) {
            return modelId.substring(separatorIndex + 1);
        }
        return modelId;
    }

    private int resolveRouteWeight(ModelConfig modelConfig) {
        Map<String, Object> params = modelConfig == null ? null : modelConfig.getParamsJson();
        Object value = params == null ? null : params.get("route_weight");
        if (value instanceof Number number && number.intValue() > 0) {
            return number.intValue();
        }
        if (value instanceof String text && StringUtils.hasText(text)) {
            try {
                int parsed = Integer.parseInt(text.trim());
                return parsed > 0 ? parsed : 100;
            } catch (NumberFormatException exception) {
                return 100;
            }
        }
        return 100;
    }

    /**
     * 兼容旧模型记录：历史数据可能只保存 provider，没有保存 params.upstream_id。
     * 这里只用 Java 侧已保存的上游 id/name 做映射，不把任何供应商 URL 或 Key 写死到代码里。
     */
    private String resolveUpstreamIdFromProvider(String provider) {
        if (openAiConfigService == null || !StringUtils.hasText(provider)) {
            return "";
        }
        try {
            var config = openAiConfigService.getConfig();
            if (config == null || config.getOpenaiUpstreams() == null) {
                return "";
            }
            String normalizedProvider = provider.trim();
            for (OpenAiUpstreamItem upstream : config.getOpenaiUpstreams()) {
                if (!Boolean.TRUE.equals(upstream.getEnabled())) {
                    continue;
                }
                if (normalizedProvider.equalsIgnoreCase(stringValue(upstream.getId()))
                        || normalizedProvider.equalsIgnoreCase(stringValue(upstream.getName()))) {
                    return upstream.getId();
                }
            }
        } catch (Exception exception) {
            log.warn("按 provider 解析 Python 网关上游 ID 失败: provider={}, message={}", provider, rootMessage(exception));
        }
        return "";
    }

    private void resolvePythonUpstreamConnection(Map<String, Object> params, Map<String, Object> payload) {
        if (openAiConfigService == null) {
            return;
        }

        String upstreamId = firstString(params, "upstream_id", "upstreamId");
        if (StringUtils.hasText(upstreamId)) {
            removeConnectionPayload(payload);
        }
        if (!StringUtils.hasText(upstreamId)
                && hasText(payload, "base_url", "baseUrl")
                && hasText(payload, "api_key", "apiKey")) {
            return;
        }

        // 已绑定渠道商的模型始终使用后台渠道商的最新连接信息，避免编辑渠道后旧模型继续携带历史 Key。
        OpenAiUpstreamItem upstream = StringUtils.hasText(upstreamId)
                ? openAiConfigService.getEnabledUpstreamById(upstreamId)
                : openAiConfigService.getEffectiveDefaultUpstream();
        if (upstream == null || !StringUtils.hasText(upstream.getBaseUrl()) || !StringUtils.hasText(upstream.getApiKey())) {
            return;
        }
        payload.put("base_url", upstream.getBaseUrl().trim());
        payload.put("api_key", upstream.getApiKey().trim());
    }

    /**
     * 有明确 upstream_id 时，连接信息只能来自渠道商配置，避免禁用渠道后旧模型仍带着历史密钥请求上游。
     */
    private void removeConnectionPayload(Map<String, Object> payload) {
        payload.remove("base_url");
        payload.remove("baseUrl");
        payload.remove("api_key");
        payload.remove("apiKey");
    }

    private void logPythonPayloadRouting(ChatCompletionRequest request, Map<String, Object> payload, boolean stream, String operation) {
        String baseUrl = firstString(payload, "base_url", "baseUrl");
        String apiKey = firstString(payload, "api_key", "apiKey");
        log.info(
                "Python AI 网关上游路由: operation={}, requestId={}, chatId={}, requestedModel={}, upstreamModel={}, upstreamId={}, baseUrlPresent={}, baseUrlHost={}, apiKeyPresent={}, stream={}, mcpServers={}, mcpServerKeys={}, failoverCandidates={}, failoverUpstreamIds={}",
                operation,
                requestId(request),
                stringValue(request.getChatId()),
                request.getModel(),
                stringValue(payload.get("model")),
                safeLogValue(firstString(payload, "upstream_id", "upstreamId")),
                StringUtils.hasText(baseUrl),
                safeUrlHost(baseUrl),
                StringUtils.hasText(apiKey),
                stream,
                mcpServerCount(payload),
                mcpServerKeys(payload),
                failoverCandidateCount(payload),
                failoverCandidateIds(payload)
        );
    }

    private int mcpServerCount(Map<String, Object> payload) {
        Object mcpConfig = payload.get("mcp_config");
        if (!(mcpConfig instanceof Map<?, ?> mcpConfigMap)) {
            return 0;
        }
        Object servers = mcpConfigMap.get("mcpServers");
        return servers instanceof Map<?, ?> serverMap ? serverMap.size() : 0;
    }

    private List<String> mcpServerKeys(Map<String, Object> payload) {
        Object mcpConfig = payload.get("mcp_config");
        if (!(mcpConfig instanceof Map<?, ?> mcpConfigMap)) {
            return List.of();
        }
        Object servers = mcpConfigMap.get("mcpServers");
        if (!(servers instanceof Map<?, ?> serverMap)) {
            return List.of();
        }
        return serverMap.keySet().stream()
                .map(String::valueOf)
                .toList();
    }

    private int failoverCandidateCount(Map<String, Object> payload) {
        Object failover = payload.get("upstream_failover");
        if (!(failover instanceof Map<?, ?> failoverMap)) {
            return 0;
        }
        Object candidates = failoverMap.get("candidates");
        return candidates instanceof List<?> list ? list.size() : 0;
    }

    private List<String> failoverCandidateIds(Map<String, Object> payload) {
        Object failover = payload.get("upstream_failover");
        if (!(failover instanceof Map<?, ?> failoverMap)) {
            return List.of();
        }
        Object candidates = failoverMap.get("candidates");
        if (!(candidates instanceof List<?> list)) {
            return List.of();
        }
        List<String> ids = new ArrayList<>();
        for (Object candidate : list) {
            if (candidate instanceof Map<?, ?> candidateMap) {
                String upstreamId = stringValue(candidateMap.get("upstream_id"));
                if (StringUtils.hasText(upstreamId)) {
                    ids.add(upstreamId);
                }
            }
        }
        return ids;
    }

    private String safeUrlHost(String rawUrl) {
        if (!StringUtils.hasText(rawUrl)) {
            return "";
        }
        try {
            URI uri = URI.create(rawUrl.trim());
            if (StringUtils.hasText(uri.getHost())) {
                return uri.getHost();
            }
            return uri.getScheme() == null ? "" : uri.getScheme();
        } catch (Exception exception) {
            return "invalid_url";
        }
    }

    private String safeLogValue(String value) {
        return StringUtils.hasText(value) ? value.trim() : "";
    }

    private void copyIfPresent(Map<String, Object> source, Map<String, Object> target, String key) {
        if (source.containsKey(key) && source.get(key) != null) {
            target.put(key, source.get(key));
        }
    }

    private void sendInitialEvents(SseEmitter emitter, List<Map<String, Object>> initialEvents) throws java.io.IOException {
        if (initialEvents == null || initialEvents.isEmpty()) {
            return;
        }
        for (Map<String, Object> event : initialEvents) {
            if (event != null && !event.isEmpty()) {
                emitter.send(SseEmitter.event().data(event));
            }
        }
    }

    private void sendStreamErrorAndComplete(SseEmitter emitter, ChatCompletionRequest request, Throwable throwable) {
        try {
            Map<String, Object> errorEvent = new LinkedHashMap<>();
            errorEvent.put("id", "chatcmpl-" + UUID.randomUUID().toString().replace("-", ""));
            errorEvent.put("object", "chat.completion.chunk");
            errorEvent.put("created", Instant.now().getEpochSecond());
            errorEvent.put("model", request.getModel());

            Map<String, Object> error = new LinkedHashMap<>();
            error.put("message", streamErrorMessage(throwable));
            error.put("type", streamErrorType(throwable));
            errorEvent.put("error", error);

            emitter.send(SseEmitter.event().data(errorEvent));
            emitter.send(SseEmitter.event().data("[DONE]"));
            emitter.complete();
        } catch (Exception exception) {
            emitter.completeWithError(exception);
        }
    }

    private String resolveAssistantContent(Map<String, Object> response, String fallbackText) {
        if (response == null) {
            return fallbackText;
        }
        Object choicesObject = response.get("choices");
        if (!(choicesObject instanceof List<?> choices) || choices.isEmpty()) {
            return fallbackText;
        }
        Object firstChoice = choices.get(0);
        if (!(firstChoice instanceof Map<?, ?> choice)) {
            return fallbackText;
        }
        Object messageObject = choice.get("message");
        if (!(messageObject instanceof Map<?, ?> message)) {
            return fallbackText;
        }
        Object content = message.get("content");
        return content == null ? fallbackText : String.valueOf(content);
    }

    private String resolveModelName(ChatCompletionRequest request, Map<String, Object> params) {
        String baseModel = firstString(params, "base_model_id", "baseModelId");
        String explicitModel = firstString(params, "model");
        if (StringUtils.hasText(explicitModel) && !explicitModel.equals(request.getModel())) {
            return explicitModel;
        }
        if (StringUtils.hasText(baseModel)) {
            return baseModel;
        }
        return request.getModel();
    }

    private String normalizeBaseUrl(String rawBaseUrl) {
        String normalized = rawBaseUrl == null ? "" : rawBaseUrl.trim();
        while (normalized.endsWith("/")) {
            normalized = normalized.substring(0, normalized.length() - 1);
        }
        return normalized;
    }

    private boolean isPythonGatewayConfigured() {
        return StringUtils.hasText(properties.getBaseUrl());
    }

    private String currentTraceId() {
        String traceId = MDC.get("traceId");
        return StringUtils.hasText(traceId) ? traceId : UUID.randomUUID().toString().replace("-", "");
    }

    private String currentUserId() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.getPrincipal() instanceof UserPrincipal principal) {
            return principal.getId();
        }
        return "";
    }

    private String requestId(ChatCompletionRequest request) {
        return StringUtils.hasText(request.getId()) ? request.getId() : currentTraceId();
    }

    private void restoreMdc(Map<String, String> parentMdc) {
        if (parentMdc == null || parentMdc.isEmpty()) {
            MDC.clear();
            return;
        }
        MDC.setContextMap(parentMdc);
    }

    private ModelGatewayException gatewayException(String code, int statusCode, String body) {
        return new ModelGatewayException(code, "Python AI 网关调用失败: HTTP " + statusCode + " " + safeBody(body));
    }

    private ModelGatewayException toGatewayFailure(String code, String message, Exception exception) {
        if (exception instanceof ModelGatewayException gatewayException) {
            return gatewayException;
        }
        if (exception instanceof HttpTimeoutException) {
            return new ModelGatewayException("python_gateway_timeout", message + ": 请求超时");
        }
        return new ModelGatewayException(code, message + ": " + rootMessage(exception));
    }

    private String readBodyQuietly(java.io.InputStream inputStream) {
        try {
            return new String(inputStream.readAllBytes(), StandardCharsets.UTF_8);
        } catch (Exception ignored) {
            return "";
        }
    }

    private String safeBody(String body) {
        if (!StringUtils.hasText(body)) {
            return "";
        }
        return body.length() > 500 ? body.substring(0, 500) + "..." : body;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> copyMap(Map<?, ?> rawMap) {
        return new LinkedHashMap<>((Map<String, Object>) rawMap);
    }

    private String firstString(Map<String, Object> params, String... keys) {
        if (params == null || params.isEmpty()) {
            return null;
        }
        for (String key : keys) {
            String value = stringValue(params.get(key));
            if (StringUtils.hasText(value)) {
                return value;
            }
        }
        return null;
    }

    private boolean hasText(Map<String, Object> params, String... keys) {
        return StringUtils.hasText(firstString(params, keys));
    }

    private String stringValue(Object value) {
        return value == null ? "" : String.valueOf(value).trim();
    }

    private int intValue(Object value, int fallback) {
        if (value instanceof Number number) {
            return number.intValue();
        }
        if (value instanceof String text && StringUtils.hasText(text)) {
            try {
                return Integer.parseInt(text.trim());
            } catch (NumberFormatException exception) {
                return fallback;
            }
        }
        return fallback;
    }

    private String rootMessage(Throwable throwable) {
        Throwable current = throwable;
        while (current.getCause() != null && current.getCause() != current) {
            current = current.getCause();
        }
        return current.getMessage() == null || current.getMessage().isBlank()
                ? current.getClass().getSimpleName()
                : current.getMessage();
    }

    private String streamErrorType(Throwable throwable) {
        if (throwable instanceof ModelGatewayException gatewayException) {
            return gatewayException.getCode();
        }
        return isStreamClosedUnexpectedly(throwable)
                ? "python_gateway_stream_closed"
                : "python_ai_gateway_stream_error";
    }

    private String streamErrorMessage(Throwable throwable) {
        if (isStreamClosedUnexpectedly(throwable)) {
            return "Python AI 网关流式连接提前关闭，请检查 Python 网关日志、模型上游地址、Key 和网络代理。";
        }
        return rootMessage(throwable);
    }

    /**
     * 将底层 HTTP/网络库的 EOF、连接重置等异常归一化，避免前端直接展示不具备排查价值的底层英文错误。
     */
    private boolean isStreamClosedUnexpectedly(Throwable throwable) {
        Throwable current = throwable;
        while (current != null) {
            String message = current.getMessage() == null ? "" : current.getMessage().toLowerCase();
            String className = current.getClass().getName().toLowerCase();
            if (message.contains("eof reached while reading")
                    || message.contains("server disconnected")
                    || message.contains("connection reset")
                    || className.contains("eof")
                    || className.contains("remoteprotocolexception")) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }

}
