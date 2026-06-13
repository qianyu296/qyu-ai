package com.mygpt.javabackend.chat.controller;

import com.mygpt.javabackend.chat.dto.ChatMessagesWindowResponse;
import com.mygpt.javabackend.chat.service.ChatService;
import com.mygpt.javabackend.common.exception.UnauthorizedException;
import com.mygpt.javabackend.common.security.UserPrincipal;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Java 内部会话窗口接口。
 * 阶段 4 中 Python AI Gateway 只能通过 Java 提供的已鉴权窗口读取历史，不能直接访问业务数据库。
 */
@RestController
@RequestMapping("/internal/chats")
public class InternalChatController {

    private final ChatService chatService;

    public InternalChatController(ChatService chatService) {
        this.chatService = chatService;
    }

    @GetMapping("/{chatId}/messages/window")
    public ChatMessagesWindowResponse getMessagesWindow(
            @PathVariable String chatId,
            @RequestParam(value = "anchorMessageId", required = false) String anchorMessageId,
            @RequestParam(value = "direction", required = false, defaultValue = "before") String direction,
            @RequestParam(value = "limit", required = false) Integer limit
    ) {
        return chatService.getChatMessagesWindow(
                currentPrincipal().getId(),
                chatId,
                anchorMessageId,
                direction,
                limit
        );
    }

    private UserPrincipal currentPrincipal() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !(authentication.getPrincipal() instanceof UserPrincipal principal)) {
            throw new UnauthorizedException("未登录");
        }
        return principal;
    }
}
