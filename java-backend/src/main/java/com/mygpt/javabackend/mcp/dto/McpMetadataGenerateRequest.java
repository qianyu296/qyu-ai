package com.mygpt.javabackend.mcp.dto;

import java.util.ArrayList;
import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * MCP 能力声明 AI 生成请求，前端把测试连接发现的工具列表交给后端统一分析。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class McpMetadataGenerateRequest {

    private String serverId;

    private String serverName;

    @Builder.Default
    private List<McpToolItem> tools = new ArrayList<>();
}
