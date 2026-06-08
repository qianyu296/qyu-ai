package com.mygpt.javabackend.mcp.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mygpt.javabackend.common.exception.BusinessException;
import com.mygpt.javabackend.mcp.dto.McpMetadataGenerateRequest;
import com.mygpt.javabackend.mcp.dto.McpMetadataGenerateResponse;
import com.mygpt.javabackend.mcp.dto.McpToolItem;
import com.mygpt.javabackend.openai.dto.OpenAiUpstreamItem;
import com.mygpt.javabackend.openai.service.OpenAiConfigService;
import com.mygpt.javabackend.system.service.AdminConfigService;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/**
 * 使用管理员配置的 OpenAI 兼容模型，为 MCP 工具生成标准化 capability 元数据。
 */
@Service
public class McpMetadataAiService {

    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {
    };
    private static final TypeReference<List<Map<String, Object>>> METADATA_LIST_TYPE = new TypeReference<>() {
    };
    private static final Pattern JSON_ARRAY_PATTERN = Pattern.compile("\\[\\s*\\{[\\s\\S]*}\\s*]", Pattern.MULTILINE);

    private final AdminConfigService adminConfigService;
    private final OpenAiConfigService openAiConfigService;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;

    public McpMetadataAiService(
            AdminConfigService adminConfigService,
            OpenAiConfigService openAiConfigService,
            ObjectMapper objectMapper
    ) {
        this.adminConfigService = adminConfigService;
        this.openAiConfigService = openAiConfigService;
        this.objectMapper = objectMapper;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(15))
                .build();
    }

    public McpMetadataGenerateResponse generate(McpMetadataGenerateRequest request) {
        if (!adminConfigService.isMcpMetadataAiEnabled()) {
            return McpMetadataGenerateResponse.builder()
                    .generated(false)
                    .message("MCP 能力声明 AI 未启用")
                    .toolMetadata(List.of())
                    .build();
        }
        if (request == null || request.getTools() == null || request.getTools().isEmpty()) {
            return McpMetadataGenerateResponse.builder()
                    .generated(false)
                    .message("没有可分析的 MCP 工具")
                    .toolMetadata(List.of())
                    .build();
        }

        AiConnection connection = resolveConnection();
        List<Map<String, Object>> metadata = sanitizeMetadata(callModel(connection, request), request.getTools());
        return McpMetadataGenerateResponse.builder()
                .generated(!metadata.isEmpty())
                .message(metadata.isEmpty() ? "AI 未返回有效能力声明" : "AI 能力声明已生成")
                .toolMetadata(metadata)
                .build();
    }

    private AiConnection resolveConnection() {
        Map<String, Object> config = adminConfigService.getMcpMetadataAiConfig();
        String mode = stringValue(config.get("mode"));
        String model = stringValue(config.get("model"));
        String baseUrl = "";
        String apiKey = "";

        if (!"custom".equalsIgnoreCase(mode)) {
            String upstreamId = stringValue(config.get("upstreamId"));
            OpenAiUpstreamItem upstream = StringUtils.hasText(upstreamId)
                    ? openAiConfigService.getEnabledUpstreamById(upstreamId)
                    : openAiConfigService.getEffectiveDefaultUpstream();
            if (upstream == null) {
                throw new BusinessException("MCP 能力声明 AI 未找到可用模型商");
            }
            baseUrl = upstream.getBaseUrl();
            apiKey = upstream.getApiKey();
        } else {
            baseUrl = stringValue(config.get("baseUrl"));
            apiKey = stringValue(config.get("apiKey"));
        }

        if (!StringUtils.hasText(baseUrl) || !StringUtils.hasText(apiKey)) {
            throw new BusinessException("MCP 能力声明 AI 缺少 Base URL 或 API Key");
        }
        if (!StringUtils.hasText(model)) {
            throw new BusinessException("MCP 能力声明 AI 缺少模型 ID");
        }
        return new AiConnection(baseUrl.trim(), apiKey.trim(), model.trim());
    }

    private String callModel(AiConnection connection, McpMetadataGenerateRequest request) {
        try {
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("model", connection.model());
            payload.put("temperature", 0);
            payload.put("response_format", Map.of("type", "json_object"));
            payload.put("messages", List.of(
                    Map.of("role", "system", "content", systemPrompt()),
                    Map.of("role", "user", "content", userPrompt(request))
            ));

            HttpRequest httpRequest = HttpRequest.newBuilder()
                    .uri(URI.create(resolveV1Url(connection.baseUrl(), "/chat/completions")))
                    .timeout(Duration.ofSeconds(60))
                    .header("Authorization", "Bearer " + connection.apiKey())
                    .header("x-api-key", connection.apiKey())
                    .header("Content-Type", "application/json")
                    .header("Accept", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(payload), StandardCharsets.UTF_8))
                    .build();
            HttpResponse<String> response = httpClient.send(httpRequest, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() >= 400) {
                throw new BusinessException("MCP 能力声明 AI 调用失败: HTTP " + response.statusCode() + " " + response.body());
            }
            Map<String, Object> body = objectMapper.readValue(response.body(), MAP_TYPE);
            return extractAssistantContent(body);
        } catch (BusinessException exception) {
            throw exception;
        } catch (Exception exception) {
            throw new BusinessException("MCP 能力声明 AI 调用失败: " + rootMessage(exception));
        }
    }

    private String systemPrompt() {
        return """
                你是 MCP 工具能力声明专家。请只输出 JSON，不要 Markdown。
                你需要为每个工具生成 toolMetadata 数组，格式为：
                {"toolMetadata":[{"name":"工具名","capability":"能力","requires":[],"task":{},"acceptsTaskIds":false,"autoInvoke":true,"metadata":{"source":"ai_connection_test","category":"分类","description":"简短描述","mediaType":"image|video|audio 可选"}}]}
                capability 只能从这些值中选择：
                image.generation.submit, image.generation.query, image.edit.submit,
                video.generation.submit, video.generation.query,
                audio.generation.submit, audio.generation.query,
                web.search, web.fetch, weather.query, code.execute, general.tool, internal.url_to_base64。
                异步生成提交工具必须设置 task={"async":true,"resultCapability":"<media>.generation.query"}。
                查询异步任务结果的工具必须设置 acceptsTaskIds=true。
                图生视频、文生视频提交工具是 video.generation.submit，不是 image.generation.query。
                名称含 submit_task/submit 的工具优先视为提交工具；名称含 fetch_result/query/status 且参数包含 task_id/job_id/id 的工具优先视为查询工具。
                文生图/图像生成是 image.generation.submit；图像编辑、改图、inpaint 是 image.edit.submit。
                """;
    }

    private String userPrompt(McpMetadataGenerateRequest request) throws Exception {
        List<Map<String, Object>> tools = new ArrayList<>();
        for (McpToolItem tool : request.getTools()) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("name", tool.getName());
            item.put("description", tool.getDescription());
            item.put("inputSchema", tool.getInputSchema());
            tools.add(item);
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("serverId", request.getServerId());
        payload.put("serverName", request.getServerName());
        payload.put("tools", tools);
        return objectMapper.writeValueAsString(payload);
    }

    @SuppressWarnings("unchecked")
    private String extractAssistantContent(Map<String, Object> body) {
        Object choices = body.get("choices");
        if (choices instanceof List<?> list && !list.isEmpty() && list.get(0) instanceof Map<?, ?> choice) {
            Object message = choice.get("message");
            if (message instanceof Map<?, ?> messageMap) {
                Object content = messageMap.get("content");
                if (content != null) {
                    return String.valueOf(content);
                }
            }
        }
        Object outputText = body.get("output_text");
        return outputText == null ? "" : String.valueOf(outputText);
    }

    private List<Map<String, Object>> sanitizeMetadata(String content, List<McpToolItem> tools) {
        try {
            String json = extractJson(content);
            List<Map<String, Object>> entries;
            if (json.startsWith("[")) {
                entries = objectMapper.readValue(json, METADATA_LIST_TYPE);
            } else {
                Map<String, Object> wrapper = objectMapper.readValue(json, MAP_TYPE);
                Object rawMetadata = wrapper.get("toolMetadata");
                if (!(rawMetadata instanceof List<?>)) {
                    throw new BusinessException("缺少 toolMetadata 数组");
                }
                entries = objectMapper.convertValue(rawMetadata, METADATA_LIST_TYPE);
            }
            return cleanEntries(entries, tools);
        } catch (Exception exception) {
            throw new BusinessException("MCP 能力声明 AI 返回格式无效: " + rootMessage(exception));
        }
    }

    private String extractJson(String content) {
        String text = content == null ? "" : content.trim();
        if (text.startsWith("{") || text.startsWith("[")) {
            return text;
        }
        Matcher matcher = JSON_ARRAY_PATTERN.matcher(text);
        if (matcher.find()) {
            return matcher.group();
        }
        throw new BusinessException("AI 未返回 JSON");
    }

    private List<Map<String, Object>> cleanEntries(List<Map<String, Object>> entries, List<McpToolItem> tools) {
        Map<String, McpToolItem> toolsByName = new LinkedHashMap<>();
        for (McpToolItem tool : tools) {
            if (StringUtils.hasText(tool.getName())) {
                toolsByName.put(tool.getName().trim(), tool);
            }
        }

        List<Map<String, Object>> results = new ArrayList<>();
        for (Map<String, Object> entry : entries) {
            String name = stringValue(entry.get("name"));
            if (!toolsByName.containsKey(name)) {
                continue;
            }
            String capability = normalizeCapability(stringValue(entry.get("capability")));
            Map<String, Object> normalized = new LinkedHashMap<>();
            normalized.put("name", name);
            normalized.put("capability", capability);
            normalized.put("requires", normalizeRequires(entry.get("requires"), capability));
            normalized.put("task", normalizeTask(entry.get("task"), capability));
            normalized.put("acceptsTaskIds", normalizeAcceptsTaskIds(entry.get("acceptsTaskIds"), capability));
            normalized.put("autoInvoke", !capability.startsWith("internal.") && !Boolean.FALSE.equals(entry.get("autoInvoke")));
            normalized.put("metadata", normalizeEntryMetadata(entry.get("metadata"), capability, toolsByName.get(name)));
            results.add(normalized);
        }
        return results;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> normalizeEntryMetadata(Object value, String capability, McpToolItem tool) {
        Map<String, Object> metadata = value instanceof Map<?, ?> map
                ? new LinkedHashMap<>((Map<String, Object>) map)
                : new LinkedHashMap<>();
        metadata.put("source", "ai_connection_test");
        metadata.putIfAbsent("category", categoryForCapability(capability));
        metadata.putIfAbsent("description", StringUtils.hasText(tool.getDescription()) ? tool.getDescription() : tool.getName());
        String mediaType = mediaTypeForCapability(capability);
        if (StringUtils.hasText(mediaType)) {
            metadata.putIfAbsent("mediaType", mediaType);
        }
        return metadata;
    }

    private List<String> normalizeRequires(Object value, String capability) {
        if ("image.edit.submit".equals(capability)) {
            return List.of("image_input");
        }
        if (!(value instanceof List<?> list)) {
            return List.of();
        }
        return list.stream()
                .filter(item -> item != null && StringUtils.hasText(String.valueOf(item)))
                .map(item -> String.valueOf(item).trim())
                .distinct()
                .toList();
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> normalizeTask(Object value, String capability) {
        if (capability.endsWith(".generation.submit")) {
            String mediaType = mediaTypeForCapability(capability);
            Map<String, Object> task = value instanceof Map<?, ?> map
                    ? new LinkedHashMap<>((Map<String, Object>) map)
                    : new LinkedHashMap<>();
            task.put("async", true);
            if (StringUtils.hasText(mediaType)) {
                task.put("resultCapability", mediaType + ".generation.query");
            }
            return task;
        }
        return new LinkedHashMap<>();
    }

    private boolean normalizeAcceptsTaskIds(Object value, String capability) {
        if (capability.endsWith(".generation.query")) {
            return true;
        }
        return Boolean.TRUE.equals(value);
    }

    private String normalizeCapability(String value) {
        return switch (value) {
            case "image.generation.submit", "image.generation.query", "image.edit.submit",
                 "video.generation.submit", "video.generation.query",
                 "audio.generation.submit", "audio.generation.query",
                 "web.search", "web.fetch", "weather.query", "code.execute",
                 "internal.url_to_base64" -> value;
            default -> "general.tool";
        };
    }

    private String categoryForCapability(String capability) {
        if (capability.startsWith("image.")) {
            return "图像";
        }
        if (capability.startsWith("video.")) {
            return "视频";
        }
        if (capability.startsWith("audio.")) {
            return "音频";
        }
        if (capability.startsWith("web.")) {
            return "联网搜索";
        }
        if (capability.startsWith("weather.")) {
            return "天气";
        }
        if (capability.startsWith("code.")) {
            return "代码";
        }
        if (capability.startsWith("internal.")) {
            return "内部工具";
        }
        return "通用工具";
    }

    private String mediaTypeForCapability(String capability) {
        if (capability.startsWith("image.")) {
            return "image";
        }
        if (capability.startsWith("video.")) {
            return "video";
        }
        if (capability.startsWith("audio.")) {
            return "audio";
        }
        return "";
    }

    private String resolveV1Url(String baseUrl, String pathUnderV1) {
        String normalizedBaseUrl = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        String lower = normalizedBaseUrl.toLowerCase();
        for (String suffix : List.of("/chat/completions", "/responses")) {
            if (lower.endsWith(suffix)) {
                normalizedBaseUrl = normalizedBaseUrl.substring(0, normalizedBaseUrl.length() - suffix.length());
                break;
            }
        }
        String normalizedPath = pathUnderV1.startsWith("/") ? pathUnderV1 : "/" + pathUnderV1;
        if (normalizedBaseUrl.endsWith("/v1")) {
            return normalizedBaseUrl + normalizedPath;
        }
        return normalizedBaseUrl + "/v1" + normalizedPath;
    }

    private String stringValue(Object value) {
        return value == null ? "" : String.valueOf(value).trim();
    }

    private String rootMessage(Throwable throwable) {
        Throwable cursor = throwable;
        while (cursor.getCause() != null) {
            cursor = cursor.getCause();
        }
        return cursor.getMessage() == null ? cursor.getClass().getSimpleName() : cursor.getMessage();
    }

    private record AiConnection(String baseUrl, String apiKey, String model) {
    }
}
