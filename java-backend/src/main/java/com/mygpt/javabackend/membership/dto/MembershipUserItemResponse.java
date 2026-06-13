package com.mygpt.javabackend.membership.dto;

import java.util.Map;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 表示后台会员用户列表中的一行。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MembershipUserItemResponse {

    private String userId;
    private String name;
    private String email;
    private String role;
    private String userStatus;
    private String planCode;
    private String planName;
    private String membershipStatus;
    private Long startsAt;
    private Long expiresAt;
    private Boolean expired;
    private Map<String, Object> benefitOverrides;
    private MembershipBenefitsResponse effectiveBenefits;
    private Integer imageUsedToday;
}
