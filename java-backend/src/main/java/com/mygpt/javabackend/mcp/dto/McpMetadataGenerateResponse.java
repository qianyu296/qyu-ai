package com.mygpt.javabackend.mcp.dto;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * MCP 能力声明 AI 生成响应。generated=false 表示未启用或生成失败，前端可回退本地规则。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class McpMetadataGenerateResponse {

    private boolean generated;

    private String message;

    @Builder.Default
    private List<Map<String, Object>> toolMetadata = new ArrayList<>();
}
