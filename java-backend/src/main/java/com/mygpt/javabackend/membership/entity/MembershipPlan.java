package com.mygpt.javabackend.membership.entity;

import java.util.List;
import java.util.Map;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 表示会员等级的可配置权益，对应 membership_plan 表。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MembershipPlan {

    private String code;
    private String name;
    private String status;
    private Boolean chatEnabled;
    private Boolean imageGenerationEnabled;
    private Boolean knowledgeEnabled;
    private Integer knowledgeDocumentLimit;
    private Integer dailyImageLimit;
    private List<Object> allowedModelIdsJson;
    private Map<String, Object> benefitsJson;
    private Long createdAt;
    private Long updatedAt;
}
