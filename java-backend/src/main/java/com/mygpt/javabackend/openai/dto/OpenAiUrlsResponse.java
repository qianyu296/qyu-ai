package com.mygpt.javabackend.openai.dto;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 表示 OpenAI Base URL 列表响应。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class OpenAiUrlsResponse {

    @JsonProperty("OPENAI_API_BASE_URLS")
    private List<String> openaiApiBaseUrls;
}
