package com.mygpt.javabackend.chat.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mygpt.javabackend.chat.dto.ChatCompletionRequest;
import com.mygpt.javabackend.chat.entity.ChatStreamSessionRecord;
import com.mygpt.javabackend.chat.repository.ChatMessageRepository;
import com.mygpt.javabackend.chat.repository.ChatStreamEventRepository;
import com.mygpt.javabackend.chat.repository.ChatStreamSessionRepository;
import com.mygpt.javabackend.model.service.ChatModelClient;
import org.junit.jupiter.api.Test;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

class ChatStreamServiceTest {

    @Test
    void workerPassesCapturedUserIdToModelClient() {
        ChatStreamSessionRepository sessionRepository = mock(ChatStreamSessionRepository.class);
        ChatStreamEventRepository eventRepository = mock(ChatStreamEventRepository.class);
        ChatMessageRepository messageRepository = mock(ChatMessageRepository.class);
        AtomicReference<ChatStreamSessionRecord> insertedSession = new AtomicReference<>();
        when(sessionRepository.insert(any(ChatStreamSessionRecord.class))).thenAnswer(invocation -> {
            insertedSession.set(invocation.getArgument(0));
            return 1;
        });
        when(sessionRepository.findByIdAndUserId(anyString(), anyString())).thenAnswer(invocation -> insertedSession.get());
        when(eventRepository.findAfterSeq(anyString(), anyInt(), anyInt())).thenReturn(List.of());
        CapturingClient client = new CapturingClient();
        ChatStreamService service = new ChatStreamService(
                sessionRepository,
                eventRepository,
                messageRepository,
                new ObjectMapper(),
                Runnable::run
        );
        ChatCompletionRequest request = ChatCompletionRequest.builder()
                .stream(true)
                .model("mimo-v2.5")
                .messages(List.of(Map.of("role", "user", "content", "hello")))
                .chatId("chat_1")
                .id("assistant_1")
                .params(Map.of())
                .build();

        service.startStream("user_1", request, client, "", List.of());

        assertEquals("user_1", client.userId.get());
    }

    private static final class CapturingClient implements ChatModelClient {
        private final AtomicReference<String> userId = new AtomicReference<>();

        @Override
        public List<Map<String, Object>> listModels() {
            return List.of();
        }

        @Override
        public String generateText(String model, List<Map<String, Object>> messages, Map<String, Object> params, String fallbackText) {
            return fallbackText;
        }

        @Override
        public Map<String, Object> completeChat(ChatCompletionRequest request, String fallbackContent) {
            return Map.of();
        }

        @Override
        public SseEmitter streamChat(ChatCompletionRequest request, String fallbackContent, List<Map<String, Object>> initialEvents) {
            return new SseEmitter();
        }

        @Override
        public void streamChatToEmitter(ChatCompletionRequest request, String fallbackContent, SseEmitter emitter) {
            streamChatToEmitter(request, fallbackContent, emitter, "");
        }

        @Override
        public void streamChatToEmitter(ChatCompletionRequest request, String fallbackContent, SseEmitter emitter, String userId) {
            this.userId.set(userId);
            try {
                emitter.send("[DONE]");
            } catch (Exception exception) {
                throw new RuntimeException(exception);
            }
        }

        @Override
        public boolean isRealGatewayEnabled() {
            return true;
        }
    }
}
