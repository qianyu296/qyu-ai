package com.mygpt.javabackend.user.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 表示后台用户列表项。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AdminUserListItemResponse {

    private String id;
    private String name;
    private String email;
    private String role;
    private String status;
    private Long lastLoginAt;
    private Long createdAt;
    private Long updatedAt;
}
