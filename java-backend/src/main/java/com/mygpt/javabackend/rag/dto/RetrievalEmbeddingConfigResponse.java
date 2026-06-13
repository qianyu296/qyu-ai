package com.mygpt.javabackend.rag.dto;

import java.util.Map;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 表示 Embedding 配置返回体。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class RetrievalEmbeddingConfigResponse {

    private String embeddingEngine;
    private String embeddingModel;
    private Map<String, Object> openaiConfig;
    private Boolean enabled;
}
