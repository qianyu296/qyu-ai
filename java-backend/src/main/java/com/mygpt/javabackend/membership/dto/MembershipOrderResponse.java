package com.mygpt.javabackend.membership.dto;

import java.math.BigDecimal;
import java.util.Map;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 表示后台订单预留列表项。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MembershipOrderResponse {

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
    private Map<String, Object> metadata;
    private Long createdAt;
    private Long updatedAt;
}
