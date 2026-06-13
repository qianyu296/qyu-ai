package com.mygpt.javabackend.chat.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;

import java.lang.reflect.Proxy;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import com.fasterxml.jackson.databind.ObjectMapper;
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
