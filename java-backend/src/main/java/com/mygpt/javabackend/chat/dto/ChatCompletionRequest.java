package com.mygpt.javabackend.chat.dto;

import java.util.List;
import java.util.Map;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 表示聊天补全请求。
 * 第一阶段先接住前端已经明确会传的核心字段，其余字段保留为兼容占位。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ChatCompletionRequest {

    private Boolean stream;

    @NotBlank(message = "model不能为空")
    private String model;

    @NotEmpty(message = "messages不能为空")
    private List<Map<String, Object>> messages;

    private Map<String, Object> params;
    private List<Object> files;
    private List<String> filterIds;
    private List<String> toolIds;
    private List<String> skillIds;
    private Boolean webSearchEnabled;
    private String chatId;
    private String sessionId;
    private String folderId;
    private String id;
    private Map<String, String> messageIds;
    private String parentId;
    private Map<String, Object> userMessage;
    private Map<String, Object> backgroundTasks;
    private Map<String, Object> streamOptions;
    private Map<String, Object> variables;
    private Object modelItem;
}
