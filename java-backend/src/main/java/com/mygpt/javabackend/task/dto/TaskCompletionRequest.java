package com.mygpt.javabackend.task.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 表示第二阶段扩展任务生成请求。
 * 结构与 title/follow_ups/tags 的请求保持一致，便于后续统一复用。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class TaskCompletionRequest {

    @NotBlank(message = "model不能为空")
    private String model;

    private Object messages;

    private String chatId;
}
