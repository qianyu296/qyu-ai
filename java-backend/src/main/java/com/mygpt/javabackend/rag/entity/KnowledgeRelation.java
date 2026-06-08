package com.mygpt.javabackend.rag.entity;

import java.util.Map;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 表示知识图谱中的人工维护关系。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class KnowledgeRelation {

    private String id;
    private String knowledgeId;
    private String sourceNodeId;
    private String targetNodeId;
    private String relationType;
    private String label;
    private String description;
    private Map<String, Object> dataJson;
    private Long createdAt;
    private Long updatedAt;
    private Boolean deleted;
}
