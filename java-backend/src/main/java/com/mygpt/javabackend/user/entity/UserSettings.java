package com.mygpt.javabackend.user.entity;

import java.util.Map;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 对应 user_settings 表的实体。
 * settingsJson 直接保存整包用户偏好，避免第一阶段拆分出大量低价值字段。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class UserSettings {

    private String id;
    private String userId;
    private Map<String, Object> settingsJson;
    private Long createdAt;
    private Long updatedAt;
}
