package com.mygpt.javabackend.rag.entity;

import java.util.Map;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 表示 sparse index 的 posting 记录。
 * 查询时会联表带回 chunk 内容和 metadata，避免再次扫描完整 chunk 表。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class RagSparsePosting {

    private String knowledgeId;
    private String termText;
    private String chunkId;
    private Integer termFrequency;
    private Integer documentLength;
    private String fileId;
    private Integer chunkNo;
    private String contentText;
    private String embeddingRef;
    private Map<String, Object> metaJson;
    private Long createdAt;
}
