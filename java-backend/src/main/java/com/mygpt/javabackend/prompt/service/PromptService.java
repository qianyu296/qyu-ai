package com.mygpt.javabackend.prompt.service;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.mygpt.javabackend.common.exception.BusinessException;
import com.mygpt.javabackend.common.exception.ForbiddenException;
import com.mygpt.javabackend.prompt.dto.PromptRequest;
import com.mygpt.javabackend.prompt.dto.PromptResponse;
import com.mygpt.javabackend.prompt.entity.Prompt;
import com.mygpt.javabackend.prompt.repository.PromptRepository;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/**
 * 负责 Prompt 最小闭环。
 */
@Service
public class PromptService {

    private final PromptRepository promptRepository;

    public PromptService(PromptRepository promptRepository) {
        this.promptRepository = promptRepository;
    }

    public List<PromptResponse> list(String userId) {
        ensureTableAndIndexes();
        return promptRepository.findByUserId(userId).stream().map(this::toResponse).toList();
    }

    public PromptResponse getByCommand(String userId, String command) {
        ensureTableAndIndexes();
        Prompt prompt = promptRepository.findByUserIdAndCommand(userId, normalizeCommand(command));
        if (prompt == null || !Boolean.TRUE.equals(prompt.getIsActive())) {
            throw new BusinessException("Prompt不存在或未启用");
        }
        return toResponse(prompt);
    }

    public PromptResponse create(String userId, PromptRequest request) {
        ensureTableAndIndexes();
        String command = normalizeCommand(request.getCommand());
        Prompt existing = promptRepository.findByCommand(command);
        if (existing != null) {
            throw new BusinessException("命令已存在");
        }

        long now = System.currentTimeMillis();
        Prompt prompt = Prompt.builder()
                .id("prompt_" + UUID.randomUUID().toString().replace("-", ""))
                .command(command)
                .userId(userId)
                .name(request.getName().trim())
                .content(request.getContent().trim())
                .data(safeMap(request.getData()))
                .meta(safeMap(request.getMeta()))
                .accessGrants(safeList(request.getAccessGrants()))
                .versionId(null)
                .isActive(request.getIsActive() == null || request.getIsActive())
                .createdAt(now)
                .updatedAt(now)
                .build();
        promptRepository.insert(prompt);
        return toResponse(prompt);
    }

    public PromptResponse update(String userId, String promptId, PromptRequest request) {
        ensureTableAndIndexes();
        Prompt existing = requireOwnedPrompt(userId, promptId);
        String command = normalizeCommand(request.getCommand());
        Prompt byCommand = promptRepository.findByCommand(command);
        if (byCommand != null && !promptId.equals(byCommand.getId())) {
            throw new BusinessException("命令已存在");
        }

        existing.setCommand(command);
        existing.setName(request.getName().trim());
        existing.setContent(request.getContent().trim());
        existing.setData(safeMap(request.getData()));
        existing.setMeta(safeMap(request.getMeta()));
        existing.setAccessGrants(safeList(request.getAccessGrants()));
        existing.setIsActive(request.getIsActive() == null ? existing.getIsActive() : request.getIsActive());
        existing.setUpdatedAt(System.currentTimeMillis());
        promptRepository.update(existing);
        return toResponse(existing);
    }

    public PromptResponse toggle(String userId, String promptId) {
        ensureTableAndIndexes();
        Prompt existing = requireOwnedPrompt(userId, promptId);
        boolean next = !Boolean.TRUE.equals(existing.getIsActive());
        existing.setIsActive(next);
        existing.setUpdatedAt(System.currentTimeMillis());
        promptRepository.updateActiveStatusById(existing.getId(), next, existing.getUpdatedAt());
        return toResponse(existing);
    }

    public boolean delete(String userId, String promptId) {
        ensureTableAndIndexes();
        Prompt existing = requireOwnedPrompt(userId, promptId);
        return promptRepository.deleteById(existing.getId()) > 0;
    }

    private Prompt requireOwnedPrompt(String userId, String promptId) {
        Prompt prompt = promptRepository.findById(promptId);
        if (prompt == null) {
            throw new BusinessException("Prompt不存在");
        }
        if (!userId.equals(prompt.getUserId())) {
            throw new ForbiddenException("无权限访问该Prompt");
        }
        return prompt;
    }

    private void ensureTableAndIndexes() {
        promptRepository.ensureTable();
        try {
            if (promptRepository.countIndex("uk_prompt_command") == 0) {
                promptRepository.createUniqueCommandIndex();
            }
        } catch (Exception ignored) {
            // 并发建索引时允许忽略。
        }
        try {
            if (promptRepository.countIndex("idx_prompt_user_updated") == 0) {
                promptRepository.createUserUpdatedIndex();
            }
        } catch (Exception ignored) {
            // 并发建索引时允许忽略。
        }
    }

    private PromptResponse toResponse(Prompt prompt) {
        return PromptResponse.builder()
                .id(prompt.getId())
                .command(prompt.getCommand())
                .userId(prompt.getUserId())
                .name(prompt.getName())
                .content(prompt.getContent())
                .data(safeMap(prompt.getData()))
                .meta(safeMap(prompt.getMeta()))
                .accessGrants(safeList(prompt.getAccessGrants()))
                .versionId(prompt.getVersionId())
                .isActive(Boolean.TRUE.equals(prompt.getIsActive()))
                .createdAt(prompt.getCreatedAt())
                .updatedAt(prompt.getUpdatedAt())
                .build();
    }

    private String normalizeCommand(String rawCommand) {
        if (!StringUtils.hasText(rawCommand)) {
            throw new BusinessException("command不能为空");
        }
        return rawCommand.trim().replaceFirst("^/+", "");
    }

    private Map<String, Object> safeMap(Map<String, Object> value) {
        return value == null ? Collections.emptyMap() : value;
    }

    private List<Object> safeList(List<Object> value) {
        return value == null ? Collections.emptyList() : value;
    }
}
