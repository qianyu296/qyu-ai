package com.mygpt.javabackend.chat.entity;

import java.util.List;
import java.util.Map;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 对应 chat_session 表的实体。
 * 第一阶段以 chatSnapshotJson 作为主存储结构，其他 JSON 字段作为冗余索引信息保留。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ChatSession {

    private String id;
    private String userId;
    private String title;
    private String folderId;
    private String shareId;
    private Boolean pinned;
    private Boolean archived;
    private List<Object> modelsJson;
    private Map<String, Object> paramsJson;
    private Map<String, Object> chatSnapshotJson;
    private List<Object> tagsJson;
    private List<Object> filesJson;
    private String systemPrompt;
    private Long createdAt;
    private Long updatedAt;
    private Boolean deleted;
}
