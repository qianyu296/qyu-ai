package com.mygpt.javabackend.chat.entity;

import java.util.Map;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 对应 chat_message 表，用于会话消息分页加载。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ChatMessageRecord {

    private String id;
    private String chatId;
    private String userId;
    private String messageId;
    private String parentId;
    private String role;
    private String content;
    private String model;
    private String modelName;
    private Long messageTs;
    private Boolean done;
    private Integer depth;
    private Map<String, Object> rawJson;
    private Long createdAt;
    private Long updatedAt;
}
