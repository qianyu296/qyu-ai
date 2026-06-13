package com.mygpt.javabackend.model.service;

import java.util.List;
import java.util.Map;

import com.mygpt.javabackend.chat.dto.ChatCompletionRequest;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * 隔离 Java 业务层与 Python AI Gateway 的模型转发接口。
 * Java 侧只负责把已经构建好的业务上下文转交给 Python，不再保留多套本地模型客户端或工具循环分支。
 */
public interface ChatModelClient {

    /**
     * 查询当前可用的上游模型列表。
     */
    List<Map<String, Object>> listModels();

    /**
     * 执行一次普通文本生成，供标题、追问、上下文摘要等非聊天页面的模型任务复用统一客户端选择。
     */
    String generateText(String model, List<Map<String, Object>> messages, Map<String, Object> params, String fallbackText);

    /**
     * 执行非流式聊天补全，并返回 OpenAI 风格响应 Map。
     */
    Map<String, Object> completeChat(ChatCompletionRequest request, String fallbackContent);

    /**
     * 执行流式聊天补全，并返回可直接交给 Spring MVC 的 SSE emitter。
     */
    SseEmitter streamChat(ChatCompletionRequest request, String fallbackContent, List<Map<String, Object>> initialEvents);

    /**
     * 将流式聊天补全写入调用方提供的 emitter，用于工具循环中的多轮模型调用。
     */
    void streamChatToEmitter(ChatCompletionRequest request, String fallbackContent, SseEmitter emitter);

    /**
     * 将流式聊天补全写入调用方提供的 emitter，并显式携带发起请求的用户 ID。
     * 可恢复 SSE 会在后台 worker 中继续读取模型流，worker 线程没有 Spring SecurityContext，
     * 因此需要调用方把请求线程里已经校验过的用户 ID 传进模型客户端。
     */
    default void streamChatToEmitter(ChatCompletionRequest request, String fallbackContent, SseEmitter emitter, String userId) {
        streamChatToEmitter(request, fallbackContent, emitter);
    }

    /**
     * 当前客户端是否能连接真实模型上游。
     */
    boolean isRealGatewayEnabled();

    /**
     * 当前客户端是否已经在自身进程内完成 MCP 工具发现、模型 bind_tools 和工具循环。
     * 返回 true 时，聊天编排层只负责转发请求，避免 Java 再注入 tools 并重复执行一套 MCP 循环。
     */
    default boolean ownsMcpAgentLoop() {
        return false;
    }

    /**
     * 返回用于排查路由选择的简短名称，避免仅凭实现类名或业务日志猜测当前请求实际走哪条模型通道。
     */
    default String routeName() {
        return getClass().getSimpleName();
    }
}
