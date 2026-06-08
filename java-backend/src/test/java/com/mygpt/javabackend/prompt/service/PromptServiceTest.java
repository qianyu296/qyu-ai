package com.mygpt.javabackend.prompt.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.mygpt.javabackend.prompt.dto.PromptRequest;
import com.mygpt.javabackend.prompt.dto.PromptResponse;
import com.mygpt.javabackend.prompt.entity.Prompt;
import com.mygpt.javabackend.prompt.repository.PromptRepository;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class PromptServiceTest {

    @Test
    void shouldCreatePromptWithNormalizedCommand() {
        PromptRepository repository = mock(PromptRepository.class);
        when(repository.countIndex(any())).thenReturn(1);
        when(repository.findByCommand("summarize")).thenReturn(null);

        PromptService service = new PromptService(repository);
        PromptResponse response = service.create("u_1", PromptRequest.builder()
                .command("/summarize")
                .name("总结")
                .content("请总结下面内容")
                .data(Map.of())
                .meta(Map.of())
                .accessGrants(List.of())
                .isActive(true)
                .build());

        assertEquals("summarize", response.getCommand());
        assertEquals("u_1", response.getUserId());
        verify(repository).insert(any(Prompt.class));
    }

    @Test
    void shouldTogglePromptActiveStatus() {
        PromptRepository repository = mock(PromptRepository.class);
        when(repository.countIndex(any())).thenReturn(1);
        when(repository.findById("prompt_1")).thenReturn(Prompt.builder()
                .id("prompt_1")
                .userId("u_1")
                .command("summarize")
                .name("总结")
                .content("请总结")
                .isActive(true)
                .createdAt(1L)
                .updatedAt(1L)
                .build());

        PromptService service = new PromptService(repository);
        PromptResponse response = service.toggle("u_1", "prompt_1");

        assertFalse(response.getIsActive());
        verify(repository).updateActiveStatusById(eq("prompt_1"), eq(false), any());
    }

    @Test
    void shouldGetActivePromptByCommandForCurrentUser() {
        PromptRepository repository = mock(PromptRepository.class);
        when(repository.countIndex(any())).thenReturn(1);
        when(repository.findByUserIdAndCommand("u_1", "summarize")).thenReturn(Prompt.builder()
                .id("prompt_1")
                .userId("u_1")
                .command("summarize")
                .name("总结")
                .content("请总结下面内容")
                .isActive(true)
                .createdAt(1L)
                .updatedAt(1L)
                .build());

        PromptService service = new PromptService(repository);
        PromptResponse response = service.getByCommand("u_1", "/summarize");

        assertEquals("summarize", response.getCommand());
        assertTrue(response.getIsActive());
    }

    @Test
    void shouldRejectInactivePromptByCommand() {
        PromptRepository repository = mock(PromptRepository.class);
        when(repository.countIndex(any())).thenReturn(1);
        when(repository.findByUserIdAndCommand("u_1", "summarize")).thenReturn(Prompt.builder()
                .id("prompt_1")
                .userId("u_1")
                .command("summarize")
                .name("总结")
                .content("请总结下面内容")
                .isActive(false)
                .createdAt(1L)
                .updatedAt(1L)
                .build());

        PromptService service = new PromptService(repository);

        assertThrows(RuntimeException.class, () -> service.getByCommand("u_1", "summarize"));
    }

    @Test
    void shouldDeleteOwnedPrompt() {
        PromptRepository repository = mock(PromptRepository.class);
        when(repository.countIndex(any())).thenReturn(1);
        when(repository.findById("prompt_1")).thenReturn(Prompt.builder()
                .id("prompt_1")
                .userId("u_1")
                .command("summarize")
                .name("总结")
                .content("请总结")
                .isActive(true)
                .createdAt(1L)
                .updatedAt(1L)
                .build());
        when(repository.deleteById("prompt_1")).thenReturn(1);

        PromptService service = new PromptService(repository);

        assertTrue(service.delete("u_1", "prompt_1"));
        verify(repository).deleteById("prompt_1");
        verify(repository, never()).insert(any());
    }
}
