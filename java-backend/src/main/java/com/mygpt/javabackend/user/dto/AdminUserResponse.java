package com.mygpt.javabackend.user.dto;

import java.util.Map;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 表示后台用户详情对象。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AdminUserResponse {

    private String id;
    private String name;
    private String email;
    private String role;
    private String status;
    private String timezone;
    private String profileImageUrl;
    private Map<String, Object> permissions;
    private Long lastLoginAt;
    private Long createdAt;
    private Long updatedAt;
}
