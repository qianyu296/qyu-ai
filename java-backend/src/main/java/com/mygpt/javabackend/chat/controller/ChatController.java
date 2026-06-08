package com.mygpt.javabackend.chat.controller;

import java.util.List;

import com.mygpt.javabackend.chat.dto.ChatDeleteResponse;
import com.mygpt.javabackend.chat.dto.ChatListItemResponse;
import com.mygpt.javabackend.chat.dto.ChatMessagesPageResponse;
import com.mygpt.javabackend.chat.dto.ChatResponse;
import com.mygpt.javabackend.chat.dto.ChatArchivedResponse;
import com.mygpt.javabackend.chat.dto.ChatPinnedResponse;
import com.mygpt.javabackend.chat.dto.CreateChatRequest;
import com.mygpt.javabackend.chat.dto.UpdateChatRequest;
import com.mygpt.javabackend.chat.service.ChatService;
import com.mygpt.javabackend.common.exception.UnauthorizedException;
import com.mygpt.javabackend.common.security.UserPrincipal;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 提供第一阶段会话 CRUD 接口。
 */
@RestController
@RequestMapping("/api/v1/chats")
public class ChatController {

    private final ChatService chatService;

    public ChatController(ChatService chatService) {
        this.chatService = chatService;
    }

    /**
     * 新建会话，并返回真实会话 ID。
     */
    @PostMapping("/new")
    public ChatResponse createChat(@RequestBody CreateChatRequest request) {
        return chatService.createChat(currentPrincipal().getId(), request);
    }

    /**
     * 获取当前用户的单个会话详情。
     */
    @GetMapping("/{id}")
    public ChatResponse getChatById(@PathVariable("id") String chatId) {
        return chatService.getChatById(currentPrincipal().getId(), chatId);
    }

    @GetMapping("/{id}/messages")
    public ChatMessagesPageResponse getChatMessages(
            @PathVariable("id") String chatId,
            @RequestParam(value = "before", required = false) Long before,
            @RequestParam(value = "limit", required = false) Integer limit
    ) {
        return chatService.getChatMessages(currentPrincipal().getId(), chatId, before, limit);
    }

    /**
     * 保存当前会话快照，兼容标题、标签等局部更新。
     */
    @PostMapping("/{id}")
    public ChatResponse updateChat(@PathVariable("id") String chatId, @RequestBody UpdateChatRequest request) {
        return chatService.updateChat(currentPrincipal().getId(), chatId, request);
    }

    /**
     * 返回当前用户会话列表。
     */
    @GetMapping({"", "/"})
    public List<ChatListItemResponse> getChatList(
            @RequestParam(value = "page", required = false) Integer page,
            @RequestParam(value = "include_pinned", required = false) Boolean includePinned,
            @RequestParam(value = "include_folders", required = false) Boolean includeFolders
    ) {
        return chatService.getChatList(currentPrincipal().getId(), page, includePinned);
    }

    /**
     * 逻辑删除指定会话。
     */
    @DeleteMapping("/{id}")
    public ChatDeleteResponse deleteChat(@PathVariable("id") String chatId) {
        return chatService.deleteChat(currentPrincipal().getId(), chatId);
    }

    /**
     * 切换指定会话置顶状态。
     */
    @PostMapping("/{id}/pin")
    public ChatPinnedResponse togglePinned(@PathVariable("id") String chatId) {
        return chatService.togglePinned(currentPrincipal().getId(), chatId);
    }

    /**
     * 返回指定会话当前置顶状态。
     */
    @GetMapping("/{id}/pinned")
    public ChatPinnedResponse getPinnedStatus(@PathVariable("id") String chatId) {
        return chatService.getPinnedStatus(currentPrincipal().getId(), chatId);
    }

    /**
     * 将指定会话归档。
     */
    @PostMapping("/{id}/archive")
    public ChatArchivedResponse archiveChat(@PathVariable("id") String chatId) {
        return chatService.archiveChat(currentPrincipal().getId(), chatId);
    }

    /**
     * 批量归档当前用户全部会话。
     */
    @PostMapping("/archive/all")
    public ChatDeleteResponse archiveAllChats() {
        return chatService.archiveAllChats(currentPrincipal().getId());
    }

    /**
     * 批量取消归档当前用户全部会话。
     */
    @PostMapping("/unarchive/all")
    public ChatDeleteResponse unarchiveAllChats() {
        return chatService.unarchiveAllChats(currentPrincipal().getId());
    }

    /**
     * 返回当前用户已归档会话列表。
     */
    @GetMapping("/archived")
    public List<ChatListItemResponse> getArchivedChatList(
            @RequestParam(value = "page", required = false) Integer page
    ) {
        return chatService.getArchivedChatList(currentPrincipal().getId(), page);
    }

    /**
     * 返回当前用户已置顶会话列表。
     */
    @GetMapping("/pinned")
    public List<ChatListItemResponse> getPinnedChatList(
            @RequestParam(value = "page", required = false) Integer page
    ) {
        return chatService.getPinnedChatList(currentPrincipal().getId(), page);
    }

    /**
     * 返回当前用户全部会话列表，包括已归档会话。
     */
    @GetMapping("/all")
    public List<ChatListItemResponse> getAllChatList(
            @RequestParam(value = "page", required = false) Integer page
    ) {
        return chatService.getAllChatList(currentPrincipal().getId(), page);
    }

    /**
     * 按关键字搜索当前用户会话。
     */
    @GetMapping("/search")
    public List<ChatListItemResponse> searchChats(
            @RequestParam(value = "text", required = false) String text,
            @RequestParam(value = "page", required = false) Integer page
    ) {
        return chatService.searchChats(currentPrincipal().getId(), text, page);
    }

    private UserPrincipal currentPrincipal() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !(authentication.getPrincipal() instanceof UserPrincipal principal)) {
            throw new UnauthorizedException("未登录");
        }
        return principal;
    }
}
