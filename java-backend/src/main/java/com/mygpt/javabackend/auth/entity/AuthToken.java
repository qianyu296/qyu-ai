package com.mygpt.javabackend.auth.entity;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 表示认证令牌记录，当前主要用于 API Key 管理。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AuthToken {

    private String id;
    private String userId;
    private String tokenType;
    private String tokenValue;
    private Long expiresAt;
    private Long createdAt;
    private Boolean revoked;
}
