package com.mygpt.javabackend.mcp.dto;

import java.util.LinkedHashMap;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class McpToolCallResponse {

    private boolean success;

    @JsonProperty("serverId")
    private String serverId;

    @JsonProperty("toolName")
    private String toolName;

    @Builder.Default
    private Map<String, Object> result = new LinkedHashMap<>();

    private String message;
}
