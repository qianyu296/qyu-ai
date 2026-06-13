package com.mygpt.javabackend.rag.service;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import com.mygpt.javabackend.rag.dto.RagRuntimeConfig;
import com.mygpt.javabackend.rag.dto.RetrievalConfigResponse;
import com.mygpt.javabackend.rag.dto.RetrievalEmbeddingConfigResponse;
import com.mygpt.javabackend.rag.dto.RetrievalQuerySettingsResponse;
import com.mygpt.javabackend.rag.dto.RetrievalRerankingConfigResponse;
import com.mygpt.javabackend.rag.dto.UpdateRetrievalConfigRequest;
import com.mygpt.javabackend.rag.dto.UpdateRetrievalEmbeddingConfigRequest;
import com.mygpt.javabackend.rag.dto.UpdateRetrievalQuerySettingsRequest;
import com.mygpt.javabackend.rag.dto.UpdateRetrievalRerankingConfigRequest;
import com.mygpt.javabackend.system.entity.SystemConfigEntry;
import com.mygpt.javabackend.system.repository.SystemConfigRepository;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/**
 * 负责 RAG 配置的读取和保存。
 */
@Service
public class RetrievalConfigService {

    private static final String RETRIEVAL_CONFIG_KEY = "retrieval_config";
    private static final String RETRIEVAL_QUERY_SETTINGS_KEY = "retrieval_query_settings";
    private static final String RETRIEVAL_EMBEDDING_KEY = "retrieval_embedding";
    private static final String RETRIEVAL_RERANKING_KEY = "retrieval_reranking";

    private final SystemConfigRepository systemConfigRepository;

    public RetrievalConfigService(SystemConfigRepository systemConfigRepository) {
        this.systemConfigRepository = systemConfigRepository;
    }

    public RetrievalConfigResponse getRetrievalConfig() {
        Map<String, Object> config = loadConfigMap(RETRIEVAL_CONFIG_KEY, defaultRetrievalConfigMap());
        Map<String, Object> chunk = mapValue(config.get("chunk"));
        Map<String, Object> qdrant = mapValue(config.get("qdrant"));
        return RetrievalConfigResponse.builder()
                .provider(stringOrDefault(config.get("provider"), "qdrant"))
                .topK(intValue(config.get("top_k"), 4))
                .candidatePoolSize(intValue(config.get("candidate_pool_size"), 30))
                .scoreThreshold(doubleValue(config.get("score_threshold"), 0.0D))
                .chunk(RetrievalConfigResponse.ChunkConfig.builder()
                        .chunkSize(intValue(chunk.get("chunk_size"), 800))
                        .chunkOverlap(intValue(chunk.get("chunk_overlap"), 120))
                        .build())
                .qdrant(RetrievalConfigResponse.QdrantConfig.builder()
                        .url(stringValue(qdrant.get("url")))
                        .apiKey(stringValue(qdrant.get("api_key")))
                        .collectionName(stringOrDefault(qdrant.get("collection_name"), "rag_document_chunk"))
                        .build())
                .build();
    }

    public RetrievalConfigResponse updateRetrievalConfig(UpdateRetrievalConfigRequest request) {
        Map<String, Object> config = new LinkedHashMap<>();
        Map<String, Object> chunk = new LinkedHashMap<>();
        chunk.put("chunk_size", request.getChunk() == null ? 800 : intOrDefault(request.getChunk().getChunkSize(), 800));
        chunk.put("chunk_overlap", request.getChunk() == null ? 120 : intOrDefault(request.getChunk().getChunkOverlap(), 120));

        Map<String, Object> qdrant = new LinkedHashMap<>();
        qdrant.put("url", request.getQdrant() == null ? null : blankToNull(request.getQdrant().getUrl()));
        qdrant.put("api_key", request.getQdrant() == null ? null : blankToNull(request.getQdrant().getApiKey()));
        qdrant.put("collection_name", request.getQdrant() == null
                ? "rag_document_chunk"
                : stringOrDefault(request.getQdrant().getCollectionName(), "rag_document_chunk"));

        config.put("provider", stringOrDefault(request.getProvider(), "qdrant"));
        config.put("top_k", intOrDefault(request.getTopK(), 4));
        config.put("candidate_pool_size", boundedIntOrDefault(request.getCandidatePoolSize(), 30, 4, 200));
        config.put("score_threshold", doubleOrDefault(request.getScoreThreshold(), 0.0D));
        config.put("chunk", chunk);
        config.put("qdrant", qdrant);
        saveConfigMap(RETRIEVAL_CONFIG_KEY, config, "RAG 基础配置");
        return getRetrievalConfig();
    }

    public RetrievalQuerySettingsResponse getQuerySettings() {
        Map<String, Object> settings = loadConfigMap(RETRIEVAL_QUERY_SETTINGS_KEY, defaultQuerySettingsMap());
        return RetrievalQuerySettingsResponse.builder()
                .k(intValue(settings.get("k"), 4))
                .r(intValue(settings.get("r"), 1))
                .template(stringValue(settings.get("template")))
                .build();
    }

    public RetrievalQuerySettingsResponse updateQuerySettings(UpdateRetrievalQuerySettingsRequest request) {
        Map<String, Object> settings = new LinkedHashMap<>();
        settings.put("k", intOrDefault(request.getK(), 4));
        settings.put("r", intOrDefault(request.getR(), 1));
        settings.put("template", request.getTemplate());
        saveConfigMap(RETRIEVAL_QUERY_SETTINGS_KEY, settings, "RAG query settings");
        return getQuerySettings();
    }

    public RetrievalEmbeddingConfigResponse getEmbeddingConfig() {
        Map<String, Object> config = loadConfigMap(RETRIEVAL_EMBEDDING_KEY, defaultEmbeddingConfigMap());
        return RetrievalEmbeddingConfigResponse.builder()
                .embeddingEngine(stringOrDefault(config.get("embedding_engine"), "openai"))
                .embeddingModel(stringOrDefault(config.get("embedding_model"), "text-embedding-3-small"))
                .openaiConfig(mapValue(config.get("openai_config")))
                .enabled(booleanValue(config.get("enabled"), true))
                .build();
    }

    public RetrievalEmbeddingConfigResponse updateEmbeddingConfig(UpdateRetrievalEmbeddingConfigRequest request) {
        Map<String, Object> config = new LinkedHashMap<>();
        config.put("embedding_engine", stringOrDefault(request.getEmbeddingEngine(), "openai"));
        config.put("embedding_model", stringOrDefault(request.getEmbeddingModel(), "text-embedding-3-small"));
        config.put("openai_config", request.getOpenaiConfig() == null ? new LinkedHashMap<>() : request.getOpenaiConfig());
        config.put("enabled", request.getEnabled() == null || request.getEnabled());
        saveConfigMap(RETRIEVAL_EMBEDDING_KEY, config, "RAG embedding 配置");
        return getEmbeddingConfig();
    }

    public RetrievalRerankingConfigResponse getRerankingConfig() {
        Map<String, Object> config = loadConfigMap(RETRIEVAL_RERANKING_KEY, defaultRerankingConfigMap());
        return RetrievalRerankingConfigResponse.builder()
                .provider(stringOrDefault(config.get("provider"), "deterministic"))
                .rerankingModel(stringValue(config.get("reranking_model")))
                .baseUrl(stringValue(config.get("base_url")))
                .apiKey(stringValue(config.get("api_key")))
                .build();
    }

    public RetrievalRerankingConfigResponse updateRerankingConfig(UpdateRetrievalRerankingConfigRequest request) {
        Map<String, Object> config = new LinkedHashMap<>();
        config.put("provider", stringOrDefault(request.getProvider(), "deterministic"));
        config.put("reranking_model", request.getRerankingModel());
        config.put("base_url", blankToNull(request.getBaseUrl()));
        config.put("api_key", blankToNull(request.getApiKey()));
        saveConfigMap(RETRIEVAL_RERANKING_KEY, config, "RAG 重排配置");
        return getRerankingConfig();
    }

    public RagRuntimeConfig getRuntimeConfig() {
        RetrievalConfigResponse retrievalConfig = getRetrievalConfig();
        RetrievalEmbeddingConfigResponse embeddingConfig = getEmbeddingConfig();
        RetrievalRerankingConfigResponse rerankingConfig = getRerankingConfig();
        return RagRuntimeConfig.builder()
                .provider(retrievalConfig.getProvider())
                .chunkSize(retrievalConfig.getChunk() == null ? 800 : intOrDefault(retrievalConfig.getChunk().getChunkSize(), 800))
                .chunkOverlap(retrievalConfig.getChunk() == null ? 120 : intOrDefault(retrievalConfig.getChunk().getChunkOverlap(), 120))
                .topK(intOrDefault(retrievalConfig.getTopK(), 4))
                .candidatePoolSize(boundedIntOrDefault(retrievalConfig.getCandidatePoolSize(), 30, 4, 200))
                .scoreThreshold(doubleOrDefault(retrievalConfig.getScoreThreshold(), 0.0D))
                .collectionName(retrievalConfig.getQdrant() == null
                        ? "rag_document_chunk"
                        : stringOrDefault(retrievalConfig.getQdrant().getCollectionName(), "rag_document_chunk"))
                .embeddingEngine(embeddingConfig.getEmbeddingEngine())
                .embeddingModel(embeddingConfig.getEmbeddingModel())
                .openaiConfig(embeddingConfig.getOpenaiConfig())
                .qdrantUrl(retrievalConfig.getQdrant() == null ? null : retrievalConfig.getQdrant().getUrl())
                .qdrantApiKey(retrievalConfig.getQdrant() == null ? null : retrievalConfig.getQdrant().getApiKey())
                .enabled(embeddingConfig.getEnabled() == null || embeddingConfig.getEnabled())
                .rerankingProvider(rerankingConfig.getProvider())
                .rerankingModel(rerankingConfig.getRerankingModel())
                .rerankingBaseUrl(rerankingConfig.getBaseUrl())
                .rerankingApiKey(rerankingConfig.getApiKey())
                .build();
    }

    private Map<String, Object> loadConfigMap(String configKey, Map<String, Object> defaults) {
        try {
            SystemConfigEntry entry = systemConfigRepository.findByConfigKey(configKey);
            if (entry == null || entry.getConfigValue() == null || entry.getConfigValue().isEmpty()) {
                return defaults;
            }
            Map<String, Object> merged = deepCopy(defaults);
            merge(merged, entry.getConfigValue());
            return merged;
        } catch (Exception exception) {
            return defaults;
        }
    }

    private void saveConfigMap(String configKey, Map<String, Object> configValue, String description) {
        long now = Instant.now().toEpochMilli();
        SystemConfigEntry existing = systemConfigRepository.findByConfigKey(configKey);
        if (existing == null) {
            systemConfigRepository.insert(SystemConfigEntry.builder()
                    .id("cfg_" + UUID.randomUUID().toString().replace("-", ""))
                    .configKey(configKey)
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

    private Map<String, Object> defaultRetrievalConfigMap() {
        Map<String, Object> chunk = new LinkedHashMap<>();
        chunk.put("chunk_size", 800);
        chunk.put("chunk_overlap", 120);

        Map<String, Object> qdrant = new LinkedHashMap<>();
        qdrant.put("url", null);
        qdrant.put("api_key", null);
        qdrant.put("collection_name", "rag_document_chunk");

        Map<String, Object> config = new LinkedHashMap<>();
        config.put("provider", "qdrant");
        config.put("top_k", 4);
        config.put("candidate_pool_size", 30);
        config.put("score_threshold", 0.0D);
        config.put("chunk", chunk);
        config.put("qdrant", qdrant);
        return config;
    }

    private Map<String, Object> defaultQuerySettingsMap() {
        Map<String, Object> settings = new LinkedHashMap<>();
        settings.put("k", 4);
        settings.put("r", 1);
        settings.put("template", null);
        return settings;
    }

    private Map<String, Object> defaultEmbeddingConfigMap() {
        Map<String, Object> config = new LinkedHashMap<>();
        config.put("embedding_engine", "openai");
        config.put("embedding_model", "text-embedding-3-small");
        config.put("openai_config", new LinkedHashMap<>());
        config.put("enabled", true);
        return config;
    }

    private Map<String, Object> defaultRerankingConfigMap() {
        Map<String, Object> config = new LinkedHashMap<>();
        config.put("provider", "deterministic");
        config.put("reranking_model", "bge-reranker-base");
        config.put("base_url", null);
        config.put("api_key", null);
        return config;
    }

    @SuppressWarnings("unchecked")
    private void merge(Map<String, Object> target, Map<String, Object> source) {
        for (Map.Entry<String, Object> entry : source.entrySet()) {
            Object sourceValue = entry.getValue();
            Object targetValue = target.get(entry.getKey());
            if (sourceValue instanceof Map<?, ?> sourceMap && targetValue instanceof Map<?, ?> targetMap) {
                Map<String, Object> nested = new LinkedHashMap<>((Map<String, Object>) targetMap);
                merge(nested, (Map<String, Object>) sourceMap);
                target.put(entry.getKey(), nested);
            } else {
                target.put(entry.getKey(), sourceValue);
            }
        }
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> deepCopy(Map<String, Object> source) {
        Map<String, Object> copy = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : source.entrySet()) {
            Object value = entry.getValue();
            if (value instanceof Map<?, ?> mapValue) {
                copy.put(entry.getKey(), deepCopy((Map<String, Object>) mapValue));
            } else {
                copy.put(entry.getKey(), value);
            }
        }
        return copy;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> mapValue(Object value) {
        if (value instanceof Map<?, ?> map) {
            return new LinkedHashMap<>((Map<String, Object>) map);
        }
        return new LinkedHashMap<>();
    }

    private Integer intValue(Object value, int defaultValue) {
        if (value instanceof Number number) {
            return number.intValue();
        }
        if (value != null && StringUtils.hasText(String.valueOf(value))) {
            try {
                return Integer.parseInt(String.valueOf(value));
            } catch (NumberFormatException ignored) {
                return defaultValue;
            }
        }
        return defaultValue;
    }

    private Integer intOrDefault(Integer value, int defaultValue) {
        return value == null ? defaultValue : value;
    }

    private Integer boundedIntOrDefault(Integer value, int defaultValue, int minValue, int maxValue) {
        int resolved = value == null ? defaultValue : value;
        return Math.max(minValue, Math.min(maxValue, resolved));
    }

    private Double doubleValue(Object value, double defaultValue) {
        if (value instanceof Number number) {
            return number.doubleValue();
        }
        if (value != null && StringUtils.hasText(String.valueOf(value))) {
            try {
                return Double.parseDouble(String.valueOf(value));
            } catch (NumberFormatException ignored) {
                return defaultValue;
            }
        }
        return defaultValue;
    }

    private Double doubleOrDefault(Double value, double defaultValue) {
        return value == null ? defaultValue : value;
    }

    private Boolean booleanValue(Object value, boolean defaultValue) {
        if (value instanceof Boolean booleanValue) {
            return booleanValue;
        }
        if (value != null && StringUtils.hasText(String.valueOf(value))) {
            return Boolean.parseBoolean(String.valueOf(value));
        }
        return defaultValue;
    }

    private String stringValue(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    private String stringOrDefault(Object value, String defaultValue) {
        return StringUtils.hasText(stringValue(value)) ? stringValue(value).trim() : defaultValue;
    }

    private String blankToNull(String value) {
        return StringUtils.hasText(value) ? value.trim() : null;
    }
}
