package com.mygpt.javabackend.chat.controller;

import java.util.Map;

import com.mygpt.javabackend.chat.dto.ChatCompletedRequest;
import com.mygpt.javabackend.chat.dto.ChatCompletedResponse;
import com.mygpt.javabackend.chat.dto.ChatCompletionRequest;
import com.mygpt.javabackend.chat.dto.ChatContextStatusRequest;
import com.mygpt.javabackend.chat.service.ChatCompletionService;
import jakarta.validation.Valid;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * 提供第一阶段聊天执行接口。
 */
@RestController
@RequestMapping("/api/chat")
public class ChatCompletionController {

    private final ChatCompletionService chatCompletionService;

    public ChatCompletionController(ChatCompletionService chatCompletionService) {
        this.chatCompletionService = chatCompletionService;
    }

    /**
     * 执行聊天补全。
     * stream=true 时返回 SSE；否则返回 OpenAI 风格 JSON。
     */
    @PostMapping(value = "/completions", produces = {MediaType.APPLICATION_JSON_VALUE, MediaType.TEXT_EVENT_STREAM_VALUE})
    public ResponseEntity<?> completions(@Valid @RequestBody ChatCompletionRequest request) {
        if (Boolean.TRUE.equals(request.getStream())) {
            SseEmitter stream = chatCompletionService.stream(request);
            return ResponseEntity.ok()
                    .contentType(MediaType.TEXT_EVENT_STREAM)
                    .body(stream);
        }

        Map<String, Object> response = chatCompletionService.complete(request);
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_JSON)
                .body(response);
    }

    /**
     * 断线后按最后已收到的 stream_seq 续连同一条 SSE 流。
     */
    @GetMapping(value = "/streams/{streamId}", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public ResponseEntity<SseEmitter> resumeStream(
            @PathVariable("streamId") String streamId,
            @RequestParam(name = "afterSeq", defaultValue = "-1") int afterSeq
    ) {
        return ResponseEntity.ok()
                .contentType(MediaType.TEXT_EVENT_STREAM)
                .body(chatCompletionService.resumeStream(streamId, afterSeq));
    }

    /**
     * 聊天完成后的收尾接口。
     * 第一阶段先返回成功确认，保证前端链路闭合。
     */
    @PostMapping("/completed")
    public ChatCompletedResponse completed(@Valid @RequestBody ChatCompletedRequest request) {
        return chatCompletionService.completed(request);
    }

    /**
     * 查询当前会话的后端上下文状态。
     */
    @PostMapping("/context/status")
    public Map<String, Object> contextStatus(@Valid @RequestBody ChatContextStatusRequest request) {
        return chatCompletionService.contextStatus(request);
    }
}
