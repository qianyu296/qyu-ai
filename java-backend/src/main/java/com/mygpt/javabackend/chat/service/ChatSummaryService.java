package com.mygpt.javabackend.chat.service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.mygpt.javabackend.model.service.ChatModelClientFactory;
import com.mygpt.javabackend.system.service.AdminConfigService;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/**
 * 负责生成会话历史摘要。
 * 优先使用管理员指定的压缩模型；若未启用或调用失败，则回退到本地规则摘要。
 */
@Service
public class ChatSummaryService {

    private final ChatModelClientFactory chatModelClientFactory;
    private final AdminConfigService adminConfigService;

    public ChatSummaryService(
            ChatModelClientFactory chatModelClientFactory,
            AdminConfigService adminConfigService
    ) {
        this.chatModelClientFactory = chatModelClientFactory;
        this.adminConfigService = adminConfigService;
    }

    public String summarizeDroppedMessages(List<Map<String, Object>> droppedMessages, String fallbackSummary) {
        return summarizeDroppedMessages("", droppedMessages, fallbackSummary);
    }

    public String summarizeDroppedMessages(
            String existingSummary,
            List<Map<String, Object>> droppedMessages,
            String fallbackSummary
    ) {
        if (droppedMessages == null || droppedMessages.isEmpty()) {
            return StringUtils.hasText(existingSummary) ? existingSummary.trim() : "";
        }

        if (!adminConfigService.isContextSummaryCompressionEnabled()) {
            return fallbackSummary;
        }

        String compressionModel = adminConfigService.getContextSummaryCompressionModel();
        if (!StringUtils.hasText(compressionModel)) {
            return fallbackSummary;
        }

        String transcript = buildTranscript(existingSummary, droppedMessages);
        if (!StringUtils.hasText(transcript)) {
            return fallbackSummary;
        }

        List<Map<String, Object>> promptMessages = new ArrayList<>();
        promptMessages.add(message("system",
                "You are a context compression assistant. Merge prior summary and newly dropped conversation turns into one concise summary for future continuation. "
                        + "Keep decisions, requirements, constraints, user preferences, unresolved questions, and important facts. "
                        + "Do not invent content. Remove duplication. Keep the output compact and directly reusable as system context."
        ));
        promptMessages.add(message("user", transcript));

        try {
            Map<String, Object> params = Map.of("temperature", 0.2, "max_tokens", 400);
            String content = chatModelClientFactory.currentTextClient(compressionModel, promptMessages, params).generateText(
                    compressionModel,
                    promptMessages,
                    params,
                    fallbackSummary
            );
            return StringUtils.hasText(content) ? content.trim() : fallbackSummary;
        } catch (Exception exception) {
            return fallbackSummary;
        }
    }

    private String buildTranscript(String existingSummary, List<Map<String, Object>> droppedMessages) {
        StringBuilder builder = new StringBuilder();
        if (StringUtils.hasText(existingSummary)) {
            builder.append("Existing summary:\n")
                    .append(existingSummary.trim())
                    .append("\n\n");
        }
        builder.append("New conversation turns to merge:\n");
        for (Map<String, Object> droppedMessage : droppedMessages) {
            String role = String.valueOf(droppedMessage.getOrDefault("role", "unknown"));
            String content = String.valueOf(droppedMessage.getOrDefault("content", "")).trim();
            if (!StringUtils.hasText(content)) {
                continue;
            }
            builder.append("[").append(role).append("] ").append(content).append("\n");
        }
        return builder.toString().trim();
    }

    private Map<String, Object> message(String role, String content) {
        Map<String, Object> message = new LinkedHashMap<>();
        message.put("role", role);
        message.put("content", content);
        return message;
    }
}
