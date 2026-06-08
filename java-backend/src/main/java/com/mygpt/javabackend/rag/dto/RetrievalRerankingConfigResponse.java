package com.mygpt.javabackend.rag.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 表示重排配置返回体。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class RetrievalRerankingConfigResponse {

    private String rerankingModel;
}
