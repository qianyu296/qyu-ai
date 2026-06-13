package com.mygpt.javabackend.auth.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

/**
 * 修改当前登录用户密码的请求体。
 */
@Data
public class UpdatePasswordRequest {

    @NotBlank(message = "不能为空")
    private String password;

    @NotBlank(message = "不能为空")
    private String newPassword;
}
