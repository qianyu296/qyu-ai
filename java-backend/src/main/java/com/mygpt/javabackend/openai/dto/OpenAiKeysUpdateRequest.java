package com.mygpt.javabackend.openai.dto;

import java.util.List;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 表示 OpenAI API Key 列表更新请求。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class OpenAiKeysUpdateRequest {

    private List<String> keys;
}
