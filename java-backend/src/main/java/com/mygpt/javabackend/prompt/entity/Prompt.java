package com.mygpt.javabackend.prompt.entity;

import java.util.List;
import java.util.Map;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 表示最小可用 Prompt 实体。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class Prompt {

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
