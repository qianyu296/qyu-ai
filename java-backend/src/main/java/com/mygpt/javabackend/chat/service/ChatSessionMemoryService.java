package com.mygpt.javabackend.chat.service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.mygpt.javabackend.chat.entity.ChatMessageRecord;
import com.mygpt.javabackend.chat.entity.ChatMessageVectorState;
import com.mygpt.javabackend.chat.repository.ChatMessageRepository;
import com.mygpt.javabackend.chat.repository.ChatMessageVectorStateRepository;
import com.mygpt.javabackend.rag.dto.RagRuntimeConfig;
import com.mygpt.javabackend.rag.service.RetrievalConfigService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/**
 * 负责当前单会话早期消息的语义索引和召回边界。
 * MySQL chat_message 仍是完整聊天记录权威源，Python AI Gateway 负责向量索引、检索与删除。
 * Java 只保留候选消息选择、状态同步和上层语义结果适配。
 */
@Service
@Slf4j
public class ChatSessionMemoryService {

    private static final String MEMORY_TYPE = "chat_session_message";
    private static final String PROVIDER = "python_session_memory_gateway";

    private final ChatMessageRepository chatMessageRepository;
    private final ChatMessageVectorStateRepository vectorStateRepository;
    private final PythonAiGatewaySessionMemoryClient pythonSessionMemoryClient;
    private final RetrievalConfigService retrievalConfigService;
    private final boolean enabled;
    private final int recentCompleteMessages;
    private final int topK;
    private final double scoreThreshold;
    private final int indexBatchSize;
    private final String collectionName;

    public ChatSessionMemoryService(
            ChatMessageRepository chatMessageRepository,
            ChatMessageVectorStateRepository vectorStateRepository,
            PythonAiGatewaySessionMemoryClient pythonSessionMemoryClient,
            RetrievalConfigService retrievalConfigService,
            @Value("${app.chat-context.session-memory-enabled:false}") boolean enabled,
            @Value("${app.chat-context.recent-complete-messages:12}") int recentCompleteMessages,
            @Value("${app.chat-context.session-memory-top-k:6}") int topK,
            @Value("${app.chat-context.session-memory-score-threshold:0.35}") double scoreThreshold,
            @Value("${app.chat-context.session-memory-index-batch-size:64}") int indexBatchSize,
            @Value("${app.chat-context.session-memory-collection-name:chat_session_message}") String collectionName
    ) {
        this.chatMessageRepository = chatMessageRepository;
        this.vectorStateRepository = vectorStateRepository;
        this.pythonSessionMemoryClient = pythonSessionMemoryClient;
        this.retrievalConfigService = retrievalConfigService;
        this.enabled = enabled;
        this.recentCompleteMessages = Math.max(1, recentCompleteMessages);
        this.topK = Math.max(1, topK);
        this.scoreThreshold = Math.max(0D, scoreThreshold);
        this.indexBatchSize = Math.max(1, indexBatchSize);
        this.collectionName = StringUtils.hasText(collectionName) ? collectionName.trim() : "chat_session_message";
    }

    public boolean isEnabled() {
        return enabled;
    }

    public int recentCompleteMessages() {
        return recentCompleteMessages;
    }

    public String provider() {
        return PROVIDER;
    }

    public String collectionName() {
        return collectionName;
    }

    /**
     * 按最近窗口滑出规则补齐当前会话旧消息索引。失败只记录状态，不影响聊天保存。
     */
    public void refreshSessionMemoryIndex(String userId, String chatId) {
        if (!enabled || !StringUtils.hasText(userId) || !StringUtils.hasText(chatId)) {
            return;
        }
        ensureVectorStateTable();
        List<ChatMessageRecord> recent = chatMessageRepository.findRecentComplete(chatId, userId, recentCompleteMessages);
        if (recent.size() < recentCompleteMessages) {
            return;
        }
        ChatMessageRecord cutoff = recent.get(0);
        List<ChatMessageRecord> candidates = chatMessageRepository.findIndexableBefore(
                chatId,
                userId,
                cutoff.getMessageTs(),
                cutoff.getMessageId(),
                indexBatchSize
        );
        if (candidates.isEmpty()) {
            return;
        }

        RagRuntimeConfig runtimeConfig = retrievalConfigService.getRuntimeConfig();
        String embeddingModel = resolveEmbeddingModel(runtimeConfig);
        String effectiveCollectionName = effectiveCollectionName(embeddingModel);
        List<ChatMessageRecord> needsIndex = new ArrayList<>();
        for (ChatMessageRecord record : candidates) {
            if (!isIndexable(record)) {
                continue;
            }
            String hash = contentHash(record.getContent());
            ChatMessageVectorState existing = vectorStateRepository.findByMessageId(chatId, userId, record.getMessageId());
            if (existing != null
                    && "indexed".equals(existing.getVectorStatus())
                    && hash.equals(existing.getContentHash())
                    && embeddingModel.equals(existing.getEmbeddingModel())
                    && effectiveCollectionName.equals(existing.getQdrantCollection())) {
                continue;
            }
            needsIndex.add(record);
        }
        if (needsIndex.isEmpty()) {
            return;
        }

        long now = nowEpochSeconds();
        try {
            List<PythonAiGatewaySessionMemoryClient.SessionMemoryIndexPayload> payloads = new ArrayList<>();
            for (ChatMessageRecord message : needsIndex) {
                String hash = contentHash(message.getContent());
                payloads.add(new PythonAiGatewaySessionMemoryClient.SessionMemoryIndexPayload(
                        message.getMessageId(),
                        message.getRole(),
                        message.getContent().trim(),
                        message.getMessageTs(),
                        hash,
                        embeddingRef(userId, chatId, message.getMessageId(), hash),
                        Map.of(
                                "memory_type", MEMORY_TYPE,
                                "user_id", userId,
                                "chat_id", chatId
                        )
                ));
            }

            PythonAiGatewaySessionMemoryClient.SessionMemoryIndexResult result = pythonSessionMemoryClient.index(
                    userId,
                    chatId,
                    payloads,
                    runtimeConfig
            );

            Map<String, PythonAiGatewaySessionMemoryClient.SessionMemoryIndexedItem> itemsByMessageId = new LinkedHashMap<>();
            for (PythonAiGatewaySessionMemoryClient.SessionMemoryIndexedItem item : result.items()) {
                if (item != null && StringUtils.hasText(item.messageId())) {
                    itemsByMessageId.put(item.messageId(), item);
                }
            }

            String resolvedCollection = StringUtils.hasText(result.collectionName())
                    ? result.collectionName()
                    : effectiveCollectionName;
            int indexedCount = 0;
            for (ChatMessageRecord message : needsIndex) {
                String hash = contentHash(message.getContent());
                String expectedEmbeddingRef = embeddingRef(userId, chatId, message.getMessageId(), hash);
                PythonAiGatewaySessionMemoryClient.SessionMemoryIndexedItem indexedItem = itemsByMessageId.get(message.getMessageId());
                if (indexedItem == null) {
                    vectorStateRepository.upsert(failedState(
                            userId,
                            chatId,
                            message.getMessageId(),
                            hash,
                            expectedEmbeddingRef,
                            embeddingModel,
                            resolvedCollection,
                            now,
                            "Python session memory 未返回该消息的索引结果"
                    ));
                    continue;
                }
                vectorStateRepository.upsert(ChatMessageVectorState.builder()
                        .id(stateId(chatId, message.getMessageId()))
                        .chatId(chatId)
                        .userId(userId)
                        .messageId(message.getMessageId())
                        .embeddingRef(StringUtils.hasText(indexedItem.embeddingRef()) ? indexedItem.embeddingRef() : expectedEmbeddingRef)
                        .contentHash(StringUtils.hasText(indexedItem.contentHash()) ? indexedItem.contentHash() : hash)
                        .embeddingModel(embeddingModel)
                        .vectorStatus("indexed")
                        .vectorDimension(indexedItem.vectorDimension())
                        .qdrantCollection(resolvedCollection)
                        .retryCount(0)
                        .lastError(null)
                        .indexedAt(now)
                        .createdAt(now)
                        .updatedAt(now)
                        .build());
                indexedCount += 1;
            }
            log.debug("会话长记忆索引完成: chatId={}, indexed={}", chatId, indexedCount);
        } catch (Exception exception) {
            String message = truncateError(exception.getMessage());
            for (ChatMessageRecord record : needsIndex) {
                String hash = contentHash(record.getContent());
                vectorStateRepository.upsert(failedState(
                        userId,
                        chatId,
                        record.getMessageId(),
                        hash,
                        embeddingRef(userId, chatId, record.getMessageId(), hash),
                        embeddingModel,
                        effectiveCollectionName,
                        now,
                        message
                ));
            }
            log.warn("会话长记忆索引失败: chatId={}, count={}, message={}", chatId, needsIndex.size(), message);
        }
    }

    public SessionMemorySearchResult searchSessionMemory(
            String userId,
            String chatId,
            String query,
            Set<String> excludedMessageIds
    ) {
        if (!enabled) {
            return SessionMemorySearchResult.disabled(PROVIDER, collectionName, scoreThreshold);
        }
        if (!StringUtils.hasText(userId) || !StringUtils.hasText(chatId) || !StringUtils.hasText(query)) {
            return SessionMemorySearchResult.miss(PROVIDER, collectionName, scoreThreshold);
        }
        try {
            RagRuntimeConfig runtimeConfig = retrievalConfigService.getRuntimeConfig();
            PythonAiGatewaySessionMemoryClient.SessionMemoryQueryResult result = pythonSessionMemoryClient.query(
                    userId,
                    chatId,
                    query.trim(),
                    topK,
                    scoreThreshold,
                    excludedMessageIds == null ? List.of() : new ArrayList<>(excludedMessageIds),
                    runtimeConfig
            );
            String resolvedProvider = StringUtils.hasText(result.provider()) ? result.provider() : PROVIDER;
            String resolvedCollection = StringUtils.hasText(result.collectionName()) ? result.collectionName() : collectionName;
            double resolvedThreshold = result.scoreThreshold() == null ? scoreThreshold : result.scoreThreshold();
            List<Map<String, Object>> candidates = normalizeCandidates(result.candidates(), chatId, resolvedCollection);
            return candidates.isEmpty()
                    ? SessionMemorySearchResult.miss(resolvedProvider, resolvedCollection, resolvedThreshold)
                    : SessionMemorySearchResult.hit(resolvedProvider, resolvedCollection, resolvedThreshold, candidates);
        } catch (Exception exception) {
            log.warn("会话长记忆检索失败: chatId={}, message={}", chatId, exception.getMessage());
            return SessionMemorySearchResult.error(PROVIDER, collectionName, scoreThreshold, truncateError(exception.getMessage()));
        }
    }

    public void purgeSessionMemory(String userId, String chatId) {
        if (!StringUtils.hasText(userId) || !StringUtils.hasText(chatId)) {
            return;
        }
        ensureVectorStateTable();
        try {
            pythonSessionMemoryClient.purge(userId, chatId, retrievalConfigService.getRuntimeConfig());
        } catch (Exception exception) {
            log.warn("会话长记忆 Python 清理失败: chatId={}, message={}", chatId, exception.getMessage());
        } finally {
            vectorStateRepository.deleteByChatIdAndUserId(chatId, userId);
        }
    }

    private String resolveEmbeddingModel(RagRuntimeConfig runtimeConfig) {
        return StringUtils.hasText(runtimeConfig.getEmbeddingModel())
                ? runtimeConfig.getEmbeddingModel().trim()
                : "text-embedding-3-small";
    }

    private String effectiveCollectionName(String embeddingModel) {
        String suffix = collectionModelSuffix(embeddingModel);
        if (!StringUtils.hasText(suffix) || collectionName.endsWith("_" + suffix)) {
            return collectionName;
        }
        return collectionName + "_" + suffix;
    }

    private String collectionModelSuffix(String embeddingModel) {
        if (!StringUtils.hasText(embeddingModel)) {
            return null;
        }
        String value = embeddingModel.trim();
        int colonIndex = value.indexOf(':');
        if (colonIndex > 0) {
            value = value.substring(0, colonIndex);
        }
        value = value.replaceAll("[^A-Za-z0-9_-]+", "_");
        value = value.replaceAll("_+", "_");
        while (value.startsWith("_") || value.startsWith("-")) {
            value = value.substring(1);
        }
        while (value.endsWith("_") || value.endsWith("-")) {
            value = value.substring(0, value.length() - 1);
        }
        return StringUtils.hasText(value) ? value : null;
    }

    private void ensureVectorStateTable() {
        vectorStateRepository.ensureTable();
        try {
            if (vectorStateRepository.countColumn("vector_dimension") == 0) {
                vectorStateRepository.addVectorDimensionColumn();
            }
        } catch (Exception ignored) {
            // 兼容并发补列，真实字段缺失会在后续 SQL 暴露。
        }
        ensureIndex("uk_chat_message_vector", vectorStateRepository::addUniqueMessageVectorIndex);
        ensureIndex("idx_chat_vector_status", vectorStateRepository::addStatusIndex);
        ensureIndex("idx_chat_vector_scope", vectorStateRepository::addScopeIndex);
    }

    private void ensureIndex(String indexName, java.util.function.IntSupplier action) {
        try {
            if (vectorStateRepository.countIndex(indexName) == 0) {
                action.getAsInt();
            }
        } catch (Exception ignored) {
            // 索引补齐失败不阻断主流程。
        }
    }

    private boolean isIndexable(ChatMessageRecord record) {
        return record != null
                && StringUtils.hasText(record.getMessageId())
                && StringUtils.hasText(record.getRole())
                && !"tool".equals(record.getRole())
                && StringUtils.hasText(record.getContent());
    }

    private String embeddingRef(String userId, String chatId, String messageId, String hash) {
        return "session_msg:" + sha256(userId + ":" + chatId + ":" + messageId + ":" + hash).substring(0, 32);
    }

    private String stateId(String chatId, String messageId) {
        return "cmv_" + UUID.nameUUIDFromBytes((chatId + ":" + messageId).getBytes(StandardCharsets.UTF_8)).toString().replace("-", "");
    }

    private String contentHash(String content) {
        return sha256(content == null ? "" : content.trim());
    }

    private String sha256(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] bytes = digest.digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder builder = new StringBuilder();
            for (byte b : bytes) {
                builder.append(String.format("%02x", b));
            }
            return builder.toString();
        } catch (Exception exception) {
            throw new IllegalStateException("SHA-256 不可用", exception);
        }
    }

    private long nowEpochSeconds() {
        return Instant.now().getEpochSecond();
    }

    private ChatMessageVectorState failedState(
            String userId,
            String chatId,
            String messageId,
            String hash,
            String embeddingRef,
            String embeddingModel,
            String qdrantCollection,
            long now,
            String error
    ) {
        return ChatMessageVectorState.builder()
                .id(stateId(chatId, messageId))
                .chatId(chatId)
                .userId(userId)
                .messageId(messageId)
                .embeddingRef(embeddingRef)
                .contentHash(hash)
                .embeddingModel(embeddingModel)
                .vectorStatus("failed")
                .qdrantCollection(qdrantCollection)
                .retryCount(1)
                .lastError(error)
                .createdAt(now)
                .updatedAt(now)
                .build();
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> normalizeCandidates(
            List<Map<String, Object>> rawCandidates,
            String chatId,
            String collection
    ) {
        if (rawCandidates == null || rawCandidates.isEmpty()) {
            return List.of();
        }
        List<Map<String, Object>> candidates = new ArrayList<>();
        for (Map<String, Object> raw : rawCandidates) {
            if (raw == null) {
                continue;
            }
            Map<String, Object> candidate = new LinkedHashMap<>(raw);
            candidate.putIfAbsent("type", MEMORY_TYPE);
            candidate.putIfAbsent("chat_id", chatId);
            Object metadataObject = candidate.get("metadata");
            Map<String, Object> metadata = metadataObject instanceof Map<?, ?> map
                    ? new LinkedHashMap<>((Map<String, Object>) map)
                    : new LinkedHashMap<>();
            metadata.putIfAbsent("semantic_memory", true);
            metadata.putIfAbsent("collection", collection);
            candidate.put("metadata", metadata);
            candidates.add(candidate);
        }
        return candidates;
    }

    private String truncateError(String message) {
        if (!StringUtils.hasText(message)) {
            return "unknown";
        }
        return message.length() <= 500 ? message : message.substring(0, 500);
    }

    public record SessionMemorySearchResult(
            String provider,
            String collection,
            String status,
            String error,
            double scoreThreshold,
            List<Map<String, Object>> candidates
    ) {
        static SessionMemorySearchResult disabled(String provider, String collection, double scoreThreshold) {
            return new SessionMemorySearchResult(provider, collection, "disabled", null, scoreThreshold, List.of());
        }

        static SessionMemorySearchResult miss(String provider, String collection, double scoreThreshold) {
            return new SessionMemorySearchResult(provider, collection, "miss", null, scoreThreshold, List.of());
        }

        static SessionMemorySearchResult hit(String provider, String collection, double scoreThreshold, List<Map<String, Object>> candidates) {
            return new SessionMemorySearchResult(provider, collection, "hit", null, scoreThreshold, candidates == null ? List.of() : candidates);
        }

        static SessionMemorySearchResult error(String provider, String collection, double scoreThreshold, String error) {
            return new SessionMemorySearchResult(provider, collection, "error", error, scoreThreshold, List.of());
        }
    }
}
