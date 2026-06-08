package com.mygpt.javabackend.model.dto;

import java.util.List;
import java.util.Map;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 表示后台模型管理接口返回的完整模型对象。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ModelAdminResponse {

    private String id;
    private String baseModelId;
    private String name;
    private String provider;
    private String upstreamId;
    private Integer routeWeight;
    private String description;
    private String profileImageUrl;
    private Map<String, Object> meta;
    private Map<String, Object> params;
    private List<Object> accessGrants;
    private Boolean isActive;
    private Long createdAt;
    private Long updatedAt;
}
