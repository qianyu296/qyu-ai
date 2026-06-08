package com.mygpt.javabackend.model.dto;

import java.util.Map;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 表示 `/api/models` 返回的单个模型对象。
 * 字段结构尽量对齐前端现有读取方式。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ModelItemResponse {

    private String id;
    private String name;
    private String ownedBy;
    private Boolean external;
    private String connectionType;
    private String baseModelId;
    /**
     * 模型绑定的上游供应商唯一 ID。前端发起聊天时把该值放回 params.upstream_id，
     * 后端即可用它查找真实 Base URL 和 API Key，而不是依赖供应商名称猜测。
     */
    private String upstreamId;
    private MetaInfo meta;
    private Map<String, Object> params;
    private Boolean isActive;
    private ModelInfo info;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ModelInfo {

        private String baseModelId;
        private String upstreamId;
        private String userId;
        private MetaInfo meta;
        private Map<String, Object> params;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class MetaInfo {

        private String description;
        private String profileImageUrl;
        private Map<String, Object> capabilities;
    }
}
