package com.mygpt.javabackend.model.entity;

import java.util.List;
import java.util.Map;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 对应 model_config 表的实体。
 * 第一阶段主要用于读取可展示的模型配置和头像地址。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ModelConfig {

    private String id;
    private String baseModelId;
    private String name;
    private String provider;
    private String description;
    private String profileImageUrl;
    private Map<String, Object> metaJson;
    private Map<String, Object> paramsJson;
    private List<Object> accessGrantsJson;
    private Boolean isActive;
    private Boolean isDeleted;
    private Long createdAt;
    private Long updatedAt;
}
