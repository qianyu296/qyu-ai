package com.mygpt.javabackend.rag.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 表示更新检索基础配置请求。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class UpdateRetrievalConfigRequest {

    private RetrievalConfigResponse.ChunkConfig chunk;
    private String provider;
    private Integer topK;
    private Integer candidatePoolSize;
    private Double scoreThreshold;
    private RetrievalConfigResponse.QdrantConfig qdrant;
}
