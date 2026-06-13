package com.mygpt.javabackend.chat.dto;

import java.util.List;
import java.util.Map;

import jakarta.validation.constraints.NotBlank;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 查询当前会话后端上下文窗口占用情况。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ChatContextStatusRequest {

    @NotBlank(message = "model不能为空")
    private String model;

    private String chatId;
    private Map<String, Object> params;
    private List<Map<String, Object>> messages;
    private String id;
    private String parentId;
    private Map<String, Object> userMessage;
}
