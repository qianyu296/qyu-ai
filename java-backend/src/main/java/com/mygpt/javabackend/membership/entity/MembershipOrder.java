package com.mygpt.javabackend.membership.entity;

import java.math.BigDecimal;
import java.util.Map;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 表示会员订单预留记录，本期只保存状态，不接真实支付回调。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MembershipOrder {

    private String id;
    private String userId;
    private String planCode;
    private Integer periodMonths;
    private BigDecimal amount;
    private String currency;
    private String status;
    private String paymentChannel;
    private String externalOrderNo;
    private Long paidAt;
    private Map<String, Object> metadataJson;
    private Long createdAt;
    private Long updatedAt;
}
