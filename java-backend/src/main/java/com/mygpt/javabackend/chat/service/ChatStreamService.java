package com.mygpt.javabackend.chat.service;

import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executor;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mygpt.javabackend.chat.dto.ChatCompletionRequest;
import com.mygpt.javabackend.chat.entity.ChatStreamEventRecord;
import com.mygpt.javabackend.chat.entity.ChatStreamSessionRecord;
import com.mygpt.javabackend.chat.repository.ChatMessageRepository;
import com.mygpt.javabackend.chat.repository.ChatStreamEventRepository;
import com.mygpt.javabackend.chat.repository.ChatStreamSessionRepository;
import com.mygpt.javabackend.common.exception.BusinessException;
import com.mygpt.javabackend.model.service.ChatModelClient;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyEmitter;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * 管理可恢复的聊天 SSE 流：后台 worker 负责持续读取模型流，
 * 当前浏览器连接只是订阅者，断开后可通过 stream_id + seq 回放。
 */
@Service
@Slf4j
public class ChatStreamService {

    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {
    };
    private static final String STATUS_RUNNING = "running";
    private static final String STATUS_DONE = "done";
    private static final String STATUS_ERROR = "error";
    private static final int EVENT_LIMIT = 20_000;
    private static final long RETENTION_SECONDS = 24 * 60 * 60;

    private final ChatStreamSessionRepository sessionRepository;
    private final ChatStreamEventRepository eventRepository;
    private final ChatMessageRepository chatMessageRepository;
    private final ObjectMapper objectMapper;
    private final Executor applicationTaskExecutor;
    private final ConcurrentMap<String, StreamRuntime> runtimes = new ConcurrentHashMap<>();

    public ChatStreamService(
            ChatStreamSessionRepository sessionRepository,
            ChatStreamEventRepository eventRepository,
            ChatMessageRepository chatMessageRepository,
            ObjectMapper objectMapper,
            @Qualifier("applicationTaskExecutor") Executor applicationTaskExecutor
    ) {
        this.sessionRepository = sessionRepository;
        this.eventRepository = eventRepository;
        this.chatMessageRepository = chatMessageRepository;
        this.objectMapper = objectMapper;
        this.applicationTaskExecutor = applicationTaskExecutor;
    }

    public SseEmitter startStream(
            String userId,
            ChatCompletionRequest request,
            ChatModelClient chatModelClient,
            String fallbackContent,
            List<Map<String, Object>> initialEvents
    ) {
        cleanupExpired();
        String streamId = "strm_" + UUID.randomUUID().toString().replace("-", "");
        long now = nowEpochSeconds();
        Map<String, Object> requestJson = objectMapper.convertValue(request, MAP_TYPE);
        ChatStreamSessionRecord session = ChatStreamSessionRecord.builder()
                .id(streamId)
                .userId(userId)
                .chatId(safeText(request.getChatId()))
                .assistantMessageId(safeText(request.getId()))
                .requestJson(requestJson)
                .status(STATUS_RUNNING)
                .selectedModel(request.getModel())
                .currentUpstreamId(firstString(request.getParams(), "upstream_id", "upstreamId"))
                .partialContent("")
                .lastSeq(0)
                .attemptCount(0)
                .createdAt(now)
                .updatedAt(now)
                .expiresAt(now + RETENTION_SECONDS)
                .build();
        sessionRepository.insert(session);

        StreamRuntime runtime = new StreamRuntime(
                streamId,
                userId,
                safeText(request.getChatId()),
                safeText(request.getId()),
                safeText(request.getModel())
        );
        runtimes.put(streamId, runtime);
        recordEvent(runtime, metaEvent(streamId, request), "");
        SseEmitter emitter = resumeStream(userId, streamId, -1);
        applicationTaskExecutor.execute(() -> runWorker(runtime, request, chatModelClient, fallbackContent, initialEvents));
        return emitter;
    }

    public SseEmitter resumeStream(String userId, String streamId, int afterSeq) {
        ChatStreamSessionRecord session = sessionRepository.findByIdAndUserId(streamId, userId);
        if (session == null) {
            throw new BusinessException("stream 不存在或无权访问");
        }

        SseEmitter emitter = new SseEmitter(0L);
        StreamRuntime runtime = runtimes.get(streamId);
        emitter.onCompletion(() -> removeSubscriber(runtime, emitter));
        emitter.onTimeout(() -> removeSubscriber(runtime, emitter));
        emitter.onError(error -> removeSubscriber(runtime, emitter));

        if (!replayEvents(emitter, streamId, Math.max(afterSeq, -1))) {
            sendDone(emitter);
            emitter.complete();
            return emitter;
        }
        session = sessionRepository.findByIdAndUserId(streamId, userId);
        if (STATUS_RUNNING.equals(session.getStatus())) {
            if (runtime != null && !runtime.terminal) {
                runtime.subscribers.add(emitter);
            } else {
                Map<String, Object> error = errorEvent(streamId, "stream_worker_unavailable", "流式任务已不在当前进程运行，请重新生成");
                sendToEmitter(emitter, error);
                sendDone(emitter);
                emitter.complete();
            }
            return emitter;
        }

        sendDone(emitter);
        emitter.complete();
        return emitter;
    }

    private void runWorker(
            StreamRuntime runtime,
            ChatCompletionRequest request,
            ChatModelClient chatModelClient,
            String fallbackContent,
            List<Map<String, Object>> initialEvents
    ) {
        RecordingSseEmitter recordingEmitter = new RecordingSseEmitter(runtime);
        try {
            for (Map<String, Object> event : initialEvents == null ? List.<Map<String, Object>>of() : initialEvents) {
                recordingEmitter.send(event);
            }
            chatModelClient.streamChatToEmitter(request, fallbackContent, recordingEmitter, runtime.userId);
            if (!runtime.terminal) {
                markError(runtime, "stream_closed_without_done", "流式响应中断，未收到完成标记");
            }
        } catch (Exception exception) {
            log.warn("可恢复聊天流 worker 失败: streamId={}, message={}", runtime.streamId, exception.getMessage(), exception);
            markError(runtime, "stream_worker_error", exception.getMessage());
        } finally {
            runtimes.remove(runtime.streamId);
            runtime.completeSubscribers();
        }
    }

    private boolean replayEvents(SseEmitter emitter, String streamId, int afterSeq) {
        List<ChatStreamEventRecord> events = eventRepository.findAfterSeq(streamId, afterSeq, EVENT_LIMIT + 1);
        if (events.size() > EVENT_LIMIT) {
            sendToEmitter(emitter, errorEvent(streamId, "stream_replay_limit_exceeded", "流式事件过多，无法继续回放"));
            return false;
        }
        for (ChatStreamEventRecord event : events) {
            sendToEmitter(emitter, event.getEventJson());
        }
        return true;
    }

    private synchronized void recordEvent(StreamRuntime runtime, Map<String, Object> event, String contentDelta) {
        if (runtime.terminal) {
            return;
        }
        int seq = runtime.nextSeq();
        event.put("stream_id", runtime.streamId);
        event.put("stream_seq", seq);
        long now = nowEpochSeconds();
        if (StringUtils.hasText(contentDelta)) {
            runtime.partialContent.append(contentDelta);
        }
        eventRepository.insert(ChatStreamEventRecord.builder()
                .id(runtime.streamId + ":" + seq)
                .streamId(runtime.streamId)
                .seq(seq)
                .eventJson(event)
                .contentDelta(contentDelta)
                .createdAt(now)
                .build());
        sessionRepository.updateProgress(
                runtime.streamId,
                runtime.userId,
                runtime.partialContent.toString(),
                seq,
                firstString(event, "to_upstream_id", "upstream_id", "upstreamId"),
                now
        );
        runtime.broadcast(event);
        if (seq >= EVENT_LIMIT) {
            markError(runtime, "stream_event_limit_exceeded", "流式事件过多，已停止自动续连");
        }
    }

    private void handleData(StreamRuntime runtime, Object data) {
        if (data == null || runtime.terminal) {
            return;
        }
        if (data instanceof String text) {
            if ("[DONE]".equals(text.trim())) {
                markDone(runtime);
                return;
            }
            Map<String, Object> event = new LinkedHashMap<>();
            event.put("type", "stream_text");
            event.put("content", text);
            recordEvent(runtime, event, text);
            return;
        }
        Map<String, Object> event = objectMapper.convertValue(data, MAP_TYPE);
        if (hasStreamError(event)) {
            markErrorEvent(runtime, new LinkedHashMap<>(event));
            return;
        }
        recordEvent(runtime, new LinkedHashMap<>(event), extractContentDelta(event));
    }

    private void markDone(StreamRuntime runtime) {
        if (runtime.terminal) {
            return;
        }
        Map<String, Object> doneEvent = new LinkedHashMap<>();
        doneEvent.put("type", "stream_done");
        doneEvent.put("status", STATUS_DONE);
        recordEvent(runtime, doneEvent, "");
        runtime.terminal = true;
        sessionRepository.updateStatus(runtime.streamId, runtime.userId, STATUS_DONE, runtime.seq, 0, null, null, nowEpochSeconds());
        persistCompletedAssistantMessage(runtime);
        runtime.broadcastDone();
    }

    /**
     * 将已完成的流式输出兜底同步到正式消息表。
     * chat_stream_* 是恢复日志，chat_message 才是后续分页、上下文和记忆索引的权威消息源；
     * 因此前端未能完成收尾保存时，后端 worker 也要把最终 assistant 内容补回已有占位消息。
     */
    private void persistCompletedAssistantMessage(StreamRuntime runtime) {
        String content = runtime.partialContent.toString();
        if (!StringUtils.hasText(runtime.chatId)
                || !StringUtils.hasText(runtime.assistantMessageId)
                || !StringUtils.hasText(content)) {
            return;
        }
        try {
            int updated = chatMessageRepository.updateCompletedAssistantContent(
                    runtime.chatId,
                    runtime.userId,
                    runtime.assistantMessageId,
                    content,
                    runtime.selectedModel,
                    nowEpochSeconds()
            );
            if (updated > 0) {
                log.info("流式输出完成后已兜底回写 chat_message: streamId={}, chatId={}, assistantMessageId={}, contentLength={}",
                        runtime.streamId, runtime.chatId, runtime.assistantMessageId, content.length());
            }
        } catch (Exception exception) {
            log.warn("流式输出完成后回写 chat_message 失败: streamId={}, chatId={}, assistantMessageId={}, message={}",
                    runtime.streamId, runtime.chatId, runtime.assistantMessageId, exception.getMessage(), exception);
        }
    }

    private void markError(StreamRuntime runtime, String type, String message) {
        if (runtime.terminal) {
            return;
        }
        Map<String, Object> errorEvent = errorEvent(runtime.streamId, type, StringUtils.hasText(message) ? message : "流式响应失败");
        recordEvent(runtime, errorEvent, "");
        runtime.terminal = true;
        sessionRepository.updateStatus(runtime.streamId, runtime.userId, STATUS_ERROR, runtime.seq, 0, type, message, nowEpochSeconds());
        runtime.broadcastDone();
    }

    private void markErrorEvent(StreamRuntime runtime, Map<String, Object> event) {
        if (runtime.terminal) {
            return;
        }
        String type = streamErrorType(event);
        String message = streamErrorMessage(event);
        recordEvent(runtime, event, "");
        runtime.terminal = true;
        sessionRepository.updateStatus(runtime.streamId, runtime.userId, STATUS_ERROR, runtime.seq, 0, type, message, nowEpochSeconds());
        runtime.broadcastDone();
    }

    private Map<String, Object> metaEvent(String streamId, ChatCompletionRequest request) {
        Map<String, Object> event = new LinkedHashMap<>();
        event.put("type", "stream_meta");
        event.put("stream_id", streamId);
        event.put("chat_id", request.getChatId());
        event.put("assistant_message_id", request.getId());
        event.put("status", STATUS_RUNNING);
        return event;
    }

    private Map<String, Object> errorEvent(String streamId, String type, String message) {
        Map<String, Object> event = new LinkedHashMap<>();
        event.put("type", "stream_error");
        event.put("stream_id", streamId);
        event.put("error", Map.of(
                "type", type,
                "message", message
        ));
        return event;
    }

    private boolean hasStreamError(Map<String, Object> event) {
        return event != null && event.get("error") != null;
    }

    private String streamErrorType(Map<String, Object> event) {
        Object errorObject = event == null ? null : event.get("error");
        if (errorObject instanceof Map<?, ?> error) {
            Object type = error.get("type");
            if (StringUtils.hasText(String.valueOf(type))) {
                return String.valueOf(type).trim();
            }
        }
        return "stream_error";
    }

    private String streamErrorMessage(Map<String, Object> event) {
        Object errorObject = event == null ? null : event.get("error");
        if (errorObject instanceof Map<?, ?> error) {
            Object message = error.get("message");
            if (StringUtils.hasText(String.valueOf(message))) {
                return String.valueOf(message).trim();
            }
        }
        return "流式响应失败";
    }

    @SuppressWarnings("unchecked")
    private String extractContentDelta(Map<String, Object> event) {
        Object choicesObject = event.get("choices");
        if (!(choicesObject instanceof List<?> choices) || choices.isEmpty()) {
            return "";
        }
        Object choiceObject = choices.get(0);
        if (!(choiceObject instanceof Map<?, ?> choice)) {
            return "";
        }
        Object deltaObject = choice.get("delta");
        if (!(deltaObject instanceof Map<?, ?> delta)) {
            return "";
        }
        Object content = delta.get("content");
        return content == null ? "" : String.valueOf(content);
    }

    private void removeSubscriber(StreamRuntime runtime, SseEmitter emitter) {
        if (runtime != null) {
            runtime.subscribers.remove(emitter);
        }
    }

    private void sendToEmitter(SseEmitter emitter, Object data) {
        try {
            emitter.send(SseEmitter.event().data(data, MediaType.APPLICATION_JSON));
        } catch (Exception exception) {
            emitter.completeWithError(exception);
        }
    }

    private void sendDone(SseEmitter emitter) {
        try {
            emitter.send(SseEmitter.event().data("[DONE]"));
        } catch (Exception exception) {
            emitter.completeWithError(exception);
        }
    }

    private void cleanupExpired() {
        long now = nowEpochSeconds();
        eventRepository.deleteExpired(now);
        sessionRepository.deleteExpired(now);
    }

    private long nowEpochSeconds() {
        return Instant.now().getEpochSecond();
    }

    private String safeText(String value) {
        return StringUtils.hasText(value) ? value : "";
    }

    private String firstString(Map<String, Object> values, String... keys) {
        if (values == null) {
            return "";
        }
        for (String key : keys) {
            Object value = values.get(key);
            if (value instanceof String text && StringUtils.hasText(text)) {
                return text.trim();
            }
        }
        return "";
    }

    private final class RecordingSseEmitter extends SseEmitter {
        private final StreamRuntime runtime;

        private RecordingSseEmitter(StreamRuntime runtime) {
            super(0L);
            this.runtime = runtime;
        }

        @Override
        public void send(Object object) {
            handleData(runtime, object);
        }

        @Override
        public void send(Object object, MediaType mediaType) {
            handleData(runtime, object);
        }

        @Override
        public void send(SseEventBuilder builder) throws IOException {
            for (ResponseBodyEmitter.DataWithMediaType item : builder.build()) {
                Object data = item.getData();
                if (isSseFrameLiteral(data)) {
                    continue;
                }
                handleData(runtime, data);
            }
        }

        @Override
        public void complete() {
            if (!runtime.terminal) {
                markDone(runtime);
            }
        }

        @Override
        public void completeWithError(Throwable ex) {
            markError(runtime, "stream_emitter_error", ex == null ? "流式响应失败" : ex.getMessage());
        }
    }

    private boolean isSseFrameLiteral(Object data) {
        if (!(data instanceof String text)) {
            return false;
        }
        String trimmed = text.trim();
        return trimmed.isEmpty() || "data:".equals(trimmed);
    }

    private final class StreamRuntime {
        private final String streamId;
        private final String userId;
        private final String chatId;
        private final String assistantMessageId;
        private final String selectedModel;
        private final CopyOnWriteArrayList<SseEmitter> subscribers = new CopyOnWriteArrayList<>();
        private final StringBuilder partialContent = new StringBuilder();
        private volatile boolean terminal;
        private int seq = -1;

        private StreamRuntime(String streamId, String userId, String chatId, String assistantMessageId, String selectedModel) {
            this.streamId = streamId;
            this.userId = userId;
            this.chatId = chatId;
            this.assistantMessageId = assistantMessageId;
            this.selectedModel = selectedModel;
        }

        private int nextSeq() {
            seq += 1;
            return seq;
        }

        private void broadcast(Object data) {
            List<SseEmitter> failed = new ArrayList<>();
            for (SseEmitter subscriber : subscribers) {
                try {
                    subscriber.send(SseEmitter.event().data(data, MediaType.APPLICATION_JSON));
                } catch (Exception exception) {
                    failed.add(subscriber);
                }
            }
            subscribers.removeAll(failed);
        }

        private void broadcastDone() {
            for (SseEmitter subscriber : subscribers) {
                sendDone(subscriber);
            }
            completeSubscribers();
        }

        private void completeSubscribers() {
            for (SseEmitter subscriber : subscribers) {
                subscriber.complete();
            }
            subscribers.clear();
        }
    }
}
