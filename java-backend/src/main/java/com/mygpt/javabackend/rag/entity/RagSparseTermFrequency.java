package com.mygpt.javabackend.rag.entity;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 表示查询 term 在 sparse index 中覆盖的文档数。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class RagSparseTermFrequency {

    private String termText;
    private Integer documentFrequency;
}
