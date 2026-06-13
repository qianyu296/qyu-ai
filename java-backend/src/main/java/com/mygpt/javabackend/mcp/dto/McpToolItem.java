package com.mygpt.javabackend.mcp.dto;

import java.util.LinkedHashMap;
import java.util.ArrayList;
import java.util.List;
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
public class McpToolItem {

    @JsonProperty("serverId")
    private String serverId;

    @JsonProperty("serverName")
    private String serverName;

    private String name;
    private String description;

    private String capability;

    @JsonProperty("acceptsTaskIds")
    private Boolean acceptsTaskIds;

    @JsonProperty("autoInvoke")
    private Boolean autoInvoke;

    @Builder.Default
    private List<String> requires = new ArrayList<>();

    @Builder.Default
    private Map<String, Object> task = new LinkedHashMap<>();

    @JsonProperty("inputSchema")
    @Builder.Default
    private Map<String, Object> inputSchema = new LinkedHashMap<>();

    @Builder.Default
    private Map<String, Object> metadata = new LinkedHashMap<>();
}
