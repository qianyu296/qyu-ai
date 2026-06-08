package com.mygpt.javabackend.membership.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 返回给管理员端的激活码详情，包含使用情况快照。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MembershipActivationCodeResponse {

    private String id;
    private String code;
    private String planCode;
    private String planName;
    private Integer durationDays;
    private String status;
    private Long codeExpiresAt;
    private Boolean expired;
    private String usedByUserId;
    private String usedByEmail;
    private Long usedAt;
    private String note;
    private String source;
    private String createdBy;
    private String updatedBy;
    private Long createdAt;
    private Long updatedAt;
}
