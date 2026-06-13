package com.mygpt.javabackend.file.dto;

import jakarta.validation.constraints.NotNull;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 表示更新文件文本内容的请求体。
 * 第一阶段这里更新的是提取文本字段，不直接重写原始二进制文件。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class UpdateFileContentRequest {

    @NotNull(message = "content不能为空")
    private String content;
}
