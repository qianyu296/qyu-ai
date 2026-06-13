package com.mygpt.javabackend.prompt.dto;

import java.util.List;
import java.util.Map;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 表示返回给前端的 Prompt 数据。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PromptResponse {

    private String id;

    private String command;

    private String userId;

    private String name;

    private String content;

    private Map<String, Object> data;

    private Map<String, Object> meta;

    private List<Object> accessGrants;

    private String versionId;

    private Boolean isActive;

    private Long createdAt;

    private Long updatedAt;
}
