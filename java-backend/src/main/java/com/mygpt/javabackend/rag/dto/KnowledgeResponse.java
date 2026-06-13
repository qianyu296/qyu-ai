package com.mygpt.javabackend.rag.dto;

import java.util.List;
import java.util.Map;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 表示知识库详情或列表项返回体。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class KnowledgeResponse {

    private String id;
    private String name;
    private String description;
    private List<Object> accessGrants;
    private Map<String, Object> data;
    private Long createdAt;
    private Long updatedAt;
}
