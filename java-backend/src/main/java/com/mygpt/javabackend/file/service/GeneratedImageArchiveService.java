package com.mygpt.javabackend.file.service;

import java.net.URI;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import com.mygpt.javabackend.file.entity.FileRecord;
import com.mygpt.javabackend.file.repository.FileRecordRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/**
 * 将 MCP 图像工具返回的生成图 URL 记录为 file_record。
 * 这里不下载图片、不上传对象存储，只保存 URL；真正编辑复用时再临时读取 URL 转 base64。
 */
@Slf4j
@Service
public class GeneratedImageArchiveService {

    private final FileRecordRepository fileRecordRepository;

    public GeneratedImageArchiveService(FileRecordRepository fileRecordRepository) {
        this.fileRecordRepository = fileRecordRepository;
    }

    /**
     * 从流式 MCP 图像结果事件里提取图片 URL，并保存一个远程 URL 文件记录。
     * 归档失败不影响用户收到原始图像结果，只记录日志便于排查。
     */
    public FileRecord archiveFromMcpEvent(String userId, String chatId, String messageId, Map<String, Object> event) {
        if (!StringUtils.hasText(userId) || !StringUtils.hasText(chatId) || event == null) {
            return null;
        }
        if (!"mcp_tool_result".equals(stringValue(event.get("type"))) || !"image".equals(stringValue(event.get("category")))) {
            return null;
        }
        if (Boolean.TRUE.equals(event.get("failed")) || "error".equalsIgnoreCase(stringValue(event.get("status")))) {
            return null;
        }

        String sourceUrl = firstImageUrl(event.get("result"));
        if (!StringUtils.hasText(sourceUrl) || !isHttpUrl(sourceUrl)) {
            return null;
        }

        try {
            return archiveUrlOnly(userId, chatId, messageId, sourceUrl, event);
        } catch (Exception exception) {
            log.warn("生成图片 URL 归档失败: chatId={}, messageId={}, url={}, message={}",
                    chatId, messageId, sourceUrl, rootMessage(exception), exception);
            return null;
        }
    }

    private FileRecord archiveUrlOnly(String userId, String chatId, String messageId, String sourceUrl, Map<String, Object> event) {
        String contentType = guessContentType(sourceUrl);
        String filename = generatedFilename(sourceUrl, contentType);
        String fileId = "file_" + UUID.randomUUID().toString().replace("-", "");

        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("source", "generated_image");
        metadata.put("chat_id", chatId);
        metadata.put("message_id", messageId);
        metadata.put("source_url", sourceUrl);
        metadata.put("tool_name", event.get("tool_name"));
        metadata.put("task_ids", collectTaskIds(event.get("result")));

        long now = Instant.now().toEpochMilli();
        FileRecord fileRecord = FileRecord.builder()
                .id(fileId)
                .userId(userId)
                .filename(filename)
                .storageType("remote_url")
                .storagePath(sourceUrl)
                .contentType(contentType)
                .size(null)
                .metadataJson(metadata)
                .extractedText(null)
                .processStatus("completed")
                .processResultJson(Map.of("source_url", sourceUrl))
                .createdAt(now)
                .updatedAt(now)
                .deleted(false)
                .build();
        fileRecordRepository.insert(fileRecord);
        log.info("生成图片 URL 已归档: chatId={}, messageId={}, fileId={}, sourceUrl={}", chatId, messageId, fileId, sourceUrl);
        return fileRecord;
    }

    private String firstImageUrl(Object value) {
        List<String> urls = new ArrayList<>();
        collectImageUrls(value, urls);
        return urls.isEmpty() ? "" : urls.get(0);
    }

    private void collectImageUrls(Object value, List<String> urls) {
        if (value == null || urls.size() >= 8) {
            return;
        }
        if (value instanceof String text) {
            String trimmed = text.trim();
            if (isHttpUrl(trimmed)) {
                urls.add(trimmed);
            }
            return;
        }
        if (value instanceof List<?> list) {
            for (Object item : list) {
                collectImageUrls(item, urls);
            }
            return;
        }
        if (value instanceof Map<?, ?> map) {
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                String key = String.valueOf(entry.getKey()).toLowerCase(Locale.ROOT);
                if (key.contains("thumbnail") || "thumb".equals(key)) {
                    continue;
                }
                collectImageUrls(entry.getValue(), urls);
            }
        }
    }

    private boolean isHttpUrl(String value) {
        return value.startsWith("http://") || value.startsWith("https://");
    }

    private List<String> collectTaskIds(Object value) {
        List<String> ids = new ArrayList<>();
        collectTaskIds(value, ids);
        return ids;
    }

    private void collectTaskIds(Object value, List<String> ids) {
        if (value == null || ids.size() >= 8) {
            return;
        }
        if (value instanceof List<?> list) {
            for (Object item : list) {
                collectTaskIds(item, ids);
            }
            return;
        }
        if (value instanceof Map<?, ?> map) {
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                String key = String.valueOf(entry.getKey());
                Object item = entry.getValue();
                if (List.of("id", "task_id", "taskId", "job_id", "jobId", "request_id", "requestId").contains(key)
                        && item != null) {
                    String text = String.valueOf(item);
                    if (StringUtils.hasText(text) && !ids.contains(text)) {
                        ids.add(text);
                    }
                }
                collectTaskIds(item, ids);
            }
        }
    }

    private String generatedFilename(String sourceUrl, String contentType) {
        String path = "";
        try {
            path = URI.create(sourceUrl).getPath();
        } catch (Exception ignored) {
            // Fall through to generated name.
        }
        if (StringUtils.hasText(path)) {
            String name = path.substring(path.lastIndexOf('/') + 1);
            if (StringUtils.hasText(name) && name.contains(".")) {
                return name;
            }
        }
        return "generated-image." + extension(contentType);
    }

    private String guessContentType(String sourceUrl) {
        String lower = sourceUrl.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")) {
            return "image/jpeg";
        }
        if (lower.endsWith(".webp")) {
            return "image/webp";
        }
        if (lower.endsWith(".gif")) {
            return "image/gif";
        }
        return "image/png";
    }

    private String extension(String contentType) {
        return switch (contentType == null ? "" : contentType.toLowerCase(Locale.ROOT)) {
            case "image/jpeg" -> "jpg";
            case "image/webp" -> "webp";
            case "image/gif" -> "gif";
            default -> "png";
        };
    }

    private String stringValue(Object value) {
        return value == null ? "" : String.valueOf(value).trim();
    }

    private String rootMessage(Throwable throwable) {
        Throwable current = throwable;
        while (current.getCause() != null && current.getCause() != current) {
            current = current.getCause();
        }
        return StringUtils.hasText(current.getMessage()) ? current.getMessage() : current.getClass().getSimpleName();
    }
}
