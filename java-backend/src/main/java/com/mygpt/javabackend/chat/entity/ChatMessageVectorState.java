package com.mygpt.javabackend.chat.entity;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 记录会话消息向量索引的派生状态，完整消息仍以 chat_message 为准。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ChatMessageVectorState {

    private String id;
    private String chatId;
    private String userId;
    private String messageId;
    private String embeddingRef;
    private String contentHash;
    private String embeddingModel;
    private String vectorStatus;
    private Integer vectorDimension;
    private String qdrantCollection;
    private Integer retryCount;
    private String lastError;
    private Long indexedAt;
    private Long createdAt;
    private Long updatedAt;
}
