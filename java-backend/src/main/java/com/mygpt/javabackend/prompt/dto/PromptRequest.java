package com.mygpt.javabackend.prompt.dto;

import java.util.List;
import java.util.Map;

import jakarta.validation.constraints.NotBlank;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 表示 Prompt 新增或更新请求。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PromptRequest {

    @NotBlank(message = "command不能为空")
    private String command;

    @NotBlank(message = "name不能为空")
    private String name;

    @NotBlank(message = "content不能为空")
    private String content;

    private Map<String, Object> data;

    private Map<String, Object> meta;

    private List<Object> accessGrants;

    private Boolean isActive;
}
