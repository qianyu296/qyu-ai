package com.mygpt.javabackend.file.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 表示简单文件操作的统一成功返回体。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class FileOperationResponse {

    private boolean success;

    public static FileOperationResponse success() {
        return FileOperationResponse.builder().success(true).build();
    }
}
