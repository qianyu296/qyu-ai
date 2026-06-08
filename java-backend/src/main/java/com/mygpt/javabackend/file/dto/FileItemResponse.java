package com.mygpt.javabackend.file.dto;

import java.util.Map;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 表示文件元数据查询和列表项返回体。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class FileItemResponse {

    private String id;
    private String filename;
    private String contentType;
    private Long size;
    private String status;
    private String url;
    private Map<String, Object> metadata;
    private String dataContent;
    private Long createdAt;
    private Long updatedAt;
}
