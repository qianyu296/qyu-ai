package com.mygpt.javabackend.rag.entity;

import java.util.Map;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 表示 rag_document_chunk 表中的文档分片记录。
 * 第二阶段先把文本分片和命中元数据稳定落库，后续再在此基础上接真正的向量索引。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class RagDocumentChunk {

    private String id;
    private String knowledgeId;
    private String fileId;
    private Integer chunkNo;
    private String contentText;
    private String embeddingRef;
    private Map<String, Object> metaJson;
    private Long createdAt;
}
