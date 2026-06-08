package com.mygpt.javabackend.model.service;

import java.util.List;
import java.util.Map;

import com.mygpt.javabackend.chat.dto.ChatCompletionRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * 统一选择 Python AI Gateway 作为模型客户端。
 *
 * Java 侧不再根据历史客户端配置值做模型协议或 MCP 工具编排分流；
 * 这些变化快的职责统一收敛到 Python 网关，Java 只保留业务上下文和请求转发边界。
 */
@Service
public class ChatModelClientFactory {

    private final PythonAiGatewayChatModelClient pythonClient;

    @Autowired
    public ChatModelClientFactory(
            PythonAiGatewayChatModelClient pythonClient
    ) {
        this.pythonClient = pythonClient;
    }

    /**
     * 测试场景直接注入 Python 客户端，验证工厂不会再因旧配置值切换到其他实现。
     */
    public ChatModelClientFactory(
            PythonAiGatewayChatModelClient pythonClient,
            String ignoredConfiguredClient
    ) {
        this.pythonClient = pythonClient;
    }

    /**
     * 返回当前请求应使用的模型客户端。配置值只保留为诊断信息，不再改变编排所有者。
     */
    public ChatModelClient currentClient() {
        return currentClient(null);
    }

    /**
     * 所有聊天请求统一进入 Python，由 Python 处理模型协议、MCP tools 和 Agent loop。
     */
    public ChatModelClient currentClient(ChatCompletionRequest request) {
        return pythonClient;
    }

    /**
     * 标题、追问、摘要等文本任务也统一进入 Python，避免 Java 侧保留第二套模型调用路径。
     */
    public ChatModelClient currentTextClient(String model, List<Map<String, Object>> messages, Map<String, Object> params) {
        return pythonClient;
    }

    public String configuredClient() {
        return "python";
    }
}
