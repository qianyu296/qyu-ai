package com.mygpt.javabackend.auth.entity;

import java.util.Map;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 表示认证模块使用的用户实体，对应 sys_user 表的核心登录字段。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AuthUser {

    private String id;
    private String email;
    private String passwordHash;
    private String name;
    private String role;
    private String status;
    private String profileImageUrl;
    private String timezone;
    private Map<String, Object> permissionsJson;
    private Long lastLoginAt;
    private Long createdAt;
    private Long updatedAt;
    private Boolean deleted;
}
