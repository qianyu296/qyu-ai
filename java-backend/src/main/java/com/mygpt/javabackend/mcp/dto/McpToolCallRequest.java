package com.mygpt.javabackend.mcp.dto;

import java.util.LinkedHashMap;
import java.util.Map;

import lombok.Data;

@Data
public class McpToolCallRequest {

    private String name;
    private Map<String, Object> arguments = new LinkedHashMap<>();
}
