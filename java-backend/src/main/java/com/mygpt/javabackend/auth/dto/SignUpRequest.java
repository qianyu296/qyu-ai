package com.mygpt.javabackend.auth.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;

/**
 * 注册请求体，当前阶段支持昵称、邮箱、密码和头像地址。
 */
@Data
public class SignUpRequest {

    @NotBlank(message = "不能为空")
    private String name;

    @NotBlank(message = "不能为空")
    @Email(message = "格式错误")
    private String email;

    @NotBlank(message = "不能为空")
    private String password;

    @NotBlank(message = "邮箱验证码不能为空")
    private String verificationCode;

    private String profileImageUrl;
}
