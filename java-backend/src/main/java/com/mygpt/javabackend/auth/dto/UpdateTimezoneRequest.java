package com.mygpt.javabackend.auth.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

/**
 * 更新当前用户时区的请求体。
 */
@Data
public class UpdateTimezoneRequest {

    @NotBlank(message = "不能为空")
    private String timezone;
}
