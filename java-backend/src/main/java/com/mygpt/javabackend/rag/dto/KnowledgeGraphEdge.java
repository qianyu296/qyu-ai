package com.mygpt.javabackend.rag.dto;

import java.util.Map;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 表示知识图谱中的有向边，用于描述知识库、文件与分块之间的关系。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class KnowledgeGraphEdge {

    private String id;
    private String source;
    private String target;
    private String type;
    private String label;
    private Map<String, Object> data;
}
