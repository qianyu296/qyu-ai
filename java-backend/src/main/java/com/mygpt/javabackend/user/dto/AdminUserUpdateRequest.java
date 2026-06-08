package com.mygpt.javabackend.user.dto;

import java.util.Map;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 表示后台更新用户资料请求。
 * 第二阶段先允许管理员维护基础身份信息、密码和权限快照。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AdminUserUpdateRequest {

    private String profileImageUrl;
    private String role;
    private String email;
    private String name;
    private String password;
    private String timezone;
    private String status;
    private Map<String, Object> permissions;
}
