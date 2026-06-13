package com.mygpt.javabackend.chat.service;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.mygpt.javabackend.chat.dto.ChatCompletionRequest;
import com.mygpt.javabackend.chat.entity.ChatMessageRecord;
import com.mygpt.javabackend.chat.entity.ChatSession;
import com.mygpt.javabackend.chat.repository.ChatMessageRepository;
import com.mygpt.javabackend.chat.repository.ChatSessionRepository;
import com.mygpt.javabackend.chat.service.PythonAiGatewayContextClient.ContextAssemblyRequest;
import com.mygpt.javabackend.chat.service.PythonAiGatewayContextClient.ContextAssemblyResult;
import com.mygpt.javabackend.common.service.TokenCountService;
import com.mygpt.javabackend.rag.dto.RagRuntimeConfig;
import com.mygpt.javabackend.rag.dto.RetrievalQueryResultItemResponse;
import com.mygpt.javabackend.rag.service.RetrievalConfigService;
import com.mygpt.javabackend.rag.service.RetrievalService;
import com.mygpt.javabackend.system.service.AdminConfigService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/**
 * 负责组装聊天补全上下文。
 * 优先使用后端已保存的会话快照回放当前分支，避免前端局部状态与后端持久化状态漂移。
 */
@Service
@Slf4j
public class ChatContextService {

    private static final String SUMMARY_KEY = "context_summary";
    private static final String COVERED_MESSAGE_IDS_KEY = "covered_message_ids";
    private static final String LAST_SUMMARIZED_MESSAGE_ID_KEY = "last_summarized_message_id";
    private static final String UPDATED_AT_KEY = "updated_at";
    private static final int MAX_KNOWLEDGE_SOURCES = 6;
    private static final int MAX_PYTHON_CONTEXT_PAGES = 2;

    private final ChatSessionRepository chatSessionRepository;
    private final ChatMessageRepository chatMessageRepository;
    private final ChatSummaryService chatSummaryService;
    private final AdminConfigService adminConfigService;
    private final TokenCountService tokenCountService;
    private final RetrievalService retrievalService;
    private final RetrievalConfigService retrievalConfigService;
    private final PythonAiGatewayContextClient pythonContextClient;
    private final ChatSessionMemoryService chatSessionMemoryService;
    private final int defaultContextWindowTokens;
    private final int defaultReserveOutputTokens;
    private final int minContextBudgetTokens;
    private final int maxContextMessages;
    private final int summaryMaxItems;
    private final int summaryMaxChars;

    public ChatContextService(
            ChatSessionRepository chatSessionRepository,
            ChatMessageRepository chatMessageRepository,
            ChatSummaryService chatSummaryService,
            AdminConfigService adminConfigService,
            RetrievalService retrievalService,
            RetrievalConfigService retrievalConfigService,
            PythonAiGatewayContextClient pythonContextClient,
            ChatSessionMemoryService chatSessionMemoryService,
            TokenCountService tokenCountService,
            @Value("${app.chat-context.default-context-window-tokens}") int defaultContextWindowTokens,
            @Value("${app.chat-context.default-reserve-output-tokens}") int defaultReserveOutputTokens,
            @Value("${app.chat-context.min-context-budget-tokens}") int minContextBudgetTokens,
            @Value("${app.chat-context.max-context-messages}") int maxContextMessages,
            @Value("${app.chat-context.summary-max-items}") int summaryMaxItems,
            @Value("${app.chat-context.summary-max-chars}") int summaryMaxChars
    ) {
        this.chatSessionRepository = chatSessionRepository;
        this.chatMessageRepository = chatMessageRepository;
        this.chatSummaryService = chatSummaryService;
        this.adminConfigService = adminConfigService;
        this.retrievalService = retrievalService;
        this.retrievalConfigService = retrievalConfigService;
        this.pythonContextClient = pythonContextClient;
        this.chatSessionMemoryService = chatSessionMemoryService;
        this.tokenCountService = tokenCountService;
        this.defaultContextWindowTokens = defaultContextWindowTokens;
        this.defaultReserveOutputTokens = defaultReserveOutputTokens;
        this.minContextBudgetTokens = minContextBudgetTokens;
        this.maxContextMessages = maxContextMessages;
        this.summaryMaxItems = summaryMaxItems;
        this.summaryMaxChars = summaryMaxChars;
    }

    /**
     * 生成发送给模型网关的最终消息列表。
     */
    public List<Map<String, Object>> buildCompletionMessages(String userId, ChatCompletionRequest request) {
        return buildCompletionContext(userId, request).messages();
    }

    public CompletionContextResult buildCompletionContext(String userId, ChatCompletionRequest request) {
        SnapshotContext snapshotContext = loadSnapshotContext(userId, request);
        int contextBudgetTokens = resolveContextBudget(request);
        if (snapshotContext.hasSnapshotMessages()) {
            CompletionContextResult pythonResult = tryBuildPythonContext(userId, request, snapshotContext, contextBudgetTokens);
            if (pythonResult != null) {
                return pythonResult;
            }
            CompletionContextResult result = trimSnapshotMessages(userId, request, snapshotContext, contextBudgetTokens);
            return injectKnowledgeContext(request, result, contextBudgetTokens);
        }

        List<Map<String, Object>> messages = normalizeMessages(request.getMessages());
        CompletionContextResult pythonResult = tryBuildPythonContext(userId, request, SnapshotContext.fromMessages(messages), contextBudgetTokens);
        if (pythonResult != null) {
            return pythonResult;
        }
        List<Map<String, Object>> trimmed = trimFallbackMessages(request.getModel(), messages, contextBudgetTokens);
        CompletionContextResult result = new CompletionContextResult(
                trimmed,
                estimateTokens(request.getModel(), trimmed),
                contextBudgetTokens,
                Math.max(0, messages.size() - trimmed.size()),
                false,
                false,
                false,
                tokenCountService.resolveEncodingName(request.getModel())
        );
        return injectKnowledgeContext(request, result, contextBudgetTokens);
    }

    private SnapshotContext loadSnapshotContext(String userId, ChatCompletionRequest request) {
        if (!StringUtils.hasText(userId) || !StringUtils.hasText(request.getChatId())) {
            return SnapshotContext.empty();
        }

        ChatSession chatSession = chatSessionRepository.findByIdAndUserId(request.getChatId(), userId);
        if (chatSession == null || chatSession.getChatSnapshotJson() == null || chatSession.getChatSnapshotJson().isEmpty()) {
            return SnapshotContext.empty();
        }

        Map<String, Object> snapshot = new LinkedHashMap<>(chatSession.getChatSnapshotJson());
        PersistedSummary persistedSummary = readPersistedSummary(snapshot.get(SUMMARY_KEY));
        List<BranchMessage> branchMessages = resolveBranchMessages(snapshot, request, persistedSummary.coveredMessageIds());

        if (branchMessages.isEmpty()) {
            return SnapshotContext.empty();
        }

        appendCurrentUserMessage(branchMessages, request);

        List<Map<String, Object>> systemMessages = new ArrayList<>();
        String systemPrompt = stringValue(snapshot.get("system"));
        if (!StringUtils.hasText(systemPrompt)) {
            systemPrompt = chatSession.getSystemPrompt();
        }
        if (StringUtils.hasText(systemPrompt)) {
            systemMessages.add(message("system", systemPrompt));
        }

        return new SnapshotContext(chatSession, snapshot, systemMessages, branchMessages, persistedSummary);
    }

    private CompletionContextResult tryBuildPythonContext(
            String userId,
            ChatCompletionRequest request,
            SnapshotContext snapshotContext,
            int contextBudgetTokens
    ) {
        if (pythonContextClient == null || !pythonContextClient.isConfigured()) {
            return null;
        }

        try {
            PythonContextPayload contextPayload = buildPythonContextPayload(userId, request, snapshotContext, contextBudgetTokens);
            ContextAssemblyRequest assemblyRequest = new ContextAssemblyRequest(
                    requestId(request),
                    userId,
                    request.getChatId(),
                    request.getModel(),
                    contextPayload.payload()
            );
            ContextAssemblyResult assemblyResult = pythonContextClient.assemble(assemblyRequest);
            if (shouldLoadMoreHistory(assemblyResult, contextPayload) && loadMoreHistoryWindow(contextPayload, assemblyResult)) {
                assemblyResult = pythonContextClient.assemble(new ContextAssemblyRequest(
                        requestId(request),
                        userId,
                        request.getChatId(),
                        request.getModel(),
                        contextPayload.payload()
                ));
            }
            if (shouldReloadRagCandidates(assemblyResult, contextPayload) && reloadRagCandidates(contextPayload, assemblyResult)) {
                assemblyResult = pythonContextClient.assemble(new ContextAssemblyRequest(
                        requestId(request),
                        userId,
                        request.getChatId(),
                        request.getModel(),
                        contextPayload.payload()
                ));
            }
            if (assemblyResult.messages().isEmpty()) {
                return null;
            }
            persistPythonMemoryPatch(userId, request, snapshotContext, assemblyResult.memoryPatch());
            log.info("Python 上下文编排完成: chatId={}, pages={}, historyRange={}..{}, usedTokens={}, budgetTokens={}, compressed={}",
                    request.getChatId(),
                    contextPayload.loadedPages(),
                    contextPayload.oldestMessageId(),
                    contextPayload.newestMessageId(),
                    numberValue(assemblyResult.contextStatus().get("usedTokens")),
                    numberValue(assemblyResult.contextStatus().get("budgetTokens")),
                    assemblyResult.contextStatus().get("compressed"));
            return CompletionContextResult.fromPython(
                    assemblyResult.messages(),
                    assemblyResult.contextStatus(),
                    assemblyResult.knowledgeContext()
            );
        } catch (Exception exception) {
            log.warn("Python 上下文编排不可用，临时回退旧 Java 上下文路径: chatId={}, model={}, message={}",
                    request.getChatId(), request.getModel(), exception.getMessage());
            return null;
        }
    }

    private PythonContextPayload buildPythonContextPayload(
            String userId,
            ChatCompletionRequest request,
            SnapshotContext snapshotContext,
            int contextBudgetTokens
    ) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("chatId", request.getChatId());
        payload.put("userId", userId);
        payload.put("model", request.getModel());
        payload.put("contextWindowTokens", resolveContextWindowTokens(request));
        payload.put("reservedOutputTokens", resolveReservedOutputTokens(request));
        payload.put("reservedToolTokens", intParamOrDefault(request, "reserved_tool_tokens", 4096));
        payload.put("reservedRagTokens", intParamOrDefault(request, "reserved_rag_tokens", 4096));
        payload.put("reservedSystemTokens", intParamOrDefault(request, "reserved_system_tokens", 1024));
        Integer compressionThreshold = adminConfigService.getContextSummaryCompressionThresholdTokens();
        if (compressionThreshold != null && compressionThreshold > 0) {
            payload.put("compressionThresholdTokens", compressionThreshold);
        }
        if (adminConfigService.isContextSummaryCompressionEnabled()) {
            String compressionModel = adminConfigService.getContextSummaryCompressionModel();
            if (StringUtils.hasText(compressionModel)) {
                payload.put("compressionModel", compressionModel.trim());
            }
            String compressionBaseUrl = adminConfigService.getContextSummaryCompressionBaseUrl();
            if (StringUtils.hasText(compressionBaseUrl)) {
                payload.put("compressionBaseUrl", compressionBaseUrl.trim());
            }
            String compressionApiKey = adminConfigService.getContextSummaryCompressionApiKey();
            if (StringUtils.hasText(compressionApiKey)) {
                payload.put("compressionApiKey", compressionApiKey.trim());
            }
        }
        payload.put("currentInput", currentInputMessage(request));
        payload.put("systemMessages", snapshotContext.systemMessages());
        PythonContextPayload contextPayload = buildHistoryPagePayload(request, snapshotContext);
        payload.put("historyPage", contextPayload.historyPage());
        payload.put("existingMemory", buildExistingMemory(snapshotContext.persistedSummary()));
        payload.put("semanticMemory", buildSemanticMemoryPayload(userId, request, contextPayload));
        payload.put("knowledge", buildKnowledgePayload(request));
        payload.put("files", request.getFiles() == null ? List.of() : request.getFiles());
        payload.put("javaBudgetTokens", contextBudgetTokens);
        contextPayload.setPayload(payload);
        return contextPayload;
    }

    private PythonContextPayload buildHistoryPagePayload(ChatCompletionRequest request, SnapshotContext snapshotContext) {
        PythonContextPayload tablePayload = buildHistoryPageFromMessageTable(request, snapshotContext);
        if (tablePayload != null) {
            return tablePayload;
        }
        Map<String, Object> currentInput = currentInputMessage(request);
        List<Map<String, Object>> allMessages = new ArrayList<>();
        List<BranchMessage> branchMessages = snapshotContext.branchMessages();
        for (int index = 0; index < branchMessages.size(); index++) {
            BranchMessage branchMessage = branchMessages.get(index);
            boolean isTail = index == branchMessages.size() - 1;
            if (isTail && isSameCurrentInput(branchMessage, currentInput)) {
                continue;
            }
            allMessages.add(branchMessage.toMessageWithId());
        }
        int windowLimit = Math.max(1, Math.min(100, maxContextMessages * 4));
        List<Map<String, Object>> messages = allMessages.size() <= windowLimit
                ? new ArrayList<>(allMessages)
                : new ArrayList<>(allMessages.subList(allMessages.size() - windowLimit, allMessages.size()));
        Map<String, Object> page = new LinkedHashMap<>();
        page.put("direction", "before");
        page.put("anchorMessageId", StringUtils.hasText(request.getParentId()) ? request.getParentId() : request.getId());
        page.put("limit", windowLimit);
        page.put("messages", messages);
        page.put("hasMoreBefore", hasMoreBefore(allMessages, messages));
        return new PythonContextPayload(
                page,
                allMessages,
                StringUtils.hasText(request.getChatId()) && snapshotContext.chatSession() != null,
                1
        );
    }

    private PythonContextPayload buildHistoryPageFromMessageTable(ChatCompletionRequest request, SnapshotContext snapshotContext) {
        if (chatMessageRepository == null
                || !StringUtils.hasText(request.getChatId())
                || snapshotContext.chatSession() == null
                || chatSessionMemoryService == null) {
            return null;
        }
        try {
            int limit = chatSessionMemoryService.recentCompleteMessages();
            List<ChatMessageRecord> records = chatMessageRepository.findRecentComplete(
                    request.getChatId(),
                    snapshotContext.chatSession().getUserId(),
                    limit
            );
            if (records.isEmpty()) {
                return null;
            }
            Map<String, Object> currentInput = currentInputMessage(request);
            List<Map<String, Object>> messages = new ArrayList<>();
            for (ChatMessageRecord record : records) {
                Map<String, Object> message = messageRecordToPayload(record);
                if (isSameMessage(message, currentInput)) {
                    continue;
                }
                messages.add(message);
            }
            if (messages.isEmpty()) {
                return null;
            }
            ChatMessageRecord oldest = records.get(0);
            boolean hasMoreBefore = chatMessageRepository.countOlderThan(
                    request.getChatId(),
                    snapshotContext.chatSession().getUserId(),
                    oldest.getMessageTs(),
                    oldest.getMessageId()
            ) > 0;
            Map<String, Object> page = new LinkedHashMap<>();
            page.put("direction", "before");
            page.put("anchorMessageId", oldest.getMessageId());
            page.put("limit", limit);
            page.put("messages", messages);
            page.put("hasMoreBefore", hasMoreBefore);
            return new PythonContextPayload(page, messages, true, 1);
        } catch (Exception exception) {
            log.debug("从 chat_message 构建最近窗口失败，回退快照窗口: chatId={}, message={}", request.getChatId(), exception.getMessage());
            return null;
        }
    }

    private Map<String, Object> messageRecordToPayload(ChatMessageRecord record) {
        Map<String, Object> message = new LinkedHashMap<>(record.getRawJson() == null ? Collections.emptyMap() : record.getRawJson());
        message.put("id", record.getMessageId());
        message.put("parentId", record.getParentId());
        message.put("role", record.getRole());
        message.put("content", record.getContent());
        message.put("timestamp", record.getMessageTs());
        return message;
    }

    private boolean isSameMessage(Map<String, Object> message, Map<String, Object> currentInput) {
        if (message == null || currentInput == null || currentInput.isEmpty()) {
            return false;
        }
        String messageId = stringValue(message.get("id"));
        String currentId = stringValue(currentInput.get("id"));
        if (StringUtils.hasText(messageId) && messageId.equals(currentId)) {
            return true;
        }
        return "user".equals(stringValue(message.get("role")))
                && "user".equals(stringValue(currentInput.get("role")))
                && stringValue(message.get("content")).equals(stringValue(currentInput.get("content")));
    }

    @SuppressWarnings("unchecked")
    private boolean shouldLoadMoreHistory(ContextAssemblyResult assemblyResult, PythonContextPayload contextPayload) {
        if (assemblyResult == null || contextPayload == null || !contextPayload.canLoadMore()) {
            return false;
        }
        if (contextPayload.loadedPages() >= MAX_PYTHON_CONTEXT_PAGES) {
            return false;
        }
        Object needMore = assemblyResult.historyPageRequest().get("needMore");
        if (!Boolean.TRUE.equals(needMore)) {
            return false;
        }
        Object historyMessages = contextPayload.historyPage().get("messages");
        return historyMessages instanceof List<?> messages && !messages.isEmpty();
    }

    private boolean shouldReloadRagCandidates(ContextAssemblyResult assemblyResult, PythonContextPayload contextPayload) {
        if (assemblyResult == null || contextPayload == null || contextPayload.ragQueryReloaded()) {
            return false;
        }
        Object needQuery = assemblyResult.ragQueryRequest().get("needQuery");
        String query = stringValue(assemblyResult.ragQueryRequest().get("query"));
        return Boolean.TRUE.equals(needQuery) && StringUtils.hasText(query);
    }

    @SuppressWarnings("unchecked")
    private boolean reloadRagCandidates(PythonContextPayload contextPayload, ContextAssemblyResult assemblyResult) {
        Object knowledgeObject = contextPayload.payload().get("knowledge");
        if (!(knowledgeObject instanceof Map<?, ?> knowledgeMap)) {
            return false;
        }
        Map<String, Object> knowledge = (Map<String, Object>) knowledgeMap;
        List<String> knowledgeIds = stringListValue(knowledge.get("collectionIds"));
        String query = stringValue(assemblyResult.ragQueryRequest().get("query"));
        if (knowledgeIds.isEmpty() || !StringUtils.hasText(query)) {
            return false;
        }

        int candidatePoolSize = numberValue(assemblyResult.ragQueryRequest().get("candidatePoolSize"));
        if (candidatePoolSize <= 0) {
            candidatePoolSize = numberValue(knowledge.get("candidatePoolSize"));
        }
        if (candidatePoolSize <= 0) {
            candidatePoolSize = 30;
        }

        List<Map<String, Object>> candidates = loadAuthorizedKnowledgeCandidates(knowledgeIds, query, candidatePoolSize);
        knowledge.put("retrievalQuery", query);
        knowledge.put("rewriteRetrievalApplied", true);
        knowledge.put("candidates", candidates);
        contextPayload.markRagQueryReloaded();
        log.info("Java 已按 Python ragQueryRequest 重新执行授权知识库检索: knowledgeIds={}, queryLength={}, candidates={}",
                knowledgeIds.size(),
                query.length(),
                candidates.size());
        return true;
    }

    @SuppressWarnings("unchecked")
    private boolean loadMoreHistoryWindow(PythonContextPayload contextPayload, ContextAssemblyResult assemblyResult) {
        String anchorMessageId = stringValue(assemblyResult.historyPageRequest().get("anchorMessageId"));
        if (!StringUtils.hasText(anchorMessageId)) {
            anchorMessageId = contextPayload.oldestMessageId();
        }
        if (!StringUtils.hasText(anchorMessageId)) {
            return false;
        }

        int limit = numberValue(assemblyResult.historyPageRequest().get("limit"));
        if (limit <= 0) {
            limit = Math.max(1, Math.min(100, maxContextMessages * 4));
        }
        List<Map<String, Object>> existingMessages = (List<Map<String, Object>>) contextPayload.historyPage().get("messages");
        ChatMessagesWindow window = loadWindowFromSnapshot(contextPayload.snapshotMessages(), anchorMessageId, "before", limit);
        if (window.items().isEmpty()) {
            contextPayload.historyPage().put("hasMoreBefore", false);
            return false;
        }

        List<Map<String, Object>> mergedMessages = new ArrayList<>(window.items());
        mergedMessages.addAll(existingMessages);
        contextPayload.historyPage().put("messages", mergedMessages);
        contextPayload.historyPage().put("anchorMessageId", window.oldestMessageId());
        contextPayload.historyPage().put("hasMoreBefore", window.hasMoreBefore());
        contextPayload.incrementLoadedPages();
        log.info("Java 已按 Python historyPageRequest 补充历史窗口: page={}, added={}, range={}..{}, hasMoreBefore={}",
                contextPayload.loadedPages(),
                window.items().size(),
                window.oldestMessageId(),
                window.newestMessageId(),
                window.hasMoreBefore());
        return true;
    }

    private boolean hasMoreBefore(List<Map<String, Object>> allMessages, List<Map<String, Object>> currentWindow) {
        if (allMessages == null || allMessages.isEmpty() || currentWindow == null || currentWindow.isEmpty()) {
            return false;
        }
        String oldestWindowId = stringValue(currentWindow.get(0).get("id"));
        String oldestSnapshotId = stringValue(allMessages.get(0).get("id"));
        return StringUtils.hasText(oldestWindowId) && !oldestWindowId.equals(oldestSnapshotId);
    }

    private ChatMessagesWindow loadWindowFromSnapshot(
            List<Map<String, Object>> snapshotMessages,
            String anchorMessageId,
            String direction,
            int limit
    ) {
        if (snapshotMessages == null || snapshotMessages.isEmpty() || !StringUtils.hasText(anchorMessageId)) {
            return ChatMessagesWindow.empty();
        }
        int anchorIndex = -1;
        for (int index = 0; index < snapshotMessages.size(); index++) {
            if (anchorMessageId.equals(stringValue(snapshotMessages.get(index).get("id")))) {
                anchorIndex = index;
                break;
            }
        }
        if (anchorIndex < 0) {
            return ChatMessagesWindow.empty();
        }

        int safeLimit = Math.max(1, Math.min(100, limit));
        int fromIndex;
        int toIndex;
        boolean hasMoreBefore;
        boolean hasMoreAfter;
        if ("after".equalsIgnoreCase(direction)) {
            fromIndex = Math.min(snapshotMessages.size(), anchorIndex + 1);
            toIndex = Math.min(snapshotMessages.size(), fromIndex + safeLimit);
            hasMoreBefore = false;
            hasMoreAfter = toIndex < snapshotMessages.size();
        } else {
            toIndex = anchorIndex;
            fromIndex = Math.max(0, toIndex - safeLimit);
            hasMoreBefore = fromIndex > 0;
            hasMoreAfter = false;
        }
        if (fromIndex >= toIndex) {
            return ChatMessagesWindow.empty();
        }
        List<Map<String, Object>> items = new ArrayList<>(snapshotMessages.subList(fromIndex, toIndex));
        return new ChatMessagesWindow(
                items,
                hasMoreBefore,
                hasMoreAfter,
                stringValue(items.get(0).get("id")),
                stringValue(items.get(items.size() - 1).get("id"))
        );
    }

    private boolean isSameCurrentInput(BranchMessage branchMessage, Map<String, Object> currentInput) {
        if (currentInput == null || currentInput.isEmpty()) {
            return false;
        }
        return "user".equals(branchMessage.role())
                && "user".equals(stringValue(currentInput.get("role")))
                && branchMessage.content().equals(stringValue(currentInput.get("content")));
    }

    private Map<String, Object> currentInputMessage(ChatCompletionRequest request) {
        String userContent = request.getUserMessage() == null
                ? lastUserContent(request.getMessages())
                : stringValue(request.getUserMessage().get("content"));
        if (!StringUtils.hasText(userContent)) {
            return Collections.emptyMap();
        }
        Map<String, Object> current = new LinkedHashMap<>();
        current.put("role", "user");
        current.put("content", userContent);
        String id = request.getUserMessage() == null ? request.getId() : stringValue(request.getUserMessage().get("id"));
        if (StringUtils.hasText(id)) {
            current.put("id", id);
        }
        return current;
    }

    private Map<String, Object> buildExistingMemory(PersistedSummary persistedSummary) {
        Map<String, Object> memory = new LinkedHashMap<>();
        memory.put("summary", persistedSummary.content());
        memory.put("coveredMessageIds", new ArrayList<>(persistedSummary.coveredMessageIds()));
        memory.put("lastSummarizedMessageId", persistedSummary.lastSummarizedMessageId());
        memory.put("version", 1);
        return memory;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> buildSemanticMemoryPayload(
            String userId,
            ChatCompletionRequest request,
            PythonContextPayload contextPayload
    ) {
        Map<String, Object> semanticMemory = new LinkedHashMap<>();
        semanticMemory.put("enabled", chatSessionMemoryService != null && chatSessionMemoryService.isEnabled());
        semanticMemory.put("provider", chatSessionMemoryService == null ? "none" : chatSessionMemoryService.provider());
        semanticMemory.put("scope", "current_chat");
        semanticMemory.put("candidates", List.of());
        semanticMemory.put("status", "disabled");
        if (chatSessionMemoryService == null || !chatSessionMemoryService.isEnabled()) {
            return semanticMemory;
        }
        String query = buildSemanticMemoryQuery(request, contextPayload);
        Set<String> excludedIds = new LinkedHashSet<>();
        Object messagesObject = contextPayload.historyPage().get("messages");
        if (messagesObject instanceof List<?> messages) {
            for (Object item : messages) {
                if (item instanceof Map<?, ?> map) {
                    String id = stringValue(((Map<String, Object>) map).get("id"));
                    if (StringUtils.hasText(id)) {
                        excludedIds.add(id);
                    }
                }
            }
        }
        ChatSessionMemoryService.SessionMemorySearchResult result = chatSessionMemoryService.searchSessionMemory(
                userId,
                request.getChatId(),
                query,
                excludedIds
        );
        semanticMemory.put("provider", result.provider());
        semanticMemory.put("collection", result.collection());
        semanticMemory.put("status", result.status());
        semanticMemory.put("scoreThreshold", result.scoreThreshold());
        semanticMemory.put("candidates", result.candidates());
        if (StringUtils.hasText(result.error())) {
            semanticMemory.put("error", result.error());
        }
        return semanticMemory;
    }

    @SuppressWarnings("unchecked")
    private String buildSemanticMemoryQuery(ChatCompletionRequest request, PythonContextPayload contextPayload) {
        StringBuilder builder = new StringBuilder();
        String current = stringValue(currentInputMessage(request).get("content"));
        if (StringUtils.hasText(current)) {
            builder.append(current.trim());
        }
        Object messagesObject = contextPayload.historyPage().get("messages");
        if (messagesObject instanceof List<?> messages && !messages.isEmpty()) {
            builder.append("\nRecent context:\n");
            int start = Math.max(0, messages.size() - 4);
            for (int index = start; index < messages.size(); index++) {
                Object item = messages.get(index);
                if (!(item instanceof Map<?, ?> map)) {
                    continue;
                }
                Map<String, Object> message = (Map<String, Object>) map;
                String role = stringValue(message.get("role"));
                String content = stringValue(message.get("content"));
                if (StringUtils.hasText(role) && StringUtils.hasText(content)) {
                    builder.append(role).append(": ").append(content).append("\n");
                }
            }
        }
        return builder.toString().trim();
    }

    private Map<String, Object> buildKnowledgePayload(ChatCompletionRequest request) {
        List<String> knowledgeIds = resolveKnowledgeIds(request);
        String query = resolveLatestUserQuery(request.getMessages(), request);
        RagRuntimeConfig runtimeConfig = retrievalConfigService.getRuntimeConfig();
        int finalTopK = boundedInt(runtimeConfig.getTopK(), 4, 1, MAX_KNOWLEDGE_SOURCES);
        int candidatePoolSize = boundedInt(runtimeConfig.getCandidatePoolSize(), 30, finalTopK, 200);
        double scoreThreshold = runtimeConfig.getScoreThreshold() == null ? 0.0D : runtimeConfig.getScoreThreshold();
        Map<String, Object> knowledge = new LinkedHashMap<>();
        knowledge.put("enabled", !knowledgeIds.isEmpty());
        knowledge.put("collectionIds", knowledgeIds);
        knowledge.put("query", query);
        knowledge.put("topK", finalTopK);
        knowledge.put("candidatePoolSize", candidatePoolSize);
        knowledge.put("retrieverTopK", candidatePoolSize);
        knowledge.put("scoreThreshold", scoreThreshold);
        knowledge.put("rerankingProvider", runtimeConfig.getRerankingProvider());
        knowledge.put("rerankingModel", runtimeConfig.getRerankingModel());
        knowledge.put("rerankingBaseUrl", runtimeConfig.getRerankingBaseUrl());
        knowledge.put("rerankingApiKey", runtimeConfig.getRerankingApiKey());
        knowledge.put("retrievalQuery", query);
        knowledge.put("allowRewriteRetrieval", true);
        knowledge.put("rewriteRetrievalApplied", false);
        knowledge.put("candidates", loadAuthorizedKnowledgeCandidates(knowledgeIds, query, candidatePoolSize));
        return knowledge;
    }

    private List<Map<String, Object>> loadAuthorizedKnowledgeCandidates(List<String> knowledgeIds, String query) {
        return loadAuthorizedKnowledgeCandidates(knowledgeIds, query, 30);
    }

    private List<Map<String, Object>> loadAuthorizedKnowledgeCandidates(List<String> knowledgeIds, String query, int topK) {
        if (knowledgeIds == null || knowledgeIds.isEmpty() || !StringUtils.hasText(query)) {
            return List.of();
        }

        try {
            List<RetrievalQueryResultItemResponse> retrievalResults = retrievalService.queryKnowledgeContext(knowledgeIds, query, Math.max(1, topK));
            List<KnowledgeSource> knowledgeSources = buildKnowledgeSources(retrievalResults);
            return knowledgeSources.stream()
                    .map(KnowledgeSource::toCandidatePayload)
                    .toList();
        } catch (Exception exception) {
            log.warn("Java 授权知识库检索失败，Python RAG 将收到空候选: knowledgeIds={}, message={}", knowledgeIds, exception.getMessage());
            return List.of();
        }
    }

    private void persistPythonMemoryPatch(
            String userId,
            ChatCompletionRequest request,
            SnapshotContext snapshotContext,
            Map<String, Object> memoryPatch
    ) {
        if (memoryPatch == null || memoryPatch.isEmpty() || snapshotContext.chatSession() == null) {
            return;
        }
        String summary = stringValue(memoryPatch.get("summary"));
        if (!StringUtils.hasText(summary)) {
            return;
        }
        Set<String> coveredMessageIds = new LinkedHashSet<>();
        Object coveredObject = memoryPatch.get("coveredMessageIds");
        if (coveredObject instanceof List<?> coveredList) {
            for (Object item : coveredList) {
                String id = stringValue(item);
                if (StringUtils.hasText(id)) {
                    coveredMessageIds.add(id);
                }
            }
        }
        SummaryBuildResult summaryBuildResult = new SummaryBuildResult(
                "system",
                summary,
                coveredMessageIds,
                stringValue(memoryPatch.get("lastSummarizedMessageId")),
                longValue(memoryPatch.get("updatedAt"))
        );
        persistSummaryToSnapshot(userId, request, snapshotContext, summaryBuildResult);
    }

    @SuppressWarnings("unchecked")
    private List<BranchMessage> resolveBranchMessages(
            Map<String, Object> snapshot,
            ChatCompletionRequest request,
            Set<String> coveredMessageIds
    ) {
        Object historyObject = snapshot.get("history");
        if (historyObject instanceof Map<?, ?> historyMap) {
            Object historyMessagesObject = ((Map<String, Object>) historyMap).get("messages");
            if (historyMessagesObject instanceof Map<?, ?> historyMessagesMap) {
                Map<String, Object> typedMessages = new LinkedHashMap<>((Map<String, Object>) historyMessagesMap);
                String branchLeafId = resolveBranchLeafId((Map<String, Object>) historyMap, request);
                List<String> branchIds = collectBranchIds(typedMessages, branchLeafId);
                if (!branchIds.isEmpty()) {
                    List<BranchMessage> branchMessages = new ArrayList<>();
                    for (String branchId : branchIds) {
                        Object nodeObject = typedMessages.get(branchId);
                        if (!(nodeObject instanceof Map<?, ?> nodeMap)) {
                            continue;
                        }

                        Map<String, Object> node = (Map<String, Object>) nodeMap;
                        String role = stringValue(node.get("role"));
                        String content = stringValue(node.get("content"));
                        if (!StringUtils.hasText(role) || !StringUtils.hasText(content) || "tool".equals(role)) {
                            continue;
                        }
                        if (coveredMessageIds.contains(branchId)) {
                            continue;
                        }
                        branchMessages.add(new BranchMessage(branchId, role, content));
                    }
                    if (!branchMessages.isEmpty()) {
                        return branchMessages;
                    }
                }
            }
        }

        return resolveMessagesFromFlatSnapshot(snapshot.get("messages"));
    }

    @SuppressWarnings("unchecked")
    private List<BranchMessage> resolveMessagesFromFlatSnapshot(Object messagesObject) {
        if (!(messagesObject instanceof List<?> items)) {
            return Collections.emptyList();
        }

        List<BranchMessage> normalized = new ArrayList<>();
        for (int index = 0; index < items.size(); index++) {
            Object item = items.get(index);
            if (!(item instanceof Map<?, ?> rawMap)) {
                continue;
            }
            Map<String, Object> messageMap = (Map<String, Object>) rawMap;
            String role = stringValue(messageMap.get("role"));
            String content = stringValue(messageMap.get("content"));
            if (!StringUtils.hasText(role) || !StringUtils.hasText(content) || "tool".equals(role)) {
                continue;
            }

            String id = stringValue(messageMap.get("id"));
            if (!StringUtils.hasText(id)) {
                id = "flat_" + index;
            }
            normalized.add(new BranchMessage(id, role, content));
        }
        return normalized;
    }

    @SuppressWarnings("unchecked")
    private String resolveBranchLeafId(Map<String, Object> historyMap, ChatCompletionRequest request) {
        if (request.getUserMessage() != null) {
            String parentId = stringValue(request.getUserMessage().get("parentId"));
            if (StringUtils.hasText(parentId)) {
                return parentId;
            }
        }

        String parentId = request.getParentId();
        if (StringUtils.hasText(parentId)) {
            return parentId;
        }

        String currentId = stringValue(historyMap.get("currentId"));
        return StringUtils.hasText(currentId) ? currentId : null;
    }

    @SuppressWarnings("unchecked")
    private List<String> collectBranchIds(Map<String, Object> historyMessages, String leafId) {
        if (!StringUtils.hasText(leafId)) {
            return Collections.emptyList();
        }

        List<String> branchIds = new ArrayList<>();
        String pointer = leafId;

        while (StringUtils.hasText(pointer)) {
            Object nodeObject = historyMessages.get(pointer);
            if (!(nodeObject instanceof Map<?, ?> nodeMap)) {
                break;
            }

            branchIds.add(pointer);
            pointer = stringValue(((Map<String, Object>) nodeMap).get("parentId"));
        }

        Collections.reverse(branchIds);
        return branchIds;
    }

    private void appendCurrentUserMessage(List<BranchMessage> messages, ChatCompletionRequest request) {
        String userContent = request.getUserMessage() == null
                ? lastUserContent(request.getMessages())
                : stringValue(request.getUserMessage().get("content"));
        if (!StringUtils.hasText(userContent)) {
            return;
        }

        if (!messages.isEmpty()) {
            BranchMessage last = messages.get(messages.size() - 1);
            if ("user".equals(last.role()) && userContent.equals(last.content())) {
                return;
            }
        }

        String currentUserMessageId = request.getUserMessage() == null
                ? null
                : stringValue(request.getUserMessage().get("id"));
        if (!StringUtils.hasText(currentUserMessageId) && StringUtils.hasText(request.getId())) {
            currentUserMessageId = request.getId();
        }
        if (!StringUtils.hasText(currentUserMessageId)) {
            currentUserMessageId = "request_user_message";
        }
        messages.add(new BranchMessage(currentUserMessageId, "user", userContent));
    }

    private List<Map<String, Object>> normalizeMessages(List<Map<String, Object>> rawMessages) {
        if (rawMessages == null || rawMessages.isEmpty()) {
            return Collections.emptyList();
        }

        List<Map<String, Object>> normalized = new ArrayList<>();
        for (Map<String, Object> rawMessage : rawMessages) {
            if (rawMessage == null) {
                continue;
            }

            String role = stringValue(rawMessage.get("role"));
            String content = stringValue(rawMessage.get("content"));
            if (!StringUtils.hasText(role) || !StringUtils.hasText(content) || "tool".equals(role)) {
                continue;
            }

            normalized.add(message(role, content));
        }
        return normalized;
    }

    private CompletionContextResult trimSnapshotMessages(
            String userId,
            ChatCompletionRequest request,
            SnapshotContext snapshotContext,
            int contextBudgetTokens
    ) {
        String model = request.getModel();
        List<Map<String, Object>> systemMessages = new ArrayList<>(snapshotContext.systemMessages());
        List<BranchMessage> conversationMessages = new ArrayList<>(snapshotContext.branchMessages());

        if (conversationMessages.isEmpty()) {
            SummaryBuildResult existingSummary = SummaryBuildResult.fromPersisted(snapshotContext.persistedSummary());
            List<Map<String, Object>> finalMessages = assembleFinalMessages(systemMessages, Collections.emptyList(), existingSummary);
            return new CompletionContextResult(
                    finalMessages,
                    estimateTokens(model, finalMessages),
                    contextBudgetTokens,
                    0,
                    false,
                    existingSummary.hasSummary(),
                    false,
                    tokenCountService.resolveEncodingName(model)
            );
        }

        SelectionResult selection = selectMessagesWithinBudget(model, systemMessages, conversationMessages, contextBudgetTokens);
        PersistedSummary summaryState = snapshotContext.persistedSummary();
        List<BranchMessage> droppedMessages = new ArrayList<>(selection.droppedMessages());
        boolean compressionPlanned = !droppedMessages.isEmpty();

        if (!droppedMessages.isEmpty()) {
            SummaryBuildResult summaryBuildResult = buildSummaryResult(summaryState, droppedMessages);
            if (summaryBuildResult.hasSummary()) {
                int summaryTokens = estimateTokens(model, List.of(summaryBuildResult.toMessage()));
                while (!selection.keptMessages().isEmpty()
                        && (selection.runningTokens() + summaryTokens > contextBudgetTokens
                        || selection.keptMessages().size() + 1 > maxContextMessages)) {
                    BranchMessage moved = selection.keptMessages().remove(0);
                    selection.setRunningTokens(selection.runningTokens() - estimateTokens(model, List.of(moved.toMessage())));
                    droppedMessages.add(moved);
                    summaryBuildResult = buildSummaryResult(summaryState, droppedMessages);
                    if (!summaryBuildResult.hasSummary()) {
                        break;
                    }
                    summaryTokens = estimateTokens(model, List.of(summaryBuildResult.toMessage()));
                }
            }

            persistSummaryToSnapshot(userId, request, snapshotContext, summaryBuildResult);
            List<Map<String, Object>> finalMessages = assembleFinalMessages(systemMessages, selection.keptMessages(), summaryBuildResult);
            return new CompletionContextResult(
                    finalMessages,
                    estimateTokens(model, finalMessages),
                    contextBudgetTokens,
                    droppedMessages.size(),
                    summaryBuildResult.hasSummary(),
                    summaryBuildResult.hasSummary(),
                    compressionPlanned,
                    tokenCountService.resolveEncodingName(model)
            );
        }

        if (summaryState.hasContent()) {
            SummaryBuildResult existingSummary = SummaryBuildResult.fromPersisted(summaryState);
            persistSummaryToSnapshot(userId, request, snapshotContext, existingSummary);
            List<Map<String, Object>> finalMessages = assembleFinalMessages(systemMessages, selection.keptMessages(), existingSummary);
            return new CompletionContextResult(
                    finalMessages,
                    estimateTokens(model, finalMessages),
                    contextBudgetTokens,
                    0,
                    false,
                    true,
                    false,
                    tokenCountService.resolveEncodingName(model)
            );
        }

        persistSummaryToSnapshot(userId, request, snapshotContext, SummaryBuildResult.empty());
        List<Map<String, Object>> finalMessages = assembleFinalMessages(systemMessages, selection.keptMessages(), SummaryBuildResult.empty());
        return new CompletionContextResult(
                finalMessages,
                estimateTokens(model, finalMessages),
                contextBudgetTokens,
                0,
                false,
                false,
                false,
                tokenCountService.resolveEncodingName(model)
        );
    }

    private List<Map<String, Object>> trimFallbackMessages(String model, List<Map<String, Object>> messages, int contextBudgetTokens) {
        if (messages.isEmpty()) {
            return messages;
        }

        List<Map<String, Object>> systemMessages = new ArrayList<>();
        List<Map<String, Object>> conversationMessages = new ArrayList<>();

        for (Map<String, Object> message : messages) {
            if ("system".equals(String.valueOf(message.get("role")))) {
                systemMessages.add(message);
            } else {
                conversationMessages.add(message);
            }
        }

        int runningTokens = estimateTokens(model, systemMessages);
        List<Map<String, Object>> selectedReversed = new ArrayList<>();
        for (int index = conversationMessages.size() - 1; index >= 0; index--) {
            Map<String, Object> message = conversationMessages.get(index);
            int messageTokens = estimateTokens(model, List.of(message));

            boolean mustKeepTail = selectedReversed.isEmpty();
            boolean withinMessageLimit = selectedReversed.size() < maxContextMessages;
            boolean withinBudget = runningTokens + messageTokens <= contextBudgetTokens;

            if (withinMessageLimit && (mustKeepTail || withinBudget)) {
                selectedReversed.add(message);
                runningTokens += messageTokens;
            } else if (!mustKeepTail) {
                break;
            }
        }

        Collections.reverse(selectedReversed);

        List<Map<String, Object>> trimmed = new ArrayList<>(systemMessages.size() + selectedReversed.size());
        trimmed.addAll(systemMessages);
        trimmed.addAll(selectedReversed);
        return trimmed;
    }

    private SelectionResult selectMessagesWithinBudget(
            String model,
            List<Map<String, Object>> systemMessages,
            List<BranchMessage> conversationMessages,
            int contextBudgetTokens
    ) {
        int runningTokens = estimateTokens(model, systemMessages);
        List<BranchMessage> selectedReversed = new ArrayList<>();

        for (int index = conversationMessages.size() - 1; index >= 0; index--) {
            BranchMessage message = conversationMessages.get(index);
            int messageTokens = estimateTokens(model, List.of(message.toMessage()));

            boolean mustKeepTail = selectedReversed.isEmpty();
            boolean withinMessageLimit = selectedReversed.size() < maxContextMessages;
            boolean withinBudget = runningTokens + messageTokens <= contextBudgetTokens;

            if (withinMessageLimit && (mustKeepTail || withinBudget)) {
                selectedReversed.add(message);
                runningTokens += messageTokens;
            } else if (!mustKeepTail) {
                break;
            }
        }

        Collections.reverse(selectedReversed);

        int keptConversationCount = selectedReversed.size();
        int droppedConversationCount = Math.max(0, conversationMessages.size() - keptConversationCount);
        List<BranchMessage> droppedMessages = droppedConversationCount == 0
                ? new ArrayList<>()
                : new ArrayList<>(conversationMessages.subList(0, droppedConversationCount));

        return new SelectionResult(selectedReversed, droppedMessages, runningTokens);
    }

    private SummaryBuildResult buildSummaryResult(PersistedSummary persistedSummary, List<BranchMessage> droppedMessages) {
        if (droppedMessages == null || droppedMessages.isEmpty()) {
            return SummaryBuildResult.fromPersisted(persistedSummary);
        }

        List<Map<String, Object>> droppedMessageMaps = droppedMessages.stream()
                .map(BranchMessage::toMessage)
                .toList();
        String fallbackSummary = summarizeDroppedMessagesLocally(persistedSummary.content(), droppedMessageMaps);
        String summary = chatSummaryService.summarizeDroppedMessages(
                persistedSummary.content(),
                droppedMessageMaps,
                fallbackSummary
        );
        if (!StringUtils.hasText(summary)) {
            return SummaryBuildResult.fromPersisted(persistedSummary);
        }

        Set<String> coveredMessageIds = new LinkedHashSet<>(persistedSummary.coveredMessageIds());
        for (BranchMessage droppedMessage : droppedMessages) {
            coveredMessageIds.add(droppedMessage.id());
        }

        String lastSummarizedMessageId = droppedMessages.get(droppedMessages.size() - 1).id();
        return new SummaryBuildResult("system", summary.trim(), coveredMessageIds, lastSummarizedMessageId, nowEpochSeconds());
    }

    private List<Map<String, Object>> assembleFinalMessages(
            List<Map<String, Object>> systemMessages,
            List<BranchMessage> keptMessages,
            SummaryBuildResult summaryBuildResult
    ) {
        List<Map<String, Object>> trimmed = new ArrayList<>(systemMessages.size() + keptMessages.size() + 1);
        trimmed.addAll(systemMessages);
        if (summaryBuildResult.hasSummary()) {
            trimmed.add(summaryBuildResult.toMessage());
        }
        for (BranchMessage keptMessage : keptMessages) {
            trimmed.add(keptMessage.toMessage());
        }
        return trimmed;
    }

    private String summarizeDroppedMessagesLocally(String existingSummary, List<Map<String, Object>> droppedMessages) {
        List<String> summaryLines = new ArrayList<>();
        StringBuilder builder = new StringBuilder("Earlier conversation summary:\n");

        if (StringUtils.hasText(existingSummary)) {
            builder.append(existingSummary.trim()).append('\n');
        }

        for (Map<String, Object> droppedMessage : droppedMessages) {
            String role = String.valueOf(droppedMessage.getOrDefault("role", "unknown"));
            String content = normalizeSummaryText(String.valueOf(droppedMessage.getOrDefault("content", "")));
            if (!StringUtils.hasText(content)) {
                continue;
            }

            String prefix = "assistant".equals(role) ? "- Assistant: " : "- User: ";
            String line = prefix + content;
            summaryLines.add(line);
        }

        if (summaryLines.isEmpty() && !StringUtils.hasText(existingSummary)) {
            return "";
        }

        int startIndex = Math.max(0, summaryLines.size() - summaryMaxItems);
        for (int index = startIndex; index < summaryLines.size(); index++) {
            String line = summaryLines.get(index);
            if (builder.length() + line.length() + 1 > summaryMaxChars) {
                break;
            }
            builder.append(line).append('\n');
        }

        String summary = builder.toString().trim();
        if (summary.length() > summaryMaxChars) {
            summary = summary.substring(0, summaryMaxChars).trim() + "...";
        }
        return summary;
    }

    @SuppressWarnings("unchecked")
    private PersistedSummary readPersistedSummary(Object summaryObject) {
        if (!(summaryObject instanceof Map<?, ?> rawSummaryMap)) {
            return PersistedSummary.empty();
        }

        Map<String, Object> summaryMap = (Map<String, Object>) rawSummaryMap;
        String role = stringValue(summaryMap.get("role"));
        String content = stringValue(summaryMap.get("content"));
        if (!StringUtils.hasText(role)) {
            role = "system";
        }

        Set<String> coveredMessageIds = new LinkedHashSet<>();
        Object coveredIdsObject = summaryMap.get(COVERED_MESSAGE_IDS_KEY);
        if (coveredIdsObject instanceof List<?> coveredIds) {
            for (Object coveredId : coveredIds) {
                String value = stringValue(coveredId);
                if (StringUtils.hasText(value)) {
                    coveredMessageIds.add(value);
                }
            }
        }

        return new PersistedSummary(
                role,
                StringUtils.hasText(content) ? content.trim() : "",
                coveredMessageIds,
                stringValue(summaryMap.get(LAST_SUMMARIZED_MESSAGE_ID_KEY)),
                longValue(summaryMap.get(UPDATED_AT_KEY))
        );
    }

    private void persistSummaryToSnapshot(
            String userId,
            ChatCompletionRequest request,
            SnapshotContext snapshotContext,
            SummaryBuildResult summaryBuildResult
    ) {
        if (!StringUtils.hasText(userId) || !StringUtils.hasText(request.getChatId()) || snapshotContext.chatSession() == null) {
            return;
        }

        Map<String, Object> snapshot = new LinkedHashMap<>(snapshotContext.snapshot());
        if (!summaryBuildResult.hasSummary()) {
            snapshot.remove(SUMMARY_KEY);
        } else {
            Map<String, Object> summaryPayload = new LinkedHashMap<>();
            summaryPayload.put("role", summaryBuildResult.role());
            summaryPayload.put("content", summaryBuildResult.content());
            summaryPayload.put(COVERED_MESSAGE_IDS_KEY, new ArrayList<>(summaryBuildResult.coveredMessageIds()));
            summaryPayload.put(LAST_SUMMARIZED_MESSAGE_ID_KEY, summaryBuildResult.lastSummarizedMessageId());
            summaryPayload.put(UPDATED_AT_KEY, summaryBuildResult.updatedAt());
            snapshot.put(SUMMARY_KEY, summaryPayload);
        }

        ChatSession chatSession = snapshotContext.chatSession();
        chatSession.setChatSnapshotJson(snapshot);
        chatSession.setUpdatedAt(nowEpochSeconds());
        chatSessionRepository.updateByIdAndUserId(chatSession);
    }

    private String normalizeSummaryText(String content) {
        if (!StringUtils.hasText(content)) {
            return "";
        }

        String normalized = content.replace('\n', ' ').replace('\r', ' ').trim();
        normalized = normalized.replaceAll("\\s+", " ");
        if (normalized.length() > 120) {
            normalized = normalized.substring(0, 120).trim() + "...";
        }
        return normalized;
    }

    private int resolveContextBudget(ChatCompletionRequest request) {
        int contextWindow = resolveContextWindowTokens(request);
        int reserveOutputTokens = resolveReservedOutputTokens(request);
        return Math.max(minContextBudgetTokens, contextWindow - reserveOutputTokens);
    }

    private int resolveContextWindowTokens(ChatCompletionRequest request) {
        int contextWindow = intValue(request.getParams(), "context_window");
        if (contextWindow <= 0) {
            contextWindow = intValue(request.getParams(), "max_context_tokens");
        }
        if (contextWindow <= 0) {
            Integer adminContextWindow = adminConfigService.getDefaultContextWindowTokens();
            contextWindow = adminContextWindow != null && adminContextWindow > 0
                    ? adminContextWindow
                    : defaultContextWindowTokens;
        }
        return contextWindow;
    }

    private int resolveReservedOutputTokens(ChatCompletionRequest request) {
        int reserveOutputTokens = intValue(request.getParams(), "max_tokens");
        if (reserveOutputTokens <= 0) {
            reserveOutputTokens = defaultReserveOutputTokens;
        }
        return reserveOutputTokens;
    }

    private int intParamOrDefault(ChatCompletionRequest request, String key, int fallback) {
        int value = intValue(request.getParams(), key);
        return value > 0 ? value : fallback;
    }

    private int estimateTokens(String model, List<Map<String, Object>> messages) {
        return tokenCountService.countMessagesTokens(model, messages);
    }

    private CompletionContextResult injectKnowledgeContext(
            ChatCompletionRequest request,
            CompletionContextResult baseResult,
            int contextBudgetTokens
    ) {
        List<String> knowledgeIds = resolveKnowledgeIds(request);
        if (knowledgeIds.isEmpty()) {
            return baseResult;
        }

        String query = resolveLatestUserQuery(baseResult.messages(), request);
        if (!StringUtils.hasText(query)) {
            return baseResult;
        }

        int remainingBudget = Math.max(0, contextBudgetTokens - baseResult.usedTokens());
        if (remainingBudget < 200) {
            return baseResult;
        }

        List<RetrievalQueryResultItemResponse> retrievalResults;
        try {
            retrievalResults = retrievalService.queryKnowledgeContext(knowledgeIds, query, 4);
        } catch (Exception exception) {
            return baseResult.withKnowledgeContext(buildKnowledgeContextEvent("error", query, knowledgeIds, List.of()));
        }

        if (retrievalResults == null || retrievalResults.isEmpty()) {
            return baseResult.withKnowledgeContext(buildKnowledgeContextEvent("miss", query, knowledgeIds, List.of()));
        }

        List<KnowledgeSource> knowledgeSources = buildKnowledgeSources(retrievalResults);
        if (knowledgeSources.isEmpty()) {
            return baseResult.withKnowledgeContext(buildKnowledgeContextEvent("miss", query, knowledgeIds, List.of()));
        }

        Map<String, Object> ragMessage = buildKnowledgeContextMessage(request.getModel(), knowledgeSources, remainingBudget);
        if (ragMessage.isEmpty()) {
            return baseResult.withKnowledgeContext(buildKnowledgeContextEvent("miss", query, knowledgeIds, knowledgeSources));
        }

        List<Map<String, Object>> injectedMessages = injectBeforeLastUser(baseResult.messages(), ragMessage);
        int usedTokens = estimateTokens(request.getModel(), injectedMessages);
        return new CompletionContextResult(
                injectedMessages,
                usedTokens,
                baseResult.budgetTokens(),
                baseResult.droppedMessages(),
                baseResult.compressed(),
                baseResult.hasSummary(),
                baseResult.compressionPlanned(),
                baseResult.tokenizer(),
                buildKnowledgeContextEvent("hit", query, knowledgeIds, knowledgeSources),
                baseResult.extraStatus()
        );
    }

    private List<String> resolveKnowledgeIds(ChatCompletionRequest request) {
        LinkedHashSet<String> ids = new LinkedHashSet<>();
        if (request.getFilterIds() != null) {
            for (String filterId : request.getFilterIds()) {
                if (StringUtils.hasText(filterId)) {
                    ids.add(filterId.trim());
                }
            }
        }

        if (ids.isEmpty() && request.getParams() != null) {
            Object value = request.getParams().get("knowledge_ids");
            if (value instanceof List<?> list) {
                for (Object item : list) {
                    String id = stringValue(item);
                    if (StringUtils.hasText(id)) {
                        ids.add(id.trim());
                    }
                }
            }
        }
        return new ArrayList<>(ids);
    }

    private String resolveLatestUserQuery(List<Map<String, Object>> messages, ChatCompletionRequest request) {
        if (request.getUserMessage() != null) {
            String content = stringValue(request.getUserMessage().get("content"));
            if (StringUtils.hasText(content)) {
                return content.trim();
            }
        }
        return lastUserContent(messages);
    }

    private Map<String, Object> buildKnowledgeContextMessage(
            String model,
            List<KnowledgeSource> knowledgeSources,
            int remainingBudget
    ) {
        StringBuilder builder = new StringBuilder();
        builder.append("Knowledge context:\n");
        builder.append("You are given excerpts retrieved from the user's knowledge base.\n");
        builder.append("Sources are labeled as [S1], [S2], etc. When the excerpts contain the answer, answer directly from them and prefer listing the concrete items found in the excerpts.\n");
        builder.append("Do not say the knowledge base lacks details unless the excerpts truly do not contain the requested information.\n\n");

        int included = 0;
        for (KnowledgeSource source : knowledgeSources) {
            String section = "[" + source.sourceId() + "] "
                    + "knowledge_id=" + defaultString(source.knowledgeId(), "-")
                    + ", file_id=" + defaultString(source.fileId(), "-")
                    + ", chunks=" + source.chunkLabel()
                    + ", filename=" + defaultString(source.filename(), "-")
                    + "\n"
                    + source.content().trim()
                    + "\n";

            String nextText = builder + section;
            int nextTokens = tokenCountService.countTextTokens(model, nextText);
            if (included > 0 && nextTokens > remainingBudget) {
                break;
            }

            builder.append(section).append('\n');
            included += 1;
        }

        if (included == 0) {
            return Collections.emptyMap();
        }

        Map<String, Object> message = new LinkedHashMap<>();
        message.put("role", "system");
        message.put(
                "content",
                builder
                        + "Use the knowledge context when it is relevant to the user's request. "
                        + "If multiple excerpts together form the answer, merge them into one concise answer. "
                        + "When helpful, mention the source labels such as [S1] in the answer. "
                        + "If the excerpts are insufficient, explicitly say you are answering from partial knowledge-base context. "
                        + "If it conflicts with explicit user instructions, follow the user."
        );
        return message;
    }

    private List<KnowledgeSource> buildKnowledgeSources(List<RetrievalQueryResultItemResponse> retrievalResults) {
        if (retrievalResults == null || retrievalResults.isEmpty()) {
            return List.of();
        }

        List<KnowledgeSource> sources = new ArrayList<>();
        Set<String> seenEmbeddingRefs = new LinkedHashSet<>();
        KnowledgeSource current = null;

        for (RetrievalQueryResultItemResponse item : retrievalResults) {
            KnowledgeSource next = toKnowledgeSource(item, sources.size() + 1);
            if (next == null) {
                continue;
            }

            String embeddingRef = next.embeddingRef();
            if (StringUtils.hasText(embeddingRef) && !seenEmbeddingRefs.add(embeddingRef)) {
                continue;
            }

            if (current != null && current.canMerge(next)) {
                current = current.merge(next);
                sources.set(sources.size() - 1, current);
                continue;
            }

            if (sources.size() >= MAX_KNOWLEDGE_SOURCES) {
                break;
            }
            current = next.withSourceId("S" + (sources.size() + 1));
            sources.add(current);
        }
        return sources;
    }

    private KnowledgeSource toKnowledgeSource(RetrievalQueryResultItemResponse item, int fallbackIndex) {
        if (item == null || !StringUtils.hasText(item.getContent())) {
            return null;
        }
        Map<String, Object> metadata = item.getMetadata() == null
                ? Collections.emptyMap()
                : item.getMetadata();
        String knowledgeId = stringValue(metadata.get("knowledge_id"));
        String fileId = stringValue(metadata.get("file_id"));
        Integer chunkNo = nullableIntValue(metadata.get("chunk_no"));
        Integer chunkStart = nullableIntValue(metadata.get("chunk_start"));
        Integer chunkEnd = nullableIntValue(metadata.get("chunk_end"));
        if (chunkStart == null) {
            chunkStart = chunkNo;
        }
        if (chunkEnd == null) {
            chunkEnd = chunkStart;
        }
        String filename = stringValue(metadata.get("filename"));
        String embeddingRef = stringValue(metadata.get("embedding_ref"));
        if (!StringUtils.hasText(embeddingRef)) {
            embeddingRef = "source_" + fallbackIndex;
        }
        Map<String, Object> sourceMetadata = metadata.isEmpty()
                ? Collections.emptyMap()
                : new LinkedHashMap<>(metadata);
        return new KnowledgeSource(
                "S" + fallbackIndex,
                knowledgeId,
                fileId,
                filename,
                chunkStart,
                chunkEnd,
                item.getScore(),
                item.getContent().trim(),
                embeddingRef,
                sourceMetadata
        );
    }

    private Map<String, Object> buildKnowledgeContextEvent(
            String status,
            String query,
            List<String> knowledgeIds,
            List<KnowledgeSource> knowledgeSources
    ) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("status", status);
        payload.put("query", query);
        payload.put("knowledge_ids", knowledgeIds == null ? List.of() : knowledgeIds);
        payload.put("result_count", knowledgeSources == null ? 0 : knowledgeSources.size());
        payload.put("items", knowledgeSources == null
                ? List.of()
                : knowledgeSources.stream().map(KnowledgeSource::toPayload).toList());

        Map<String, Object> event = new LinkedHashMap<>();
        event.put("knowledge_context", payload);
        return event;
    }

    private List<Map<String, Object>> injectBeforeLastUser(List<Map<String, Object>> messages, Map<String, Object> ragMessage) {
        List<Map<String, Object>> injected = new ArrayList<>();
        int insertIndex = messages.size();
        for (int index = messages.size() - 1; index >= 0; index--) {
            if ("user".equals(String.valueOf(messages.get(index).get("role")))) {
                insertIndex = index;
                break;
            }
        }

        for (int index = 0; index < messages.size(); index++) {
            if (index == insertIndex) {
                injected.add(ragMessage);
            }
            injected.add(messages.get(index));
        }
        if (insertIndex >= messages.size()) {
            injected.add(ragMessage);
        }
        return injected;
    }

    private String defaultString(String value, String fallback) {
        return StringUtils.hasText(value) ? value : fallback;
    }

    private int intValue(Map<String, Object> params, String key) {
        if (params == null || !params.containsKey(key) || params.get(key) == null) {
            return -1;
        }

        Object value = params.get(key);
        if (value instanceof Number number) {
            return number.intValue();
        }

        try {
            return Integer.parseInt(String.valueOf(value).trim());
        } catch (NumberFormatException exception) {
            return -1;
        }
    }

    private int numberValue(Object value) {
        if (value instanceof Number number) {
            return number.intValue();
        }
        if (value == null) {
            return 0;
        }
        try {
            return Integer.parseInt(String.valueOf(value).trim());
        } catch (NumberFormatException exception) {
            return 0;
        }
    }

    private int boundedInt(Integer value, int defaultValue, int minValue, int maxValue) {
        int resolved = value == null ? defaultValue : value;
        return Math.max(minValue, Math.min(maxValue, resolved));
    }

    private List<String> stringListValue(Object value) {
        if (!(value instanceof List<?> list)) {
            return List.of();
        }
        List<String> values = new ArrayList<>();
        for (Object item : list) {
            String text = stringValue(item);
            if (StringUtils.hasText(text)) {
                values.add(text);
            }
        }
        return values;
    }

    private long longValue(Object value) {
        if (value == null) {
            return 0L;
        }
        if (value instanceof Number number) {
            return number.longValue();
        }
        try {
            return Long.parseLong(String.valueOf(value).trim());
        } catch (NumberFormatException exception) {
            return 0L;
        }
    }

    private String lastUserContent(List<Map<String, Object>> messages) {
        if (messages == null || messages.isEmpty()) {
            return "";
        }

        for (int index = messages.size() - 1; index >= 0; index--) {
            Map<String, Object> message = messages.get(index);
            if (!"user".equals(String.valueOf(message.get("role")))) {
                continue;
            }
            String content = stringValue(message.get("content"));
            if (StringUtils.hasText(content)) {
                return content;
            }
        }
        return "";
    }

    private Map<String, Object> message(String role, String content) {
        Map<String, Object> message = new LinkedHashMap<>();
        message.put("role", role);
        message.put("content", content);
        return message;
    }

    private String stringValue(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    private String requestId(ChatCompletionRequest request) {
        if (request != null && StringUtils.hasText(request.getId())) {
            return request.getId().trim();
        }
        return UUID.randomUUID().toString();
    }

    private Integer nullableIntValue(Object value) {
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

    private long nowEpochSeconds() {
        return System.currentTimeMillis() / 1000;
    }

    private record BranchMessage(String id, String role, String content) {
        private Map<String, Object> toMessage() {
            Map<String, Object> message = new LinkedHashMap<>();
            message.put("role", role);
            message.put("content", content);
            return message;
        }

        private Map<String, Object> toMessageWithId() {
            Map<String, Object> message = toMessage();
            message.put("id", id);
            return message;
        }
    }

    private record KnowledgeSource(
            String sourceId,
            String knowledgeId,
            String fileId,
            String filename,
            Integer chunkStart,
            Integer chunkEnd,
            Double score,
            String content,
            String embeddingRef,
            Map<String, Object> metadata
    ) {
        private KnowledgeSource withSourceId(String nextSourceId) {
            return new KnowledgeSource(nextSourceId, knowledgeId, fileId, filename, chunkStart, chunkEnd, score, content, embeddingRef, metadata);
        }

        private boolean canMerge(KnowledgeSource other) {
            if (other == null || chunkEnd == null || other.chunkStart == null) {
                return false;
            }
            return stringEquals(knowledgeId, other.knowledgeId())
                    && stringEquals(fileId, other.fileId())
                    && other.chunkStart() == chunkEnd + 1;
        }

        private KnowledgeSource merge(KnowledgeSource other) {
            double mergedScore = Math.max(score == null ? 0D : score, other.score() == null ? 0D : other.score());
            return new KnowledgeSource(
                    sourceId,
                    knowledgeId,
                    fileId,
                    StringUtils.hasText(filename) ? filename : other.filename(),
                    chunkStart,
                    other.chunkEnd(),
                    mergedScore,
                    content + "\n\n" + other.content(),
                    embeddingRef,
                    metadata
            );
        }

        private String chunkLabel() {
            if (chunkStart == null) {
                return "-";
            }
            if (chunkEnd == null || chunkEnd.equals(chunkStart)) {
                return String.valueOf(chunkStart);
            }
            return chunkStart + "-" + chunkEnd;
        }

        private Map<String, Object> toPayload() {
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("source_id", sourceId);
            payload.put("knowledge_id", knowledgeId);
            payload.put("file_id", fileId);
            payload.put("filename", filename);
            payload.put("chunk_start", chunkStart);
            payload.put("chunk_end", chunkEnd);
            payload.put("score", score);
            payload.put("content_preview", buildPayloadPreview(content));
            payload.put("embedding_ref", embeddingRef);
            if (metadata != null && !metadata.isEmpty()) {
                payload.put("metadata", metadata);
                if (metadata.containsKey("retriever_provider")) {
                    payload.put("retriever_provider", metadata.get("retriever_provider"));
                }
                if (metadata.containsKey("window_expanded")) {
                    payload.put("window_expanded", metadata.get("window_expanded"));
                }
                if (metadata.containsKey("window_expanded_items")) {
                    payload.put("window_expanded_items", metadata.get("window_expanded_items"));
                }
            }
            return payload;
        }

        private Map<String, Object> toCandidatePayload() {
            Map<String, Object> payload = toPayload();
            payload.put("content", content);
            return payload;
        }

        private static boolean stringEquals(String left, String right) {
            return left == null ? right == null : left.equals(right);
        }

        private static String buildPayloadPreview(String value) {
            if (!StringUtils.hasText(value)) {
                return "";
            }
            String normalized = value.replaceAll("\\s+", " ").trim();
            return normalized.length() <= 240 ? normalized : normalized.substring(0, 240) + "...";
        }
    }

    private record ChatMessagesWindow(
            List<Map<String, Object>> items,
            boolean hasMoreBefore,
            boolean hasMoreAfter,
            String oldestMessageId,
            String newestMessageId
    ) {
        private static ChatMessagesWindow empty() {
            return new ChatMessagesWindow(Collections.emptyList(), false, false, null, null);
        }
    }

    private static final class PythonContextPayload {
        private final Map<String, Object> historyPage;
        private final List<Map<String, Object>> snapshotMessages;
        private final boolean canLoadMore;
        private int loadedPages;
        private boolean ragQueryReloaded;
        private Map<String, Object> payload = Collections.emptyMap();

        private PythonContextPayload(
                Map<String, Object> historyPage,
                List<Map<String, Object>> snapshotMessages,
                boolean canLoadMore,
                int loadedPages
        ) {
            this.historyPage = historyPage;
            this.snapshotMessages = snapshotMessages;
            this.canLoadMore = canLoadMore;
            this.loadedPages = loadedPages;
        }

        private Map<String, Object> historyPage() {
            return historyPage;
        }

        private List<Map<String, Object>> snapshotMessages() {
            return snapshotMessages;
        }

        private boolean canLoadMore() {
            return canLoadMore;
        }

        private int loadedPages() {
            return loadedPages;
        }

        private void incrementLoadedPages() {
            loadedPages++;
        }

        private boolean ragQueryReloaded() {
            return ragQueryReloaded;
        }

        private void markRagQueryReloaded() {
            ragQueryReloaded = true;
        }

        private Map<String, Object> payload() {
            return payload;
        }

        private void setPayload(Map<String, Object> payload) {
            this.payload = payload;
        }

        @SuppressWarnings("unchecked")
        private String oldestMessageId() {
            Object messagesObject = historyPage.get("messages");
            if (!(messagesObject instanceof List<?> messages) || messages.isEmpty() || !(messages.get(0) instanceof Map<?, ?> first)) {
                return null;
            }
            return first.get("id") == null ? null : String.valueOf(first.get("id"));
        }

        @SuppressWarnings("unchecked")
        private String newestMessageId() {
            Object messagesObject = historyPage.get("messages");
            if (!(messagesObject instanceof List<?> messages) || messages.isEmpty()) {
                return null;
            }
            Object lastObject = messages.get(messages.size() - 1);
            if (!(lastObject instanceof Map<?, ?> last)) {
                return null;
            }
            return last.get("id") == null ? null : String.valueOf(last.get("id"));
        }
    }

    private record PersistedSummary(
            String role,
            String content,
            Set<String> coveredMessageIds,
            String lastSummarizedMessageId,
            long updatedAt
    ) {
        private static PersistedSummary empty() {
            return new PersistedSummary("system", "", new LinkedHashSet<>(), null, 0L);
        }

        private boolean hasContent() {
            return StringUtils.hasText(content);
        }
    }

    private record SnapshotContext(
            ChatSession chatSession,
            Map<String, Object> snapshot,
            List<Map<String, Object>> systemMessages,
            List<BranchMessage> branchMessages,
            PersistedSummary persistedSummary
    ) {
        private static SnapshotContext empty() {
            return new SnapshotContext(null, Collections.emptyMap(), Collections.emptyList(), Collections.emptyList(), PersistedSummary.empty());
        }

        private static SnapshotContext fromMessages(List<Map<String, Object>> messages) {
            List<BranchMessage> branchMessages = new ArrayList<>();
            if (messages != null) {
                for (int index = 0; index < messages.size(); index++) {
                    Map<String, Object> message = messages.get(index);
                    String role = message == null ? null : String.valueOf(message.get("role"));
                    String content = message == null ? null : String.valueOf(message.get("content"));
                    if (StringUtils.hasText(role) && StringUtils.hasText(content)) {
                        branchMessages.add(new BranchMessage("request_" + index, role, content));
                    }
                }
            }
            return new SnapshotContext(null, Collections.emptyMap(), Collections.emptyList(), branchMessages, PersistedSummary.empty());
        }

        private boolean hasSnapshotMessages() {
            return !branchMessages.isEmpty();
        }
    }

    public record CompletionContextResult(
            List<Map<String, Object>> messages,
            int usedTokens,
            int budgetTokens,
            int droppedMessages,
            boolean compressed,
            boolean hasSummary,
            boolean compressionPlanned,
            String tokenizer,
            Map<String, Object> knowledgeContext,
            Map<String, Object> extraStatus
    ) {
        public CompletionContextResult(
                List<Map<String, Object>> messages,
                int usedTokens,
                int budgetTokens,
                int droppedMessages,
                boolean compressed,
                boolean hasSummary,
                boolean compressionPlanned,
                String tokenizer
        ) {
            this(messages, usedTokens, budgetTokens, droppedMessages, compressed, hasSummary, compressionPlanned, tokenizer, Collections.emptyMap(), Collections.emptyMap());
        }

        public CompletionContextResult {
            knowledgeContext = knowledgeContext == null ? Collections.emptyMap() : knowledgeContext;
            extraStatus = extraStatus == null ? Collections.emptyMap() : extraStatus;
        }

        private static CompletionContextResult fromPython(
                List<Map<String, Object>> messages,
                Map<String, Object> pythonStatus,
                Map<String, Object> pythonKnowledgeContext
        ) {
            Map<String, Object> status = pythonStatus == null ? Collections.emptyMap() : pythonStatus;
            int usedTokens = intValue(status.get("usedTokens"));
            int budgetTokens = intValue(status.get("budgetTokens"));
            int rawBefore = intValue(status.get("rawHistoryTokensBefore"));
            int rawAfter = intValue(status.get("rawHistoryTokensAfter"));
            int droppedMessages = Math.max(0, intValue(status.get("droppedMessages")));
            boolean compressed = Boolean.TRUE.equals(status.get("compressed"));
            boolean hasSummary = intValue(status.get("summaryTokens")) > 0 || !listValue(status.get("coveredMessageIds")).isEmpty();
            Map<String, Object> eventKnowledge = buildPythonKnowledgeEvent(pythonKnowledgeContext);

            return new CompletionContextResult(
                    messages == null ? Collections.emptyList() : messages,
                    usedTokens,
                    budgetTokens,
                    droppedMessages,
                    compressed,
                    hasSummary,
                    compressed,
                    stringValue(status.get("tokenizer")),
                    eventKnowledge,
                    toSnakeCaseStatus(status, rawBefore, rawAfter)
            );
        }

        public CompletionContextResult withKnowledgeContext(Map<String, Object> nextKnowledgeContext) {
            return new CompletionContextResult(
                    messages,
                    usedTokens,
                    budgetTokens,
                    droppedMessages,
                    compressed,
                    hasSummary,
                    compressionPlanned,
                    tokenizer,
                    nextKnowledgeContext,
                    extraStatus
            );
        }

        public Map<String, Object> toStatusEvent() {
            Map<String, Object> event = new LinkedHashMap<>();
            event.put("context_status", toStatusPayload());
            return event;
        }

        public Map<String, Object> toKnowledgeContextEvent() {
            return knowledgeContext;
        }

        public Map<String, Object> toCompressionStartedEvent() {
            if (!compressionPlanned) {
                return Collections.emptyMap();
            }
            Map<String, Object> event = new LinkedHashMap<>();
            Map<String, Object> compression = new LinkedHashMap<>();
            compression.put("status", "compressing");
            compression.put("dropped_messages", droppedMessages);
            compression.put("used_tokens", usedTokens);
            compression.put("budget_tokens", budgetTokens);
            compression.put("tokenizer", tokenizer);
            event.put("context_compression", compression);
            return event;
        }

        public Map<String, Object> toStatusPayload() {
            if (!extraStatus.isEmpty()) {
                return extraStatus;
            }
            Map<String, Object> status = new LinkedHashMap<>();
            status.put("used_tokens", usedTokens);
            status.put("budget_tokens", budgetTokens);
            status.put("dropped_messages", droppedMessages);
            status.put("compressed", compressed);
            status.put("has_summary", hasSummary);
            status.put("compression_planned", compressionPlanned);
            status.put("tokenizer", tokenizer);
            status.put("used_percent", budgetTokens <= 0 ? 0 : Math.min(100, (int) Math.ceil((usedTokens * 100.0D) / budgetTokens)));
            return status;
        }

        private static Map<String, Object> toSnakeCaseStatus(Map<String, Object> source, int rawBefore, int rawAfter) {
            Map<String, Object> status = new LinkedHashMap<>();
            status.put("used_tokens", intValue(source.get("usedTokens")));
            status.put("budget_tokens", intValue(source.get("budgetTokens")));
            status.put("dropped_messages", Math.max(0, intValue(source.get("droppedMessages"))));
            status.put("compressed", Boolean.TRUE.equals(source.get("compressed")));
            status.put("has_summary", intValue(source.get("summaryTokens")) > 0 || !listValue(source.get("coveredMessageIds")).isEmpty());
            status.put("compression_planned", Boolean.TRUE.equals(source.get("compressed")));
            status.put("tokenizer", stringValue(source.get("tokenizer")));
            status.put("used_percent", intValue(source.get("budgetTokens")) <= 0
                    ? 0
                    : Math.min(100, (int) Math.ceil((intValue(source.get("usedTokens")) * 100.0D) / intValue(source.get("budgetTokens")))));
            status.put("raw_history_tokens_before", rawBefore);
            status.put("raw_history_tokens_after", rawAfter);
            status.put("compressed_tokens", intValue(source.get("compressedTokens")));
            status.put("compression_ratio", source.get("compressionRatio"));
            status.put("compression_reason", source.get("compressionReason"));
            status.put("covered_message_ids", listValue(source.get("coveredMessageIds")));
            status.put("history_tokens", intValue(source.get("historyTokens")));
            status.put("summary_tokens", intValue(source.get("summaryTokens")));
            status.put("memory_budget_status", source.get("memoryBudgetStatus"));
            status.put("memory_truncated", Boolean.TRUE.equals(source.get("memoryTruncated")));
            status.put("rag_tokens", intValue(source.get("ragTokens")));
            status.put("rag_budget_tokens", intValue(source.get("ragBudgetTokens")));
            status.put("non_rag_budget_tokens", intValue(source.get("nonRagBudgetTokens")));
            status.put("non_rag_used_tokens", intValue(source.get("nonRagUsedTokens")));
            status.put("rag_provider", source.get("ragProvider"));
            status.put("rag_status", source.get("ragStatus"));
            if (source.containsKey("ragError")) {
                status.put("rag_error", source.get("ragError"));
            }
            // Python RAG 运行时负责 query rewrite 与 rerank，Java 只把遥测字段转为前端兼容的 snake_case。
            status.put("query_rewrite_status", source.get("queryRewriteStatus"));
            status.put("rewritten_query", source.get("rewrittenQuery"));
            status.put("rerank_status", source.get("rerankStatus"));
            status.put("rerank_provider", source.get("rerankProvider"));
            status.put("selected_rag_items", intValue(source.get("selectedRagItems")));
            status.put("retrieval_query", source.get("retrievalQuery"));
            status.put("rag_retrieval_status", source.get("ragRetrievalStatus"));
            status.put("rag_retriever_provider", source.get("ragRetrieverProvider"));
            status.put("rag_retriever_status", source.get("ragRetrieverStatus"));
            status.put("rag_retriever_items", intValue(source.get("ragRetrieverItems")));
            status.put("rag_truncated_items", intValue(source.get("ragTruncatedItems")));
            status.put("rag_dropped_items", intValue(source.get("ragDroppedItems")));
            status.put("rag_budget_status", source.get("ragBudgetStatus"));
            status.put("postprocess_provider", source.get("postprocessProvider"));
            status.put("postprocess_status", source.get("postprocessStatus"));
            status.put("merged_rag_items", intValue(source.get("mergedRagItems")));
            status.put("window_expanded_rag_items", intValue(source.get("windowExpandedRagItems")));
            status.put("tool_tokens_reserved", intValue(source.get("toolTokensReserved")));
            status.put("memory_provider", source.get("memoryProvider"));
            status.put("memory_status", source.get("memoryStatus"));
            status.put("memory_algorithm", source.get("memoryAlgorithm"));
            if (source.containsKey("memoryError")) {
                status.put("memory_error", source.get("memoryError"));
            }
            if (source.containsKey("memoryCache")) {
                status.put("memory_cache", source.get("memoryCache"));
            }
            status.put("orchestrator", source.getOrDefault("orchestrator", "python_llamaindex_stage4_boundary"));
            return status;
        }

        @SuppressWarnings("unchecked")
        private static Map<String, Object> buildPythonKnowledgeEvent(Map<String, Object> knowledgeContext) {
            if (knowledgeContext == null || knowledgeContext.isEmpty()) {
                return Collections.emptyMap();
            }
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("status", "python");
            payload.put("items", knowledgeContext.getOrDefault("items", List.of()));
            payload.put("citations", knowledgeContext.getOrDefault("citations", List.of()));
            // 保留 Python 侧 RAG 管线状态，便于前端或日志区分检索命中、改写和重排结果。
            payload.put("query", knowledgeContext.get("query"));
            payload.put("rewritten_query", knowledgeContext.get("rewritten_query"));
            payload.put("knowledge_ids", knowledgeContext.getOrDefault("knowledge_ids", List.of()));
            payload.put("provider", knowledgeContext.get("provider"));
            payload.put("provider_status", knowledgeContext.get("provider_status"));
            payload.put("query_rewrite_status", knowledgeContext.get("query_rewrite_status"));
            payload.put("rerank_status", knowledgeContext.get("rerank_status"));
            payload.put("rerank_provider", knowledgeContext.get("rerank_provider"));
            payload.put("retriever_provider", knowledgeContext.get("retriever_provider"));
            payload.put("retriever_status", knowledgeContext.get("retriever_status"));
            payload.put("retriever_items", knowledgeContext.getOrDefault("retriever_items", 0));
            payload.put("selected_rag_items", knowledgeContext.getOrDefault("selected_rag_items", 0));
            payload.put("truncated_items", knowledgeContext.getOrDefault("truncated_items", 0));
            payload.put("dropped_items", knowledgeContext.getOrDefault("dropped_items", 0));
            payload.put("budget_status", knowledgeContext.get("budget_status"));
            payload.put("postprocess_provider", knowledgeContext.get("postprocess_provider"));
            payload.put("postprocess_status", knowledgeContext.get("postprocess_status"));
            payload.put("merged_items", knowledgeContext.getOrDefault("merged_items", 0));
            payload.put("window_expanded_items", knowledgeContext.getOrDefault("window_expanded_items", 0));
            if (knowledgeContext.containsKey("error")) {
                payload.put("error", knowledgeContext.get("error"));
            }
            Map<String, Object> event = new LinkedHashMap<>();
            event.put("knowledge_context", payload);
            return event;
        }

        private static int intValue(Object value) {
            if (value instanceof Number number) {
                return number.intValue();
            }
            if (value == null) {
                return 0;
            }
            try {
                return Integer.parseInt(String.valueOf(value).trim());
            } catch (NumberFormatException exception) {
                return 0;
            }
        }

        @SuppressWarnings("unchecked")
        private static List<Object> listValue(Object value) {
            if (value instanceof List<?> list) {
                return (List<Object>) list;
            }
            return Collections.emptyList();
        }

        private static String stringValue(Object value) {
            return value == null ? "" : String.valueOf(value);
        }
    }

    private record SummaryBuildResult(
            String role,
            String content,
            Set<String> coveredMessageIds,
            String lastSummarizedMessageId,
            long updatedAt
    ) {
        private static SummaryBuildResult empty() {
            return new SummaryBuildResult("system", "", new LinkedHashSet<>(), null, 0L);
        }

        private static SummaryBuildResult fromPersisted(PersistedSummary persistedSummary) {
            if (persistedSummary == null || !persistedSummary.hasContent()) {
                return empty();
            }
            return new SummaryBuildResult(
                    persistedSummary.role(),
                    persistedSummary.content(),
                    new LinkedHashSet<>(persistedSummary.coveredMessageIds()),
                    persistedSummary.lastSummarizedMessageId(),
                    persistedSummary.updatedAt()
            );
        }

        private boolean hasSummary() {
            return StringUtils.hasText(content);
        }

        private Map<String, Object> toMessage() {
            Map<String, Object> message = new LinkedHashMap<>();
            message.put("role", role);
            message.put("content", content);
            return message;
        }
    }

    private static final class SelectionResult {
        private final List<BranchMessage> keptMessages;
        private final List<BranchMessage> droppedMessages;
        private int runningTokens;

        private SelectionResult(List<BranchMessage> keptMessages, List<BranchMessage> droppedMessages, int runningTokens) {
            this.keptMessages = keptMessages;
            this.droppedMessages = droppedMessages;
            this.runningTokens = runningTokens;
        }

        private List<BranchMessage> keptMessages() {
            return keptMessages;
        }

        private List<BranchMessage> droppedMessages() {
            return droppedMessages;
        }

        private int runningTokens() {
            return runningTokens;
        }

        private void setRunningTokens(int runningTokens) {
            this.runningTokens = runningTokens;
        }
    }

}
