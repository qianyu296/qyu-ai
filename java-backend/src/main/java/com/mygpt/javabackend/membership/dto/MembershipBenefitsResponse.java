package com.mygpt.javabackend.membership.dto;

import java.util.List;
import java.util.Map;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 对前端暴露的会员权益对象，字段名保持前端可直接消费。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MembershipBenefitsResponse {

    private Boolean chatEnabled;
    private Boolean imageGenerationEnabled;
    private Boolean knowledgeEnabled;
    private Integer knowledgeDocumentLimit;
    private Integer dailyImageLimit;
    private List<String> allowedModelIds;
    private Map<String, Object> extraBenefits;
}
