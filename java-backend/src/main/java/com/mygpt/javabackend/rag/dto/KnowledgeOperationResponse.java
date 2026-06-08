package com.mygpt.javabackend.rag.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 表示知识库简单操作返回体。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class KnowledgeOperationResponse {

    private boolean success;

    public static KnowledgeOperationResponse success() {
        return KnowledgeOperationResponse.builder().success(true).build();
    }
}
