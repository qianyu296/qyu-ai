package com.mygpt.javabackend.membership.dto;

import java.util.Map;

import lombok.Data;

/**
 * 表示后台调整用户会员的请求。
 */
@Data
public class MembershipUserUpdateRequest {

    private String planCode;
    private String status;
    private Long startsAt;
    private Long expiresAt;
    private Map<String, Object> benefitOverrides;
    private String reason;
}
