package com.mygpt.javabackend.task.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mygpt.javabackend.model.repository.ModelConfigRepository;
import com.mygpt.javabackend.model.service.ChatModelClient;
import com.mygpt.javabackend.model.service.ChatModelClientFactory;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class TaskServiceTest {

    @Test
    void shouldReturnJsonStringContentForTitleGeneration() {
        ModelConfigRepository modelConfigRepository = mock(ModelConfigRepository.class);
        ChatModelClientFactory chatModelClientFactory = mock(ChatModelClientFactory.class);
        ChatModelClient chatModelClient = mock(ChatModelClient.class);
        TaskConfigService taskConfigService = mock(TaskConfigService.class);
        when(taskConfigService.isEnabled("title")).thenReturn(true);
        when(chatModelClientFactory.currentTextClient(eq("gpt-4o-mini"), any(), any())).thenReturn(chatModelClient);
        when(chatModelClient.generateText(eq("gpt-4o-mini"), any(), any(), any()))
                .thenReturn("{\"title\":\"测试标题\"}");

        TaskService service = new TaskService(
                new ObjectMapper(),
                modelConfigRepository,
                chatModelClientFactory,
                taskConfigService
        );

        Map<String, Object> response = service.generateTitle(
                com.mygpt.javabackend.task.dto.GenerateTitleRequest.builder()
                        .model("gpt-4o-mini")
                        .messages(List.of(Map.of("role", "user", "content", "写一个测试标题")))
                        .chatId("c_1")
                        .build()
        );

        assertNotNull(response.get("choices"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> choices = (List<Map<String, Object>>) response.get("choices");
        @SuppressWarnings("unchecked")
        Map<String, Object> message = (Map<String, Object>) choices.get(0).get("message");
        assertEquals("{\"title\":\"测试标题\"}", message.get("content"));
    }
}
