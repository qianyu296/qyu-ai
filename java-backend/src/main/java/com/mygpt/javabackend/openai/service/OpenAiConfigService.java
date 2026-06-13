package com.mygpt.javabackend.openai.service;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mygpt.javabackend.common.exception.BusinessException;
import com.mygpt.javabackend.openai.dto.OpenAiConfigResponse;
import com.mygpt.javabackend.openai.dto.OpenAiConfigUpdateRequest;
import com.mygpt.javabackend.openai.dto.OpenAiKeysResponse;
import com.mygpt.javabackend.openai.dto.OpenAiUpstreamItem;
import com.mygpt.javabackend.openai.dto.OpenAiKeysUpdateRequest;
import com.mygpt.javabackend.openai.dto.OpenAiUrlsResponse;
import com.mygpt.javabackend.openai.dto.OpenAiUrlsUpdateRequest;
import com.mygpt.javabackend.openai.dto.OpenAiVerifyRequest;
import com.mygpt.javabackend.openai.dto.OpenAiVerifyResponse;
import com.mygpt.javabackend.openai.entity.OpenAiUpstream;
import com.mygpt.javabackend.openai.repository.OpenAiUpstreamRepository;
import com.mygpt.javabackend.system.entity.SystemConfigEntry;
import com.mygpt.javabackend.system.repository.SystemConfigRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/**
 * 负责 OpenAI 兼容网关连接配置的读写。
 * 上游渠道落到 openai_upstream 独立表，system_config 仅保留旧配置兼容和迁移来源。
 */
@Service
public class OpenAiConfigService {

    private static final String OPENAI_CONNECTION_CONFIG_KEY = "openai_connection_config";
    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {
    };

    private final SystemConfigRepository systemConfigRepository;
    private final OpenAiUpstreamRepository openAiUpstreamRepository;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;
    private final String defaultGatewayMode;
    private final String defaultBaseUrl;
    private final String defaultApiKey;
    private final int timeoutSeconds;

    public OpenAiConfigService(
            SystemConfigRepository systemConfigRepository,
            OpenAiUpstreamRepository openAiUpstreamRepository,
            ObjectMapper objectMapper,
            @Value("${app.model-gateway.mode:mock}") String defaultGatewayMode,
            @Value("${app.model-gateway.base-url:}") String defaultBaseUrl,
            @Value("${app.model-gateway.api-key:}") String defaultApiKey,
            @Value("${app.model-gateway.timeout-seconds:60}") int timeoutSeconds
    ) {
        this.systemConfigRepository = systemConfigRepository;
        this.openAiUpstreamRepository = openAiUpstreamRepository;
        this.objectMapper = objectMapper;
        this.defaultGatewayMode = defaultGatewayMode;
        this.defaultBaseUrl = defaultBaseUrl;
        this.defaultApiKey = defaultApiKey;
        this.timeoutSeconds = timeoutSeconds;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(Math.max(5, timeoutSeconds)))
                .build();
    }

    /**
     * 返回当前有效的 OpenAI 兼容网关配置。
     * 如果数据库中还没有配置，则回退到 application.yml 中的默认值。
     */
    public OpenAiConfigResponse getConfig() {
        ensureUpstreamTable();
        migrateLegacyUpstreamsIfNeeded();
        List<OpenAiUpstreamItem> upstreams = loadPersistedUpstreams();
        String defaultUpstreamId = loadDefaultUpstreamId(upstreams);
        return OpenAiConfigResponse.builder()
                .enableOpenaiApi(!upstreams.isEmpty())
                .openaiApiBaseUrls(upstreams.stream().map(OpenAiUpstreamItem::getBaseUrl).toList())
                .openaiApiKeys(upstreams.stream().map(OpenAiUpstreamItem::getApiKey).toList())
                .openaiApiConfigs(loadLegacyApiConfigs())
                .openaiUpstreams(upstreams)
                .openaiDefaultUpstreamId(resolveDefaultUpstreamId(defaultUpstreamId, upstreams))
                .build();
    }

    /**
     * 保存完整 OpenAI 配置。
     */
    public OpenAiConfigResponse updateConfig(OpenAiConfigUpdateRequest request) {
        ensureUpstreamTable();
        List<OpenAiUpstreamItem> upstreams = normalizeUpstreams(request.getOpenaiUpstreams());
        saveUpstreams(upstreams, request.getOpenaiDefaultUpstreamId());

        Map<String, Object> config = new LinkedHashMap<>();
        config.put("ENABLE_OPENAI_API", request.getEnableOpenaiApi() != null
                ? request.getEnableOpenaiApi()
                : !upstreams.isEmpty());
        config.put("OPENAI_API_BASE_URLS", upstreams.stream().map(OpenAiUpstreamItem::getBaseUrl).toList());
        config.put("OPENAI_API_KEYS", upstreams.stream().map(OpenAiUpstreamItem::getApiKey).toList());
        config.put("OPENAI_API_CONFIGS", request.getOpenaiApiConfigs() == null
                ? new LinkedHashMap<>()
                : new LinkedHashMap<>(request.getOpenaiApiConfigs()));
        config.put("OPENAI_UPSTREAMS", upstreamsToMapList(upstreams));
        config.put("OPENAI_DEFAULT_UPSTREAM_ID", resolveDefaultUpstreamId(request.getOpenaiDefaultUpstreamId(), upstreams));
        saveConfigMap(config, "OpenAI 兼容网关连接配置");
        return getConfig();
    }

    /**
     * 返回当前 URL 列表。
     */
    public OpenAiUrlsResponse getUrls() {
        OpenAiConfigResponse config = getConfig();
        return OpenAiUrlsResponse.builder()
                .openaiApiBaseUrls(config.getOpenaiApiBaseUrls())
                .build();
    }

    /**
     * 单独更新 URL 列表，并保留其他字段不变。
     */
    public OpenAiUrlsResponse updateUrls(OpenAiUrlsUpdateRequest request) {
        OpenAiConfigResponse current = getConfig();
        List<String> nextUrls = normalizeStringList(request.getUrls());
        updateConfig(OpenAiConfigUpdateRequest.builder()
                .enableOpenaiApi(hasConnectionValue(nextUrls, current.getOpenaiApiKeys()))
                .openaiApiBaseUrls(nextUrls)
                .openaiApiKeys(current.getOpenaiApiKeys())
                .openaiApiConfigs(current.getOpenaiApiConfigs())
                .openaiUpstreams(current.getOpenaiUpstreams())
                .openaiDefaultUpstreamId(current.getOpenaiDefaultUpstreamId())
                .build());
        return getUrls();
    }

    /**
     * 返回当前 Key 列表。
     */
    public OpenAiKeysResponse getKeys() {
        OpenAiConfigResponse config = getConfig();
        return OpenAiKeysResponse.builder()
                .openaiApiKeys(config.getOpenaiApiKeys())
                .build();
    }

    /**
     * 单独更新 Key 列表，并保留其他字段不变。
     */
    public OpenAiKeysResponse updateKeys(OpenAiKeysUpdateRequest request) {
        OpenAiConfigResponse current = getConfig();
        List<String> nextKeys = normalizeStringList(request.getKeys());
        updateConfig(OpenAiConfigUpdateRequest.builder()
                .enableOpenaiApi(hasConnectionValue(current.getOpenaiApiBaseUrls(), nextKeys))
                .openaiApiBaseUrls(current.getOpenaiApiBaseUrls())
                .openaiApiKeys(nextKeys)
                .openaiApiConfigs(current.getOpenaiApiConfigs())
                .openaiUpstreams(current.getOpenaiUpstreams())
                .openaiDefaultUpstreamId(current.getOpenaiDefaultUpstreamId())
                .build());
        return getKeys();
    }

    /**
     * 调用当前配置中的某个上游 `/v1/models`，返回原始 OpenAI 风格模型列表。
     */
    public Map<String, Object> getModels(Integer urlIdx) {
        OpenAiConfigResponse config = getConfig();
        String baseUrl = selectBaseUrl(config, urlIdx);
        String apiKey = selectApiKey(config, urlIdx);
        return fetchModels(baseUrl, apiKey);
    }

    public Map<String, Object> getModelsByUpstreamId(String upstreamId) {
        OpenAiConfigResponse config = getConfig();
        OpenAiUpstreamItem upstream = selectUpstream(config, upstreamId);
        return fetchModels(upstream.getBaseUrl(), upstream.getApiKey());
    }

    /**
     * 使用前端提交的临时渠道配置读取模型列表。
     * 该方法专门服务“新增渠道商时先拉取模型再保存”的流程，不会把渠道写入数据库。
     */
    public Map<String, Object> getModelsByUpstream(OpenAiUpstreamItem upstream) {
        if (upstream == null || !StringUtils.hasText(upstream.getBaseUrl())) {
            throw new BusinessException("Base URL不能为空");
        }
        if (!StringUtils.hasText(upstream.getApiKey())) {
            throw new BusinessException("API Key不能为空");
        }
        return fetchModels(upstream.getBaseUrl().trim(), upstream.getApiKey().trim());
    }

    /**
     * 校验指定 URL/Key 是否能正常访问 `/v1/models`。
     */
    public OpenAiVerifyResponse verify(OpenAiVerifyRequest request) {
        if (!StringUtils.hasText(request.getUrl())) {
            throw new BusinessException("url不能为空");
        }
        if (!StringUtils.hasText(request.getKey())) {
            throw new BusinessException("key不能为空");
        }
        fetchModels(request.getUrl(), request.getKey());
        return OpenAiVerifyResponse.builder().success(true).build();
    }

    /**
     * 返回当前运行时网关配置，供 Python AI Gateway 转发前解析默认上游连接。
     */
    public OpenAiConfigResponse getEffectiveGatewayConfig() {
        return getConfig();
    }

    /**
     * 返回当前默认且启用的上游渠道；若不存在则返回 null。
     * 供 Python AI Gateway 转发链路读取运行时真实连接目标。
     */
    public OpenAiUpstreamItem getEffectiveDefaultUpstream() {
        OpenAiConfigResponse config = getConfig();
        List<OpenAiUpstreamItem> upstreams = normalizeUpstreams(config.getOpenaiUpstreams());
        if (upstreams.isEmpty()) {
            return null;
        }

        String targetId = resolveDefaultUpstreamId(config.getOpenaiDefaultUpstreamId(), upstreams);
        for (OpenAiUpstreamItem upstream : upstreams) {
            if (targetId.equals(upstream.getId()) && Boolean.TRUE.equals(upstream.getEnabled())) {
                return upstream;
            }
        }

        for (OpenAiUpstreamItem upstream : upstreams) {
            if (Boolean.TRUE.equals(upstream.getEnabled())) {
                return upstream;
            }
        }
        return null;
    }

    public OpenAiUpstreamItem getEnabledUpstreamById(String upstreamId) {
        if (!StringUtils.hasText(upstreamId)) {
            return null;
        }

        OpenAiConfigResponse config = getConfig();
        List<OpenAiUpstreamItem> upstreams = normalizeUpstreams(config.getOpenaiUpstreams());
        for (OpenAiUpstreamItem upstream : upstreams) {
            if (!upstreamId.trim().equals(upstream.getId())) {
                continue;
            }
            if (!Boolean.TRUE.equals(upstream.getEnabled())) {
                throw new BusinessException("所选上游渠道已禁用");
            }
            return upstream;
        }
        return null;
    }

    private Map<String, Object> fetchModels(String baseUrl, String apiKey) {
        try {
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(resolveV1Url(baseUrl, "/models")))
                    .timeout(Duration.ofSeconds(Math.max(5, timeoutSeconds)))
                    .header("Authorization", "Bearer " + apiKey)
                    .header("x-api-key", apiKey)
                    .header("Accept", "application/json")
                    .GET()
                    .build();

            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() >= 400) {
                throw new BusinessException("上游模型列表获取失败: HTTP " + response.statusCode() + " " + response.body());
            }
            return objectMapper.readValue(response.body(), MAP_TYPE);
        } catch (BusinessException exception) {
            throw exception;
        } catch (Exception exception) {
            throw new BusinessException("上游模型列表获取失败: " + rootMessage(exception));
        }
    }

    private Map<String, Object> loadConfigMap() {
        SystemConfigEntry entry = null;
        try {
            entry = systemConfigRepository.findByConfigKey(OPENAI_CONNECTION_CONFIG_KEY);
        } catch (Exception ignored) {
            entry = null;
        }

        Map<String, Object> defaults = defaultConfigMap();
        if (entry == null || entry.getConfigValue() == null || entry.getConfigValue().isEmpty()) {
            return defaults;
        }

        Map<String, Object> merged = new LinkedHashMap<>(defaults);
        merged.putAll(entry.getConfigValue());
        merged.put("OPENAI_API_BASE_URLS", normalizeStringList(stringListValue(merged.get("OPENAI_API_BASE_URLS"))));
        merged.put("OPENAI_API_KEYS", normalizeStringList(stringListValue(merged.get("OPENAI_API_KEYS"))));
        merged.put("OPENAI_API_CONFIGS", mapValue(merged.get("OPENAI_API_CONFIGS")));
        List<OpenAiUpstreamItem> upstreams = normalizeUpstreams(upstreamListValue(merged.get("OPENAI_UPSTREAMS")));
        if (upstreams.isEmpty()) {
            upstreams = buildDefaultUpstreams(
                    stringListValue(merged.get("OPENAI_API_BASE_URLS")),
                    stringListValue(merged.get("OPENAI_API_KEYS"))
            );
        }
        merged.put("OPENAI_UPSTREAMS", upstreamsToMapList(upstreams));
        merged.put("OPENAI_DEFAULT_UPSTREAM_ID", resolveDefaultUpstreamId(stringValue(merged.get("OPENAI_DEFAULT_UPSTREAM_ID")), upstreams));
        return merged;
    }

    private void ensureUpstreamTable() {
        openAiUpstreamRepository.ensureTable();
    }

    private void migrateLegacyUpstreamsIfNeeded() {
        if (openAiUpstreamRepository.countNotDeleted() > 0) {
            return;
        }

        Map<String, Object> legacyConfig = loadConfigMap();
        List<OpenAiUpstreamItem> upstreams = normalizeUpstreams(upstreamListValue(legacyConfig.get("OPENAI_UPSTREAMS")));
        if (upstreams.isEmpty()) {
            upstreams = buildDefaultUpstreams(
                    stringListValue(legacyConfig.get("OPENAI_API_BASE_URLS")),
                    stringListValue(legacyConfig.get("OPENAI_API_KEYS"))
            );
        }

        if (!upstreams.isEmpty()) {
            saveUpstreams(upstreams, stringValue(legacyConfig.get("OPENAI_DEFAULT_UPSTREAM_ID")));
        }
    }

    private List<OpenAiUpstreamItem> loadPersistedUpstreams() {
        return normalizeUpstreams(openAiUpstreamRepository.findAllNotDeleted().stream()
                .map(this::toUpstreamItem)
                .toList());
    }

    private OpenAiUpstreamItem toUpstreamItem(OpenAiUpstream upstream) {
        return OpenAiUpstreamItem.builder()
                .id(upstream.getId())
                .name(upstream.getName())
                .baseUrl(upstream.getBaseUrl())
                .apiKey(upstream.getApiKey())
                .enabled(upstream.getEnabled())
                .build();
    }

    private String loadDefaultUpstreamId(List<OpenAiUpstreamItem> upstreams) {
        for (OpenAiUpstream upstream : openAiUpstreamRepository.findAllNotDeleted()) {
            if (Boolean.TRUE.equals(upstream.getIsDefault())) {
                return upstream.getId();
            }
        }
        return upstreams.isEmpty() ? "" : upstreams.get(0).getId();
    }

    private Map<String, Object> loadLegacyApiConfigs() {
        return mapValue(loadConfigMap().get("OPENAI_API_CONFIGS"));
    }

    private void saveUpstreams(List<OpenAiUpstreamItem> upstreams, String defaultUpstreamId) {
        openAiUpstreamRepository.deleteAll();
        String resolvedDefaultId = resolveDefaultUpstreamId(defaultUpstreamId, upstreams);
        long now = System.currentTimeMillis();
        for (OpenAiUpstreamItem item : upstreams) {
            openAiUpstreamRepository.insert(OpenAiUpstream.builder()
                    .id(item.getId())
                    .name(item.getName())
                    .baseUrl(item.getBaseUrl())
                    .apiKey(item.getApiKey())
                    .enabled(item.getEnabled())
                    .isDefault(StringUtils.hasText(resolvedDefaultId) && resolvedDefaultId.equals(item.getId()))
                    .isDeleted(false)
                    .createdAt(now)
                    .updatedAt(now)
                    .build());
        }
    }

    private void saveConfigMap(Map<String, Object> configValue, String description) {
        long now = System.currentTimeMillis();
        SystemConfigEntry existing = systemConfigRepository.findByConfigKey(OPENAI_CONNECTION_CONFIG_KEY);
        if (existing == null) {
            systemConfigRepository.insert(SystemConfigEntry.builder()
                    .id("cfg_" + UUID.randomUUID().toString().replace("-", ""))
                    .configKey(OPENAI_CONNECTION_CONFIG_KEY)
                    .configValue(configValue)
                    .description(description)
                    .createdAt(now)
                    .updatedAt(now)
                    .build());
            return;
        }

        existing.setConfigValue(configValue);
        existing.setDescription(description);
        existing.setUpdatedAt(now);
        systemConfigRepository.updateByConfigKey(existing);
    }

    private Map<String, Object> defaultConfigMap() {
        List<String> baseUrls = StringUtils.hasText(defaultBaseUrl) ? List.of(defaultBaseUrl) : List.of();
        List<String> apiKeys = StringUtils.hasText(defaultApiKey) ? List.of(defaultApiKey) : List.of();

        Map<String, Object> defaults = new LinkedHashMap<>();
        defaults.put("ENABLE_OPENAI_API",
                !"mock".equalsIgnoreCase(defaultGatewayMode) && hasConnectionValue(baseUrls, apiKeys));
        defaults.put("OPENAI_API_BASE_URLS", baseUrls);
        defaults.put("OPENAI_API_KEYS", apiKeys);
        defaults.put("OPENAI_API_CONFIGS", new LinkedHashMap<>());
        List<OpenAiUpstreamItem> defaultUpstreams = buildDefaultUpstreams(baseUrls, apiKeys);
        defaults.put("OPENAI_UPSTREAMS", upstreamsToMapList(defaultUpstreams));
        defaults.put("OPENAI_DEFAULT_UPSTREAM_ID", defaultUpstreams.isEmpty() ? "" : defaultUpstreams.get(0).getId());
        return defaults;
    }

    private String selectBaseUrl(OpenAiConfigResponse config, Integer urlIdx) {
        List<OpenAiUpstreamItem> upstreams = normalizeUpstreams(config.getOpenaiUpstreams());
        if (!upstreams.isEmpty()) {
            int index = normalizeIndex(urlIdx, upstreams.size());
            OpenAiUpstreamItem upstream = upstreams.get(index);
            if (!StringUtils.hasText(upstream.getBaseUrl())) {
                throw new BusinessException("所选上游未配置Base URL");
            }
            return upstream.getBaseUrl().trim();
        }
        List<String> urls = normalizeStringList(config.getOpenaiApiBaseUrls());
        if (urls.isEmpty()) {
            throw new BusinessException("尚未配置上游Base URL");
        }
        int index = normalizeIndex(urlIdx, urls.size());
        return urls.get(index);
    }

    private String selectApiKey(OpenAiConfigResponse config, Integer urlIdx) {
        List<OpenAiUpstreamItem> upstreams = normalizeUpstreams(config.getOpenaiUpstreams());
        if (!upstreams.isEmpty()) {
            int index = normalizeIndex(urlIdx, upstreams.size());
            OpenAiUpstreamItem upstream = upstreams.get(index);
            if (!StringUtils.hasText(upstream.getApiKey())) {
                throw new BusinessException("所选上游未配置API Key");
            }
            return upstream.getApiKey().trim();
        }
        List<String> keys = normalizeStringList(config.getOpenaiApiKeys());
        if (keys.isEmpty()) {
            throw new BusinessException("尚未配置上游API Key");
        }
        int index = normalizeIndex(urlIdx, keys.size());
        return keys.get(index);
    }

    private int normalizeIndex(Integer urlIdx, int size) {
        int index = urlIdx == null ? 0 : urlIdx;
        if (index < 0 || index >= size) {
            throw new BusinessException("urlIdx超出范围");
        }
        return index;
    }

    private boolean hasConnectionValue(List<String> urls, List<String> keys) {
        return !normalizeStringList(urls).isEmpty() && !normalizeStringList(keys).isEmpty();
    }

    private String resolveV1Url(String baseUrl, String pathUnderV1) {
        String normalizedBaseUrl = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        normalizedBaseUrl = stripOpenAiEndpointPath(normalizedBaseUrl);
        String normalizedPath = pathUnderV1.startsWith("/") ? pathUnderV1 : "/" + pathUnderV1;
        if (normalizedBaseUrl.endsWith("/v1")) {
            return normalizedBaseUrl + normalizedPath;
        }
        return normalizedBaseUrl + "/v1" + normalizedPath;
    }

    /**
     * 兼容把完整 OpenAI endpoint 保存为 baseUrl 的配置，保证模型列表仍请求 `/v1/models`。
     */
    private String stripOpenAiEndpointPath(String normalizedBaseUrl) {
        String result = normalizedBaseUrl;
        String lower = result.toLowerCase();
        for (String suffix : List.of("/chat/completions", "/responses")) {
            if (lower.endsWith(suffix)) {
                result = result.substring(0, result.length() - suffix.length());
                break;
            }
        }
        return result.endsWith("/") ? result.substring(0, result.length() - 1) : result;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> mapValue(Object value) {
        if (value instanceof Map<?, ?> map) {
            return new LinkedHashMap<>((Map<String, Object>) map);
        }
        return new LinkedHashMap<>();
    }

    @SuppressWarnings("unchecked")
    private List<String> stringListValue(Object value) {
        if (value instanceof List<?> list) {
            return list.stream()
                    .map(item -> item == null ? null : String.valueOf(item))
                    .filter(StringUtils::hasText)
                    .collect(Collectors.toList());
        }
        return List.of();
    }

    private List<String> normalizeStringList(List<String> values) {
        if (values == null) {
            return List.of();
        }
        return values.stream()
                .filter(StringUtils::hasText)
                .map(String::trim)
                .toList();
    }

    private List<OpenAiUpstreamItem> buildDefaultUpstreams(List<String> baseUrls, List<String> apiKeys) {
        int size = Math.min(baseUrls.size(), apiKeys.size());
        if (size <= 0) {
            return List.of();
        }

        List<OpenAiUpstreamItem> upstreams = new ArrayList<>();
        for (int index = 0; index < size; index++) {
            String baseUrl = baseUrls.get(index);
            String apiKey = apiKeys.get(index);
            if (!StringUtils.hasText(baseUrl) || !StringUtils.hasText(apiKey)) {
                continue;
            }
            upstreams.add(OpenAiUpstreamItem.builder()
                    .id("default_" + index)
                    .name(index == 0 ? "Default Upstream" : "Default Upstream " + (index + 1))
                    .baseUrl(baseUrl.trim())
                    .apiKey(apiKey.trim())
                    .enabled(true)
                    .build());
        }
        return upstreams;
    }

    @SuppressWarnings("unchecked")
    private List<OpenAiUpstreamItem> upstreamListValue(Object value) {
        if (!(value instanceof List<?> list)) {
            return List.of();
        }

        List<OpenAiUpstreamItem> upstreams = new ArrayList<>();
        for (Object item : list) {
            if (!(item instanceof Map<?, ?> rawMap)) {
                continue;
            }
            Map<String, Object> map = (Map<String, Object>) rawMap;
            OpenAiUpstreamItem upstream = OpenAiUpstreamItem.builder()
                    .id(firstStringValue(map, "id", "ID"))
                    .name(firstStringValue(map, "name", "NAME"))
                    .baseUrl(firstStringValue(map, "baseUrl", "base_url", "BASE_URL"))
                    .apiKey(firstStringValue(map, "apiKey", "api_key", "API_KEY"))
                    .enabled(firstBooleanValue(map, "enabled", "is_enabled", "IS_ENABLED", "ENABLED"))
                    .build();
            upstreams.add(upstream);
        }
        return upstreams;
    }

    private String firstStringValue(Map<String, Object> map, String... keys) {
        for (String key : keys) {
            if (map.containsKey(key)) {
                String value = stringValue(map.get(key));
                if (StringUtils.hasText(value)) {
                    return value;
                }
            }
        }
        return null;
    }

    private Boolean firstBooleanValue(Map<String, Object> map, String... keys) {
        for (String key : keys) {
            if (map.containsKey(key)) {
                Object value = map.get(key);
                if (value instanceof Boolean booleanValue) {
                    return booleanValue;
                }
                if (value != null && StringUtils.hasText(String.valueOf(value))) {
                    return Boolean.parseBoolean(String.valueOf(value));
                }
            }
        }
        return null;
    }

    private List<OpenAiUpstreamItem> normalizeUpstreams(List<OpenAiUpstreamItem> upstreams) {
        if (upstreams == null || upstreams.isEmpty()) {
            return List.of();
        }

        List<OpenAiUpstreamItem> normalized = new ArrayList<>();
        int sequence = 1;
        for (OpenAiUpstreamItem upstream : upstreams) {
            if (upstream == null) {
                continue;
            }
            String baseUrl = stringValue(upstream.getBaseUrl());
            String apiKey = stringValue(upstream.getApiKey());
            if (!StringUtils.hasText(baseUrl) || !StringUtils.hasText(apiKey)) {
                continue;
            }
            String id = StringUtils.hasText(upstream.getId()) ? upstream.getId().trim() : "upstream_" + sequence;
            String name = StringUtils.hasText(upstream.getName()) ? upstream.getName().trim() : "Upstream " + sequence;
            normalized.add(OpenAiUpstreamItem.builder()
                    .id(id)
                    .name(name)
                    .baseUrl(baseUrl.trim())
                    .apiKey(apiKey.trim())
                    .enabled(upstream.getEnabled() == null || upstream.getEnabled())
                    .build());
            sequence += 1;
        }
        return normalized;
    }

    private List<Map<String, Object>> upstreamsToMapList(List<OpenAiUpstreamItem> upstreams) {
        if (upstreams == null || upstreams.isEmpty()) {
            return List.of();
        }

        List<Map<String, Object>> values = new ArrayList<>();
        for (OpenAiUpstreamItem upstream : upstreams) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", upstream.getId());
            item.put("name", upstream.getName());
            item.put("baseUrl", upstream.getBaseUrl());
            item.put("apiKey", upstream.getApiKey());
            item.put("enabled", upstream.getEnabled());
            values.add(item);
        }
        return values;
    }

    private String resolveDefaultUpstreamId(String requestedId, List<OpenAiUpstreamItem> upstreams) {
        if (upstreams == null || upstreams.isEmpty()) {
            return "";
        }

        if (StringUtils.hasText(requestedId)) {
            for (OpenAiUpstreamItem upstream : upstreams) {
                if (requestedId.trim().equals(upstream.getId())) {
                    return upstream.getId();
                }
            }
        }

        for (OpenAiUpstreamItem upstream : upstreams) {
            if (Boolean.TRUE.equals(upstream.getEnabled())) {
                return upstream.getId();
            }
        }
        return upstreams.get(0).getId();
    }

    private OpenAiUpstreamItem selectUpstream(OpenAiConfigResponse config, String upstreamId) {
        List<OpenAiUpstreamItem> upstreams = normalizeUpstreams(config.getOpenaiUpstreams());
        if (upstreams.isEmpty()) {
            throw new BusinessException("尚未配置上游渠道");
        }

        String targetId = resolveDefaultUpstreamId(
                StringUtils.hasText(upstreamId) ? upstreamId : config.getOpenaiDefaultUpstreamId(),
                upstreams
        );

        for (OpenAiUpstreamItem upstream : upstreams) {
            if (!targetId.equals(upstream.getId())) {
                continue;
            }
            if (!Boolean.TRUE.equals(upstream.getEnabled())) {
                throw new BusinessException("所选上游渠道已禁用");
            }
            return upstream;
        }
        throw new BusinessException("所选上游渠道不存在");
    }

    private boolean booleanValue(Object value) {
        return Boolean.TRUE.equals(value);
    }

    private String stringValue(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    private String rootMessage(Throwable throwable) {
        Throwable current = throwable;
        while (current.getCause() != null && current.getCause() != current) {
            current = current.getCause();
        }
        return current.getMessage() == null || current.getMessage().isBlank()
                ? current.getClass().getSimpleName()
                : current.getMessage();
    }
}
