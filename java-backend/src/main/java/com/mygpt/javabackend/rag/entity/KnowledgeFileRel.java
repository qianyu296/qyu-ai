package com.mygpt.javabackend.rag.entity;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 表示 knowledge_file_rel 表中的知识库与文件关联记录。
 * 第二阶段先用这张表维护“某文件是否已加入某知识库”和当前索引状态。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class KnowledgeFileRel {

    private String id;
    private String knowledgeId;
    private String fileId;
    private String status;
    private Long createdAt;
    private Long updatedAt;
}
