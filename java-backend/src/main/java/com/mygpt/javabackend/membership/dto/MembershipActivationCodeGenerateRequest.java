package com.mygpt.javabackend.membership.dto;

import lombok.Data;

/**
 * 管理员批量生成会员激活码的请求。
 */
@Data
public class MembershipActivationCodeGenerateRequest {

    private String planCode;
    private Integer count;
    private Integer durationDays;
    private Long codeExpiresAt;
    private String prefix;
    private String note;
}
