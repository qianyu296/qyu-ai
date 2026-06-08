package com.mygpt.javabackend.membership.dto;

import lombok.Data;

/**
 * 用户在会员中心兑换激活码的请求。
 */
@Data
public class MembershipActivationCodeRedeemRequest {

    private String code;
}
