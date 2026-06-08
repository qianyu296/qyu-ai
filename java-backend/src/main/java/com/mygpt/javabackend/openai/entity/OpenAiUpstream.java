package com.mygpt.javabackend.openai.entity;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 对应 openai_upstream 表，保存管理员维护的 OpenAI 兼容上游渠道。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class OpenAiUpstream {

    private String id;

    private String name;

    private String baseUrl;

    private String apiKey;

    private Boolean enabled;

    private Boolean isDefault;

    private Boolean isDeleted;

    private Long createdAt;

    private Long updatedAt;
}
