package com.mygpt.javabackend.mcp.dto;

import java.util.LinkedHashMap;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Data;

@Data
public class McpServerUpsertRequest {

    private String id;
    private String name;

    @JsonProperty("baseUrl")
    @JsonAlias({"base_url", "url"})
    private String baseUrl;

    private String transport;
    private Boolean enabled;

    @JsonProperty("authType")
    @JsonAlias("auth_type")
    private String authType;

    @JsonProperty("bearerToken")
    @JsonAlias({"bearer_token", "token"})
    private String bearerToken;

    private Map<String, String> headers = new LinkedHashMap<>();

    @JsonProperty("timeoutSeconds")
    @JsonAlias("timeout_seconds")
    private Integer timeoutSeconds;

    @JsonProperty("toolMetadata")
    @JsonAlias({"tool_metadata", "tools"})
    private List<Map<String, Object>> toolMetadata = new ArrayList<>();
}
