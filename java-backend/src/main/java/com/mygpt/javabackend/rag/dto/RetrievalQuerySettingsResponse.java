package com.mygpt.javabackend.rag.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 表示检索 query settings 返回体。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class RetrievalQuerySettingsResponse {

    private Integer k;
    private Integer r;
    private String template;
}
