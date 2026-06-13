package com.mygpt.javabackend.rag.dto;

import java.util.Map;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 统一表示当前 RAG 运行时配置。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class RagRuntimeConfig {

    private String provider;
    private Integer chunkSize;
    private Integer chunkOverlap;
    private Integer topK;
    private Integer candidatePoolSize;
    private Double scoreThreshold;
    private String collectionName;
    private String embeddingEngine;
    private String embeddingModel;
    private Map<String, Object> openaiConfig;
    private String qdrantUrl;
    private String qdrantApiKey;
    private Boolean enabled;
    private String rerankingProvider;
    private String rerankingModel;
    private String rerankingBaseUrl;
    private String rerankingApiKey;
}
