package com.mygpt.javabackend.model.dto;

import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonAlias;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 表示模型创建请求。
 * 字段命名与 API 文档保持一致，供第二阶段后台模型管理接口直接使用。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class CreateModelRequest {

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
