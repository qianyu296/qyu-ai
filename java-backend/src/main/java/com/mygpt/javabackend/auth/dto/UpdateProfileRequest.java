package com.mygpt.javabackend.auth.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

/**
 * 更新当前用户个人资料的请求体，当前阶段仅开放昵称和头像地址。
 */
@Data
public class UpdateProfileRequest {

    @NotBlank(message = "不能为空")
    private String name;

    private String profileImageUrl;
}
