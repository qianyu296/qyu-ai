package com.mygpt.javabackend.file.entity;

import java.util.Map;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 表示 file_record 表中的文件记录。
 * 第一阶段主要保存原文件路径、上传元数据和简化后的处理状态。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class FileRecord {

    private String id;
    private String userId;
    private String filename;
    private String storageType;
    private String storagePath;
    private String contentType;
    private Long size;
    private Map<String, Object> metadataJson;
    private String extractedText;
    private String processStatus;
    private Map<String, Object> processResultJson;
    private Long createdAt;
    private Long updatedAt;
    private Boolean deleted;
}
