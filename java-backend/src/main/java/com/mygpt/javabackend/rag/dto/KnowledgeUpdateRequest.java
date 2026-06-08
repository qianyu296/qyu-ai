package com.mygpt.javabackend.rag.dto;

import java.util.List;
import java.util.Map;

import jakarta.validation.constraints.NotBlank;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 表示更新知识库请求。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class KnowledgeUpdateRequest {

    @NotBlank(message = "name不能为空")
    private String name;

    private String description;

    private Map<String, Object> data;

    private List<Object> accessGrants;
}
