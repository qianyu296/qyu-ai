package com.mygpt.javabackend.rag.dto;

import java.util.List;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 知识库图谱返回体，第一版以知识库、文件和文本分块为主要节点。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class KnowledgeGraphResponse {

    private String knowledgeId;
    private List<KnowledgeGraphNode> nodes;
    private List<KnowledgeGraphEdge> edges;
}
