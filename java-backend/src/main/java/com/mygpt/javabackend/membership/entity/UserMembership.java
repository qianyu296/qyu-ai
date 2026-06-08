package com.mygpt.javabackend.membership.entity;

import java.util.Map;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 表示用户当前会员状态，对应 user_membership 表的一条有效快照。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class UserMembership {

    private String id;
    private String userId;
    private String planCode;
    private String status;
    private Long startsAt;
    private Long expiresAt;
    private Map<String, Object> benefitOverridesJson;
    private String source;
    private String createdBy;
    private String updatedBy;
    private Long createdAt;
    private Long updatedAt;
    private Boolean deleted;
}
