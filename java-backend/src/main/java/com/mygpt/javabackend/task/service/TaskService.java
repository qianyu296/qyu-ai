package com.mygpt.javabackend.task.service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mygpt.javabackend.common.exception.BusinessException;
import com.mygpt.javabackend.model.repository.ModelConfigRepository;
import com.mygpt.javabackend.model.service.ChatModelClientFactory;
import com.mygpt.javabackend.task.dto.GenerateFollowUpsRequest;
import com.mygpt.javabackend.task.dto.GenerateTagsRequest;
import com.mygpt.javabackend.task.dto.GenerateTitleRequest;
import com.mygpt.javabackend.task.dto.TaskCompletionRequest;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/**
 * 负责第一阶段标题生成和追问建议生成。
 * 当前以稳定联调为目标，先通过规则生成可解析结果，不依赖真实模型推理。
 */
@Service
public class TaskService {

    private static final Pattern WHITESPACE = Pattern.compile("\\s+");

    private final ObjectMapper objectMapper;
    private final ModelConfigRepository modelConfigRepository;
    private final ChatModelClientFactory chatModelClientFactory;
    private final TaskConfigService taskConfigService;

    public TaskService(
            ObjectMapper objectMapper,
            ModelConfigRepository modelConfigRepository,
            ChatModelClientFactory chatModelClientFactory,
            TaskConfigService taskConfigService
    ) {
        this.objectMapper = objectMapper;
        this.modelConfigRepository = modelConfigRepository;
        this.chatModelClientFactory = chatModelClientFactory;
        this.taskConfigService = taskConfigService;
    }

    /**
     * 返回 OpenAI 风格的标题生成响应。
     * content 内部再包一层 JSON 字符串，以兼容当前前端解析逻辑。
     */
    public Map<String, Object> generateTitle(GenerateTitleRequest request) {
        validateModel(request.getModel());
        ensureTaskEnabled("title", "标题生成");

        String topic = extractTopicText(request.getMessages());
        String fallbackJson = jsonString(Map.of("title", buildTitle(topic)));
        Map<String, Object> params = Map.of("temperature", 0.2);
        List<Map<String, Object>> messages = buildTaskMessages(
                "你是一个标题生成助手。请基于用户对话内容返回 JSON，格式必须是 {\"title\":\"...\"}，不要输出多余说明。",
                topic
        );
        String content = chatModelClientFactory.currentTextClient(request.getModel(), messages, params).generateText(
                request.getModel(),
                messages,
                params,
                fallbackJson
        );

        return buildOpenAiStyleResponse(
                request.getModel(),
                normalizeJsonTaskContent(content, fallbackJson)
        );
    }

    /**
     * 返回 OpenAI 风格的追问建议响应。
     * content 内部为 {"follow_ups":[...]} JSON 字符串，便于前端直接沿用现有解析代码。
     */
    public Map<String, Object> generateFollowUps(GenerateFollowUpsRequest request) {
        validateModel(request.getModel());
        ensureTaskEnabled("follow_ups", "追问建议");

        String topic = extractTopicText(request.getMessages());
        String fallbackJson = jsonString(Map.of("follow_ups", buildFollowUps(topic)));
        Map<String, Object> params = Map.of("temperature", 0.4);
        List<Map<String, Object>> messages = buildTaskMessages(
                "你是一个追问建议助手。请基于用户内容返回 JSON，格式必须是 {\"follow_ups\":[\"...\",\"...\"]}。",
                topic
        );
        String content = chatModelClientFactory.currentTextClient(request.getModel(), messages, params).generateText(
                request.getModel(),
                messages,
                params,
                fallbackJson
        );

        return buildOpenAiStyleResponse(
                request.getModel(),
                normalizeJsonTaskContent(content, fallbackJson)
        );
    }

    /**
     * 返回 OpenAI 风格的标签生成响应。
     * content 内部为 {"tags":[...]} JSON 字符串，便于前端沿用现有解析代码。
     */
    public Map<String, Object> generateTags(GenerateTagsRequest request) {
        validateModel(request.getModel());
        ensureTaskEnabled("tags", "标签生成");

        String topic = extractTopicText(request.getMessages());
        String fallbackJson = jsonString(Map.of("tags", buildTags(topic)));
        Map<String, Object> params = Map.of("temperature", 0.2);
        List<Map<String, Object>> messages = buildTaskMessages(
                "你是一个标签生成助手。请基于用户内容返回 JSON，格式必须是 {\"tags\":[\"...\"]}。",
                topic
        );
        String content = chatModelClientFactory.currentTextClient(request.getModel(), messages, params).generateText(
                request.getModel(),
                messages,
                params,
                fallbackJson
        );

        return buildOpenAiStyleResponse(
                request.getModel(),
                normalizeJsonTaskContent(content, fallbackJson)
        );
    }

    /**
     * 生成表情建议。
     * 第二阶段先统一成 JSON 字符串响应，便于前端保持和其他任务接口一致的解析方式。
     */
    public Map<String, Object> generateEmoji(TaskCompletionRequest request) {
        validateModel(request.getModel());
        ensureTaskEnabled("emoji", "表情建议");

        String topic = extractTopicText(request.getMessages());
        String fallbackJson = jsonString(Map.of("emoji", buildEmoji(topic)));
        Map<String, Object> params = Map.of("temperature", 0.1);
        List<Map<String, Object>> messages = buildTaskMessages(
                "你是一个表情建议助手。请只返回 JSON，格式必须是 {\"emoji\":\"😀\"}。",
                topic
        );
        String content = chatModelClientFactory.currentTextClient(request.getModel(), messages, params).generateText(
                request.getModel(),
                messages,
                params,
                fallbackJson
        );
        return buildOpenAiStyleResponse(request.getModel(), normalizeJsonTaskContent(content, fallbackJson));
    }

    /**
     * 生成检索查询建议。
     */
    public Map<String, Object> generateQueries(TaskCompletionRequest request) {
        validateModel(request.getModel());
        ensureTaskEnabled("queries", "检索查询建议");

        String topic = extractTopicText(request.getMessages());
        String fallbackJson = jsonString(Map.of("queries", buildQueries(topic)));
        Map<String, Object> params = Map.of("temperature", 0.3);
        List<Map<String, Object>> messages = buildTaskMessages(
                "你是一个检索查询建议助手。请只返回 JSON，格式必须是 {\"queries\":[\"...\"]}。",
                topic
        );
        String content = chatModelClientFactory.currentTextClient(request.getModel(), messages, params).generateText(
                request.getModel(),
                messages,
                params,
                fallbackJson
        );
        return buildOpenAiStyleResponse(request.getModel(), normalizeJsonTaskContent(content, fallbackJson));
    }

    /**
     * 生成自动处理建议。
     */
    public Map<String, Object> generateAuto(TaskCompletionRequest request) {
        validateModel(request.getModel());
        ensureTaskEnabled("auto", "自动处理建议");

        String topic = extractTopicText(request.getMessages());
        String fallbackJson = jsonString(Map.of(
                "result",
                "建议先对“" + buildTitle(topic) + "”执行标题生成、标签生成和追问建议。"
        ));
        Map<String, Object> params = Map.of("temperature", 0.3);
        List<Map<String, Object>> messages = buildTaskMessages(
                "你是一个自动处理建议助手。请只返回 JSON，格式必须是 {\"result\":\"...\"}。",
                topic
        );
        String content = chatModelClientFactory.currentTextClient(request.getModel(), messages, params).generateText(
                request.getModel(),
                messages,
                params,
                fallbackJson
        );
        return buildOpenAiStyleResponse(request.getModel(), normalizeJsonTaskContent(content, fallbackJson));
    }

    /**
     * 生成多代理分析建议。
     */
    public Map<String, Object> generateMoa(TaskCompletionRequest request) {
        validateModel(request.getModel());
        ensureTaskEnabled("moa", "多代理分析建议");

        String topic = extractTopicText(request.getMessages());
        String fallbackJson = jsonString(Map.of(
                "result",
                "可以从需求分析、实现步骤、风险边界三个角度继续拆解“" + buildTitle(topic) + "”。"
        ));
        Map<String, Object> params = Map.of("temperature", 0.4);
        List<Map<String, Object>> messages = buildTaskMessages(
                "你是一个多代理分析助手。请只返回 JSON，格式必须是 {\"result\":\"...\"}。",
                topic
        );
        String content = chatModelClientFactory.currentTextClient(request.getModel(), messages, params).generateText(
                request.getModel(),
                messages,
                params,
                fallbackJson
        );
        return buildOpenAiStyleResponse(request.getModel(), normalizeJsonTaskContent(content, fallbackJson));
    }

    private void validateModel(String model) {
        if (!StringUtils.hasText(model)) {
            throw new BusinessException("model不能为空");
        }

        // 第一阶段保持和聊天补全一致的容错策略：
        // 默认模型直接放行，模型表查询失败时不阻塞联调。
        if ("gpt-4o-mini".equals(model)) {
            return;
        }

        try {
            if (modelConfigRepository.findById(model) == null) {
                throw new BusinessException("模型不存在或未启用");
            }
        } catch (BusinessException exception) {
            throw exception;
        } catch (Exception exception) {
            return;
        }
    }

    private void ensureTaskEnabled(String taskKey, String taskName) {
        if (!taskConfigService.isEnabled(taskKey)) {
            throw new BusinessException(taskName + "当前已禁用");
        }
    }

    private Map<String, Object> buildOpenAiStyleResponse(String model, String content) {
        Map<String, Object> message = new LinkedHashMap<>();
        message.put("role", "assistant");
        message.put("content", content);

        Map<String, Object> choice = new LinkedHashMap<>();
        choice.put("index", 0);
        choice.put("message", message);
        choice.put("finish_reason", "stop");

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("id", "chatcmpl-" + UUID.randomUUID().toString().replace("-", ""));
        response.put("object", "chat.completion");
        response.put("created", Instant.now().getEpochSecond());
        response.put("model", model);
        response.put("choices", List.of(choice));

        Map<String, Object> usage = new LinkedHashMap<>();
        usage.put("prompt_tokens", Math.max(1, content.length()));
        usage.put("completion_tokens", Math.max(1, content.length() / 2));
        usage.put("total_tokens", ((Integer) usage.get("prompt_tokens")) + ((Integer) usage.get("completion_tokens")));
        response.put("usage", usage);
        return response;
    }

    /**
     * 为任务类生成统一的消息列表。
     * 如果后续要把每个任务拆成独立 Prompt 模板，这里就是最自然的收口点。
     */
    private List<Map<String, Object>> buildTaskMessages(String systemPrompt, String topic) {
        List<Map<String, Object>> messages = new ArrayList<>();
        messages.add(Map.of("role", "system", "content", systemPrompt));
        messages.add(Map.of("role", "user", "content", StringUtils.hasText(topic) ? topic : "请基于当前会话生成结果"));
        return messages;
    }

    /**
     * 尽量从不同形态的 messages 中提取一个适合做标题和追问主题的文本。
     */
    @SuppressWarnings("unchecked")
    private String extractTopicText(Object messages) {
        if (messages == null) {
            return "";
        }

        if (messages instanceof String text) {
            return normalizePlainText(text);
        }

        if (messages instanceof List<?> list) {
            for (int index = list.size() - 1; index >= 0; index--) {
                Object item = list.get(index);
                if (item instanceof Map<?, ?> map) {
                    Object role = map.get("role");
                    Object content = map.get("content");
                    if ("user".equals(String.valueOf(role)) && content != null) {
                        return normalizeContent(content);
                    }
                }
            }

            // 如果没有 user 角色，回退为最后一条内容。
            if (!list.isEmpty()) {
                Object last = list.get(list.size() - 1);
                if (last instanceof Map<?, ?> map) {
                    return normalizeContent(map.get("content"));
                }
            }
        }

        if (messages instanceof Map<?, ?> map) {
            Object content = map.get("content");
            if (content != null) {
                return normalizeContent(content);
            }
        }

        return normalizePlainText(String.valueOf(messages));
    }

    @SuppressWarnings("unchecked")
    private String normalizeContent(Object content) {
        if (content == null) {
            return "";
        }
        if (content instanceof String text) {
            return normalizePlainText(text);
        }
        if (content instanceof List<?> parts) {
            StringBuilder builder = new StringBuilder();
            for (Object part : parts) {
                if (part instanceof Map<?, ?> map) {
                    Object text = map.get("text");
                    if (text != null) {
                        builder.append(text).append(' ');
                    }
                } else if (part != null) {
                    builder.append(part).append(' ');
                }
            }
            return normalizePlainText(builder.toString());
        }
        return normalizePlainText(String.valueOf(content));
    }

    private String normalizePlainText(String text) {
        String normalized = WHITESPACE.matcher(text == null ? "" : text).replaceAll(" ").trim();
        // 前端有时会传字符串化 JSON，这里尽量把外围噪音压掉，保留可读片段。
        normalized = normalized.replace("\\n", " ").replace("{", " ").replace("}", " ").trim();
        return normalized;
    }

    /**
     * 生成一个简短可读的标题。
     * 第一阶段不追求模型级摘要质量，优先保证自动标题链路稳定可用。
     */
    private String buildTitle(String topic) {
        if (!StringUtils.hasText(topic)) {
            return "New Chat";
        }

        String trimmed = topic;
        trimmed = trimmed.replaceAll("^[\\[\\(\\{\\s]+", "");
        trimmed = trimmed.replaceAll("[\\]\\)\\}\\s]+$", "");

        if (trimmed.length() <= 18) {
            return trimmed;
        }
        return trimmed.substring(0, 18).trim() + "...";
    }

    /**
     * 根据主题文本生成 3 条第一阶段追问建议。
     */
    private List<String> buildFollowUps(String topic) {
        String seed = StringUtils.hasText(topic) ? topic : "这个问题";
        List<String> followUps = new ArrayList<>();
        followUps.add("你可以把“" + buildTitle(seed) + "”再详细展开吗？");
        followUps.add("如果按步骤来做，应该先做哪些关键步骤？");
        followUps.add("这个问题里最容易忽略的风险或边界情况是什么？");
        return followUps;
    }

    /**
     * 根据主题文本生成 2-3 个简短标签。
     * 第一阶段优先保证结果稳定、可解析，不追求复杂语义抽取。
     */
    private List<String> buildTags(String topic) {
        String normalized = StringUtils.hasText(topic) ? topic : "General";
        String title = buildTitle(normalized).replace("...", "").trim();

        List<String> tags = new ArrayList<>();
        tags.add("General");

        if (StringUtils.hasText(title) && !tags.contains(title)) {
            tags.add(title);
        }

        if (normalized.contains("Java") && !tags.contains("Java")) {
            tags.add("Java");
        } else if (normalized.contains("Spring") && !tags.contains("Spring")) {
            tags.add("Spring");
        } else if (normalized.contains("MySQL") && !tags.contains("MySQL")) {
            tags.add("MySQL");
        }

        return tags.stream().distinct().limit(3).toList();
    }

    private String buildEmoji(String topic) {
        String normalized = topic == null ? "" : topic.toLowerCase();
        if (normalized.contains("bug") || normalized.contains("错误") || normalized.contains("异常")) {
            return "🛠";
        }
        if (normalized.contains("学习") || normalized.contains("总结")) {
            return "📘";
        }
        if (normalized.contains("计划") || normalized.contains("步骤")) {
            return "🧭";
        }
        return "💡";
    }

    private List<String> buildQueries(String topic) {
        String seed = StringUtils.hasText(topic) ? buildTitle(topic).replace("...", "") : "当前问题";
        List<String> queries = new ArrayList<>();
        queries.add(seed);
        queries.add(seed + " 最佳实践");
        queries.add(seed + " 常见问题");
        return queries.stream().distinct().limit(3).toList();
    }

    /**
     * 统一清洗任务返回内容。
     * 如果真实模型返回了非 JSON 文本，这里会回退到本地稳定 JSON，避免前端解析报错。
     */
    private String normalizeJsonTaskContent(String content, String fallbackJson) {
        if (!StringUtils.hasText(content)) {
            return fallbackJson;
        }
        String trimmed = content.trim();
        if (trimmed.startsWith("{") && trimmed.endsWith("}")) {
            return trimmed;
        }
        return fallbackJson;
    }

    private String jsonString(Map<String, Object> payload) {
        try {
            return objectMapper.writeValueAsString(payload);
        } catch (JsonProcessingException exception) {
            throw new BusinessException("任务结果序列化失败");
        }
    }
}
