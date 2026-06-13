package com.mygpt.javabackend.membership.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 表示会员能力的当日用量摘要。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MembershipUsageResponse {

    private String usageType;
    private Integer usedCount;
    private Integer limitCount;
    private Integer remainingCount;
}
