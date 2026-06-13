package com.mygpt.javabackend.openai.dto;

import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.mygpt.javabackend.openai.dto.OpenAiUpstreamItem;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 表示 OpenAI 配置整体更新请求。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class OpenAiConfigUpdateRequest {

    @JsonProperty("ENABLE_OPENAI_API")
    private Boolean enableOpenaiApi;

    @JsonProperty("OPENAI_API_BASE_URLS")
    private List<String> openaiApiBaseUrls;

    @JsonProperty("OPENAI_API_KEYS")
    private List<String> openaiApiKeys;

    @JsonProperty("OPENAI_API_CONFIGS")
    private Map<String, Object> openaiApiConfigs;

    @JsonProperty("OPENAI_UPSTREAMS")
    private List<OpenAiUpstreamItem> openaiUpstreams;

    @JsonProperty("OPENAI_DEFAULT_UPSTREAM_ID")
    private String openaiDefaultUpstreamId;
}
