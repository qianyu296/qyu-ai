package com.mygpt.javabackend.mcp.dto;

import java.util.LinkedHashMap;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class McpServerItem {

    private String id;
    private String name;

    @JsonProperty("ownerUserId")
    @JsonAlias({"owner_user_id", "userId", "user_id"})
    private String ownerUserId;

    /**
     * 普通用户在工具广场视角下是否已添加该系统 MCP。
     * 管理员保存的系统连接本体不依赖这个字段。
     */
    private Boolean installed;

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

    @Builder.Default
    private Map<String, String> headers = new LinkedHashMap<>();

    @JsonProperty("timeoutSeconds")
    @JsonAlias("timeout_seconds")
    private Integer timeoutSeconds;

    @JsonProperty("lastStatus")
    @JsonAlias("last_status")
    private String lastStatus;

    @JsonProperty("lastError")
    @JsonAlias("last_error")
    private String lastError;

    @JsonProperty("lastConnectedAt")
    @JsonAlias("last_connected_at")
    private Long lastConnectedAt;

    @JsonProperty("toolMetadata")
    @JsonAlias({"tool_metadata", "tools"})
    @Builder.Default
    private List<Map<String, Object>> toolMetadata = new ArrayList<>();
}
