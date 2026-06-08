package com.mygpt.javabackend.rag.dto;

import java.util.List;

import jakarta.validation.constraints.NotBlank;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 表示创建知识库请求。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class KnowledgeCreateRequest {

    @NotBlank(message = "name不能为空")
    private String name;

    private String description;

    private List<Object> accessGrants;
}
