package com.mygpt.javabackend.user.dto;

import java.util.Map;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 表示管理员创建用户的请求体。
 * 创建阶段要求至少提供基础登录身份，其他字段允许按后台实际运营需要补充。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AdminUserCreateRequest {

    @NotBlank(message = "用户名不能为空")
    private String name;

    @NotBlank(message = "邮箱不能为空")
    @Email(message = "邮箱格式错误")
    private String email;

    @NotBlank(message = "密码不能为空")
    private String password;

    private String role;
    private String status;
    private String timezone;
    private String profileImageUrl;
    private Map<String, Object> permissions;
}
