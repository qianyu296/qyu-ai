package com.mygpt.javabackend.rag.entity;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 表示某批知识库的 sparse document 统计，用于 BM25 归一化。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class RagSparseDocumentStats {

    private Integer documentCount;
    private Double averageDocumentLength;
}
