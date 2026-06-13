package com.mygpt.javabackend.openai.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 表示 OpenAI 网关连接校验结果。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class OpenAiVerifyResponse {

    private boolean success;
}
