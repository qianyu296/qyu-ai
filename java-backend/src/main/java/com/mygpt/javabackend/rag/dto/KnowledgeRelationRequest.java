package com.mygpt.javabackend.rag.dto;

import java.util.Map;

import jakarta.validation.constraints.NotBlank;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 创建知识图谱人工关系的请求体。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class KnowledgeRelationRequest {

    @NotBlank(message = "source_node_id不能为空")
    private String sourceNodeId;

    @NotBlank(message = "target_node_id不能为空")
    private String targetNodeId;

    private String relationType;
    private String label;
    private String description;
    private Map<String, Object> data;
}
