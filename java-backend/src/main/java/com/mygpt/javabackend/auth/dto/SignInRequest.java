package com.mygpt.javabackend.auth.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;

/**
 * 登录请求体，使用邮箱和密码完成认证。
 */
@Data
public class SignInRequest {

    @NotBlank(message = "不能为空")
    @Email(message = "格式错误")
    private String email;

    @NotBlank(message = "不能为空")
    private String password;
}
