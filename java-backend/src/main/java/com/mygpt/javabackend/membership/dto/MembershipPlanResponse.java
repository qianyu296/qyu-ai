package com.mygpt.javabackend.membership.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 表示会员等级配置响应。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MembershipPlanResponse {

    private String code;
    private String name;
    private String status;
    private MembershipBenefitsResponse benefits;
    private Long createdAt;
    private Long updatedAt;
}
