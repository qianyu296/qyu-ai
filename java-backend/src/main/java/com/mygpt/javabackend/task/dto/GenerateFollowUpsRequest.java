package com.mygpt.javabackend.task.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 表示追问建议生成请求。
 * 第一阶段兼容 messages 传数组或字符串两种形态。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class GenerateFollowUpsRequest {

    @NotBlank(message = "model不能为空")
    private String model;

    private Object messages;

    private String chatId;
}
