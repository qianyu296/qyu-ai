package com.mygpt.javabackend.chat.service;

import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mygpt.javabackend.chat.dto.ChatCompletedRequest;
import com.mygpt.javabackend.chat.dto.ChatCompletedResponse;
import com.mygpt.javabackend.chat.dto.ChatCompletionRequest;
import com.mygpt.javabackend.chat.dto.ChatContextStatusRequest;
import com.mygpt.javabackend.chat.service.ChatContextService.CompletionContextResult;
import com.mygpt.javabackend.common.exception.BusinessException;
import com.mygpt.javabackend.common.exception.UnauthorizedException;
import com.mygpt.javabackend.common.security.UserPrincipal;
import com.mygpt.javabackend.file.entity.FileRecord;
import com.mygpt.javabackend.file.repository.FileRecordRepository;
import com.mygpt.javabackend.file.service.FileStorageService;
import com.mygpt.javabackend.file.service.FileTextExtractionService;
import com.mygpt.javabackend.membership.service.MembershipService;
import com.mygpt.javabackend.model.repository.ModelConfigRepository;
import com.mygpt.javabackend.model.service.ChatModelClient;
import com.mygpt.javabackend.model.service.ChatModelClientFactory;
import com.mygpt.javabackend.model.service.PythonAiGatewayChatModelClient;
import com.mygpt.javabackend.task.dto.GenerateTitleRequest;
import com.mygpt.javabackend.task.service.TaskService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * 聊天补全入口服务。
 *
 * 当前职责只保留 Java 侧稳定业务边界：请求校验、用户上下文构建、图片附件内联、
 * 会话完成入库和模型客户端转发。模型调用、MCP 工具选择、工具循环和异步任务轮询
 * 都由 Python AI Gateway 负责，避免 Java 与 Python 两边同时编排同一轮模型请求。
 */
@Service
@Slf4j
public class ChatCompletionService {

    private static final int MAX_ATTACHMENT_CONTEXT_CHARS = 60_000;
    private static final int MAX_ATTACHMENT_TEXT_CHARS = 20_000;

    private final ModelConfigRepository modelConfigRepository;
    private final ChatModelClientFactory chatModelClientFactory;
    private final ChatContextService chatContextService;
    private final ChatService chatService;
    private final ChatStreamService chatStreamService;
    private final TaskService taskService;
    private final FileRecordRepository fileRecordRepository;
    private final FileStorageService fileStorageService;
    private final FileTextExtractionService fileTextExtractionService;
    private final MembershipService membershipService;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;

    public ChatCompletionService(
            ModelConfigRepository modelConfigRepository,
            ChatModelClientFactory chatModelClientFactory,
            ChatContextService chatContextService,
            ChatService chatService,
            ChatStreamService chatStreamService,
            TaskService taskService,
            FileRecordRepository fileRecordRepository,
            FileStorageService fileStorageService,
            FileTextExtractionService fileTextExtractionService,
            MembershipService membershipService,
            ObjectMapper objectMapper
    ) {
        this.modelConfigRepository = modelConfigRepository;
        this.chatModelClientFactory = chatModelClientFactory;
        this.chatContextService = chatContextService;
        this.chatService = chatService;
        this.chatStreamService = chatStreamService;
        this.taskService = taskService;
        this.fileRecordRepository = fileRecordRepository;
        this.fileStorageService = fileStorageService;
        this.fileTextExtractionService = fileTextExtractionService;
        this.membershipService = membershipService;
        this.objectMapper = objectMapper;
        this.httpClient = HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
    }

    /**
     * 非流式补全直接转发到当前模型客户端；MCP 编排由 Python 客户端内部完成。
     */
    public Map<String, Object> complete(ChatCompletionRequest request) {
        validateRequest(request);
        ChatCompletionRequest gatewayRequest = prepareGatewayRequest(request).request();
        ChatModelClient chatModelClient = chatModelClient(gatewayRequest);
        logModelRoute("complete", chatModelClient, gatewayRequest);
        return chatModelClient.completeChat(gatewayRequest, fallbackAssistantContent(gatewayRequest));
    }

    /**
     * 流式补全只发送 Java 侧上下文状态事件，之后把模型流完整交给 Python 网关。
     */
    public SseEmitter stream(ChatCompletionRequest request) {
        validateRequest(request);
        PreparedGatewayRequest preparedRequest = prepareGatewayRequest(request);
        List<Map<String, Object>> initialEvents = new ArrayList<>();
        Map<String, Object> compressionStartedEvent = preparedRequest.contextResult().toCompressionStartedEvent();
        if (!compressionStartedEvent.isEmpty()) {
            initialEvents.add(compressionStartedEvent);
        }
        initialEvents.add(preparedRequest.contextResult().toStatusEvent());
        Map<String, Object> knowledgeContextEvent = preparedRequest.contextResult().toKnowledgeContextEvent();
        if (!knowledgeContextEvent.isEmpty()) {
            initialEvents.add(knowledgeContextEvent);
        }

        ChatModelClient chatModelClient = chatModelClient(preparedRequest.request());
        logModelRoute("stream", chatModelClient, preparedRequest.request());
        return chatStreamService.startStream(
                currentPrincipal().getId(),
                preparedRequest.request(),
                chatModelClient,
                fallbackAssistantContent(preparedRequest.request()),
                initialEvents
        );
    }

    /**
     * 断线后按 stream_id 和最后收到的 seq 继续回放/订阅当前流。
     */
    public SseEmitter resumeStream(String streamId, int afterSeq) {
        if (!StringUtils.hasText(streamId)) {
            throw new BusinessException("stream_id不能为空");
        }
        return chatStreamService.resumeStream(currentPrincipal().getId(), streamId, afterSeq);
    }

    /**
     * 聊天完成后的持久化收尾；标题生成仍复用模型文本客户端，但不参与 MCP 编排。
     */
    public ChatCompletedResponse completed(ChatCompletedRequest request) {
        if (!StringUtils.hasText(request.getModel())) {
            throw new BusinessException("model不能为空");
        }
        if (!StringUtils.hasText(request.getChatId())) {
            throw new BusinessException("chat_id不能为空");
        }

        String resolvedTitle = null;
        List<Map<String, Object>> normalizedMessages = normalizeMessages(request.getMessages());
        if (!normalizedMessages.isEmpty()) {
            resolvedTitle = tryGenerateTitle(request.getModel(), normalizedMessages, request.getChatId());
            if (!StringUtils.hasText(resolvedTitle)) {
                resolvedTitle = fallbackTitleFromMessages(normalizedMessages);
            }
        }

        var updatedChat = chatService.finalizeChat(
                currentPrincipal().getId(),
                request.getChatId(),
                resolvedTitle,
                normalizedMessages
        );
        return ChatCompletedResponse.builder()
                .success(true)
                .chatId(request.getChatId())
                .id(request.getId())
                .title(updatedChat.getTitle())
                .updatedAt(updatedChat.getUpdatedAt())
                .build();
    }

    /**
     * 返回 Java 侧实际构建出的上下文窗口状态，供前端展示压缩和知识库命中情况。
     */
    public Map<String, Object> contextStatus(ChatContextStatusRequest request) {
        if (!StringUtils.hasText(request.getModel())) {
            throw new BusinessException("model不能为空");
        }
        if (!StringUtils.hasText(request.getChatId())
                && (request.getMessages() == null || request.getMessages().isEmpty())
                && (request.getUserMessage() == null || !StringUtils.hasText(String.valueOf(request.getUserMessage().get("content"))))) {
            throw new BusinessException("chat_id不能为空");
        }

        ChatCompletionRequest contextRequest = ChatCompletionRequest.builder()
                .stream(false)
                .model(request.getModel())
                .messages(request.getMessages() == null ? Collections.emptyList() : request.getMessages())
                .params(request.getParams())
                .chatId(request.getChatId())
                .id(request.getId())
                .parentId(request.getParentId())
                .userMessage(request.getUserMessage())
                .build();

        CompletionContextResult contextResult = chatContextService.buildCompletionContext(currentPrincipal().getId(), contextRequest);
        return contextResult.toStatusPayload();
    }

    private void validateRequest(ChatCompletionRequest request) {
        if (!StringUtils.hasText(request.getModel())) {
            throw new BusinessException("model不能为空");
        }
        if ((request.getMessages() == null || request.getMessages().isEmpty())
                && (request.getUserMessage() == null || !StringUtils.hasText(String.valueOf(request.getUserMessage().get("content"))))) {
            throw new BusinessException("messages不能为空");
        }

        UserPrincipal principal = currentPrincipal();
        membershipService.assertCanChat(principal, request.getModel());
        if (hasKnowledgeRequest(request)) {
            membershipService.assertCanUseKnowledge(principal);
        }
        if (isImageGenerationRequest(request)) {
            membershipService.assertCanRequestImageGeneration(principal);
        }

        // 真实模型通道由上游自行校验模型名；mock/native 场景保留本地模型表兜底校验。
        if (chatModelClient(request).isRealGatewayEnabled()) {
            return;
        }
        if ("gpt-4o-mini".equals(request.getModel())) {
            return;
        }

        try {
            if (modelConfigRepository.findById(request.getModel()) == null) {
                throw new BusinessException("模型不存在或未启用");
            }
        } catch (BusinessException exception) {
            throw exception;
        } catch (Exception exception) {
            // 本地联调时数据库可能尚未初始化；此时不让模型表问题打断聊天链路。
        }
    }

    private boolean hasKnowledgeRequest(ChatCompletionRequest request) {
        Object knowledgeIds = request.getParams() == null ? null : request.getParams().get("knowledge_ids");
        if (knowledgeIds instanceof List<?> list) {
            return !list.isEmpty();
        }
        if (knowledgeIds instanceof String text) {
            return StringUtils.hasText(text);
        }
        return request.getFilterIds() != null && !request.getFilterIds().isEmpty();
    }

    private boolean isImageGenerationRequest(ChatCompletionRequest request) {
        if (request.getToolIds() != null && request.getToolIds().stream().anyMatch(this::looksLikeImageGeneration)) {
            return true;
        }
        if (request.getSkillIds() != null && request.getSkillIds().stream().anyMatch(this::looksLikeImageGeneration)) {
            return true;
        }
        if (containsImageGenerationSignal(request.getParams())
                || containsImageGenerationSignal(request.getBackgroundTasks())
                || containsImageGenerationSignal(request.getVariables())) {
            return true;
        }
        String text = String.valueOf(request.getUserMessage() == null ? "" : request.getUserMessage().get("content"));
        return looksLikeImageGeneration(text);
    }

    private boolean containsImageGenerationSignal(Map<String, Object> values) {
        if (values == null || values.isEmpty()) {
            return false;
        }
        return values.entrySet().stream().anyMatch(entry ->
                looksLikeImageGeneration(entry.getKey()) || looksLikeImageGeneration(String.valueOf(entry.getValue()))
        );
    }

    private boolean looksLikeImageGeneration(String value) {
        if (!StringUtils.hasText(value)) {
            return false;
        }
        String normalized = value.toLowerCase();
        return normalized.contains("image_generation")
                || normalized.contains("generate_image")
                || normalized.contains("text_to_image")
                || normalized.contains("mcp_image")
                || normalized.contains("画图")
                || normalized.contains("生成图片");
    }

    private PreparedGatewayRequest prepareGatewayRequest(ChatCompletionRequest request) {
        String userId = currentPrincipal().getId();
        List<AttachmentTextContext> attachmentContexts = buildAttachmentContexts(userId, request.getFiles());
        ChatCompletionRequest contextRequest = withAttachmentTextInCurrentInput(request, attachmentContexts);
        CompletionContextResult contextResult = chatContextService.buildCompletionContext(userId, contextRequest);
        List<Map<String, Object>> completionMessages = contextResult.messages();
        if (completionMessages.isEmpty()) {
            throw new BusinessException("没有可用于补全的上下文消息");
        }

        ChatCompletionRequest gatewayRequest = ChatCompletionRequest.builder()
                .stream(request.getStream())
                .model(request.getModel())
                .messages(completionMessages)
                .params(request.getParams())
                .files(enrichVisionFiles(userId, request.getFiles()))
                .filterIds(request.getFilterIds())
                .toolIds(request.getToolIds())
                .skillIds(request.getSkillIds())
                .chatId(request.getChatId())
                .sessionId(request.getSessionId())
                .folderId(request.getFolderId())
                .id(request.getId())
                .messageIds(request.getMessageIds())
                .parentId(request.getParentId())
                .userMessage(contextRequest.getUserMessage())
                .backgroundTasks(request.getBackgroundTasks())
                .streamOptions(request.getStreamOptions())
                .variables(request.getVariables())
                .modelItem(request.getModelItem())
                .build();
        return new PreparedGatewayRequest(gatewayRequest, contextResult);
    }

    private ChatCompletionRequest withAttachmentTextInCurrentInput(
            ChatCompletionRequest request,
            List<AttachmentTextContext> attachmentContexts
    ) {
        if (attachmentContexts == null || attachmentContexts.isEmpty()) {
            return request;
        }

        String attachmentText = "\n\n" + buildAttachmentContextMessage(attachmentContexts);
        List<Map<String, Object>> messages = appendToLastUserMessage(request.getMessages(), attachmentText);
        Map<String, Object> userMessage = appendToUserMessage(request.getUserMessage(), attachmentText);
        log.info(
                "聊天附件文本已注入当前用户输入: chatId={}, files={}, chars={}",
                request.getChatId(),
                attachmentContexts.size(),
                attachmentContexts.stream().mapToInt(context -> context.text().length()).sum()
        );

        return ChatCompletionRequest.builder()
                .stream(request.getStream())
                .model(request.getModel())
                .messages(messages)
                .params(request.getParams())
                .files(request.getFiles())
                .filterIds(request.getFilterIds())
                .toolIds(request.getToolIds())
                .skillIds(request.getSkillIds())
                .chatId(request.getChatId())
                .sessionId(request.getSessionId())
                .folderId(request.getFolderId())
                .id(request.getId())
                .messageIds(request.getMessageIds())
                .parentId(request.getParentId())
                .userMessage(userMessage)
                .backgroundTasks(request.getBackgroundTasks())
                .streamOptions(request.getStreamOptions())
                .variables(request.getVariables())
                .modelItem(request.getModelItem())
                .build();
    }

    private List<Map<String, Object>> appendToLastUserMessage(List<Map<String, Object>> messages, String suffix) {
        if (messages == null || messages.isEmpty()) {
            return messages;
        }
        List<Map<String, Object>> enriched = new ArrayList<>(messages.size());
        int lastUserIndex = -1;
        for (int index = 0; index < messages.size(); index++) {
            Map<String, Object> message = messages.get(index);
            enriched.add(message == null ? null : new LinkedHashMap<>(message));
            if (message != null && "user".equals(String.valueOf(message.get("role")))) {
                lastUserIndex = index;
            }
        }
        if (lastUserIndex < 0) {
            return enriched;
        }
        Map<String, Object> userMessage = enriched.get(lastUserIndex);
        userMessage.put("content", stringValue(userMessage.get("content")) + suffix);
        return enriched;
    }

    private Map<String, Object> appendToUserMessage(Map<String, Object> userMessage, String suffix) {
        if (userMessage == null || userMessage.isEmpty()) {
            return userMessage;
        }
        Map<String, Object> enriched = new LinkedHashMap<>(userMessage);
        enriched.put("content", stringValue(enriched.get("content")) + suffix);
        return enriched;
    }

    private String buildAttachmentContextMessage(List<AttachmentTextContext> attachmentContexts) {
        StringBuilder builder = new StringBuilder();
        builder.append("以下是我本轮上传文件中已经解析出的文本内容。")
                .append("回答时可以引用这些内容；如果内容被截断，请说明只能基于已提供片段判断。\n\n");

        int used = 0;
        for (AttachmentTextContext context : attachmentContexts) {
            String header = "[文件: " + context.filename() + " | id=" + context.fileId() + " | type=" + context.contentType() + "]\n";
            int remaining = MAX_ATTACHMENT_CONTEXT_CHARS - used - header.length();
            if (remaining <= 0) {
                builder.append("[其余文件因上下文预算限制未注入]\n");
                break;
            }
            String text = truncate(context.text(), Math.min(MAX_ATTACHMENT_TEXT_CHARS, remaining));
            builder.append(header).append(text);
            if (context.text().length() > text.length()) {
                builder.append("\n[该文件内容已截断]");
            }
            builder.append("\n\n");
            used += header.length() + text.length();
        }
        return builder.toString().trim();
    }

    @SuppressWarnings("unchecked")
    private List<AttachmentTextContext> buildAttachmentContexts(String userId, List<Object> files) {
        if (files == null || files.isEmpty()) {
            return List.of();
        }

        List<AttachmentTextContext> contexts = new ArrayList<>();
        for (Object file : files) {
            if (!(file instanceof Map<?, ?> rawMap)) {
                continue;
            }
            Map<String, Object> fileMap = (Map<String, Object>) rawMap;
            String fileId = stringValue(fileMap.get("id"));
            if (!StringUtils.hasText(fileId)) {
                continue;
            }
            FileRecord fileRecord = fileRecordRepository.findByIdAndUserId(fileId, userId);
            if (fileRecord == null || isImageFile(fileRecord)) {
                continue;
            }
            String text;
            try {
                text = fileTextExtractionService.ensureExtractedText(fileRecord);
            } catch (Exception | LinkageError exception) {
                // 单个附件解析失败时跳过该文件，避免上传了异常文档后整轮聊天请求失败。
                log.warn(
                        "聊天附件文本解析失败，已跳过: fileId={}, filename={}, errorType={}, message={}",
                        fileRecord.getId(),
                        fileRecord.getFilename(),
                        exception.getClass().getSimpleName(),
                        exception.getMessage()
                );
                continue;
            }
            if (!StringUtils.hasText(text)) {
                continue;
            }
            contexts.add(new AttachmentTextContext(
                    fileRecord.getId(),
                    StringUtils.hasText(fileRecord.getFilename()) ? fileRecord.getFilename() : fileRecord.getId(),
                    StringUtils.hasText(fileRecord.getContentType()) ? fileRecord.getContentType() : "application/octet-stream",
                    text
            ));
        }
        return contexts;
    }

    private String truncate(String text, int maxChars) {
        if (text == null || text.length() <= maxChars) {
            return text == null ? "" : text;
        }
        return text.substring(0, Math.max(0, maxChars));
    }

    @SuppressWarnings("unchecked")
    private List<Object> enrichVisionFiles(String userId, List<Object> files) {
        if (files == null || files.isEmpty()) {
            return files;
        }

        List<Object> enriched = new ArrayList<>();
        for (Object file : files) {
            if (!(file instanceof Map<?, ?> rawMap)) {
                enriched.add(file);
                continue;
            }

            Map<String, Object> fileMap = new LinkedHashMap<>((Map<String, Object>) rawMap);
            if (hasInlineImageData(fileMap)) {
                String inlineFileId = stringValue(fileMap.get("id"));
                if (StringUtils.hasText(inlineFileId)) {
                    FileRecord inlineFileRecord = fileRecordRepository.findByIdAndUserId(inlineFileId, userId);
                    if (inlineFileRecord != null && isImageFile(inlineFileRecord)) {
                        attachPublicImageUrl(fileMap, inlineFileRecord);
                    }
                }
                enriched.add(fileMap);
                continue;
            }

            String fileId = stringValue(fileMap.get("id"));
            if (!StringUtils.hasText(fileId)) {
                enriched.add(fileMap);
                continue;
            }

            FileRecord fileRecord = fileRecordRepository.findByIdAndUserId(fileId, userId);
            if (fileRecord == null || !isImageFile(fileRecord)) {
                enriched.add(fileMap);
                continue;
            }

            try {
                byte[] bytes = readImageBytes(fileRecord);
                fileMap.put("filename", fileRecord.getFilename());
                fileMap.put("content_type", fileRecord.getContentType());
                fileMap.put("size", fileRecord.getSize());
                attachPublicImageUrl(fileMap, fileRecord);
                fileMap.put("data_url", "data:" + fileRecord.getContentType() + ";base64," + Base64.getEncoder().encodeToString(bytes));
                enriched.add(fileMap);
            } catch (Exception exception) {
                throw new BusinessException("图片附件读取失败: " + fileRecord.getFilename());
            }
        }
        return enriched;
    }

    private boolean isImageFile(FileRecord fileRecord) {
        String contentType = stringValue(fileRecord.getContentType()).toLowerCase();
        return contentType.startsWith("image/");
    }

    private byte[] readImageBytes(FileRecord fileRecord) throws Exception {
        if ("remote_url".equals(stringValue(fileRecord.getStorageType()))) {
            return readRemoteImageBytes(fileRecord.getStoragePath());
        }
        try (InputStream inputStream = fileStorageService.loadAsResource(fileRecord.getStoragePath()).getInputStream()) {
            return inputStream.readAllBytes();
        }
    }

    private byte[] readRemoteImageBytes(String imageUrl) throws Exception {
        URI uri = URI.create(imageUrl);
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase();
        if (!"http".equals(scheme) && !"https".equals(scheme)) {
            throw new IllegalArgumentException("不支持的远程图片地址");
        }
        HttpRequest request = HttpRequest.newBuilder(uri)
                .GET()
                .header("Accept", "image/*")
                .build();
        HttpResponse<byte[]> response = httpClient.send(request, HttpResponse.BodyHandlers.ofByteArray());
        if (response.statusCode() >= 400) {
            throw new IllegalStateException("远程图片读取失败: HTTP " + response.statusCode());
        }
        byte[] bytes = response.body() == null ? new byte[0] : response.body();
        if (bytes.length == 0 || bytes.length > 25L * 1024L * 1024L) {
            throw new IllegalStateException("远程图片大小不允许: " + bytes.length);
        }
        return bytes;
    }

    private boolean hasInlineImageData(Map<String, Object> fileMap) {
        String dataUrl = firstText(fileMap, "data_url", "dataUrl");
        return dataUrl.startsWith("data:image/");
    }

    private void attachPublicImageUrl(Map<String, Object> fileMap, FileRecord fileRecord) {
        String publicImageUrl = publicUrl(fileRecord);
        if (!StringUtils.hasText(publicImageUrl)) {
            return;
        }
        // Video MCP tools require a provider-reachable URL; inline base64 is only for vision/edit flows.
        fileMap.put("url", publicImageUrl);
        fileMap.put("download_url", publicImageUrl);
        fileMap.put("source_url", publicImageUrl);
    }

    private String publicUrl(FileRecord fileRecord) {
        if (fileRecord == null || fileRecord.getMetadataJson() == null) {
            return "";
        }
        Object publicUrl = fileRecord.getMetadataJson().get("public_url");
        return publicUrl == null ? "" : String.valueOf(publicUrl).trim();
    }

    private String firstText(Map<String, Object> map, String... keys) {
        for (String key : keys) {
            String value = stringValue(map.get(key));
            if (StringUtils.hasText(value)) {
                return value;
            }
        }
        return "";
    }

    private String stringValue(Object value) {
        return value == null ? "" : String.valueOf(value).trim();
    }

    /**
     * 当前环境若尚未配置真实模型网关，则继续使用占位回复，保证本地联调不被打断。
     */
    private String fallbackAssistantContent(ChatCompletionRequest request) {
        String userContent = lastUserContent(request.getMessages());
        String model = request.getModel();

        if (!StringUtils.hasText(userContent)) {
            return "当前环境尚未配置真实模型网关，聊天补全接口已切入 Python 网关转发链路，但正在使用本地回退响应。";
        }

        return "当前环境尚未配置真实模型网关，已通过 Python 网关转发入口返回本地回退结果。当前模型为 "
                + model
                + "。你刚才输入的是："
                + userContent
                + "。只要补上 Python AI Gateway 和上游模型配置，就可以切换为真实模型输出。";
    }

    /**
     * 通过工厂获取当前模型客户端，为后续客户端灰度切换保留统一入口。
     */
    private ChatModelClient chatModelClient(ChatCompletionRequest request) {
        return chatModelClientFactory.currentClient(request);
    }

    private void logModelRoute(String operation, ChatModelClient chatModelClient, ChatCompletionRequest request) {
        if (chatModelClient instanceof PythonAiGatewayChatModelClient pythonClient) {
            log.info(
                    "聊天模型路由: operation={}, client={}, model={}, stream={}, ownsMcpAgentLoop={}, pythonMcpAgentEnabled={}, pythonBaseUrl={}, orchestrationOwner=python",
                    operation,
                    chatModelClient.routeName(),
                    request.getModel(),
                    request.getStream(),
                    chatModelClient.ownsMcpAgentLoop(),
                    pythonClient.isMcpAgentConfigured(),
                    pythonClient.configuredBaseUrl()
            );
            return;
        }
        log.info(
                "聊天模型路由: operation={}, client={}, model={}, stream={}, ownsMcpAgentLoop={}, orchestrationOwner=client",
                operation,
                chatModelClient.routeName(),
                request.getModel(),
                request.getStream(),
                chatModelClient.ownsMcpAgentLoop()
        );
    }

    private String lastUserContent(List<Map<String, Object>> messages) {
        if (messages == null || messages.isEmpty()) {
            return "";
        }
        for (int index = messages.size() - 1; index >= 0; index--) {
            Map<String, Object> message = messages.get(index);
            if (!"user".equals(String.valueOf(message.get("role")))) {
                continue;
            }
            Object content = message.get("content");
            if (content != null) {
                return String.valueOf(content);
            }
        }
        return "";
    }

    private UserPrincipal currentPrincipal() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !(authentication.getPrincipal() instanceof UserPrincipal principal)) {
            throw new UnauthorizedException("请先登录");
        }
        return principal;
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> normalizeMessages(List<Map<String, Object>> messages) {
        if (messages == null) {
            return Collections.emptyList();
        }
        List<Map<String, Object>> normalized = new ArrayList<>();
        for (Map<String, Object> message : messages) {
            if (message == null) {
                continue;
            }
            normalized.add(new LinkedHashMap<>(message));
        }
        return normalized;
    }

    @SuppressWarnings("unchecked")
    private String tryGenerateTitle(String model, List<Map<String, Object>> messages, String chatId) {
        try {
            Map<String, Object> response = taskService.generateTitle(GenerateTitleRequest.builder()
                    .model(model)
                    .messages(messages)
                    .chatId(chatId)
                    .build());
            return extractTitle(response);
        } catch (Exception exception) {
            log.warn("聊天标题生成失败，保留原标题: chatId={}, message={}", chatId, exception.getMessage());
            return null;
        }
    }

    @SuppressWarnings("unchecked")
    private String extractTitle(Map<String, Object> response) {
        if (response == null || Boolean.FALSE.equals(response.get("success"))) {
            return null;
        }
        Object title = response.get("title");
        String normalizedTitle = normalizeGeneratedTitle(title);
        if (normalizedTitle != null) {
            return normalizedTitle;
        }
        normalizedTitle = extractTitleFromChoices(response.get("choices"));
        if (normalizedTitle != null) {
            return normalizedTitle;
        }
        Object responseObject = response.get("response");
        if (responseObject instanceof Map<?, ?> responseMap) {
            return extractTitleFromChoices(((Map<String, Object>) responseMap).get("choices"));
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    private String extractTitleFromChoices(Object choicesObject) {
        if (!(choicesObject instanceof List<?> choices) || choices.isEmpty()) {
            return null;
        }
        Object choiceObject = choices.get(0);
        if (!(choiceObject instanceof Map<?, ?> choice)) {
            return null;
        }
        Object messageObject = ((Map<String, Object>) choice).get("message");
        if (!(messageObject instanceof Map<?, ?> message)) {
            return null;
        }
        Object content = ((Map<String, Object>) message).get("content");
        if (content instanceof String contentText) {
            String normalizedTitle = extractTitleFromJsonContent(contentText);
            if (normalizedTitle != null) {
                return normalizedTitle;
            }
        }
        return normalizeGeneratedTitle(content);
    }

    private String extractTitleFromJsonContent(String content) {
        if (!StringUtils.hasText(content)) {
            return null;
        }
        try {
            Map<String, Object> payload = objectMapper.readValue(content, new TypeReference<>() {
            });
            return normalizeGeneratedTitle(payload.get("title"));
        } catch (Exception ignored) {
            return null;
        }
    }

    private String fallbackTitleFromMessages(List<Map<String, Object>> messages) {
        String content = "";
        for (Map<String, Object> message : messages) {
            if ("user".equals(String.valueOf(message.get("role")))) {
                content = normalizeMessageContent(message.get("content"));
                if (StringUtils.hasText(content)) {
                    break;
                }
            }
        }
        if (!StringUtils.hasText(content)) {
            for (Map<String, Object> message : messages) {
                content = normalizeMessageContent(message.get("content"));
                if (StringUtils.hasText(content)) {
                    break;
                }
            }
        }
        return compactTitle(content);
    }

    private String normalizeMessageContent(Object content) {
        if (content == null) {
            return "";
        }
        if (content instanceof List<?> parts) {
            StringBuilder builder = new StringBuilder();
            for (Object part : parts) {
                if (part instanceof Map<?, ?> map && map.get("text") != null) {
                    builder.append(map.get("text")).append(' ');
                } else if (part instanceof String text) {
                    builder.append(text).append(' ');
                }
            }
            return builder.toString().replaceAll("\\s+", " ").trim();
        }
        return String.valueOf(content).replaceAll("\\s+", " ").trim();
    }

    private String compactTitle(String content) {
        String title = normalizeGeneratedTitle(content);
        if (title == null) {
            return null;
        }
        if (title.length() <= 18) {
            return title;
        }
        return title.substring(0, 18).trim() + "...";
    }

    private String normalizeGeneratedTitle(Object value) {
        if (value == null) {
            return null;
        }
        String title = String.valueOf(value).trim();
        if (!StringUtils.hasText(title)) {
            return null;
        }
        String normalized = title.toLowerCase();
        if ("null".equals(normalized) || "undefined".equals(normalized) || "nil".equals(normalized)) {
            return null;
        }
        return title;
    }

    private record AttachmentTextContext(String fileId, String filename, String contentType, String text) {
    }

    private record PreparedGatewayRequest(ChatCompletionRequest request, CompletionContextResult contextResult) {
    }
}
