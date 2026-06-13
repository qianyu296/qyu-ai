package com.mygpt.javabackend.membership.dto;

import java.util.Map;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 表示会员审计日志响应。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MembershipAuditLogResponse {

    private String id;
    private String actorUserId;
    private String actorEmail;
    private String action;
    private String targetType;
    private String targetId;
    private Map<String, Object> before;
    private Map<String, Object> after;
    private String reason;
    private String ipAddress;
    private String userAgent;
    private Long createdAt;
}
