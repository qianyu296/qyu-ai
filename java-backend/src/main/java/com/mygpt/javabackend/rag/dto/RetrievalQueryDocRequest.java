package com.mygpt.javabackend.rag.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 表示单知识库检索请求。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class RetrievalQueryDocRequest {

    @NotBlank(message = "collection_name不能为空")
    private String collectionName;

    @NotBlank(message = "query不能为空")
    private String query;

    private Integer k;
}
