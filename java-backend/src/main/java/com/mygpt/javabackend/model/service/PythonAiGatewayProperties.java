package com.mygpt.javabackend.model.service;

import com.mygpt.javabackend.system.service.AdminConfigService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Python AI 网关客户端配置。
 * 这些配置只描述 Java 调用 FastAPI 网关所需的内部通道信息；用户鉴权、模型配置和业务权限仍由 Java 后端维护。
 */
@Component
public class PythonAiGatewayProperties {

    private final String baseUrl;
    private final String apiKey;
    private final int connectTimeoutMs;
    private final int readTimeoutMs;
    private final boolean mcpAgentEnabled;
    private final AdminConfigService adminConfigService;

    @Autowired
    public PythonAiGatewayProperties(
            @Value("${app.model-gateway.python.base-url:http://localhost:8001}") String baseUrl,
            @Value("${app.model-gateway.python.api-key:}") String apiKey,
            @Value("${app.model-gateway.python.connect-timeout-ms:5000}") int connectTimeoutMs,
            @Value("${app.model-gateway.python.read-timeout-ms:120000}") int readTimeoutMs,
            @Value("${app.model-gateway.python.mcp-agent-enabled:false}") boolean mcpAgentEnabled,
            AdminConfigService adminConfigService
    ) {
        this.baseUrl = baseUrl == null ? "" : baseUrl.trim();
        this.apiKey = apiKey == null ? "" : apiKey.trim();
        this.connectTimeoutMs = connectTimeoutMs;
        this.readTimeoutMs = readTimeoutMs;
        this.mcpAgentEnabled = mcpAgentEnabled;
        this.adminConfigService = adminConfigService;
    }

    /**
     * 测试场景直接传入静态配置，避免为了构造客户端再准备系统配置仓库。
     */
    public PythonAiGatewayProperties(
            String baseUrl,
            String apiKey,
            int connectTimeoutMs,
            int readTimeoutMs,
            boolean mcpAgentEnabled
    ) {
        this.baseUrl = baseUrl == null ? "" : baseUrl.trim();
        this.apiKey = apiKey == null ? "" : apiKey.trim();
        this.connectTimeoutMs = connectTimeoutMs;
        this.readTimeoutMs = readTimeoutMs;
        this.mcpAgentEnabled = mcpAgentEnabled;
        this.adminConfigService = null;
    }

    public String getBaseUrl() {
        return adminConfigService == null ? baseUrl : adminConfigService.getPythonGatewayBaseUrl();
    }

    public String getApiKey() {
        return adminConfigService == null ? apiKey : adminConfigService.getPythonGatewayApiKey();
    }

    public int getConnectTimeoutMs() {
        return adminConfigService == null ? connectTimeoutMs : adminConfigService.getPythonGatewayConnectTimeoutMs();
    }

    public int getReadTimeoutMs() {
        return adminConfigService == null ? readTimeoutMs : adminConfigService.getPythonGatewayReadTimeoutMs();
    }

    public boolean isMcpAgentEnabled() {
        return adminConfigService == null ? mcpAgentEnabled : adminConfigService.isPythonGatewayMcpAgentEnabled();
    }

    public boolean isWebSearchEnabled() {
        return adminConfigService != null && adminConfigService.isWebSearchEnabled();
    }

    public java.util.Map<String, Object> getWebSearchConfig() {
        return adminConfigService == null ? java.util.Map.of() : adminConfigService.getWebSearchConfig();
    }

}
