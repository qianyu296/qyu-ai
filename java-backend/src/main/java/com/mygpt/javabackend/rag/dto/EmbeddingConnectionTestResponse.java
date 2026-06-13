package com.mygpt.javabackend.rag.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 表示 Embedding 连通性测试结果。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class EmbeddingConnectionTestResponse {

    private Boolean success;
    private String message;
    private String sourceType;
    private String resolvedBaseUrl;
    private String upstreamId;
    private String upstreamName;
    private String model;
    private Integer vectorDimension;
}
