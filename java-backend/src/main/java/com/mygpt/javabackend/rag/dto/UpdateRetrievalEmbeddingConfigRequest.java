package com.mygpt.javabackend.rag.dto;

import java.util.Map;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 表示更新 Embedding 配置请求。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class UpdateRetrievalEmbeddingConfigRequest {

    private String embeddingEngine;
    private String embeddingModel;
    private Map<String, Object> openaiConfig;
    private Boolean enabled;
}
