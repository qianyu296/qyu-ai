package com.mygpt.javabackend.membership.dto;

import java.util.List;
import java.util.Map;

import lombok.Data;

/**
 * 表示后台更新单个会员等级权益的请求。
 */
@Data
public class MembershipPlanUpdateRequest {

    private String code;
    private String name;
    private String status;
    private Boolean chatEnabled;
    private Boolean imageGenerationEnabled;
    private Boolean knowledgeEnabled;
    private Integer knowledgeDocumentLimit;
    private Integer dailyImageLimit;
    private List<String> allowedModelIds;
    private Map<String, Object> extraBenefits;
    private String reason;
}
