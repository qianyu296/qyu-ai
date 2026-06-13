package com.mygpt.javabackend.openai.dto;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 表示 OpenAI API Key 列表响应。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class OpenAiKeysResponse {

    @JsonProperty("OPENAI_API_KEYS")
    private List<String> openaiApiKeys;
}
