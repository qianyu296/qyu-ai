package com.mygpt.javabackend.rag.entity;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 表示 sparse index 的文档级统计。
 * 每个 chunk 对应一条记录，用于 BM25 的 document length 和候选过滤。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class RagSparseDocument {

    private String chunkId;
    private String knowledgeId;
    private String fileId;
    private Integer chunkNo;
    private Integer documentLength;
    private Long createdAt;
    private Long updatedAt;
}
