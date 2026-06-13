package com.mygpt.javabackend.file.dto;

import java.util.Map;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 表示文件处理状态返回体。
 * 既用于普通 JSON 响应，也用于 SSE 中的 data 片段。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class FileProcessStatusResponse {

    private String status;
    private Integer progress;
    private Map<String, Object> data;
    private String error;
}
