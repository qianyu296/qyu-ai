package com.mygpt.javabackend.openai.dto;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 表示一个已保存的 OpenAI 兼容上游渠道。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class OpenAiUpstreamItem {

    @JsonAlias({"ID"})
    private String id;

    @JsonAlias({"NAME"})
    private String name;

    @JsonProperty("baseUrl")
    @JsonAlias({"base_url", "BASE_URL"})
    private String baseUrl;

    @JsonProperty("apiKey")
    @JsonAlias({"api_key", "API_KEY"})
    private String apiKey;

    @JsonAlias({"is_enabled", "IS_ENABLED", "ENABLED"})
    private Boolean enabled;
}
