package com.mygpt.javabackend.model.service;

import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.Mockito.mock;

import java.util.List;
import java.util.Map;

import com.mygpt.javabackend.chat.dto.ChatCompletionRequest;
import org.junit.jupiter.api.Test;

class ChatModelClientFactoryTest {

    @Test
    void shouldAlwaysUsePythonClientForChatRequests() {
        PythonAiGatewayChatModelClient pythonClient = mock(PythonAiGatewayChatModelClient.class);

        assertSame(pythonClient, new ChatModelClientFactory(pythonClient, "legacy-native").currentClient(request()));
        assertSame(pythonClient, new ChatModelClientFactory(pythonClient, "legacy-secondary").currentClient(request()));
        assertSame(pythonClient, new ChatModelClientFactory(pythonClient, "legacy-fallback").currentClient(request()));
        assertSame(pythonClient, new ChatModelClientFactory(pythonClient, "python").currentClient(request()));
    }

    @Test
    void shouldAlwaysUsePythonClientForTextTasks() {
        PythonAiGatewayChatModelClient pythonClient = mock(PythonAiGatewayChatModelClient.class);
        ChatModelClientFactory factory = new ChatModelClientFactory(pythonClient, "legacy-native");

        assertSame(pythonClient, factory.currentTextClient("gpt-4o-mini", request().getMessages(), Map.of()));
    }

    private ChatCompletionRequest request() {
        return ChatCompletionRequest.builder()
                .stream(true)
                .model("gpt-4o-mini")
                .messages(List.of(Map.of("role", "user", "content", "hello")))
                .params(Map.of("tools", List.of(Map.of("type", "function"))))
                .build();
    }
}
