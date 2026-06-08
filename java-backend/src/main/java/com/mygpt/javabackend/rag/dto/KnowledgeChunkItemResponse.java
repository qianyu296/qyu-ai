package com.mygpt.javabackend.rag.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 表示知识库分块预览项。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class KnowledgeChunkItemResponse {

    private String chunkId;
    private String knowledgeId;
    private String fileId;
    private String filename;
    private Integer chunkNo;
    private String embeddingRef;
    private Integer charCount;
    private String contentPreview;
    private String contentText;
}
