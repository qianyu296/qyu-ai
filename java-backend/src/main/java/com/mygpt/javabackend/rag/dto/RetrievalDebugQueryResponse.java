package com.mygpt.javabackend.rag.dto;

import java.util.List;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 表示知识库检索调试响应。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class RetrievalDebugQueryResponse {

    private String knowledgeId;
    private String query;
    private Integer requestedK;
    private Integer resultCount;
    private List<RetrievalQueryResultItemResponse> items;
}
