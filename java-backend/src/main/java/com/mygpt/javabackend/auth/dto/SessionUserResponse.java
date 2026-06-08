package com.mygpt.javabackend.auth.dto;

import java.util.Map;

import lombok.Builder;
import lombok.Data;

/**
 * 表示前端登录后需要的当前用户信息和 token 载荷。
 */
@Data
@Builder
public class SessionUserResponse {

    private String token;
    private String tokenType;
    private String id;
    private String name;
    private String email;
    private String role;
    private Map<String, Object> permissions;
    private String profileImageUrl;
}
