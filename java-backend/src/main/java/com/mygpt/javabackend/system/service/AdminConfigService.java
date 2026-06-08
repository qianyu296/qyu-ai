package com.mygpt.javabackend.system.service;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import com.mygpt.javabackend.system.entity.SystemConfigEntry;
import com.mygpt.javabackend.system.repository.SystemConfigRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/**
 * 负责管理员配置读写。
 * 当前先把聊天摘要压缩配置纳入统一系统配置，便于管理员端直接维护。
 */
@Service
public class AdminConfigService {

    private static final String ADMIN_CONFIG_KEY = "admin_config";
    private static final String DEFAULT_USER_AVATAR_URL = "/static/qyu-user-avatar.svg";

    private final SystemConfigRepository systemConfigRepository;
    private final String defaultPythonGatewayBaseUrl;
    private final String defaultPythonGatewayApiKey;
    private final int defaultPythonGatewayConnectTimeoutMs;
    private final int defaultPythonGatewayReadTimeoutMs;
    private final boolean defaultPythonGatewayMcpAgentEnabled;

    public AdminConfigService(
            SystemConfigRepository systemConfigRepository,
            @Value("${app.model-gateway.python.base-url:http://localhost:8001}") String defaultPythonGatewayBaseUrl,
            @Value("${app.model-gateway.python.api-key:}") String defaultPythonGatewayApiKey,
            @Value("${app.model-gateway.python.connect-timeout-ms:5000}") int defaultPythonGatewayConnectTimeoutMs,
            @Value("${app.model-gateway.python.read-timeout-ms:120000}") int defaultPythonGatewayReadTimeoutMs,
            @Value("${app.model-gateway.python.mcp-agent-enabled:false}") boolean defaultPythonGatewayMcpAgentEnabled
    ) {
        this.systemConfigRepository = systemConfigRepository;
        this.defaultPythonGatewayBaseUrl = defaultPythonGatewayBaseUrl == null ? "" : defaultPythonGatewayBaseUrl.trim();
        this.defaultPythonGatewayApiKey = defaultPythonGatewayApiKey == null ? "" : defaultPythonGatewayApiKey.trim();
        this.defaultPythonGatewayConnectTimeoutMs = defaultPythonGatewayConnectTimeoutMs;
        this.defaultPythonGatewayReadTimeoutMs = defaultPythonGatewayReadTimeoutMs;
        this.defaultPythonGatewayMcpAgentEnabled = defaultPythonGatewayMcpAgentEnabled;
    }

    public Map<String, Object> getAdminConfig() {
        Map<String, Object> defaults = defaultConfigMap();
        SystemConfigEntry entry = systemConfigRepository.findByConfigKey(ADMIN_CONFIG_KEY);
        if (entry == null || entry.getConfigValue() == null || entry.getConfigValue().isEmpty()) {
            return defaults;
        }

        Map<String, Object> merged = new LinkedHashMap<>(defaults);
        merged.putAll(entry.getConfigValue());
        normalizeGatewayConfig(merged);
        return merged;
    }

    public Map<String, Object> updateAdminConfig(Map<String, Object> payload) {
        Map<String, Object> merged = new LinkedHashMap<>(getAdminConfig());
        if (payload != null) {
            merged.putAll(payload);
        }
        normalizeGatewayConfig(merged);
        saveConfigMap(merged);
        return merged;
    }

    public boolean isContextSummaryCompressionEnabled() {
        return Boolean.TRUE.equals(getAdminConfig().get("ENABLE_CONTEXT_SUMMARY_COMPRESSION"));
    }

    public String getContextSummaryCompressionModel() {
        Object value = getAdminConfig().get("CONTEXT_SUMMARY_MODEL");
        return value == null ? null : String.valueOf(value).trim();
    }

    public Integer getContextSummaryCompressionThresholdTokens() {
        return integerConfigValue("CONTEXT_SUMMARY_THRESHOLD_TOKENS");
    }

    public String getContextSummaryCompressionBaseUrl() {
        return stringConfigValue(getAdminConfig(), "CONTEXT_SUMMARY_BASE_URL");
    }

    public String getContextSummaryCompressionApiKey() {
        return stringConfigValue(getAdminConfig(), "CONTEXT_SUMMARY_API_KEY");
    }

    public Integer getDefaultContextWindowTokens() {
        return integerConfigValue("DEFAULT_CONTEXT_WINDOW_TOKENS");
    }

    public boolean isObjectStorageEnabled() {
        return Boolean.TRUE.equals(getAdminConfig().get("OBJECT_STORAGE_ENABLED"));
    }

    public Map<String, Object> getObjectStorageConfig() {
        Map<String, Object> config = getAdminConfig();
        Map<String, Object> storage = new LinkedHashMap<>();
        storage.put("endpoint", stringConfigValue(config, "OBJECT_STORAGE_ENDPOINT"));
        storage.put("region", stringConfigValue(config, "OBJECT_STORAGE_REGION"));
        storage.put("bucket", stringConfigValue(config, "OBJECT_STORAGE_BUCKET"));
        storage.put("access_key", stringConfigValue(config, "OBJECT_STORAGE_ACCESS_KEY"));
        storage.put("secret_key", stringConfigValue(config, "OBJECT_STORAGE_SECRET_KEY"));
        storage.put("public_base_url", stringConfigValue(config, "OBJECT_STORAGE_PUBLIC_BASE_URL"));
        storage.put("path_prefix", stringConfigValue(config, "OBJECT_STORAGE_PATH_PREFIX"));
        storage.put("force_path_style", Boolean.TRUE.equals(config.get("OBJECT_STORAGE_FORCE_PATH_STYLE")));
        return storage;
    }

    public String getModelGatewayClient() {
        return "python";
    }

    public String getPythonGatewayBaseUrl() {
        return stringConfigValue(getAdminConfig(), "PYTHON_AI_GATEWAY_BASE_URL");
    }

    public String getPythonGatewayApiKey() {
        return stringConfigValue(getAdminConfig(), "PYTHON_AI_GATEWAY_API_KEY");
    }

    public int getPythonGatewayConnectTimeoutMs() {
        return positiveIntegerConfigValue("PYTHON_AI_GATEWAY_CONNECT_TIMEOUT_MS", defaultPythonGatewayConnectTimeoutMs);
    }

    public int getPythonGatewayReadTimeoutMs() {
        return positiveIntegerConfigValue("PYTHON_AI_GATEWAY_READ_TIMEOUT_MS", defaultPythonGatewayReadTimeoutMs);
    }

    public boolean isPythonGatewayMcpAgentEnabled() {
        return Boolean.TRUE.equals(getAdminConfig().get("PYTHON_AI_GATEWAY_MCP_AGENT_ENABLED"));
    }

    public boolean isWebSearchEnabled() {
        return Boolean.TRUE.equals(getAdminConfig().get("WEB_SEARCH_ENABLED"));
    }

    public Map<String, Object> getWebSearchConfig() {
        Map<String, Object> config = getAdminConfig();
        Map<String, Object> webSearch = new LinkedHashMap<>();
        webSearch.put("enabled", Boolean.TRUE.equals(config.get("WEB_SEARCH_ENABLED")));
        webSearch.put("provider", stringConfigValue(config, "WEB_SEARCH_PROVIDER"));
        webSearch.put("endpoint", stringConfigValue(config, "WEB_SEARCH_ENDPOINT"));
        webSearch.put("api_key", stringConfigValue(config, "WEB_SEARCH_API_KEY"));
        webSearch.put("max_results", positiveIntegerConfigValue("WEB_SEARCH_MAX_RESULTS", 5));
        webSearch.put("search_depth", stringConfigValue(config, "WEB_SEARCH_DEPTH"));
        webSearch.put("include_raw_content", Boolean.TRUE.equals(config.get("WEB_SEARCH_INCLUDE_RAW_CONTENT")));
        webSearch.put("timeout_seconds", positiveIntegerConfigValue("WEB_SEARCH_TIMEOUT_SECONDS", 20));
        return webSearch;
    }

    /**
     * 返回前端启动和头像兜底需要的品牌配置。
     * 管理端保存的是扁平 key，这里整理成更适合 `/api/config` 消费的小对象。
     */
    public Map<String, Object> getBrandingConfig() {
        Map<String, Object> branding = new LinkedHashMap<>();
        branding.put("appName", getAppName());
        branding.put("appLogoUrl", getAppLogoUrl());
        branding.put("faviconUrl", getFaviconUrl());
        branding.put("defaultUserAvatarUrl", getDefaultUserAvatarUrl());
        branding.put("defaultModelAvatarUrl", getDefaultModelAvatarUrl());
        return branding;
    }

    public String getAppName() {
        String value = stringConfigValue(getAdminConfig(), "APP_NAME");
        return StringUtils.hasText(value) ? value : "QYU.AI";
    }

    public String getAppLogoUrl() {
        String value = stringConfigValue(getAdminConfig(), "APP_LOGO_URL");
        return StringUtils.hasText(value) ? value : "/static/qyu-mark.svg";
    }

    public String getFaviconUrl() {
        String value = stringConfigValue(getAdminConfig(), "APP_FAVICON_URL");
        return StringUtils.hasText(value) ? value : "/static/favicon.png";
    }

    public String getDefaultUserAvatarUrl() {
        String value = stringConfigValue(getAdminConfig(), "DEFAULT_USER_AVATAR_URL");
        if (!StringUtils.hasText(value) || "/static/favicon.png".equals(value)) {
            return DEFAULT_USER_AVATAR_URL;
        }
        return value;
    }

    public String getDefaultModelAvatarUrl() {
        String value = stringConfigValue(getAdminConfig(), "DEFAULT_MODEL_AVATAR_URL");
        return StringUtils.hasText(value) ? value : "/static/favicon.png";
    }

    public boolean isMcpMetadataAiEnabled() {
        return Boolean.TRUE.equals(getAdminConfig().get("MCP_METADATA_AI_ENABLED"));
    }

    public Map<String, Object> getMcpMetadataAiConfig() {
        Map<String, Object> config = getAdminConfig();
        Map<String, Object> aiConfig = new LinkedHashMap<>();
        aiConfig.put("enabled", Boolean.TRUE.equals(config.get("MCP_METADATA_AI_ENABLED")));
        aiConfig.put("mode", stringConfigValue(config, "MCP_METADATA_AI_MODE"));
        aiConfig.put("upstreamId", stringConfigValue(config, "MCP_METADATA_AI_UPSTREAM_ID"));
        aiConfig.put("model", stringConfigValue(config, "MCP_METADATA_AI_MODEL"));
        aiConfig.put("baseUrl", stringConfigValue(config, "MCP_METADATA_AI_BASE_URL"));
        aiConfig.put("apiKey", stringConfigValue(config, "MCP_METADATA_AI_API_KEY"));
        return aiConfig;
    }

    private Integer integerConfigValue(String key) {
        Object value = getAdminConfig().get(key);
        if (value == null) {
            return null;
        }
        if (value instanceof Number number) {
            return number.intValue();
        }
        try {
            return Integer.parseInt(String.valueOf(value).trim());
        } catch (NumberFormatException exception) {
            return null;
        }
    }

    private int positiveIntegerConfigValue(String key, int fallback) {
        Integer value = integerConfigValue(key);
        return value == null || value <= 0 ? fallback : value;
    }

    private String stringConfigValue(Map<String, Object> config, String key) {
        Object value = config.get(key);
        return value == null ? "" : String.valueOf(value).trim();
    }

    private void saveConfigMap(Map<String, Object> configValue) {
        long now = System.currentTimeMillis();
        SystemConfigEntry existing = systemConfigRepository.findByConfigKey(ADMIN_CONFIG_KEY);
        if (existing == null) {
            systemConfigRepository.insert(SystemConfigEntry.builder()
                    .id("cfg_" + UUID.randomUUID().toString().replace("-", ""))
                    .configKey(ADMIN_CONFIG_KEY)
                    .configValue(configValue)
                    .description("管理员端配置")
                    .createdAt(now)
                    .updatedAt(now)
                    .build());
            return;
        }

        existing.setConfigValue(configValue);
        existing.setDescription("管理员端配置");
        existing.setUpdatedAt(now);
        systemConfigRepository.updateByConfigKey(existing);
    }

    private void normalizeGatewayConfig(Map<String, Object> config) {
        // 兼容旧版本遗留的模型网关配置值，但当前运行时统一规范化为 Python 转发路径。
        config.put("MODEL_GATEWAY_CLIENT", "python");
        config.remove("PYTHON_AI_GATEWAY_MCP_ALLOWED_CAPABILITIES");
        config.remove("PYTHON_AI_GATEWAY_FALLBACK_TO_NATIVE");
    }

    private Map<String, Object> defaultConfigMap() {
        Map<String, Object> defaults = new LinkedHashMap<>();
        defaults.put("APP_NAME", "QYU.AI");
        defaults.put("APP_LOGO_URL", "/static/qyu-mark.svg");
        defaults.put("APP_FAVICON_URL", "/static/favicon.png");
        defaults.put("DEFAULT_USER_AVATAR_URL", DEFAULT_USER_AVATAR_URL);
        defaults.put("DEFAULT_MODEL_AVATAR_URL", "/static/favicon.png");
        defaults.put("SHOW_ADMIN_DETAILS", false);
        defaults.put("ADMIN_EMAIL", null);
        defaults.put("WEBUI_URL", "");
        defaults.put("ENABLE_SIGNUP", true);
        defaults.put("ENABLE_API_KEYS", false);
        defaults.put("ENABLE_API_KEYS_ENDPOINT_RESTRICTIONS", false);
        defaults.put("API_KEYS_ALLOWED_ENDPOINTS", "");
        defaults.put("DEFAULT_USER_ROLE", "pending");
        defaults.put("DEFAULT_GROUP_ID", "");
        defaults.put("JWT_EXPIRES_IN", "7d");
        defaults.put("ENABLE_COMMUNITY_SHARING", false);
        defaults.put("ENABLE_MESSAGE_RATING", false);
        defaults.put("ENABLE_FOLDERS", false);
        defaults.put("FOLDER_MAX_FILE_COUNT", "");
        defaults.put("AUTOMATION_MAX_COUNT", "");
        defaults.put("AUTOMATION_MIN_INTERVAL", "");
        defaults.put("ENABLE_AUTOMATIONS", false);
        defaults.put("ENABLE_CHANNELS", false);
        defaults.put("ENABLE_CALENDAR", false);
        defaults.put("ENABLE_MEMORIES", false);
        defaults.put("ENABLE_NOTES", false);
        defaults.put("ENABLE_USER_WEBHOOKS", false);
        defaults.put("ENABLE_USER_STATUS", false);
        defaults.put("PENDING_USER_OVERLAY_TITLE", null);
        defaults.put("PENDING_USER_OVERLAY_CONTENT", null);
        defaults.put("RESPONSE_WATERMARK", null);
        defaults.put("ENABLE_CONTEXT_SUMMARY_COMPRESSION", false);
        defaults.put("CONTEXT_SUMMARY_MODEL", "");
        defaults.put("CONTEXT_SUMMARY_THRESHOLD_TOKENS", 8000);
        defaults.put("CONTEXT_SUMMARY_BASE_URL", "");
        defaults.put("CONTEXT_SUMMARY_API_KEY", "");
        defaults.put("DEFAULT_CONTEXT_WINDOW_TOKENS", 100000);
        defaults.put("OBJECT_STORAGE_ENABLED", false);
        defaults.put("OBJECT_STORAGE_ENDPOINT", "");
        defaults.put("OBJECT_STORAGE_REGION", "auto");
        defaults.put("OBJECT_STORAGE_BUCKET", "");
        defaults.put("OBJECT_STORAGE_ACCESS_KEY", "");
        defaults.put("OBJECT_STORAGE_SECRET_KEY", "");
        defaults.put("OBJECT_STORAGE_PUBLIC_BASE_URL", "");
        defaults.put("OBJECT_STORAGE_PATH_PREFIX", "uploads");
        defaults.put("OBJECT_STORAGE_FORCE_PATH_STYLE", true);
        defaults.put("EMAIL_VERIFICATION_ENABLED", false);
        defaults.put("EMAIL_VERIFICATION_EXPIRE_SECONDS", 300);
        defaults.put("SMTP_HOST", "");
        defaults.put("SMTP_PORT", 587);
        defaults.put("SMTP_USERNAME", "");
        defaults.put("SMTP_PASSWORD", "");
        defaults.put("SMTP_FROM_ADDRESS", "");
        defaults.put("SMTP_FROM_NAME", "QYU.AI");
        defaults.put("SMTP_SSL", false);
        defaults.put("SMTP_STARTTLS", true);
        defaults.put("MODEL_GATEWAY_CLIENT", "python");
        defaults.put("PYTHON_AI_GATEWAY_BASE_URL", defaultPythonGatewayBaseUrl);
        defaults.put("PYTHON_AI_GATEWAY_API_KEY", defaultPythonGatewayApiKey);
        defaults.put("PYTHON_AI_GATEWAY_CONNECT_TIMEOUT_MS", defaultPythonGatewayConnectTimeoutMs);
        defaults.put("PYTHON_AI_GATEWAY_READ_TIMEOUT_MS", defaultPythonGatewayReadTimeoutMs);
        defaults.put("PYTHON_AI_GATEWAY_MCP_AGENT_ENABLED", defaultPythonGatewayMcpAgentEnabled);
        defaults.put("WEB_SEARCH_ENABLED", false);
        defaults.put("WEB_SEARCH_PROVIDER", "tavily");
        defaults.put("WEB_SEARCH_ENDPOINT", "");
        defaults.put("WEB_SEARCH_API_KEY", "");
        defaults.put("WEB_SEARCH_MAX_RESULTS", 5);
        defaults.put("WEB_SEARCH_DEPTH", "basic");
        defaults.put("WEB_SEARCH_INCLUDE_RAW_CONTENT", false);
        defaults.put("WEB_SEARCH_TIMEOUT_SECONDS", 20);
        defaults.put("MCP_METADATA_AI_ENABLED", false);
        defaults.put("MCP_METADATA_AI_MODE", "upstream");
        defaults.put("MCP_METADATA_AI_UPSTREAM_ID", "");
        defaults.put("MCP_METADATA_AI_MODEL", "");
        defaults.put("MCP_METADATA_AI_BASE_URL", "");
        defaults.put("MCP_METADATA_AI_API_KEY", "");
        return defaults;
    }
}
