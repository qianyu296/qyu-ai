package com.mygpt.javabackend.chat.service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.mygpt.javabackend.chat.dto.ChatMessagesWindowResponse;
import com.mygpt.javabackend.chat.dto.ChatDeleteResponse;
import com.mygpt.javabackend.chat.dto.ChatListItemResponse;
import com.mygpt.javabackend.chat.dto.ChatMessagesPageResponse;
import com.mygpt.javabackend.chat.dto.ChatResponse;
import com.mygpt.javabackend.chat.dto.ChatArchivedResponse;
import com.mygpt.javabackend.chat.dto.ChatPinnedResponse;
import com.mygpt.javabackend.chat.dto.CreateChatRequest;
import com.mygpt.javabackend.chat.dto.UpdateChatRequest;
import com.mygpt.javabackend.chat.entity.ChatMessageRecord;
import com.mygpt.javabackend.chat.entity.ChatSession;
import com.mygpt.javabackend.chat.repository.ChatMessageRepository;
import com.mygpt.javabackend.chat.repository.ChatSessionRepository;
import com.mygpt.javabackend.common.exception.BusinessException;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/**
 * 负责第一阶段会话创建、读取、保存、列表和逻辑删除。
 */
@Service
public class ChatService {

    private static final int PAGE_SIZE = 50;
    private static final int MESSAGE_PAGE_SIZE = 30;
    private static final String SUMMARY_KEY = "context_summary";

    private final ChatSessionRepository chatSessionRepository;
    private final ChatMessageRepository chatMessageRepository;
    private final PythonAiGatewayContextClient pythonContextClient;
    private final ChatSessionMemoryService chatSessionMemoryService;

    public ChatService(
            ChatSessionRepository chatSessionRepository,
            ChatMessageRepository chatMessageRepository,
            PythonAiGatewayContextClient pythonContextClient,
            ChatSessionMemoryService chatSessionMemoryService
    ) {
        this.chatSessionRepository = chatSessionRepository;
        this.chatMessageRepository = chatMessageRepository;
        this.pythonContextClient = pythonContextClient;
        this.chatSessionMemoryService = chatSessionMemoryService;
    }

    /**
     * 新建会话并返回真实会话 ID。
     * 第一阶段以 chat_snapshot_json 作为主数据来源，保证前端传来的结构尽量原样保留。
     */
    public ChatResponse createChat(String userId, CreateChatRequest request) {
        Map<String, Object> snapshot = normalizeSnapshot(request.getChat());
        long now = nowEpochSeconds();

        ChatSession chatSession = ChatSession.builder()
                .id(generateChatId())
                .userId(userId)
                .title(resolveTitle(snapshot))
                .folderId(request.getFolderId())
                .shareId(null)
                .pinned(false)
                .archived(false)
                .modelsJson(listValue(snapshot.get("models")))
                .paramsJson(mapValue(snapshot.get("params")))
                .chatSnapshotJson(snapshot)
                .tagsJson(listValue(snapshot.get("tags")))
                .filesJson(listValue(snapshot.get("files")))
                .systemPrompt(stringValue(snapshot.get("system")))
                .createdAt(now)
                .updatedAt(now)
                .deleted(false)
                .build();

        persistSlimmed(chatSession, true);
        syncMessagesToTable(chatSession, true);
        refreshSessionMemoryIndexSafely(chatSession.getUserId(), chatSession.getId());
        return toChatResponse(chatSession);
    }

    /**
     * 读取单个会话详情。
     */
    public ChatResponse getChatById(String userId, String chatId) {
        ChatSession chatSession = requireChat(chatId, userId);
        ensureMessageTable();
        if (chatMessageRepository.countByChatIdAndUserId(chatId, userId) == 0) {
            syncMessagesToTable(chatSession, true);
        }
        return toChatResponse(withRecentMessages(chatSession));
    }

    public ChatMessagesPageResponse getChatMessages(String userId, String chatId, Long before, Integer limit) {
        ChatSession chatSession = requireChat(chatId, userId);
        ensureMessageTable();
        if (chatMessageRepository.countByChatIdAndUserId(chatId, userId) == 0) {
            syncMessagesToTable(chatSession, true);
        }

        int pageSize = limit == null || limit < 1 ? MESSAGE_PAGE_SIZE : Math.min(limit, 100);
        List<ChatMessageRecord> records = chatMessageRepository.findPage(chatId, userId, before, pageSize + 1);
        boolean hasMore = records.size() > pageSize;
        if (hasMore) {
            records = new ArrayList<>(records.subList(records.size() - pageSize, records.size()));
        }

        List<Map<String, Object>> items = records.stream()
                .map(this::messageRecordToMap)
                .toList();
        Long nextBefore = records.isEmpty() ? null : records.get(0).getMessageTs();
        return ChatMessagesPageResponse.builder()
                .items(items)
                .hasMore(hasMore)
                .nextBefore(nextBefore)
                .build();
    }

    /**
     * 阶段 4 内部窗口读取。
     * 该方法只从 Java 已校验的当前用户会话中分页取消息，供 Python AI Gateway 通过 Java 驱动滑动窗口。
     */
    public ChatMessagesWindowResponse getChatMessagesWindow(
            String userId,
            String chatId,
            String anchorMessageId,
            String direction,
            Integer limit
    ) {
        ChatSession chatSession = requireChat(chatId, userId);
        ensureMessageTable();
        if (chatMessageRepository.countByChatIdAndUserId(chatId, userId) == 0) {
            syncMessagesToTable(chatSession, true);
        }

        int pageSize = limit == null || limit < 1 ? 80 : Math.min(limit, 100);
        String normalizedDirection = "after".equalsIgnoreCase(direction) ? "after" : "before";
        ChatMessageRecord anchor = StringUtils.hasText(anchorMessageId)
                ? chatMessageRepository.findByMessageId(chatId, userId, anchorMessageId.trim())
                : null;

        List<ChatMessageRecord> records;
        if (anchor == null) {
            records = chatMessageRepository.findPage(chatId, userId, null, pageSize + 1);
        } else if ("after".equals(normalizedDirection)) {
            records = chatMessageRepository.findWindowAfter(chatId, userId, anchor.getMessageTs(), anchor.getMessageId(), pageSize + 1);
        } else {
            records = chatMessageRepository.findWindowBefore(chatId, userId, anchor.getMessageTs(), anchor.getMessageId(), pageSize + 1);
        }

        boolean hasMore = records.size() > pageSize;
        if (hasMore) {
            if ("after".equals(normalizedDirection)) {
                records = new ArrayList<>(records.subList(0, pageSize));
            } else {
                records = new ArrayList<>(records.subList(records.size() - pageSize, records.size()));
            }
        }

        List<Map<String, Object>> items = records.stream()
                .map(this::messageRecordToMap)
                .toList();
        Map<String, Object> pageInfo = buildWindowPageInfo(items, normalizedDirection, hasMore);
        return ChatMessagesWindowResponse.builder()
                .items(items)
                .pageInfo(pageInfo)
                .build();
    }

    /**
     * 保存当前会话快照。
     * 兼容前端当前会直接传 title、tags 等局部字段的用法，而不强制只能传 chat。
     */
    public ChatResponse updateChat(String userId, String chatId, UpdateChatRequest request) {
        ChatSession existing = requireChat(chatId, userId);
        Map<String, Object> payload = request.getPayload();
        Map<String, Object> snapshot = new LinkedHashMap<>(existing.getChatSnapshotJson() == null
                ? Collections.emptyMap()
                : existing.getChatSnapshotJson());

        if (payload.get("chat") instanceof Map<?, ?> chatMap) {
            snapshot = mergeSnapshot(snapshot, castMap(chatMap));
        } else {
            snapshot = mergeSnapshot(snapshot, payload);
        }
        preserveServerManagedSummary(existing.getChatSnapshotJson(), snapshot);

        existing.setTitle(resolveTitleFromPayload(payload, snapshot, existing.getTitle()));
        existing.setModelsJson(listValue(snapshot.get("models")));
        existing.setParamsJson(mapValue(snapshot.get("params")));
        existing.setChatSnapshotJson(snapshot);
        existing.setTagsJson(listValue(snapshot.get("tags")));
        existing.setFilesJson(listValue(snapshot.get("files")));
        existing.setSystemPrompt(stringValue(snapshot.get("system")));
        existing.setUpdatedAt(nowEpochSeconds());

        persistSlimmed(existing, false);
        syncMessagesToTable(existing, isMessagesComplete(snapshot));
        refreshSessionMemoryIndexSafely(existing.getUserId(), existing.getId());
        return toChatResponse(existing);
    }

    /**
     * 返回当前用户会话列表。
     * page 从 1 开始；第一阶段先固定每页 50 条，满足当前前端侧边栏和搜索弹窗使用。
     */
    public List<ChatListItemResponse> getChatList(String userId, Integer page, Boolean includePinned) {
        ensureListIndexes();
        int currentPage = page == null || page < 1 ? 1 : page;
        int offset = (currentPage - 1) * PAGE_SIZE;

        return chatSessionRepository.findListByUserId(userId, Boolean.TRUE.equals(includePinned), offset, PAGE_SIZE)
                .stream()
                .map(this::toChatListItemResponse)
                .toList();
    }

    /**
     * 返回当前用户全部会话列表，包括已归档会话。
     */
    public List<ChatListItemResponse> getAllChatList(String userId, Integer page) {
        ensureListIndexes();
        return mapChatList(chatSessionRepository.findAllListByUserId(userId, pageOffset(page), PAGE_SIZE));
    }

    /**
     * 返回当前用户已归档会话列表。
     */
    public List<ChatListItemResponse> getArchivedChatList(String userId, Integer page) {
        ensureListIndexes();
        return mapChatList(chatSessionRepository.findArchivedListByUserId(userId, pageOffset(page), PAGE_SIZE));
    }

    /**
     * 返回当前用户已置顶会话列表。
     */
    public List<ChatListItemResponse> getPinnedChatList(String userId, Integer page) {
        ensureListIndexes();
        return mapChatList(chatSessionRepository.findPinnedListByUserId(userId, pageOffset(page), PAGE_SIZE));
    }

    /**
     * 搜索当前用户会话。
     * 第一版先支持按标题、system prompt 和快照文本做模糊搜索。
     */
    public List<ChatListItemResponse> searchChats(String userId, String text, Integer page) {
        if (!StringUtils.hasText(text)) {
            return Collections.emptyList();
        }
        ensureListIndexes();
        return mapChatList(chatSessionRepository.searchByUserId(userId, text.trim(), pageOffset(page), PAGE_SIZE));
    }

    /**
     * 切换当前会话的置顶状态。
     */
    public ChatPinnedResponse togglePinned(String userId, String chatId) {
        ChatSession chatSession = requireChat(chatId, userId);
        boolean nextPinned = !Boolean.TRUE.equals(chatSession.getPinned());
        chatSessionRepository.updatePinnedByIdAndUserId(chatId, userId, nextPinned, nowEpochSeconds());
        return ChatPinnedResponse.builder()
                .id(chatId)
                .pinned(nextPinned)
                .build();
    }

    /**
     * 返回当前会话置顶状态。
     */
    public ChatPinnedResponse getPinnedStatus(String userId, String chatId) {
        ChatSession chatSession = requireChat(chatId, userId);
        return ChatPinnedResponse.builder()
                .id(chatId)
                .pinned(Boolean.TRUE.equals(chatSession.getPinned()))
                .build();
    }

    /**
     * 将指定会话标记为归档。
     */
    public ChatArchivedResponse archiveChat(String userId, String chatId) {
        requireChat(chatId, userId);
        chatSessionRepository.updateArchivedByIdAndUserId(chatId, userId, true, nowEpochSeconds());
        return ChatArchivedResponse.builder()
                .id(chatId)
                .archived(true)
                .build();
    }

    /**
     * 批量归档当前用户全部会话。
     */
    public ChatDeleteResponse archiveAllChats(String userId) {
        chatSessionRepository.updateArchivedByUserId(userId, true, nowEpochSeconds());
        return ChatDeleteResponse.success();
    }

    /**
     * 批量取消归档当前用户全部会话。
     */
    public ChatDeleteResponse unarchiveAllChats(String userId) {
        chatSessionRepository.updateArchivedByUserId(userId, false, nowEpochSeconds());
        return ChatDeleteResponse.success();
    }

    /**
     * 逻辑删除会话。
     */
    public ChatDeleteResponse deleteChat(String userId, String chatId) {
        requireChat(chatId, userId);
        chatSessionRepository.softDeleteByIdAndUserId(chatId, userId, nowEpochSeconds());
        purgePythonContextCache(userId, chatId, "chat_deleted");
        purgeSessionMemorySafely(userId, chatId);
        return ChatDeleteResponse.success();
    }

    private void purgePythonContextCache(String userId, String chatId, String reason) {
        if (pythonContextClient == null) {
            return;
        }
        pythonContextClient.purgeChatCache(userId, chatId, reason);
    }

    private void refreshSessionMemoryIndexSafely(String userId, String chatId) {
        if (chatSessionMemoryService == null) {
            return;
        }
        try {
            chatSessionMemoryService.refreshSessionMemoryIndex(userId, chatId);
        } catch (Exception ignored) {
            // 会话长记忆是可重建派生索引，失败不能影响聊天主流程。
        }
    }

    private void purgeSessionMemorySafely(String userId, String chatId) {
        if (chatSessionMemoryService == null) {
            return;
        }
        try {
            chatSessionMemoryService.purgeSessionMemory(userId, chatId);
        } catch (Exception ignored) {
            // Qdrant/状态表清理失败不影响 MySQL 权威删除。
        }
    }

    /**
     * 供聊天完成收尾阶段回写最终会话标题和消息快照。
     */
    public ChatResponse finalizeChat(
            String userId,
            String chatId,
            String title,
            List<Map<String, Object>> messages
    ) {
        ChatSession existing = requireChat(chatId, userId);
        Map<String, Object> snapshot = new LinkedHashMap<>(existing.getChatSnapshotJson() == null
                ? Collections.emptyMap()
                : existing.getChatSnapshotJson());

        if (messages != null && !messages.isEmpty()) {
            List<Map<String, Object>> normalizedMessages = new ArrayList<>();
            for (Map<String, Object> message : messages) {
                if (message == null) {
                    continue;
                }
                normalizedMessages.add(new LinkedHashMap<>(message));
            }
            snapshot.put("messages", normalizedMessages);
            snapshot.put("history", buildHistoryFromMessages(normalizedMessages));
        }

        if (StringUtils.hasText(title)) {
            snapshot.put("title", title.trim());
            existing.setTitle(title.trim());
        }

        preserveServerManagedSummary(existing.getChatSnapshotJson(), snapshot);
        snapshot.put("timestamp", nowEpochMillis());
        existing.setModelsJson(listValue(snapshot.get("models")));
        existing.setParamsJson(mapValue(snapshot.get("params")));
        existing.setChatSnapshotJson(normalizeSnapshot(snapshot));
        existing.setTagsJson(listValue(snapshot.get("tags")));
        existing.setFilesJson(listValue(snapshot.get("files")));
        existing.setSystemPrompt(stringValue(snapshot.get("system")));
        existing.setUpdatedAt(nowEpochSeconds());

        persistSlimmed(existing, false);
        syncMessagesToTable(existing, isMessagesComplete(snapshot));
        refreshSessionMemoryIndexSafely(existing.getUserId(), existing.getId());
        return toChatResponse(existing);
    }

    private List<ChatListItemResponse> mapChatList(List<ChatSession> sessions) {
        return sessions.stream()
                .map(this::toChatListItemResponse)
                .toList();
    }

    private ChatSession withRecentMessages(ChatSession chatSession) {
        Map<String, Object> snapshot = new LinkedHashMap<>(chatSession.getChatSnapshotJson() == null
                ? Collections.emptyMap()
                : chatSession.getChatSnapshotJson());
        List<ChatMessageRecord> records = chatMessageRepository.findPage(
                chatSession.getId(),
                chatSession.getUserId(),
                null,
                MESSAGE_PAGE_SIZE + 1
        );
        boolean hasMore = records.size() > MESSAGE_PAGE_SIZE;
        if (hasMore) {
            records = new ArrayList<>(records.subList(records.size() - MESSAGE_PAGE_SIZE, records.size()));
        }

        List<Map<String, Object>> messages = records.stream()
                .map(this::messageRecordToMap)
                .toList();
        snapshot.put("messages", messages);
        snapshot.put("history", buildPagedHistory(messages));
        snapshot.put("has_more_messages", hasMore);
        snapshot.put("next_messages_before", records.isEmpty() ? null : records.get(0).getMessageTs());
        chatSession.setChatSnapshotJson(snapshot);
        return chatSession;
    }

    private Map<String, Object> buildPagedHistory(List<Map<String, Object>> messages) {
        Map<String, Object> history = new LinkedHashMap<>();
        Map<String, Object> nodes = new LinkedHashMap<>();
        String currentId = null;
        for (Map<String, Object> message : messages) {
            String id = stringValue(message.get("id"));
            if (!StringUtils.hasText(id)) {
                continue;
            }
            nodes.put(id, message);
            currentId = id;
        }
        history.put("currentId", currentId);
        history.put("messages", nodes);
        return history;
    }

    private Map<String, Object> buildWindowPageInfo(
            List<Map<String, Object>> items,
            String direction,
            boolean hasMoreInDirection
    ) {
        Map<String, Object> pageInfo = new LinkedHashMap<>();
        String oldestMessageId = items.isEmpty() ? null : stringValue(items.get(0).get("id"));
        String newestMessageId = items.isEmpty() ? null : stringValue(items.get(items.size() - 1).get("id"));
        pageInfo.put("oldestMessageId", oldestMessageId);
        pageInfo.put("newestMessageId", newestMessageId);
        pageInfo.put("hasMoreBefore", "before".equals(direction) && hasMoreInDirection);
        pageInfo.put("hasMoreAfter", "after".equals(direction) && hasMoreInDirection);
        pageInfo.put("direction", direction);
        pageInfo.put("count", items.size());
        return pageInfo;
    }

    private Map<String, Object> buildHistoryFromMessages(List<Map<String, Object>> messages) {
        return buildPagedHistory(messages == null ? Collections.emptyList() : messages);
    }

    private void ensureMessageTable() {
        chatMessageRepository.ensureTable();
        ensureMessageColumn("chat_id", chatMessageRepository::addChatIdColumn);
        ensureMessageColumn("user_id", chatMessageRepository::addUserIdColumn);
        ensureMessageColumn("message_id", chatMessageRepository::addMessageIdColumn);
        ensureMessageColumn("parent_id", chatMessageRepository::addParentIdColumn);
        ensureMessageColumn("role", chatMessageRepository::addRoleColumn);
        ensureMessageColumn("content", chatMessageRepository::addContentColumn);
        ensureMessageColumn("model", chatMessageRepository::addModelColumn);
        ensureMessageColumn("model_name", chatMessageRepository::addModelNameColumn);
        ensureMessageColumn("message_ts", chatMessageRepository::addMessageTsColumn);
        ensureMessageColumn("done", chatMessageRepository::addDoneColumn);
        ensureMessageColumn("depth", chatMessageRepository::addDepthColumn);
        ensureMessageColumn("raw_json", chatMessageRepository::addRawJsonColumn);
        ensureMessageColumn("created_at", chatMessageRepository::addCreatedAtColumn);
        ensureMessageColumn("updated_at", chatMessageRepository::addUpdatedAtColumn);
        ensureMessageIndex("uk_chat_message", chatMessageRepository::addUniqueMessageIndex);
        ensureMessageIndex("idx_chat_message_page", chatMessageRepository::addPageIndex);
    }

    private void ensureMessageColumn(String columnName, java.util.function.IntSupplier alterAction) {
        try {
            if (chatMessageRepository.countColumn(columnName) == 0) {
                alterAction.getAsInt();
            }
        } catch (Exception ignored) {
            // 兼容并发建表/补列，真实字段缺失会在后续 SQL 中暴露。
        }
    }

    private void ensureMessageIndex(String indexName, java.util.function.IntSupplier alterAction) {
        try {
            if (chatMessageRepository.countIndex(indexName) == 0) {
                alterAction.getAsInt();
            }
        } catch (Exception ignored) {
            // 索引补齐失败不阻断主流程。
        }
    }

    private void syncMessagesToTable(ChatSession chatSession, boolean replaceExistingMessages) {
        ensureMessageTable();
        List<Map<String, Object>> messages = extractSnapshotMessages(chatSession.getChatSnapshotJson());
        if (messages.isEmpty()) {
            // 无消息可写时直接跳过：chat_message 是消息正文唯一真源，空回写时绝不删除既有行，
            // 否则 finalize 收到空消息（且快照已瘦身无消息）会清空整段历史。
            return;
        }
        if (replaceExistingMessages) {
            chatMessageRepository.deleteByChatIdAndUserId(chatSession.getId(), chatSession.getUserId());
        }
        for (Map<String, Object> message : messages) {
            ChatMessageRecord record = messageMapToRecord(chatSession, message);
            if (record != null) {
                chatMessageRepository.upsert(record);
            }
        }
    }

    /**
     * 生成落库用的瘦身快照。
     * 消息正文唯一真源在 chat_message 表，读取时 {@link #withRecentMessages} 会用该表重建 messages/history，
     * 因此快照里的整棵对话树是“只写不读”的死重（历史上单行最大 15.6MB，逼近 max_allowed_packet）。
     * 这里只保留轻量元信息与历史骨架（currentId、context_summary 等），把 messages 与 history.messages 清空。
     * 注意：仅用于写库；内存对象仍保留完整快照，供 syncMessagesToTable 同步与接口响应使用。
     */
    @SuppressWarnings("unchecked")
    private Map<String, Object> slimSnapshotForStorage(Map<String, Object> snapshot) {
        if (snapshot == null) {
            return null;
        }
        Map<String, Object> slim = new LinkedHashMap<>(snapshot);
        slim.put("messages", new ArrayList<>());

        Map<String, Object> slimHistory = new LinkedHashMap<>();
        Object historyObject = snapshot.get("history");
        slimHistory.put("currentId", historyObject instanceof Map<?, ?> historyMap
                ? ((Map<String, Object>) historyMap).get("currentId")
                : null);
        slimHistory.put("messages", new LinkedHashMap<>());
        slim.put("history", slimHistory);
        return slim;
    }

    /**
     * 以瘦身快照落库，落库后把内存对象还原为完整快照，保证后续同步与响应不受影响。
     */
    private void persistSlimmed(ChatSession session, boolean insert) {
        Map<String, Object> fullSnapshot = session.getChatSnapshotJson();
        session.setChatSnapshotJson(slimSnapshotForStorage(fullSnapshot));
        if (insert) {
            chatSessionRepository.insert(session);
        } else {
            chatSessionRepository.updateByIdAndUserId(session);
        }
        session.setChatSnapshotJson(fullSnapshot);
    }

    private boolean isMessagesComplete(Map<String, Object> snapshot) {
        return Boolean.TRUE.equals(snapshot == null ? null : snapshot.get("messages_complete"));
    }

    private List<Map<String, Object>> extractSnapshotMessages(Map<String, Object> snapshot) {
        List<Map<String, Object>> fromHistory = messagesFromHistory(snapshot == null ? null : snapshot.get("history"));
        if (!fromHistory.isEmpty()) {
            return fromHistory;
        }

        Object messagesObject = snapshot == null ? null : snapshot.get("messages");
        if (!(messagesObject instanceof List<?> items)) {
            return Collections.emptyList();
        }

        List<Map<String, Object>> messages = new ArrayList<>();
        for (Object item : items) {
            if (item instanceof Map<?, ?> map) {
                messages.add(castMap(map));
            }
        }
        return messages;
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> messagesFromHistory(Object historyObject) {
        if (!(historyObject instanceof Map<?, ?> historyMap)) {
            return Collections.emptyList();
        }
        Object messagesObject = ((Map<String, Object>) historyMap).get("messages");
        if (!(messagesObject instanceof Map<?, ?> rawMessages)) {
            return Collections.emptyList();
        }

        return rawMessages.values().stream()
                .filter(Map.class::isInstance)
                .map(item -> castMap((Map<?, ?>) item))
                .sorted((left, right) -> Long.compare(longValue(left.get("timestamp")), longValue(right.get("timestamp"))))
                .toList();
    }

    private ChatMessageRecord messageMapToRecord(ChatSession chatSession, Map<String, Object> message) {
        String messageId = stringValue(message.get("id"));
        String role = stringValue(message.get("role"));
        if (!StringUtils.hasText(messageId) || !StringUtils.hasText(role)) {
            return null;
        }
        long timestamp = longValue(message.get("timestamp"));
        if (timestamp <= 0) {
            timestamp = nowEpochSeconds();
        }
        long now = nowEpochSeconds();
        return ChatMessageRecord.builder()
                .id(generateMessageRecordId(chatSession.getId(), messageId))
                .chatId(chatSession.getId())
                .userId(chatSession.getUserId())
                .messageId(messageId)
                .parentId(stringValue(message.get("parentId")))
                .role(role)
                .content(stringValue(message.get("content")))
                .model(stringValue(message.get("model")))
                .modelName(stringValue(message.get("modelName")))
                .messageTs(timestamp)
                .done(!Boolean.FALSE.equals(message.get("done")))
                .depth(intValue(message.get("depth")))
                .rawJson(message)
                .createdAt(now)
                .updatedAt(now)
                .build();
    }

    private Map<String, Object> messageRecordToMap(ChatMessageRecord record) {
        Map<String, Object> message = new LinkedHashMap<>(record.getRawJson() == null ? Collections.emptyMap() : record.getRawJson());
        message.put("id", record.getMessageId());
        message.put("parentId", record.getParentId());
        message.put("role", record.getRole());
        message.put("content", record.getContent());
        message.put("timestamp", record.getMessageTs());
        message.put("done", record.getDone());
        message.put("depth", record.getDepth());
        if (StringUtils.hasText(record.getModel())) {
            message.put("model", record.getModel());
        }
        if (StringUtils.hasText(record.getModelName())) {
            message.put("modelName", record.getModelName());
        }
        return message;
    }

    private void ensureListIndexes() {
        try {
            if (chatSessionRepository.countIndex("idx_chat_session_list") == 0) {
                chatSessionRepository.createListIndex();
            }
            if (chatSessionRepository.countIndex("idx_chat_session_all_list") == 0) {
                chatSessionRepository.createAllListIndex();
            }
        } catch (Exception ignored) {
            // 索引创建失败不阻断主流程；轻量列表查询仍能显著降低 sort buffer 压力。
        }
    }

    private int pageOffset(Integer page) {
        int currentPage = page == null || page < 1 ? 1 : page;
        return (currentPage - 1) * PAGE_SIZE;
    }

    private ChatSession requireChat(String chatId, String userId) {
        ChatSession chatSession = chatSessionRepository.findByIdAndUserId(chatId, userId);
        if (chatSession == null) {
            throw new BusinessException("会话不存在");
        }
        return chatSession;
    }

    private ChatResponse toChatResponse(ChatSession chatSession) {
        return ChatResponse.builder()
                .id(chatSession.getId())
                .title(chatSession.getTitle())
                .userId(chatSession.getUserId())
                .folderId(chatSession.getFolderId())
                .shareId(chatSession.getShareId())
                .archived(chatSession.getArchived())
                .pinned(chatSession.getPinned())
                .createdAt(chatSession.getCreatedAt())
                .updatedAt(chatSession.getUpdatedAt())
                .chat(chatSession.getChatSnapshotJson())
                .build();
    }

    private ChatListItemResponse toChatListItemResponse(ChatSession chatSession) {
        return ChatListItemResponse.builder()
                .id(chatSession.getId())
                .title(chatSession.getTitle())
                .userId(chatSession.getUserId())
                .updatedAt(chatSession.getUpdatedAt())
                .createdAt(chatSession.getCreatedAt())
                .archived(chatSession.getArchived())
                .pinned(chatSession.getPinned())
                .shareId(chatSession.getShareId())
                .folderId(chatSession.getFolderId())
                .models(chatSession.getModelsJson())
                .tags(chatSession.getTagsJson())
                .build();
    }

    private Map<String, Object> normalizeSnapshot(Map<String, Object> rawSnapshot) {
        if (rawSnapshot == null) {
            throw new BusinessException("chat 不能为空");
        }

        Map<String, Object> snapshot = new LinkedHashMap<>(rawSnapshot);
        preserveServerManagedSummary(rawSnapshot, snapshot);
        snapshot.putIfAbsent("history", defaultHistory());
        snapshot.putIfAbsent("messages", new ArrayList<>());
        snapshot.putIfAbsent("models", new ArrayList<>());
        snapshot.putIfAbsent("params", new LinkedHashMap<>());
        snapshot.putIfAbsent("tags", new ArrayList<>());
        snapshot.putIfAbsent("files", new ArrayList<>());
        return snapshot;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> mergeSnapshot(Map<String, Object> snapshot, Map<String, Object> payload) {
        Map<String, Object> merged = new LinkedHashMap<>(snapshot);

        if (payload.containsKey("title")) {
            merged.put("title", payload.get("title"));
        }
        if (payload.containsKey("models")) {
            merged.put("models", payload.get("models"));
        }
        if (payload.containsKey("params")) {
            merged.put("params", payload.get("params"));
        }
        if (payload.containsKey("history")) {
            merged.put("history", payload.get("history"));
        }
        if (payload.containsKey("messages")) {
            merged.put("messages", mergeMessageLists(listOfMaps(merged.get("messages")), listOfMaps(payload.get("messages"))));
        }
        if (payload.containsKey("tags")) {
            merged.put("tags", payload.get("tags"));
        }
        if (payload.containsKey("files")) {
            merged.put("files", payload.get("files"));
        }
        if (payload.containsKey("system")) {
            merged.put("system", payload.get("system"));
        }

        // 保存时补一个时间戳，便于后续排查客户端最后一次发送内容。
        merged.put("timestamp", nowEpochSeconds());
        if (!(merged.get("history") instanceof Map<?, ?>)) {
            merged.put("history", defaultHistory());
        }
        return normalizeSnapshot(merged);
    }

    private List<Map<String, Object>> mergeMessageLists(List<Map<String, Object>> existing, List<Map<String, Object>> incoming) {
        Map<String, Map<String, Object>> byId = new LinkedHashMap<>();
        for (Map<String, Object> message : existing) {
            String id = stringValue(message.get("id"));
            if (StringUtils.hasText(id)) {
                byId.put(id, message);
            }
        }
        for (Map<String, Object> message : incoming) {
            String id = stringValue(message.get("id"));
            if (StringUtils.hasText(id)) {
                byId.put(id, message);
            }
        }
        return byId.values().stream()
                .sorted((left, right) -> Long.compare(longValue(left.get("timestamp")), longValue(right.get("timestamp"))))
                .toList();
    }

    private List<Map<String, Object>> listOfMaps(Object value) {
        if (!(value instanceof List<?> list)) {
            return Collections.emptyList();
        }
        List<Map<String, Object>> maps = new ArrayList<>();
        for (Object item : list) {
            if (item instanceof Map<?, ?> map) {
                maps.add(castMap(map));
            }
        }
        return maps;
    }

    private void preserveServerManagedSummary(Map<String, Object> source, Map<String, Object> target) {
        if (source == null || target == null) {
            return;
        }
        if (source.containsKey(SUMMARY_KEY) && !target.containsKey(SUMMARY_KEY)) {
            target.put(SUMMARY_KEY, source.get(SUMMARY_KEY));
        }
    }

    private Map<String, Object> defaultHistory() {
        Map<String, Object> history = new LinkedHashMap<>();
        history.put("currentId", null);
        history.put("messages", new LinkedHashMap<>());
        return history;
    }

    private String resolveTitle(Map<String, Object> snapshot) {
        String title = normalizeTitle(snapshot.get("title"));
        return StringUtils.hasText(title) ? title : "New Chat";
    }

    private String resolveTitleFromPayload(Map<String, Object> payload, Map<String, Object> snapshot, String fallback) {
        String payloadTitle = normalizeTitle(payload.get("title"));
        if (StringUtils.hasText(payloadTitle)) {
            return payloadTitle;
        }
        String snapshotTitle = normalizeTitle(snapshot.get("title"));
        if (StringUtils.hasText(snapshotTitle)) {
            return snapshotTitle;
        }
        String fallbackTitle = normalizeTitle(fallback);
        return StringUtils.hasText(fallbackTitle) ? fallbackTitle : "New Chat";
    }

    private String normalizeTitle(Object value) {
        String title = stringValue(value);
        if (!StringUtils.hasText(title)) {
            return null;
        }
        title = title.trim();
        String normalized = title.toLowerCase();
        if ("null".equals(normalized) || "undefined".equals(normalized) || "nil".equals(normalized)) {
            return null;
        }
        return title;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> mapValue(Object value) {
        if (value instanceof Map<?, ?> map) {
            return new LinkedHashMap<>((Map<String, Object>) map);
        }
        return new LinkedHashMap<>();
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> castMap(Map<?, ?> map) {
        return new LinkedHashMap<>((Map<String, Object>) map);
    }

    @SuppressWarnings("unchecked")
    private List<Object> listValue(Object value) {
        if (value instanceof List<?> list) {
            return new ArrayList<>((List<Object>) list);
        }
        return new ArrayList<>();
    }

    private String stringValue(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    private long longValue(Object value) {
        if (value instanceof Number number) {
            return number.longValue();
        }
        try {
            return value == null ? 0L : Long.parseLong(String.valueOf(value));
        } catch (NumberFormatException exception) {
            return 0L;
        }
    }

    private int intValue(Object value) {
        if (value instanceof Number number) {
            return number.intValue();
        }
        try {
            return value == null ? 0 : Integer.parseInt(String.valueOf(value));
        } catch (NumberFormatException exception) {
            return 0;
        }
    }

    private String generateChatId() {
        return "c_" + UUID.randomUUID().toString().replace("-", "");
    }

    private String generateMessageRecordId(String chatId, String messageId) {
        try {
            MessageDigest digest = MessageDigest.getInstance("MD5");
            byte[] bytes = digest.digest((chatId + ":" + messageId).getBytes(StandardCharsets.UTF_8));
            StringBuilder builder = new StringBuilder("cm_");
            for (byte value : bytes) {
                builder.append(String.format("%02x", value));
            }
            return builder.toString();
        } catch (Exception exception) {
            return "cm_" + UUID.randomUUID().toString().replace("-", "");
        }
    }

    private long nowEpochSeconds() {
        return System.currentTimeMillis() / 1000;
    }

    private long nowEpochMillis() {
        return System.currentTimeMillis();
    }
}
