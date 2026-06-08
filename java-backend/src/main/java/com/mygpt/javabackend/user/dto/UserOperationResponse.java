package com.mygpt.javabackend.user.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 表示用户模块中的简单成功响应。
 * 按 API 文档直接返回 success 字段，避免前端再拆统一包装结构。
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class UserOperationResponse {

    private boolean success;

    public static UserOperationResponse success() {
        return new UserOperationResponse(true);
    }
}
