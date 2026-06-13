package com.mygpt.javabackend.rag.dto;

import java.util.Map;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 表示知识图谱中的单个节点，前端可直接转换为 AntV G6 节点。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class KnowledgeGraphNode {

    private String id;
    private String type;
    private String label;
    private Map<String, Object> data;
}
