package com.mygpt.javabackend.membership.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 用户兑换成功后返回激活码和最新会员状态，便于前端立即刷新。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MembershipActivationCodeRedeemResponse {

    private MembershipActivationCodeResponse activationCode;
    private MembershipMeResponse membership;
}
