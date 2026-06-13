package com.mygpt.javabackend.membership.dto;

import lombok.Data;

/**
 * 管理员更新单个激活码属性的请求。
 */
@Data
public class MembershipActivationCodeUpdateRequest {

    private String planCode;
    private Integer durationDays;
    private String status;
    private Long codeExpiresAt;
    private String note;
    private String reason;
}
