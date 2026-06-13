package com.mygpt.javabackend.common.service;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

import com.knuddels.jtokkit.Encodings;
import com.knuddels.jtokkit.api.Encoding;
import com.knuddels.jtokkit.api.EncodingRegistry;
import com.knuddels.jtokkit.api.EncodingType;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/**
 * 统一负责基于真实 tokenizer 统计 token。
 * 对 OpenAI 兼容模型优先按模型家族映射到对应编码；未知模型回退到 cl100k_base。
 */
@Service
public class TokenCountService {

    private static final int TOKENS_PER_MESSAGE = 3;
    private static final int TOKENS_PER_NAME = 1;
    private static final int TOKENS_REPLY_PRIMER = 3;

    private final EncodingRegistry encodingRegistry = Encodings.newLazyEncodingRegistry();
    private final ConcurrentMap<String, Encoding> encodingCache = new ConcurrentHashMap<>();

    public int countTextTokens(String model, String text) {
        if (!StringUtils.hasText(text)) {
            return 0;
        }
        return resolveEncoding(model).countTokensOrdinary(text);
    }

    public int countMessageTokens(String model, Map<String, Object> message) {
        if (message == null || message.isEmpty()) {
            return 0;
        }

        int total = TOKENS_PER_MESSAGE;
        total += countTextTokens(model, stringValue(message.get("role")));
        total += countContentTokens(model, message.get("content"));

        String name = stringValue(message.get("name"));
        if (StringUtils.hasText(name)) {
            total += countTextTokens(model, name) + TOKENS_PER_NAME;
        }

        total += countTextTokens(model, stringValue(message.get("tool_call_id")));
        total += countToolCallsTokens(model, message.get("tool_calls"));

        return total;
    }

    public int countMessagesTokens(String model, List<Map<String, Object>> messages) {
        if (messages == null || messages.isEmpty()) {
            return 0;
        }

        int total = TOKENS_REPLY_PRIMER;
        for (Map<String, Object> message : messages) {
            total += countMessageTokens(model, message);
        }
        return Math.max(0, total);
    }

    public String resolveEncodingName(String model) {
        String normalized = normalizeModel(model);
        if (normalized.contains("o200k_base")) {
            return "o200k_base";
        }
        if (normalized.contains("cl100k_base")) {
            return "cl100k_base";
        }
        if (normalized.contains("p50k_base")) {
            return "p50k_base";
        }
        if (normalized.contains("r50k_base")) {
            return "r50k_base";
        }

        if (normalized.startsWith("gpt-5")
                || normalized.startsWith("gpt-4.1")
                || normalized.startsWith("gpt-4o")
                || normalized.startsWith("chatgpt-4o")
                || normalized.startsWith("o1")
                || normalized.startsWith("o3")
                || normalized.startsWith("o4")
                || normalized.startsWith("codex")) {
            return "o200k_base";
        }

        if (normalized.startsWith("gpt-4")
                || normalized.startsWith("gpt-3.5")
                || normalized.startsWith("text-embedding-3")
                || normalized.startsWith("text-embedding-ada-002")
                || normalized.contains("embedding")) {
            return "cl100k_base";
        }

        if (normalized.contains("davinci") || normalized.contains("curie") || normalized.contains("babbage")) {
            return "p50k_base";
        }

        return "cl100k_base";
    }

    @SuppressWarnings("unchecked")
    private int countToolCallsTokens(String model, Object toolCalls) {
        if (!(toolCalls instanceof List<?> calls)) {
            return 0;
        }

        int total = 0;
        for (Object callObj : calls) {
            if (!(callObj instanceof Map<?, ?> call)) {
                continue;
            }

            total += countTextTokens(model, stringValue(call.get("id")));
            total += countTextTokens(model, stringValue(call.get("type")));

            Object function = call.get("function");
            if (function instanceof Map<?, ?> func) {
                total += countTextTokens(model, stringValue(func.get("name")));
                total += countTextTokens(model, stringValue(func.get("arguments")));
            }
        }
        return total;
    }

    private int countContentTokens(String model, Object content) {
        if (content == null) {
            return 0;
        }
        if (content instanceof String value) {
            return countTextTokens(model, value);
        }
        if (content instanceof List<?> parts) {
            int total = 0;
            for (Object part : parts) {
                total += countContentTokens(model, part);
            }
            return total;
        }
        if (content instanceof Map<?, ?> map) {
            int total = 0;
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                total += countTextTokens(model, stringValue(entry.getKey()));
                total += countContentTokens(model, entry.getValue());
            }
            return total;
        }
        return countTextTokens(model, String.valueOf(content));
    }

    private Encoding resolveEncoding(String model) {
        String encodingName = resolveEncodingName(model);
        return encodingCache.computeIfAbsent(encodingName, key -> switch (key) {
            case "o200k_base" -> encodingRegistry.getEncoding(EncodingType.O200K_BASE);
            case "p50k_base" -> encodingRegistry.getEncoding(EncodingType.P50K_BASE);
            case "r50k_base" -> encodingRegistry.getEncoding(EncodingType.R50K_BASE);
            default -> encodingRegistry.getEncoding(EncodingType.CL100K_BASE);
        });
    }

    private String normalizeModel(String model) {
        return model == null ? "" : model.trim().toLowerCase();
    }

    private String stringValue(Object value) {
        return value == null ? "" : String.valueOf(value);
    }
}
