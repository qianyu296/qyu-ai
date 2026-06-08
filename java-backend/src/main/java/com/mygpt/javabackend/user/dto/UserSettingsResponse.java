package com.mygpt.javabackend.user.dto;

import java.util.LinkedHashMap;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonAnyGetter;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 表示用户设置响应体。
 * 这里使用动态字段展开，便于直接兼容前端当前使用的 settings JSON 结构。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class UserSettingsResponse {

    @Builder.Default
    private Map<String, Object> settings = new LinkedHashMap<>();

    /**
     * 将 settings 中的顶层字段直接展开到响应 JSON，避免前端额外再取一层 data 或 settings。
     */
    @JsonAnyGetter
    public Map<String, Object> json() {
        return settings;
    }
}
