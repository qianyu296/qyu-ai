package com.mygpt.javabackend.rag.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 表示更新重排配置请求。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class UpdateRetrievalRerankingConfigRequest {

    private String provider;
    private String rerankingModel;
    private String baseUrl;
    private String apiKey;
}
