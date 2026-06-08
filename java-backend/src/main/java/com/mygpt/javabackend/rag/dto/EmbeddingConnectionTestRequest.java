package com.mygpt.javabackend.rag.dto;

import java.util.Map;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 表示 Embedding 连通性测试请求。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class EmbeddingConnectionTestRequest {

    private String embeddingEngine;
    private String embeddingModel;
    private Map<String, Object> openaiConfig;
    private Boolean enabled;
    private String sampleText;
}
