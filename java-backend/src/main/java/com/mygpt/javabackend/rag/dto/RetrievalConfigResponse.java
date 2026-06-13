package com.mygpt.javabackend.rag.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 表示检索基础配置返回体。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class RetrievalConfigResponse {

    private ChunkConfig chunk;
    private String provider;
    private Integer topK;
    private Integer candidatePoolSize;
    private Double scoreThreshold;
    private QdrantConfig qdrant;

    /**
     * 表示文档切片配置。
     */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ChunkConfig {

        private Integer chunkSize;
        private Integer chunkOverlap;
    }

    /**
     * 表示 Qdrant 向量存储配置。
     */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class QdrantConfig {

        private String url;
        private String apiKey;
        private String collectionName;
    }
}
