package com.mygpt.javabackend.rag.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 表示更新 query settings 请求。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class UpdateRetrievalQuerySettingsRequest {

    private Integer k;
    private Integer r;
    private String template;
}
