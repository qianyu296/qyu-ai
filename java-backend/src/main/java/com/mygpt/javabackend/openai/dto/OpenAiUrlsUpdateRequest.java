package com.mygpt.javabackend.openai.dto;

import java.util.List;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 表示 OpenAI Base URL 列表更新请求。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class OpenAiUrlsUpdateRequest {

    private List<String> urls;
}
