package com.mygpt.javabackend.rag.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 表示多知识库检索请求。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class RetrievalQueryCollectionRequest {

    @NotBlank(message = "collection_names不能为空")
    private String collectionNames;

    @NotBlank(message = "query不能为空")
    private String query;

    private Integer k;
}
