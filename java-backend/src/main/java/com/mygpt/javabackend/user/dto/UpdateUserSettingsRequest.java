package com.mygpt.javabackend.user.dto;

import java.util.LinkedHashMap;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import lombok.Data;

/**
 * 接收前端提交的用户设置更新内容。
 * 由于设置项会持续演进，这里按动态 JSON 结构收集顶层字段，避免第一阶段把 DTO 写死。
 */
@Data
public class UpdateUserSettingsRequest {

    private final Map<String, Object> settings = new LinkedHashMap<>();

    /**
     * 将请求 JSON 中的任意顶层字段收集到 settings 中，供服务层做递归合并。
     */
    @JsonAnySetter
    public void put(String key, Object value) {
        settings.put(key, value);
    }
}
