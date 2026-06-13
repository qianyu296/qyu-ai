package com.mygpt.javabackend.chat.dto;

import java.util.List;
import java.util.Map;

import jakarta.validation.constraints.NotBlank;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 表示聊天完成后的收尾请求。
 * 第一阶段主要用于让前端调用链路闭合，复杂任务调度后续再补。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ChatCompletedRequest {

    @NotBlank(message = "model不能为空")
    private String model;

    private List<Map<String, Object>> messages;
    private String chatId;
    private String sessionId;
    private String id;
    private List<String> filterIds;
    private Object modelItem;
}
