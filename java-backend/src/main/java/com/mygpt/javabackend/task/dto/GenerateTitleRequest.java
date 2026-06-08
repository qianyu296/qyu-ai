package com.mygpt.javabackend.task.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 表示标题生成请求。
 * 第一阶段兼容前端传入 model、messages、chat_id 这三个核心字段。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class GenerateTitleRequest {

    @NotBlank(message = "model不能为空")
    private String model;

    /**
     * 前端当前通常传消息数组，但第一阶段这里保留 Object，
     * 方便兼容后续可能出现的字符串化消息或其他结构。
     */
    private Object messages;

    private String chatId;
}
