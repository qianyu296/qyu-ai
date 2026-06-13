package com.mygpt.javabackend.rag.entity;

import java.util.List;
import java.util.Map;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 表示 knowledge_base 表中的知识库主记录。
 * 第二阶段先把知识库作为文件组织容器落地，后续再继续叠加索引、检索和权限增强能力。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class KnowledgeBase {

    private String id;
    private String userId;
    private String name;
    private String description;
    private List<Object> accessGrantsJson;
    private Map<String, Object> dataJson;
    private Long createdAt;
    private Long updatedAt;
    private Boolean deleted;
}
