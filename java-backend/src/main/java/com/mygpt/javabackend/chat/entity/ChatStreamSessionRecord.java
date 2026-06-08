package com.mygpt.javabackend.chat.entity;

import java.util.Map;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 持久化一次聊天流式响应的恢复状态。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ChatStreamSessionRecord {

    private String id;
    private String userId;
    private String chatId;
    private String assistantMessageId;
    private Map<String, Object> requestJson;
    private String status;
    private String selectedModel;
    private String currentUpstreamId;
    private String partialContent;
    private Integer lastSeq;
    private Integer attemptCount;
    private String errorType;
    private String errorMessage;
    private Long createdAt;
    private Long updatedAt;
    private Long expiresAt;
}
