package com.mygpt.javabackend.model.service;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;

import com.mygpt.javabackend.common.exception.BusinessException;
import com.mygpt.javabackend.model.dto.CreateModelRequest;
import com.mygpt.javabackend.model.dto.ModelAdminListItemResponse;
import com.mygpt.javabackend.model.dto.ModelAdminResponse;
import com.mygpt.javabackend.model.dto.ModelOperationResponse;
import com.mygpt.javabackend.model.dto.ModelToggleResponse;
import com.mygpt.javabackend.model.dto.UpdateModelAccessRequest;
import com.mygpt.javabackend.model.dto.UpdateModelRequest;
import com.mygpt.javabackend.model.entity.ModelConfig;
import com.mygpt.javabackend.model.repository.ModelConfigRepository;
import com.mygpt.javabackend.openai.dto.OpenAiUpstreamItem;
import com.mygpt.javabackend.openai.service.OpenAiConfigService;
import com.mygpt.javabackend.system.service.AdminConfigService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/**
 * 负责第二阶段后台模型管理能力。
 * 当前实现以 MySQL 表 `model_config` 为单一数据源，先把管理闭环跑通。
 */
@Slf4j
@Service
public class ModelAdminService {

    private static final int PAGE_SIZE = 50;
    private static final int DEFAULT_ROUTE_WEIGHT = 100;

    private final ModelConfigRepository modelConfigRepository;
    private final AdminConfigService adminConfigService;
    private final OpenAiConfigService openAiConfigService;
    private final int defaultContextWindowTokens;

    public ModelAdminService(
            ModelConfigRepository modelConfigRepository,
            AdminConfigService adminConfigService,
            OpenAiConfigService openAiConfigService,
            @Value("${app.chat-context.default-context-window-tokens}") int defaultContextWindowTokens
    ) {
        this.modelConfigRepository = modelConfigRepository;
        this.adminConfigService = adminConfigService;
        this.openAiConfigService = openAiConfigService;
        this.defaultContextWindowTokens = defaultContextWindowTokens;
    }

    /**
     * 旧数据可能只有 endpoint，没有模型窗口。启动后补齐一次，保证前台模型列表能直接读到上下文预算元数据。
     */
    @EventListener(ApplicationReadyEvent.class)
    public void backfillDefaultContextWindowParams() {
        try {
            List<ModelConfig> modelConfigs = modelConfigRepository.findAllNotDeleted();
            if (modelConfigs == null || modelConfigs.isEmpty()) {
                return;
            }

            int updatedCount = 0;
            long now = System.currentTimeMillis();
            for (ModelConfig modelConfig : modelConfigs) {
                Map<String, Object> normalizedParams = normalizeParams(modelConfig.getParamsJson(), null);
                if (normalizedParams.equals(modelConfig.getParamsJson())) {
                    continue;
                }
                modelConfig.setParamsJson(normalizedParams);
                modelConfig.setUpdatedAt(now);
                modelConfigRepository.update(modelConfig);
                updatedCount += 1;
            }

            if (updatedCount > 0) {
                log.info("已为 {} 个模型补齐默认上下文窗口配置", updatedCount);
            }
        } catch (Exception exception) {
            log.warn("模型上下文窗口默认配置补齐失败: {}", exception.getMessage());
        }
    }

    /**
     * 返回后台模型列表。
     * 第一版先在服务层完成查询过滤、标签过滤和排序，避免仓储层动态 SQL 过度膨胀。
     */
    public List<ModelAdminListItemResponse> getModelList(
            String query,
            String viewOption,
            String tag,
            String orderBy,
            String direction,
            Integer page
    ) {
        Stream<ModelConfig> stream = modelConfigRepository.findAllNotDeleted().stream();

        if (StringUtils.hasText(query)) {
            String normalizedQuery = query.trim().toLowerCase();
            stream = stream.filter(model -> containsIgnoreCase(model.getId(), normalizedQuery)
                    || containsIgnoreCase(model.getName(), normalizedQuery)
                    || containsIgnoreCase(model.getBaseModelId(), normalizedQuery)
                    || containsIgnoreCase(model.getProvider(), normalizedQuery));
        }

        if (StringUtils.hasText(viewOption)) {
            String normalizedViewOption = viewOption.trim().toLowerCase();
            if ("active".equals(normalizedViewOption)) {
                stream = stream.filter(model -> Boolean.TRUE.equals(model.getIsActive()));
            } else if ("inactive".equals(normalizedViewOption)) {
                stream = stream.filter(model -> !Boolean.TRUE.equals(model.getIsActive()));
            }
        }

        if (StringUtils.hasText(tag)) {
            String normalizedTag = tag.trim().toLowerCase();
            stream = stream.filter(model -> extractTags(model).stream()
                    .anyMatch(item -> normalizedTag.equalsIgnoreCase(item)));
        }

        Comparator<ModelConfig> comparator = modelComparator(orderBy, direction);
        List<ModelConfig> filtered = stream.sorted(comparator).toList();
        int currentPage = page == null || page < 1 ? 1 : page;
        int start = Math.max((currentPage - 1) * PAGE_SIZE, 0);
        if (start >= filtered.size()) {
            return Collections.emptyList();
        }
        int end = Math.min(start + PAGE_SIZE, filtered.size());

        return filtered.subList(start, end).stream()
                .map(this::toListItemResponse)
                .toList();
    }

    /**
     * 返回当前模型配置中出现过的标签列表。
     */
    public List<String> getModelTags() {
        LinkedHashSet<String> tags = new LinkedHashSet<>();
        for (ModelConfig modelConfig : modelConfigRepository.findAllNotDeleted()) {
            for (String tag : extractTags(modelConfig)) {
                if (StringUtils.hasText(tag)) {
                    tags.add(tag);
                }
            }
        }
        return new ArrayList<>(tags);
    }

    /**
     * 创建新模型配置。
     */
    public ModelAdminResponse createModel(CreateModelRequest request) {
        Map<String, Object> normalizedParams = normalizeParams(request.getParams(), request.getUpstreamId());
        ModelRouteIdentity routeIdentity = resolveCreateRouteIdentity(request, normalizedParams);
        validateModelRequest(routeIdentity.routeModelId(), request.getName());
        ModelConfig existing = modelConfigRepository.findAnyById(routeIdentity.routeModelId());
        if (existing != null && !Boolean.TRUE.equals(existing.getIsDeleted())) {
            throw new BusinessException(routeIdentity.hasUpstream()
                    ? "该上游渠道下模型已存在"
                    : "模型ID已存在");
        }
        if (hasActiveRouteDuplicate(routeIdentity, null)) {
            throw new BusinessException("该上游渠道下模型已存在");
        }

        long now = System.currentTimeMillis();
        ModelConfig modelConfig = ModelConfig.builder()
                .id(routeIdentity.routeModelId())
                .baseModelId(routeIdentity.baseModelId())
                .name(request.getName())
                .provider(resolveProvider(request.getProvider()))
                .description(resolveDescription(request.getDescription(), request.getMeta()))
                .profileImageUrl(resolveProfileImageUrl(request.getProfileImageUrl(), request.getMeta()))
                .metaJson(normalizeMeta(request.getMeta(), request.getDescription(), request.getProfileImageUrl()))
                .paramsJson(routeIdentity.params())
                .accessGrantsJson(request.getAccessGrants() == null ? new ArrayList<>() : new ArrayList<>(request.getAccessGrants()))
                .isActive(request.getIsActive() == null || request.getIsActive())
                .isDeleted(false)
                .createdAt(now)
                .updatedAt(now)
                .build();

        try {
            if (existing != null) {
                validateDeletedModelIdentity(existing, modelConfig);
                // 只有确认同一个上游和同一个基础模型时才恢复，避免把不同供应商误写回历史记录。
                modelConfigRepository.restoreDeleted(modelConfig);
            } else {
                modelConfigRepository.insert(modelConfig);
            }
        } catch (DuplicateKeyException exception) {
            throw new BusinessException(routeIdentity.hasUpstream()
                    ? "该上游渠道下模型已存在"
                    : "模型ID已存在");
        }
        return toAdminResponse(modelConfig);
    }

    private void validateDeletedModelIdentity(ModelConfig existing, ModelConfig requested) {
        String existingUpstreamId = resolveUpstreamId(existing.getParamsJson());
        String requestedUpstreamId = resolveUpstreamId(requested.getParamsJson());
        if (hasDifferentText(existingUpstreamId, requestedUpstreamId)
                || hasDifferentText(existing.getBaseModelId(), requested.getBaseModelId())
                || hasDifferentText(existing.getProvider(), requested.getProvider())) {
            throw new BusinessException("模型ID已被历史删除记录占用，请更换模型ID或清理旧记录后再添加");
        }
    }

    /**
     * 返回单个模型完整配置。
     */
    public ModelAdminResponse getModel(String modelId) {
        return toAdminResponse(requireModel(modelId));
    }

    /**
     * 更新模型主体配置。
     */
    public ModelAdminResponse updateModel(UpdateModelRequest request) {
        validateModelRequest(request.getId(), request.getName());
        ModelConfig existing = requireModel(request.getId());
        Map<String, Object> normalizedParams = normalizeParams(request.getParams(), request.getUpstreamId());
        ModelRouteIdentity routeIdentity = resolveUpdateRouteIdentity(request, normalizedParams);
        if (hasActiveRouteDuplicate(routeIdentity, existing.getId())) {
            throw new BusinessException("该上游渠道下模型已存在");
        }

        long now = System.currentTimeMillis();
        existing.setBaseModelId(routeIdentity.baseModelId());
        existing.setName(request.getName());
        existing.setProvider(resolveProvider(request.getProvider() == null ? existing.getProvider() : request.getProvider()));
        existing.setDescription(resolveDescription(request.getDescription(), request.getMeta()));
        existing.setProfileImageUrl(resolveProfileImageUrl(request.getProfileImageUrl(), request.getMeta()));
        existing.setMetaJson(normalizeMeta(request.getMeta(), request.getDescription(), request.getProfileImageUrl()));
        existing.setParamsJson(routeIdentity.params());
        existing.setAccessGrantsJson(request.getAccessGrants() == null ? new ArrayList<>() : new ArrayList<>(request.getAccessGrants()));
        existing.setIsActive(request.getIsActive() == null ? existing.getIsActive() : request.getIsActive());
        existing.setUpdatedAt(now);

        modelConfigRepository.update(existing);
        return toAdminResponse(existing);
    }

    /**
     * 更新模型访问授权配置。
     */
    public ModelAdminResponse updateModelAccess(UpdateModelAccessRequest request) {
        if (!StringUtils.hasText(request.getId())) {
            throw new BusinessException("模型ID不能为空");
        }

        ModelConfig existing = requireModel(request.getId());
        existing.setAccessGrantsJson(request.getAccessGrants() == null
                ? new ArrayList<>()
                : new ArrayList<>(request.getAccessGrants()));
        existing.setUpdatedAt(System.currentTimeMillis());

        modelConfigRepository.updateAccessGrantsById(
                existing.getId(),
                existing.getAccessGrantsJson(),
                existing.getUpdatedAt()
        );
        return toAdminResponse(existing);
    }

    /**
     * 切换模型启用状态。
     */
    public ModelToggleResponse toggleModel(String modelId) {
        ModelConfig existing = requireModel(modelId);
        boolean nextActive = !Boolean.TRUE.equals(existing.getIsActive());
        long now = System.currentTimeMillis();

        modelConfigRepository.updateActiveStatusById(existing.getId(), nextActive, now);
        return ModelToggleResponse.builder()
                .id(existing.getId())
                .isActive(nextActive)
                .build();
    }

    /**
     * 逻辑删除单个模型。
     */
    public ModelOperationResponse deleteModel(String modelId) {
        ModelConfig existing = requireModel(modelId);
        modelConfigRepository.softDeleteById(existing.getId(), System.currentTimeMillis());
        return ModelOperationResponse.success();
    }

    /**
     * 批量逻辑删除全部模型配置。
     */
    public ModelOperationResponse deleteAllModels() {
        modelConfigRepository.softDeleteAll(System.currentTimeMillis());
        return ModelOperationResponse.success();
    }

    private ModelConfig requireModel(String modelId) {
        if (!StringUtils.hasText(modelId)) {
            throw new BusinessException("模型ID不能为空");
        }
        ModelConfig existing = modelConfigRepository.findById(modelId);
        if (existing == null) {
            throw new BusinessException("模型不存在");
        }
        return existing;
    }

    private void validateModelRequest(String modelId, String name) {
        if (!StringUtils.hasText(modelId)) {
            throw new BusinessException("模型ID不能为空");
        }
        if (!StringUtils.hasText(name)) {
            throw new BusinessException("模型名称不能为空");
        }
    }

    /**
     * 上游绑定模型使用“渠道 ID/上游模型 ID”作为内部路由键，避免不同模型商的同名模型互相占用。
     */
    private ModelRouteIdentity resolveCreateRouteIdentity(CreateModelRequest request, Map<String, Object> normalizedParams) {
        String upstreamId = resolveUpstreamId(normalizedParams);
        String baseModelId = resolveRequestedBaseModelId(request.getBaseModelId(), request.getId(), normalizedParams);
        Map<String, Object> params = normalizeRouteParams(normalizedParams, upstreamId, baseModelId);
        if (StringUtils.hasText(upstreamId)) {
            if (!StringUtils.hasText(baseModelId)) {
                throw new BusinessException("绑定上游渠道时，上游模型ID不能为空");
            }
            return new ModelRouteIdentity(buildRouteModelId(upstreamId, baseModelId), baseModelId, params, upstreamId);
        }
        return new ModelRouteIdentity(request.getId().trim(), baseModelId, params, "");
    }

    /**
     * 更新时主键保持不变，只修正上游真实模型 ID 和路由参数，避免编辑模型时产生隐式主键迁移。
     */
    private ModelRouteIdentity resolveUpdateRouteIdentity(UpdateModelRequest request, Map<String, Object> normalizedParams) {
        String upstreamId = resolveUpstreamId(normalizedParams);
        String baseModelId = resolveRequestedBaseModelId(request.getBaseModelId(), request.getId(), normalizedParams);
        Map<String, Object> params = normalizeRouteParams(normalizedParams, upstreamId, baseModelId);
        if (StringUtils.hasText(upstreamId) && !StringUtils.hasText(baseModelId)) {
            throw new BusinessException("绑定上游渠道时，上游模型ID不能为空");
        }
        return new ModelRouteIdentity(request.getId().trim(), baseModelId, params, upstreamId);
    }

    private String resolveRequestedBaseModelId(String requestBaseModelId, String requestModelId, Map<String, Object> params) {
        String explicitModel = firstString(params, "model");
        String explicitBaseModel = firstString(params, "base_model_id", "baseModelId");
        if (StringUtils.hasText(requestBaseModelId)) {
            return requestBaseModelId.trim();
        }
        if (StringUtils.hasText(explicitModel)) {
            return explicitModel.trim();
        }
        if (StringUtils.hasText(explicitBaseModel)) {
            return explicitBaseModel.trim();
        }
        return StringUtils.hasText(requestModelId) ? stripRoutePrefix(requestModelId.trim()) : "";
    }

    private Map<String, Object> normalizeRouteParams(Map<String, Object> normalizedParams, String upstreamId, String baseModelId) {
        Map<String, Object> params = new LinkedHashMap<>(normalizedParams);
        params.remove("baseModelId");
        if (StringUtils.hasText(upstreamId)) {
            params.put("upstream_id", upstreamId.trim());
        }
        if (StringUtils.hasText(baseModelId)) {
            params.put("model", baseModelId.trim());
            params.put("base_model_id", baseModelId.trim());
        } else {
            params.remove("model");
            params.remove("base_model_id");
        }
        if (!hasPositiveInteger(params.get("route_weight"))) {
            params.put("route_weight", DEFAULT_ROUTE_WEIGHT);
        }
        return params;
    }

    private String buildRouteModelId(String upstreamId, String baseModelId) {
        return upstreamId.trim() + "/" + baseModelId.trim();
    }

    private String stripRoutePrefix(String modelId) {
        int separatorIndex = modelId.indexOf('/');
        if (separatorIndex >= 0 && separatorIndex < modelId.length() - 1) {
            return modelId.substring(separatorIndex + 1);
        }
        return modelId;
    }

    private String firstString(Map<String, Object> params, String... keys) {
        if (params == null || keys == null) {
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

    private boolean hasActiveRouteDuplicate(ModelRouteIdentity requested, String excludedModelId) {
        if (requested == null || !requested.hasUpstream() || !StringUtils.hasText(requested.baseModelId())) {
            return false;
        }
        for (ModelConfig modelConfig : modelConfigRepository.findAllNotDeleted()) {
            if (modelConfig == null) {
                continue;
            }
            if (StringUtils.hasText(excludedModelId) && excludedModelId.trim().equals(modelConfig.getId())) {
                continue;
            }
            String upstreamId = resolveUpstreamId(modelConfig.getParamsJson());
            String baseModelId = resolveExistingBaseModelId(modelConfig);
            if (requested.upstreamId().equalsIgnoreCase(upstreamId)
                    && requested.baseModelId().equalsIgnoreCase(baseModelId)) {
                return true;
            }
        }
        return false;
    }

    private String resolveExistingBaseModelId(ModelConfig modelConfig) {
        String baseModelId = modelConfig.getBaseModelId();
        if (StringUtils.hasText(baseModelId)) {
            return baseModelId.trim();
        }
        String paramModel = firstString(modelConfig.getParamsJson(), "model", "base_model_id", "baseModelId");
        if (StringUtils.hasText(paramModel)) {
            return paramModel;
        }
        return StringUtils.hasText(modelConfig.getId()) ? stripRoutePrefix(modelConfig.getId().trim()) : "";
    }

    private record ModelRouteIdentity(
            String routeModelId,
            String baseModelId,
            Map<String, Object> params,
            String upstreamId
    ) {
        private boolean hasUpstream() {
            return StringUtils.hasText(upstreamId);
        }
    }

    private ModelAdminListItemResponse toListItemResponse(ModelConfig modelConfig) {
        return ModelAdminListItemResponse.builder()
                .id(modelConfig.getId())
                .name(modelConfig.getName())
                .baseModelId(modelConfig.getBaseModelId())
                .provider(modelConfig.getProvider())
                .upstreamId(resolveUpstreamId(modelConfig.getParamsJson()))
                .routeWeight(resolveRouteWeight(modelConfig.getParamsJson()))
                .isActive(Boolean.TRUE.equals(modelConfig.getIsActive()))
                .updatedAt(modelConfig.getUpdatedAt())
                .createdAt(modelConfig.getCreatedAt())
                .build();
    }

    private ModelAdminResponse toAdminResponse(ModelConfig modelConfig) {
        return ModelAdminResponse.builder()
                .id(modelConfig.getId())
                .baseModelId(modelConfig.getBaseModelId())
                .name(modelConfig.getName())
                .provider(modelConfig.getProvider())
                .upstreamId(resolveUpstreamId(modelConfig.getParamsJson()))
                .routeWeight(resolveRouteWeight(modelConfig.getParamsJson()))
                .description(modelConfig.getDescription())
                .profileImageUrl(modelConfig.getProfileImageUrl())
                .meta(modelConfig.getMetaJson() == null ? new LinkedHashMap<>() : new LinkedHashMap<>(modelConfig.getMetaJson()))
                .params(modelConfig.getParamsJson() == null ? new LinkedHashMap<>() : new LinkedHashMap<>(modelConfig.getParamsJson()))
                .accessGrants(modelConfig.getAccessGrantsJson() == null ? new ArrayList<>() : new ArrayList<>(modelConfig.getAccessGrantsJson()))
                .isActive(Boolean.TRUE.equals(modelConfig.getIsActive()))
                .createdAt(modelConfig.getCreatedAt())
                .updatedAt(modelConfig.getUpdatedAt())
                .build();
    }

    /**
     * 将常用的展示字段同时写回 meta_json，便于前台查询接口和后台管理接口共用一份元信息。
     */
    private Map<String, Object> normalizeMeta(
            Map<String, Object> rawMeta,
            String requestDescription,
            String requestProfileImageUrl
    ) {
        Map<String, Object> meta = rawMeta == null ? new LinkedHashMap<>() : new LinkedHashMap<>(rawMeta);
        String description = resolveDescription(requestDescription, rawMeta);
        String profileImageUrl = resolveProfileImageUrl(requestProfileImageUrl, rawMeta);

        if (StringUtils.hasText(description)) {
            meta.put("description", description);
        }
        if (StringUtils.hasText(profileImageUrl)) {
            meta.put("profile_image_url", profileImageUrl);
        }
        return meta;
    }

    private String resolveProvider(String provider) {
        return StringUtils.hasText(provider) ? provider : "openai";
    }

    private String resolveDescription(String requestDescription, Map<String, Object> meta) {
        if (StringUtils.hasText(requestDescription)) {
            return requestDescription;
        }
        Object metaDescription = meta == null ? null : meta.get("description");
        return metaDescription == null ? null : String.valueOf(metaDescription);
    }

    private String resolveProfileImageUrl(String requestProfileImageUrl, Map<String, Object> meta) {
        if (StringUtils.hasText(requestProfileImageUrl)) {
            return requestProfileImageUrl;
        }
        Object metaProfileImageUrl = meta == null ? null : meta.get("profile_image_url");
        return metaProfileImageUrl == null ? null : String.valueOf(metaProfileImageUrl);
    }

    private Map<String, Object> normalizeParams(Map<String, Object> rawParams, String requestUpstreamId) {
        Map<String, Object> params = rawParams == null ? new LinkedHashMap<>() : new LinkedHashMap<>(rawParams);
        String upstreamId = resolveRequestedUpstreamId(params, requestUpstreamId);
        params.remove("upstreamId");
        if (StringUtils.hasText(upstreamId)) {
            validateUpstreamId(upstreamId);
            params.put("upstream_id", upstreamId);
        }
        int contextWindowTokens = resolveDefaultContextWindowTokens();
        if (!hasPositiveInteger(params.get("context_window"))) {
            params.put("context_window", contextWindowTokens);
        }
        if (!hasPositiveInteger(params.get("max_context_tokens"))) {
            params.put("max_context_tokens", contextWindowTokens);
        }
        return params;
    }

    private int resolveRouteWeight(Map<String, Object> params) {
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

    private String resolveRequestedUpstreamId(Map<String, Object> params, String requestUpstreamId) {
        if (StringUtils.hasText(requestUpstreamId)) {
            return requestUpstreamId.trim();
        }
        Object snakeCaseValue = params.get("upstream_id");
        if (snakeCaseValue != null && StringUtils.hasText(String.valueOf(snakeCaseValue))) {
            return String.valueOf(snakeCaseValue).trim();
        }
        Object camelCaseValue = params.get("upstreamId");
        if (camelCaseValue != null && StringUtils.hasText(String.valueOf(camelCaseValue))) {
            return String.valueOf(camelCaseValue).trim();
        }
        return "";
    }

    private String resolveUpstreamId(Map<String, Object> params) {
        return resolveRequestedUpstreamId(params == null ? Map.of() : params, null);
    }

    private void validateUpstreamId(String upstreamId) {
        List<OpenAiUpstreamItem> upstreams = openAiConfigService.getConfig().getOpenaiUpstreams();
        boolean exists = upstreams != null && upstreams.stream().anyMatch(upstream ->
                upstreamId.equals(upstream.getId()) && Boolean.TRUE.equals(upstream.getEnabled()));
        if (!exists) {
            throw new BusinessException("模型上游渠道不存在或未启用");
        }
    }

    private int resolveDefaultContextWindowTokens() {
        Integer adminContextWindow = adminConfigService.getDefaultContextWindowTokens();
        if (adminContextWindow != null && adminContextWindow > 0) {
            return adminContextWindow;
        }
        return defaultContextWindowTokens > 0 ? defaultContextWindowTokens : 100000;
    }

    private boolean hasPositiveInteger(Object value) {
        if (value instanceof Number number) {
            return number.intValue() > 0;
        }
        if (value instanceof String text && StringUtils.hasText(text)) {
            try {
                return Integer.parseInt(text.trim()) > 0;
            } catch (NumberFormatException exception) {
                return false;
            }
        }
        return false;
    }

    private boolean hasDifferentText(String left, String right) {
        if (!StringUtils.hasText(left) || !StringUtils.hasText(right)) {
            return false;
        }
        return !left.trim().equalsIgnoreCase(right.trim());
    }

    @SuppressWarnings("unchecked")
    private List<String> extractTags(ModelConfig modelConfig) {
        Map<String, Object> meta = modelConfig.getMetaJson();
        if (meta == null) {
            return Collections.emptyList();
        }
        Object tagsValue = meta.get("tags");
        if (tagsValue instanceof List<?> tags) {
            return tags.stream().map(String::valueOf).toList();
        }
        if (tagsValue instanceof String tag && StringUtils.hasText(tag)) {
            return List.of(tag);
        }
        Object nestedMeta = meta.get("meta");
        if (nestedMeta instanceof Map<?, ?> nestedMap) {
            Object nestedTags = ((Map<String, Object>) nestedMap).get("tags");
            if (nestedTags instanceof List<?> nestedTagList) {
                return nestedTagList.stream().map(String::valueOf).toList();
            }
        }
        return Collections.emptyList();
    }

    private Comparator<ModelConfig> modelComparator(String orderBy, String direction) {
        Comparator<ModelConfig> comparator;
        String normalizedOrderBy = orderBy == null ? "" : orderBy.trim().toLowerCase();
        comparator = switch (normalizedOrderBy) {
            case "id" -> Comparator.comparing(ModelConfig::getId, Comparator.nullsLast(String::compareToIgnoreCase));
            case "name" -> Comparator.comparing(ModelConfig::getName, Comparator.nullsLast(String::compareToIgnoreCase));
            case "base_model_id" -> Comparator.comparing(ModelConfig::getBaseModelId, Comparator.nullsLast(String::compareToIgnoreCase));
            case "provider" -> Comparator.comparing(ModelConfig::getProvider, Comparator.nullsLast(String::compareToIgnoreCase));
            case "created_at" -> Comparator.comparing(ModelConfig::getCreatedAt, Comparator.nullsLast(Long::compareTo));
            default -> Comparator.comparing(ModelConfig::getUpdatedAt, Comparator.nullsLast(Long::compareTo));
        };

        if ("asc".equalsIgnoreCase(direction)) {
            return comparator.thenComparing(ModelConfig::getId, Comparator.nullsLast(String::compareToIgnoreCase));
        }
        return comparator.reversed().thenComparing(ModelConfig::getId, Comparator.nullsLast(String::compareToIgnoreCase));
    }

    private boolean containsIgnoreCase(String source, String query) {
        return source != null && source.toLowerCase().contains(query);
    }
}
