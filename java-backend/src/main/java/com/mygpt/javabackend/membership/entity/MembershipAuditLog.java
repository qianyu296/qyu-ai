package com.mygpt.javabackend.membership.entity;

import java.util.Map;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 表示会员后台操作审计日志，用于追踪权益和用户会员变更。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MembershipAuditLog {

    private String id;
    private String actorUserId;
    private String actorEmail;
    private String action;
    private String targetType;
    private String targetId;
    private Map<String, Object> beforeJson;
    private Map<String, Object> afterJson;
    private String reason;
    private String ipAddress;
    private String userAgent;
    private Long createdAt;
}
