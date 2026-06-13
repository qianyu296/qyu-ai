package com.mygpt.javabackend.chat.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mygpt.javabackend.chat.dto.ChatResponse;
import com.mygpt.javabackend.chat.dto.CreateChatRequest;
import com.mygpt.javabackend.chat.entity.ChatSession;
import com.mygpt.javabackend.chat.repository.ChatMessageRepository;
import com.mygpt.javabackend.chat.repository.ChatSessionRepository;
import com.mygpt.javabackend.model.service.PythonAiGatewayProperties;
import org.junit.jupiter.api.Test;

class ChatServiceTest {

    @Test
    void shouldPurgePythonContextCacheWhenDeletingChat() {
        ChatSessionRepository chatSessionRepository = repositoryProxy(
                "findByIdAndUserId",
                ChatSession.builder()
                        .id("chat_1")
                        .userId("user_1")
                        .title("Test chat")
                        .deleted(false)
                        .build()
        );
        ChatMessageRepository chatMessageRepository = repositoryProxy("", null);
        RecordingPythonContextClient pythonContextClient = new RecordingPythonContextClient();
        ChatSessionMemoryService chatSessionMemoryService = mock(ChatSessionMemoryService.class);
        ChatService chatService = new ChatService(
                chatSessionRepository,
                chatMessageRepository,
                pythonContextClient,
                chatSessionMemoryService
        );

        chatService.deleteChat("user_1", "chat_1");

        assertEquals("user_1", pythonContextClient.userId.get());
        assertEquals("chat_1", pythonContextClient.chatId.get());
        assertEquals("chat_deleted", pythonContextClient.reason.get());
    }

    @Test
    @SuppressWarnings("unchecked")
    void shouldSlimSnapshotOnPersistButKeepFullMessagesInResponse() {
        ChatSessionRepository sessionRepository = mock(ChatSessionRepository.class);
        ChatMessageRepository messageRepository = mock(ChatMessageRepository.class);
        ChatSessionMemoryService memoryService = mock(ChatSessionMemoryService.class);

        // 落库瞬间快照可变对象会被还原，这里在 insert 时即时记录瘦身后的尺寸。
        AtomicInteger insertedMessageCount = new AtomicInteger(-1);
        AtomicInteger insertedHistoryCount = new AtomicInteger(-1);
        when(sessionRepository.insert(any())).thenAnswer(invocation -> {
            ChatSession session = invocation.getArgument(0);
            Map<String, Object> snapshot = session.getChatSnapshotJson();
            insertedMessageCount.set(((List<?>) snapshot.get("messages")).size());
            Map<String, Object> history = (Map<String, Object>) snapshot.get("history");
            insertedHistoryCount.set(((Map<?, ?>) history.get("messages")).size());
            return 1;
        });

        ChatService chatService = new ChatService(sessionRepository, messageRepository, null, memoryService);

        Map<String, Object> chat = new LinkedHashMap<>();
        chat.put("title", "Slim test");
        chat.put("messages", new ArrayList<>(List.of(
                message("m1", "user", "hello"),
                message("m2", "assistant", "world")
        )));
        ChatResponse response = chatService.createChat("user_1",
                CreateChatRequest.builder().chat(chat).build());

        // 落库快照已瘦身：messages 与 history.messages 都为空。
        assertEquals(0, insertedMessageCount.get());
        assertEquals(0, insertedHistoryCount.get());
        // 响应仍返回完整消息，前端 merge 逻辑零感知。
        assertEquals(2, ((List<?>) response.getChat().get("messages")).size());
        // 完整消息已同步到 chat_message 表（每条一次 upsert）。
        verify(messageRepository, times(2)).upsert(any());
    }

    @Test
    void shouldNotDeleteMessagesWhenFinalizingWithEmptyMessages() {
        // 模拟瘦身后的存量会话：快照里没有消息。
        Map<String, Object> slimSnapshot = new LinkedHashMap<>();
        slimSnapshot.put("messages", new ArrayList<>());
        Map<String, Object> history = new LinkedHashMap<>();
        history.put("currentId", null);
        history.put("messages", new LinkedHashMap<>());
        slimSnapshot.put("history", history);

        ChatSessionRepository sessionRepository = mock(ChatSessionRepository.class);
        ChatMessageRepository messageRepository = mock(ChatMessageRepository.class);
        ChatSessionMemoryService memoryService = mock(ChatSessionMemoryService.class);
        when(sessionRepository.findByIdAndUserId("chat_1", "user_1")).thenReturn(ChatSession.builder()
                .id("chat_1")
                .userId("user_1")
                .title("Existing")
                .chatSnapshotJson(slimSnapshot)
                .deleted(false)
                .build());

        ChatService chatService = new ChatService(sessionRepository, messageRepository, null, memoryService);

        chatService.finalizeChat("user_1", "chat_1", "New title", Collections.emptyList());

        // 空消息收尾绝不能清空 chat_message（消息正文唯一真源）。
        verify(messageRepository, never()).deleteByChatIdAndUserId(anyString(), anyString());
        verify(messageRepository, never()).upsert(any());
    }

    private Map<String, Object> message(String id, String role, String content) {
        Map<String, Object> message = new LinkedHashMap<>();
        message.put("id", id);
        message.put("role", role);
        message.put("content", content);
        message.put("timestamp", 1000L);
        return message;
    }

    @SuppressWarnings("unchecked")
    private <T> T repositoryProxy(String handledMethod, Object result) {
        return (T) Proxy.newProxyInstance(
                getClass().getClassLoader(),
                new Class<?>[]{handledMethod.startsWith("find") ? ChatSessionRepository.class : ChatMessageRepository.class},
                (proxy, method, args) -> {
                    if (method.getName().equals(handledMethod)) {
                        return result;
                    }
                    if (method.getName().equals("softDeleteByIdAndUserId")) {
                        return 1;
                    }
                    if (method.getName().equals("toString")) {
                        return "test-repository-proxy";
                    }
                    return defaultValue(method.getReturnType());
                }
        );
    }

    private Object defaultValue(Class<?> type) {
        if (type == boolean.class) {
            return false;
        }
        if (type == int.class || type == long.class || type == short.class || type == byte.class) {
            return 0;
        }
        return null;
    }

    private static class RecordingPythonContextClient extends PythonAiGatewayContextClient {
        private final AtomicReference<String> userId = new AtomicReference<>();
        private final AtomicReference<String> chatId = new AtomicReference<>();
        private final AtomicReference<String> reason = new AtomicReference<>();

        private RecordingPythonContextClient() {
            super(new PythonAiGatewayProperties("", "", 1000, 1000, false), new ObjectMapper());
        }

        @Override
        public Map<String, Object> purgeChatCache(String userId, String chatId, String reason) {
            this.userId.set(userId);
            this.chatId.set(chatId);
            this.reason.set(reason);
            return Map.of("status", "purged");
        }
    }
}
