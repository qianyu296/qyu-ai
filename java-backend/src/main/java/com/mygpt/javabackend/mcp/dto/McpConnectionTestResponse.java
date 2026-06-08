package com.mygpt.javabackend.mcp.dto;

import java.util.ArrayList;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class McpConnectionTestResponse {

    private boolean success;
    private String message;

    @JsonProperty("serverId")
    private String serverId;

    @JsonProperty("serverName")
    private String serverName;

    @JsonProperty("toolCount")
    private int toolCount;

    @Builder.Default
    private List<McpToolItem> tools = new ArrayList<>();
}
