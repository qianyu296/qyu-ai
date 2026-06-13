package com.mygpt.javabackend.membership.entity;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 表示可由用户在会员中心兑换的会员激活码。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MembershipActivationCode {

    private String id;
    private String code;
    private String planCode;
    private Integer durationDays;
    private String status;
    private Long codeExpiresAt;
    private String usedByUserId;
    private String usedByEmail;
    private Long usedAt;
    private String note;
    private String source;
    private String createdBy;
    private String updatedBy;
    private Long createdAt;
    private Long updatedAt;
    private Boolean deleted;
}
