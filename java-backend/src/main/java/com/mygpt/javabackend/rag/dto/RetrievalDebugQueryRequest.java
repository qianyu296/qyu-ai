package com.mygpt.javabackend.rag.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 表示知识库检索调试请求。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class RetrievalDebugQueryRequest {

    @NotBlank(message = "knowledge_id不能为空")
    private String knowledgeId;

    @NotBlank(message = "query不能为空")
    private String query;

    private Integer k;
}
