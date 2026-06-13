package com.mygpt.javabackend.openai.dto;

import java.util.Map;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 表示 OpenAI 网关连接校验请求。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class OpenAiVerifyRequest {

    private String url;
    private String key;
    private Map<String, Object> config;
}
