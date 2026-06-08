package com.mygpt.javabackend.prompt.controller;

import java.util.List;

import com.mygpt.javabackend.common.exception.UnauthorizedException;
import com.mygpt.javabackend.common.security.UserPrincipal;
import com.mygpt.javabackend.prompt.dto.PromptRequest;
import com.mygpt.javabackend.prompt.dto.PromptResponse;
import com.mygpt.javabackend.prompt.service.PromptService;
import jakarta.validation.Valid;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 提供 Prompt 最小 CRUD 接口。
 */
@RestController
@RequestMapping("/api/v1/prompts")
public class PromptController {

    private final PromptService promptService;

    public PromptController(PromptService promptService) {
        this.promptService = promptService;
    }

    @GetMapping("/list")
    public List<PromptResponse> list() {
        return promptService.list(currentPrincipal().getId());
    }

    @GetMapping("/command/{command}")
    public PromptResponse getByCommand(@PathVariable("command") String command) {
        return promptService.getByCommand(currentPrincipal().getId(), command);
    }

    @PostMapping("/create")
    public PromptResponse create(@Valid @RequestBody PromptRequest request) {
        return promptService.create(currentPrincipal().getId(), request);
    }

    @PostMapping("/id/{promptId}/update")
    public PromptResponse update(@PathVariable("promptId") String promptId, @Valid @RequestBody PromptRequest request) {
        return promptService.update(currentPrincipal().getId(), promptId, request);
    }

    @PostMapping("/id/{promptId}/toggle")
    public PromptResponse toggle(@PathVariable("promptId") String promptId) {
        return promptService.toggle(currentPrincipal().getId(), promptId);
    }

    @DeleteMapping("/id/{promptId}/delete")
    public boolean delete(@PathVariable("promptId") String promptId) {
        return promptService.delete(currentPrincipal().getId(), promptId);
    }

    private UserPrincipal currentPrincipal() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !(authentication.getPrincipal() instanceof UserPrincipal principal)) {
            throw new UnauthorizedException("未登录");
        }
        return principal;
    }
}
