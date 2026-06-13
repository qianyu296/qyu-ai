package com.mygpt.javabackend.common.logging;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/**
 * 统一处理日志中的结构化内容。
 * 这里保留业务请求和模型返回正文，便于定位“发了什么、收到了什么”；同时对密钥、密码、Token
 * 以及过长的 base64 图片做脱敏，避免排查日志变成新的安全风险或超大文件。
 */
@Component
public class LogPayloadSanitizer {

    private static final int MAX_INLINE_VALUE_LENGTH = 200_000;
    private static final int MAX_BINARY_VALUE_PREVIEW = 120;
    private static final String MASKED = "***MASKED***";

    private final ObjectMapper objectMapper;

    public LogPayloadSanitizer(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    /**
     * 将任意对象转换成适合日志输出的 JSON 字符串。
     * 如果对象无法序列化，退化为普通字符串，保证日志链路本身不影响业务执行。
     */
    public String toLogJson(Object value) {
        try {
            return objectMapper.writeValueAsString(sanitize(value));
        } catch (JsonProcessingException exception) {
            return String.valueOf(value);
        }
    }

    /**
     * 请求/响应体通常已经是字符串，优先尝试按 JSON 解析后脱敏；非 JSON 文本则原样保留。
     */
    public String sanitizeText(String body) {
        if (!StringUtils.hasText(body)) {
            return "";
        }
        try {
            Object parsed = objectMapper.readValue(body, Object.class);
            return toLogJson(parsed);
        } catch (Exception ignored) {
            return trimLongText(body);
        }
    }

    @SuppressWarnings("unchecked")
    private Object sanitize(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> sanitized = new LinkedHashMap<>();
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                String key = String.valueOf(entry.getKey());
                Object rawValue = entry.getValue();
                sanitized.put(key, shouldMaskKey(key) ? MASKED : sanitize(rawValue));
            }
            return sanitized;
        }
        if (value instanceof List<?> list) {
            List<Object> sanitized = new ArrayList<>();
            for (Object item : list) {
                sanitized.add(sanitize(item));
            }
            return sanitized;
        }
        if (value instanceof String text) {
            return sanitizeString(text);
        }
        return value;
    }

    private boolean shouldMaskKey(String key) {
        String normalized = key.toLowerCase(Locale.ROOT);
        return normalized.contains("authorization")
                || normalized.contains("api-key")
                || normalized.contains("apikey")
                || normalized.contains("api_key")
                || normalized.contains("access_token")
                || normalized.contains("refresh_token")
                || normalized.contains("password")
                || normalized.contains("secret")
                || normalized.contains("jwt")
                || normalized.equals("token");
    }

    private String sanitizeString(String value) {
        if (!StringUtils.hasText(value)) {
            return value;
        }
        if (value.startsWith("Bearer ")) {
            return "Bearer " + MASKED;
        }
        if (value.startsWith("data:image/")) {
            return value.substring(0, Math.min(value.length(), MAX_BINARY_VALUE_PREVIEW))
                    + "...[image-data masked, length=" + value.length() + "]";
        }
        return trimLongText(value);
    }

    private String trimLongText(String value) {
        if (value == null || value.length() <= MAX_INLINE_VALUE_LENGTH) {
            return value;
        }
        return value.substring(0, MAX_INLINE_VALUE_LENGTH)
                + "...[truncated, length=" + value.length() + "]";
    }
}
