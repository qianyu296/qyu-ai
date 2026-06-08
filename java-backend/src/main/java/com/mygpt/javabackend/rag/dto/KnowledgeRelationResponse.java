package com.mygpt.javabackend.rag.dto;

import java.util.Map;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 知识图谱人工关系的返回体。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class KnowledgeRelationResponse {

    private String id;
    private String knowledgeId;
    private String sourceNodeId;
    private String targetNodeId;
    private String relationType;
    private String label;
    private String description;
    private Map<String, Object> data;
    private Long createdAt;
    private Long updatedAt;
}
