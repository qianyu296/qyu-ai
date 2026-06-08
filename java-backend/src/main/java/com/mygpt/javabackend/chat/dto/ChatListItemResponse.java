package com.mygpt.javabackend.chat.dto;

import java.util.List;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 表示侧边栏会话列表中的单个会话项。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ChatListItemResponse {

    private String id;
    private String title;
    private String userId;
    private Long updatedAt;
    private Long createdAt;
    private Boolean archived;
    private Boolean pinned;
    private String shareId;
    private String folderId;
    private List<Object> models;
    private List<Object> tags;
}
