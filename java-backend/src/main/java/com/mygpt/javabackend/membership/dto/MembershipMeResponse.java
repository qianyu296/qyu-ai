package com.mygpt.javabackend.membership.dto;

import java.util.List;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 表示用户端会员中心需要的完整会员信息。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MembershipMeResponse {

    private String userId;
    private String planCode;
    private String planName;
    private String status;
    private Long startsAt;
    private Long expiresAt;
    private Boolean expired;
    private MembershipBenefitsResponse benefits;
    private List<MembershipUsageResponse> usage;
    private List<MembershipPlanResponse> plans;
}
