package com.mygpt.javabackend.chat.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import com.mygpt.javabackend.chat.dto.ChatCompletionRequest;
import com.mygpt.javabackend.chat.entity.ChatSession;
import com.mygpt.javabackend.chat.repository.ChatMessageRepository;
import com.mygpt.javabackend.chat.repository.ChatSessionRepository;
import com.mygpt.javabackend.common.service.TokenCountService;
import com.mygpt.javabackend.rag.dto.RagRuntimeConfig;
import com.mygpt.javabackend.rag.service.RetrievalConfigService;
import com.mygpt.javabackend.rag.service.RetrievalService;
import com.mygpt.javabackend.system.service.AdminConfigService;
import org.junit.jupiter.api.Test;

class ChatContextServiceTest {

    @Test
    void shouldMapPythonStage4RagTelemetryToFrontendEvents() throws Exception {
        Map<String, Object> pythonStatus = Map.ofEntries(
                Map.entry("usedTokens", 1200),
                Map.entry("budgetTokens", 8000),
                Map.entry("compressed", false),
                Map.entry("ragTokens", 300),
                Map.entry("ragBudgetTokens", 1024),
                Map.entry("queryRewriteStatus", "unchanged"),
                Map.entry("rewrittenQuery", "Redis cache purge"),
                Map.entry("rerankStatus", "active"),
                Map.entry("rerankProvider", "llamaindex_similarity+deterministic_lexical"),
                Map.entry("selectedRagItems", 1),
                Map.entry("ragRetrieverProvider", "llamaindex_summary"),
                Map.entry("ragRetrieverStatus", "active"),
                Map.entry("ragRetrieverItems", 2),
                Map.entry("postprocessProvider", "llamaindex_metadata_replacement+deterministic_auto_merge"),
                Map.entry("postprocessStatus", "window_expanded"),
                Map.entry("mergedRagItems", 0),
                Map.entry("windowExpandedRagItems", 1),
                Map.entry("toolTokensReserved", 4096),
                Map.entry("tokenizer", "gateway_estimator_v1")
        );
        Map<String, Object> pythonKnowledgeContext = Map.ofEntries(
                Map.entry("items", List.of(Map.of(
                        "source_id", "S1",
                        "similarity_cutoff", 0.55,
                        "postprocessed", "metadata_replacement_window",
                        "metadata_window_key", "window"
                ))),
                Map.entry("citations", List.of(Map.of("source_id", "S1"))),
                Map.entry("query", "Redis cache purge"),
                Map.entry("rewritten_query", "Redis cache purge"),
                Map.entry("query_rewrite_status", "unchanged"),
                Map.entry("rerank_status", "active"),
                Map.entry("rerank_provider", "llamaindex_similarity+deterministic_lexical"),
                Map.entry("retriever_provider", "llamaindex_summary"),
                Map.entry("retriever_status", "active"),
                Map.entry("retriever_items", 2),
                Map.entry("selected_rag_items", 1),
                Map.entry("truncated_items", 0),
                Map.entry("dropped_items", 1),
                Map.entry("budget_status", "within_budget"),
                Map.entry("postprocess_provider", "llamaindex_metadata_replacement+deterministic_auto_merge"),
                Map.entry("postprocess_status", "window_expanded"),
                Map.entry("merged_items", 0),
                Map.entry("window_expanded_items", 1)
        );

        Object result = fromPython(List.of(Map.of("role", "user", "content", "hello")), pythonStatus, pythonKnowledgeContext);
        Map<String, Object> statusEvent = invokeMap(result, "toStatusEvent");
        Map<String, Object> knowledgeEvent = invokeMap(result, "toKnowledgeContextEvent");

        @SuppressWarnings("unchecked")
        Map<String, Object> contextStatus = (Map<String, Object>) statusEvent.get("context_status");
        @SuppressWarnings("unchecked")
        Map<String, Object> knowledgeContext = (Map<String, Object>) knowledgeEvent.get("knowledge_context");
        assertEquals("llamaindex_similarity+deterministic_lexical", contextStatus.get("rerank_provider"));
        assertEquals("llamaindex_summary", contextStatus.get("rag_retriever_provider"));
        assertEquals("active", contextStatus.get("rag_retriever_status"));
        assertEquals(2, contextStatus.get("rag_retriever_items"));
        assertEquals("llamaindex_metadata_replacement+deterministic_auto_merge", contextStatus.get("postprocess_provider"));
        assertEquals("window_expanded", contextStatus.get("postprocess_status"));
        assertEquals(1, contextStatus.get("window_expanded_rag_items"));
        assertEquals(1, knowledgeContext.get("window_expanded_items"));
        assertEquals("llamaindex_summary", knowledgeContext.get("retriever_provider"));
        assertEquals("active", knowledgeContext.get("retriever_status"));
        assertEquals(2, knowledgeContext.get("retriever_items"));
        assertEquals("within_budget", knowledgeContext.get("budget_status"));
        assertEquals("llamaindex_similarity+deterministic_lexical", knowledgeContext.get("rerank_provider"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> items = (List<Map<String, Object>>) knowledgeContext.get("items");
        assertEquals(0.55, items.get(0).get("similarity_cutoff"));
        assertEquals("metadata_replacement_window", items.get(0).get("postprocessed"));
    }

    @Test
    void shouldLoadOnlyOneExtraHistoryPageForLongSnapshotWhenPythonRequestsMore() {
        ChatSessionRepository chatSessionRepository = mock(ChatSessionRepository.class);
        ChatMessageRepository chatMessageRepository = mock(ChatMessageRepository.class);
        ChatSummaryService chatSummaryService = mock(ChatSummaryService.class);
        AdminConfigService adminConfigService = mock(AdminConfigService.class);
        RetrievalService retrievalService = mock(RetrievalService.class);
        RetrievalConfigService retrievalConfigService = mock(RetrievalConfigService.class);
        PythonAiGatewayContextClient pythonClient = mock(PythonAiGatewayContextClient.class);
        ChatSessionMemoryService chatSessionMemoryService = mock(ChatSessionMemoryService.class);
        TokenCountService tokenCountService = mock(TokenCountService.class);
        when(pythonClient.isConfigured()).thenReturn(true);
        when(adminConfigService.getContextSummaryCompressionThresholdTokens()).thenReturn(null);
        when(tokenCountService.resolveEncodingName(any())).thenReturn("test-tokenizer");
        when(tokenCountService.countMessagesTokens(any(), any())).thenReturn(100);
        when(retrievalConfigService.getRuntimeConfig()).thenReturn(RagRuntimeConfig.builder().topK(4).candidatePoolSize(30).scoreThreshold(0D).build());

        ChatSession session = ChatSession.builder()
                .id("chat_long")
                .userId("user_1")
                .chatSnapshotJson(Map.of("messages", longFlatMessages(12)))
                .build();
        when(chatSessionRepository.findByIdAndUserId("chat_long", "user_1")).thenReturn(session);

        AtomicInteger calls = new AtomicInteger();
        AtomicReference<List<String>> firstWindowIds = new AtomicReference<>();
        AtomicReference<List<String>> secondWindowIds = new AtomicReference<>();
        when(pythonClient.assemble(any())).thenAnswer(invocation -> {
            PythonAiGatewayContextClient.ContextAssemblyRequest assemblyRequest = invocation.getArgument(0);
            @SuppressWarnings("unchecked")
            Map<String, Object> historyPage = (Map<String, Object>) assemblyRequest.payload().get("historyPage");
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> messages = (List<Map<String, Object>>) historyPage.get("messages");
            int callIndex = calls.incrementAndGet();
            if (callIndex == 1) {
                firstWindowIds.set(new ArrayList<>(ids(messages)));
                return new PythonAiGatewayContextClient.ContextAssemblyResult(
                        List.of(Map.of("role", "user", "content", "first pass")),
                        Map.of("usedTokens", 100, "budgetTokens", 64000, "compressed", false, "tokenizer", "test-tokenizer"),
                        Collections.emptyMap(),
                        Collections.emptyMap(),
                        Map.of("needMore", true, "anchorMessageId", "m8", "limit", 4),
                        Collections.emptyMap()
                );
            }
            secondWindowIds.set(new ArrayList<>(ids(messages)));
            return new PythonAiGatewayContextClient.ContextAssemblyResult(
                    List.of(Map.of("role", "user", "content", "second pass")),
                    Map.of("usedTokens", 120, "budgetTokens", 64000, "compressed", false, "tokenizer", "test-tokenizer"),
                    Collections.emptyMap(),
                    Collections.emptyMap(),
                    Map.of("needMore", true, "anchorMessageId", "m4", "limit", 4),
                    Collections.emptyMap()
            );
        });

        ChatContextService service = new ChatContextService(
                chatSessionRepository,
                chatMessageRepository,
                chatSummaryService,
                adminConfigService,
                retrievalService,
                retrievalConfigService,
                pythonClient,
                chatSessionMemoryService,
                tokenCountService,
                64000,
                2048,
                1000,
                1,
                20,
                4000
        );
        ChatCompletionRequest request = ChatCompletionRequest.builder()
                .model("gpt-test")
                .chatId("chat_long")
                .id("m12")
                .messages(List.of(Map.of("role", "user", "content", "current question")))
                .params(Collections.emptyMap())
                .build();

        ChatContextService.CompletionContextResult result = service.buildCompletionContext("user_1", request);

        assertEquals(2, calls.get());
        assertEquals(List.of("m8", "m9", "m10", "m11"), firstWindowIds.get());
        assertEquals(List.of("m4", "m5", "m6", "m7", "m8", "m9", "m10", "m11"), secondWindowIds.get());
        assertEquals("second pass", result.messages().get(0).get("content"));
    }

    private Object fromPython(
            List<Map<String, Object>> messages,
            Map<String, Object> status,
            Map<String, Object> knowledgeContext
    ) throws Exception {
        Method method = ChatContextService.CompletionContextResult.class.getDeclaredMethod(
                "fromPython",
                List.class,
                Map.class,
                Map.class
        );
        method.setAccessible(true);
        return method.invoke(null, messages, status, knowledgeContext);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> invokeMap(Object target, String methodName) throws Exception {
        Method method = target.getClass().getDeclaredMethod(methodName);
        method.setAccessible(true);
        return (Map<String, Object>) method.invoke(target);
    }

    private List<Map<String, Object>> longFlatMessages(int count) {
        List<Map<String, Object>> messages = new ArrayList<>();
        for (int index = 0; index < count; index++) {
            Map<String, Object> message = new LinkedHashMap<>();
            message.put("id", "m" + index);
            message.put("role", index % 2 == 0 ? "user" : "assistant");
            message.put("content", "message " + index);
            messages.add(message);
        }
        return messages;
    }

    private List<String> ids(List<Map<String, Object>> messages) {
        return messages.stream()
                .map(message -> String.valueOf(message.get("id")))
                .toList();
    }
}
