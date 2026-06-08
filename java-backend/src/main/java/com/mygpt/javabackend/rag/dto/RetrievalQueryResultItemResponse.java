package com.mygpt.javabackend.rag.dto;

import java.util.Map;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 表示检索命中结果项。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class RetrievalQueryResultItemResponse {

    private String content;
    private Double score;
    private Map<String, Object> metadata;
}
