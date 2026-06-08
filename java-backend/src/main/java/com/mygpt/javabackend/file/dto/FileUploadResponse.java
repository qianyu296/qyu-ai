package com.mygpt.javabackend.file.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 表示文件上传成功后的返回体。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class FileUploadResponse {

    private String id;
    private String filename;
    private String contentType;
    private Long size;
    private String status;
    private String url;
}
