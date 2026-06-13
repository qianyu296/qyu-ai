package com.mygpt.javabackend.model.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 表示后台模型列表中的简要对象。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ModelAdminListItemResponse {

    private String id;
    private String name;
    private String baseModelId;
    private String provider;
    private String upstreamId;
    private Integer routeWeight;
    private Boolean isActive;
    private Long updatedAt;
    private Long createdAt;
}
