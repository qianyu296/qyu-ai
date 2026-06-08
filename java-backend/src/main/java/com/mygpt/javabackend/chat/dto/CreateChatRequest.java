package com.mygpt.javabackend.chat.dto;

import java.util.Map;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 表示新建会话请求。
 * 按 API 文档直接接收前端传来的完整 chat 对象和 folder_id。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class CreateChatRequest {

    private Map<String, Object> chat;
    private String folderId;
}
