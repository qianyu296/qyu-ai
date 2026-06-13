package com.mygpt.javabackend.model.dto;

import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonAlias;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 表示模型更新请求。
 * 第二阶段先按整对象更新处理，避免前后端字段同步时出现局部丢失。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class UpdateModelRequest {

    private String id;
    @JsonAlias({"base_model_id"})
    private String baseModelId;
    private String name;
    private String provider;
    @JsonAlias({"upstream_id"})
    private String upstreamId;
    private String description;
    @JsonAlias({"profile_image_url"})
    private String profileImageUrl;
    private Map<String, Object> meta;
    private Map<String, Object> params;
    @JsonAlias({"access_grants"})
    private List<Object> accessGrants;
    @JsonAlias({"is_active"})
    private Boolean isActive;
}
