package com.mygpt.javabackend.model.service;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.mygpt.javabackend.model.dto.BaseModelItemResponse;
import com.mygpt.javabackend.model.dto.ModelItemResponse;
import com.mygpt.javabackend.model.dto.ModelListResponse;
import com.mygpt.javabackend.model.entity.ModelConfig;
import com.mygpt.javabackend.model.repository.ModelConfigRepository;
import com.mygpt.javabackend.openai.dto.OpenAiUpstreamItem;
import com.mygpt.javabackend.openai.service.OpenAiConfigService;
import com.mygpt.javabackend.system.service.AdminConfigService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/**
 * 负责第一阶段前台模型查询和模型头像读取。
 */
@Slf4j
@Service
public class ModelQueryService {

    private static final String DEFAULT_PROFILE_IMAGE_URL = "/static/favicon.png";
    private static final int DEFAULT_ROUTE_WEIGHT = 100;

    private final ModelConfigRepository modelConfigRepository;
    private final ChatModelClientFactory chatModelClientFactory;
    private final OpenAiConfigService openAiConfigService;
    private final AdminConfigService adminConfigService;

    public ModelQueryService(
            ModelConfigRepository modelConfigRepository,
            ChatModelClientFactory chatModelClientFactory,
            OpenAiConfigService openAiConfigService,
            AdminConfigService adminConfigService
    ) {
        this.modelConfigRepository = modelConfigRepository;
        this.chatModelClientFactory = chatModelClientFactory;
        this.openAiConfigService = openAiConfigService;
        this.adminConfigService = adminConfigService;
    }

    /**
     * 返回前端模型列表。
     * 只返回管理员已导入、启用且未删除的本地模型配置；上游存在但未导入的模型不会展示给用户。
     */
    public ModelListResponse<ModelItemResponse> getModels() {
        List<ModelConfig> modelConfigs = modelConfigRepository.findActiveModels();
        if (modelConfigs == null || modelConfigs.isEmpty()) {
            return ModelListResponse.<ModelItemResponse>builder()
                    .data(List.of())
                    .build();
        }

        Map<String, List<ModelConfig>> modelPools = new LinkedHashMap<>();
        for (ModelConfig modelConfig : modelConfigs) {
            if (!isChatCompletionModel(modelConfig)) {
                continue;
            }
            String logicalModelId = resolveLogicalModelId(modelConfig);
            if (!StringUtils.hasText(logicalModelId)) {
                continue;
            }
            modelPools.computeIfAbsent(logicalModelId, key -> new ArrayList<>()).add(modelConfig);
        }

        return ModelListResponse.<ModelItemResponse>builder()
                .data(modelPools.entrySet().stream()
                        .map(entry -> toModelPoolItemResponse(entry.getKey(), entry.getValue()))
                        .toList())
                .build();
    }

    /**
     * 返回基础模型列表。
     * 若真实上游已配置，则优先从上游模型列表提取 id 和 name，避免后台管理页只能看到本地占位模型。
     */
    public ModelListResponse<BaseModelItemResponse> getBaseModels() {
        List<ModelItemResponse> upstreamModels = loadUpstreamModels();
        if (!upstreamModels.isEmpty()) {
            return ModelListResponse.<BaseModelItemResponse>builder()
                    .data(upstreamModels.stream()
                            .map(model -> BaseModelItemResponse.builder().id(model.getId()).name(model.getName()).build())
                            .toList())
                    .build();
        }

        List<ModelConfig> modelConfigs = modelConfigRepository.findActiveModels();
        if (modelConfigs == null || modelConfigs.isEmpty()) {
            return ModelListResponse.<BaseModelItemResponse>builder()
                    .data(List.of(BaseModelItemResponse.builder().id("gpt-4o-mini").name("gpt-4o-mini").build()))
                    .build();
        }

        return ModelListResponse.<BaseModelItemResponse>builder()
                .data(modelConfigs.stream()
                        .map(model -> BaseModelItemResponse.builder().id(model.getId()).name(model.getName()).build())
                        .toList())
                .build();
    }

    /**
     * 返回模型头像图片或头像地址重定向结果，供浏览器 img 标签直接访问。
     */
    public ResponseEntity<?> getModelProfileImage(String modelId) {
        ModelConfig modelConfig = modelConfigRepository.findById(modelId);
        String profileImageUrl = resolveProfileImageUrl(modelConfig);

        if (!StringUtils.hasText(profileImageUrl)) {
            return redirect(defaultProfileImageUrl());
        }
        if (profileImageUrl.startsWith("data:image/")) {
            return imageFromDataUri(profileImageUrl);
        }
        return redirect(profileImageUrl);
    }

    /**
     * 当上游网关已配置时，尽量直接读取真实模型列表。
     * 如果拉取失败，不向前端抛错，而是平滑回退到本地模型配置，避免前端启动被上游短暂故障打断。
     */
    private List<ModelItemResponse> loadUpstreamModels() {
        var chatModelClient = chatModelClientFactory.currentClient();
        if (!chatModelClient.isRealGatewayEnabled()) {
            return List.of();
        }

        try {
            return chatModelClient.listModels().stream()
                    .map(this::toUpstreamModelItemResponse)
                    .toList();
        } catch (Exception exception) {
            log.warn("真实上游模型列表拉取失败，回退到本地模型配置: {}", exception.getMessage());
            return List.of();
        }
    }

    /**
     * 前台只暴露“逻辑模型”，不暴露具体上游渠道。聊天请求进来后再由网关按 route_weight 选路。
     */
    private ModelItemResponse toModelPoolItemResponse(String logicalModelId, List<ModelConfig> pool) {
        ModelConfig primary = pool == null || pool.isEmpty() ? null : pool.get(0);
        Map<String, Object> meta = normalizeMeta(primary);
        Map<String, Object> params = primary == null || primary.getParamsJson() == null
                ? new LinkedHashMap<>()
                : new LinkedHashMap<>(primary.getParamsJson());
        removeRouteOnlyParams(params);
        params.put("model_pool_size", pool == null ? 0 : pool.size());
        params.put("model_pool_total_weight", pool == null ? 0 : pool.stream().mapToInt(this::resolveRouteWeight).sum());
        ModelItemResponse.MetaInfo metaInfo = ModelItemResponse.MetaInfo.builder()
                .description(stringValue(meta.get("description"), primary == null ? null : primary.getDescription()))
                .profileImageUrl(resolveProfileImageUrl(primary))
                .capabilities(capabilities(meta))
                .build();
        return ModelItemResponse.builder()
                .id(logicalModelId)
                .name(resolveModelPoolName(logicalModelId, pool))
                .ownedBy(resolvePoolOwnedBy(pool))
                .external(primary == null || isExternal(primary.getProvider()))
                .connectionType(primary == null || isExternal(primary.getProvider()) ? "external" : "local")
                .baseModelId(logicalModelId)
                .upstreamId(null)
                .meta(metaInfo)
                .params(params)
                .isActive(true)
                .info(ModelItemResponse.ModelInfo.builder()
                        .baseModelId(logicalModelId)
                        .upstreamId(null)
                        .userId(null)
                        .meta(metaInfo)
                        .params(params)
                        .build())
                .build();
    }

    private String resolveLogicalModelId(ModelConfig modelConfig) {
        if (modelConfig == null) {
            return "";
        }
        if (StringUtils.hasText(modelConfig.getBaseModelId())) {
            return modelConfig.getBaseModelId().trim();
        }
        String paramsModel = firstString(modelConfig.getParamsJson(), "model", "base_model_id", "baseModelId");
        if (StringUtils.hasText(paramsModel)) {
            return paramsModel;
        }
        return stripRoutePrefix(modelConfig.getId());
    }

    private String resolveModelPoolName(String logicalModelId, List<ModelConfig> pool) {
        if (pool == null || pool.isEmpty()) {
            return logicalModelId;
        }
        ModelConfig primary = pool.get(0);
        if (pool.size() == 1 && StringUtils.hasText(primary.getName())) {
            return primary.getName();
        }
        return logicalModelId;
    }

    private String resolvePoolOwnedBy(List<ModelConfig> pool) {
        if (pool == null || pool.isEmpty()) {
            return "openai";
        }
        if (pool.size() > 1) {
            return "model-pool";
        }
        return resolveOwnedBy(pool.get(0).getProvider());
    }

    private void removeRouteOnlyParams(Map<String, Object> params) {
        if (params == null) {
            return;
        }
        params.remove("model");
        params.remove("upstream_id");
        params.remove("upstreamId");
        params.remove("base_model_id");
        params.remove("baseModelId");
        params.remove("base_url");
        params.remove("baseUrl");
        params.remove("api_key");
        params.remove("apiKey");
        params.remove("route_weight");
    }

    private int resolveRouteWeight(ModelConfig modelConfig) {
        if (modelConfig == null) {
            return DEFAULT_ROUTE_WEIGHT;
        }
        Map<String, Object> params = modelConfig.getParamsJson();
        if (params == null) {
            return DEFAULT_ROUTE_WEIGHT;
        }
        Object value = params.get("route_weight");
        if (value instanceof Number number && number.intValue() > 0) {
            return number.intValue();
        }
        if (value instanceof String text && StringUtils.hasText(text)) {
            try {
                int parsed = Integer.parseInt(text.trim());
                return parsed > 0 ? parsed : DEFAULT_ROUTE_WEIGHT;
            } catch (NumberFormatException exception) {
                return DEFAULT_ROUTE_WEIGHT;
            }
        }
        return DEFAULT_ROUTE_WEIGHT;
    }

    private String stripRoutePrefix(String modelId) {
        if (!StringUtils.hasText(modelId)) {
            return "";
        }
        int separatorIndex = modelId.indexOf('/');
        if (separatorIndex >= 0 && separatorIndex < modelId.length() - 1) {
            return modelId.substring(separatorIndex + 1);
        }
        return modelId;
    }

    /**
     * 返回给前端的模型对象必须携带稳定的上游唯一 ID，后续聊天请求再把该 ID 带回后端。
     * 新模型优先使用 params.upstream_id；旧模型若只保存了 provider，则按已启用上游的 id/name 做兼容映射。
     */
    private String resolveModelUpstreamId(ModelConfig modelConfig, Map<String, Object> params) {
        String explicitUpstreamId = firstString(params, "upstream_id", "upstreamId");
        if (StringUtils.hasText(explicitUpstreamId)) {
            return explicitUpstreamId;
        }
        if (modelConfig == null || !StringUtils.hasText(modelConfig.getProvider())) {
            return "";
        }

        String provider = modelConfig.getProvider().trim();
        try {
            List<OpenAiUpstreamItem> upstreams = openAiConfigService.getConfig().getOpenaiUpstreams();
            if (upstreams == null || upstreams.isEmpty()) {
                return "";
            }
            for (OpenAiUpstreamItem upstream : upstreams) {
                if (!Boolean.TRUE.equals(upstream.getEnabled())) {
                    continue;
                }
                if (provider.equalsIgnoreCase(stringValue(upstream.getId(), ""))
                        || provider.equalsIgnoreCase(stringValue(upstream.getName(), ""))) {
                    return upstream.getId();
                }
            }
        } catch (Exception exception) {
            log.warn("解析模型上游唯一 ID 失败: model={}, provider={}, message={}",
                    modelConfig.getId(), provider, exception.getMessage());
        }
        return "";
    }

    private boolean isChatCompletionModel(ModelConfig modelConfig) {
        if (modelConfig == null || !StringUtils.hasText(modelConfig.getId())) {
            return false;
        }

        Map<String, Object> params = modelConfig.getParamsJson() == null
                ? Collections.emptyMap()
                : modelConfig.getParamsJson();
        Map<String, Object> meta = modelConfig.getMetaJson() == null
                ? Collections.emptyMap()
                : modelConfig.getMetaJson();
        return isChatCompletionModel(modelConfig.getId(), params, meta);
    }

    private boolean isChatCompletionModel(String id, Map<String, Object> params, ModelItemResponse.MetaInfo metaInfo) {
        Map<String, Object> meta = new LinkedHashMap<>();
        if (metaInfo != null) {
            meta.put("description", metaInfo.getDescription());
            meta.put("profile_image_url", metaInfo.getProfileImageUrl());
            meta.put("capabilities", metaInfo.getCapabilities());
        }
        return isChatCompletionModel(id, params, meta);
    }

    private boolean isChatCompletionModel(String id, Map<String, Object> params, Map<String, Object> meta) {
        if (!StringUtils.hasText(id)) {
            return false;
        }

        String modelId = id.trim().toLowerCase();
        if (modelId.contains("image") || modelId.contains("embedding") || modelId.contains("rerank")) {
            return false;
        }

        Map<String, Object> safeParams = params == null ? Collections.emptyMap() : params;
        String endpoint = stringValue(safeParams.get("endpoint"), "");
        if (StringUtils.hasText(endpoint)) {
            String normalizedEndpoint = endpoint.toLowerCase();
            return normalizedEndpoint.contains("/chat/completions")
                    || normalizedEndpoint.contains("/responses");
        }

        Map<String, Object> safeMeta = meta == null ? Collections.emptyMap() : meta;
        Object type = safeMeta.get("type");
        if (type == null) {
            type = safeMeta.get("model_type");
        }
        if (type != null) {
            String normalizedType = String.valueOf(type).trim().toLowerCase();
            return normalizedType.isEmpty()
                    || "chat".equals(normalizedType)
                    || "text".equals(normalizedType)
                    || "completion".equals(normalizedType)
                    || "chat_completion".equals(normalizedType)
                    || "response".equals(normalizedType)
                    || "responses".equals(normalizedType);
        }

        return true;
    }

    /**
     * 将 `/v1/models` 返回的 OpenAI 风格模型对象转换为前端需要的数据结构。
     * 上游通常只返回 id / owned_by 等少量字段，因此这里补齐默认 meta 和 capabilities。
     */
    @SuppressWarnings("unchecked")
    private ModelItemResponse toUpstreamModelItemResponse(Map<String, Object> upstreamModel) {
        String modelId = stringValue(upstreamModel.get("id"), "unknown-model");
        String ownedBy = stringValue(upstreamModel.get("owned_by"), "openai");
        String name = stringValue(upstreamModel.get("name"), modelId);

        Map<String, Object> meta = new LinkedHashMap<>();
        Object upstreamMeta = upstreamModel.get("meta");
        if (upstreamMeta instanceof Map<?, ?> metaMap) {
            meta.putAll((Map<String, Object>) metaMap);
        }

        String description = stringValue(meta.get("description"), "upstream model");
        String profileImageUrl = stringValue(meta.get("profile_image_url"), defaultProfileImageUrl());
        ModelItemResponse.MetaInfo metaInfo = ModelItemResponse.MetaInfo.builder()
                .description(description)
                .profileImageUrl(profileImageUrl)
                .capabilities(capabilities(meta))
                .build();

        return ModelItemResponse.builder()
                .id(modelId)
                .name(name)
                .ownedBy(ownedBy)
                .external(true)
                .connectionType("external")
                .baseModelId(null)
                .upstreamId(null)
                .meta(metaInfo)
                .params(Collections.emptyMap())
                .isActive(true)
                .info(ModelItemResponse.ModelInfo.builder()
                        .baseModelId(null)
                        .upstreamId(null)
                        .userId(null)
                        .meta(metaInfo)
                        .params(Collections.emptyMap())
                        .build())
                .build();
    }

    private ModelItemResponse defaultModel() {
        ModelItemResponse.MetaInfo metaInfo = ModelItemResponse.MetaInfo.builder()
                .description("default model")
                .profileImageUrl(defaultProfileImageUrl())
                .capabilities(defaultCapabilities())
                .build();
        return ModelItemResponse.builder()
                .id("gpt-4o-mini")
                .name("gpt-4o-mini")
                .ownedBy("openai")
                .external(true)
                .connectionType("external")
                .baseModelId(null)
                .upstreamId(null)
                .meta(metaInfo)
                .params(Collections.emptyMap())
                .isActive(true)
                .info(ModelItemResponse.ModelInfo.builder()
                        .baseModelId(null)
                        .upstreamId(null)
                        .userId(null)
                        .meta(metaInfo)
                        .params(Collections.emptyMap())
                        .build())
                .build();
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> normalizeMeta(ModelConfig modelConfig) {
        Map<String, Object> meta = new LinkedHashMap<>();
        if (modelConfig != null && modelConfig.getMetaJson() != null) {
            meta.putAll(modelConfig.getMetaJson());
        }
        if (modelConfig != null && !meta.containsKey("description") && StringUtils.hasText(modelConfig.getDescription())) {
            meta.put("description", modelConfig.getDescription());
        }
        if (modelConfig != null && !meta.containsKey("profile_image_url") && StringUtils.hasText(modelConfig.getProfileImageUrl())) {
            meta.put("profile_image_url", modelConfig.getProfileImageUrl());
        }
        if (!(meta.get("capabilities") instanceof Map<?, ?>)) {
            meta.put("capabilities", defaultCapabilities());
        } else {
            Map<String, Object> mergedCapabilities = new LinkedHashMap<>(defaultCapabilities());
            mergedCapabilities.putAll((Map<String, Object>) meta.get("capabilities"));
            meta.put("capabilities", mergedCapabilities);
        }
        return meta;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> capabilities(Map<String, Object> meta) {
        Object capabilities = meta.get("capabilities");
        if (capabilities instanceof Map<?, ?> map) {
            return new LinkedHashMap<>((Map<String, Object>) map);
        }
        return defaultCapabilities();
    }

    private Map<String, Object> defaultCapabilities() {
        Map<String, Object> capabilities = new LinkedHashMap<>();
        capabilities.put("vision", true);
        capabilities.put("file_upload", true);
        capabilities.put("web_search", false);
        capabilities.put("image_generation", false);
        capabilities.put("code_interpreter", false);
        capabilities.put("terminal", false);
        capabilities.put("citations", true);
        capabilities.put("usage", true);
        capabilities.put("status_updates", true);
        return capabilities;
    }

    private String resolveProfileImageUrl(ModelConfig modelConfig) {
        if (modelConfig == null) {
            return defaultProfileImageUrl();
        }
        Map<String, Object> meta = modelConfig.getMetaJson() == null ? Collections.emptyMap() : modelConfig.getMetaJson();
        Object metaProfileImageUrl = meta.get("profile_image_url");
        if (metaProfileImageUrl != null && StringUtils.hasText(String.valueOf(metaProfileImageUrl))) {
            return String.valueOf(metaProfileImageUrl);
        }
        if (StringUtils.hasText(modelConfig.getProfileImageUrl())) {
            return modelConfig.getProfileImageUrl();
        }
        return defaultProfileImageUrl();
    }

    private String resolveOwnedBy(String provider) {
        if ("ollama".equalsIgnoreCase(provider)) {
            return "ollama";
        }
        if ("arena".equalsIgnoreCase(provider)) {
            return "arena";
        }
        return "openai";
    }

    private boolean isExternal(String provider) {
        return !"ollama".equalsIgnoreCase(provider);
    }

    private String stringValue(Object value, String fallback) {
        if (value != null && StringUtils.hasText(String.valueOf(value))) {
            return String.valueOf(value);
        }
        return fallback;
    }

    private String firstString(Map<String, Object> params, String... keys) {
        if (params == null || params.isEmpty()) {
            return "";
        }
        for (String key : keys) {
            Object value = params.get(key);
            if (value != null && StringUtils.hasText(String.valueOf(value))) {
                return String.valueOf(value).trim();
            }
        }
        return "";
    }

    private ResponseEntity<Void> redirect(String imageUrl) {
        String target = StringUtils.hasText(imageUrl) ? imageUrl : defaultProfileImageUrl();
        return ResponseEntity.status(302)
                .cacheControl(CacheControl.noCache())
                .location(URI.create(target))
                .build();
    }

    private ResponseEntity<?> imageFromDataUri(String dataUri) {
        int commaIndex = dataUri.indexOf(',');
        if (commaIndex < 0) {
            return redirect(defaultProfileImageUrl());
        }

        String header = dataUri.substring(0, commaIndex);
        String dataPart = dataUri.substring(commaIndex + 1);
        String mediaTypeValue = header.substring("data:".length(), header.indexOf(';'));

        byte[] bytes = Base64.getDecoder().decode(dataPart.getBytes(StandardCharsets.UTF_8));
        return ResponseEntity.ok()
                .header(HttpHeaders.CACHE_CONTROL, CacheControl.noCache().getHeaderValue())
                .contentType(MediaType.parseMediaType(mediaTypeValue))
                .body(bytes);
    }

    private String defaultProfileImageUrl() {
        String configured = adminConfigService.getDefaultModelAvatarUrl();
        return StringUtils.hasText(configured) ? configured : DEFAULT_PROFILE_IMAGE_URL;
    }
}
