package com.mygpt.javabackend.chat.dto;

import java.util.Map;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 表示单个会话详情或新建/保存会话后的返回对象。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ChatResponse {

    private String id;
    private String title;
    private String userId;
    private String folderId;
    private String shareId;
    private Boolean archived;
    private Boolean pinned;
    private Long createdAt;
    private Long updatedAt;
    private Map<String, Object> chat;
}
