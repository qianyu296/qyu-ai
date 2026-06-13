package com.mygpt.javabackend.model.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mygpt.javabackend.chat.dto.ChatCompletionRequest;
import com.mygpt.javabackend.common.security.UserPrincipal;
import com.mygpt.javabackend.mcp.dto.McpServerItem;
import com.mygpt.javabackend.mcp.service.McpService;
import com.mygpt.javabackend.model.entity.ModelConfig;
import com.mygpt.javabackend.model.repository.ModelConfigRepository;
import com.mygpt.javabackend.openai.dto.OpenAiUpstreamItem;
import com.mygpt.javabackend.openai.service.OpenAiConfigService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import static org.mockito.ArgumentMatchers.anyString;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

class PythonAiGatewayChatModelClientTest {

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void shouldIncludeToolsAndFilesInPythonGatewayPayload() throws Exception {
        PythonAiGatewayChatModelClient client = new PythonAiGatewayChatModelClient(
                new PythonAiGatewayProperties("http://localhost:8001", "", 5000, 120000, false),
                new ObjectMapper()
        );
        ChatCompletionRequest request = ChatCompletionRequest.builder()
                .stream(false)
                .model("gpt-4o-mini")
                .messages(List.of(Map.of("role", "user", "content", "hello")))
                .files(List.of(Map.of(
                        "id", "file-1",
                        "filename", "input.png",
                        "content_type", "image/png",
                        "data_url", "data:image/png;base64,abc"
                )))
                .params(Map.of("tools", List.of(Map.of(
                        "type", "function",
                        "function", Map.of("name", "edit_image", "parameters", Map.of("type", "object"))
                ))))
                .build();

        Map<String, Object> payload = buildPayload(client, request, false);

        assertEquals(request.getParams().get("tools"), payload.get("tools"));
        assertEquals(request.getFiles(), payload.get("files"));
    }

    @Test
    void shouldDeclareMcpAgentOwnershipWhenEnabled() {
        PythonAiGatewayChatModelClient client = new PythonAiGatewayChatModelClient(
                new PythonAiGatewayProperties("http://localhost:8001", "", 5000, 120000, true),
                new ObjectMapper()
        );

        assertTrue(client.ownsMcpAgentLoop());
    }

    @Test
    void shouldSendStreamErrorWhenPythonGatewayIsNotConfiguredAndFallbackDisabled() {
        PythonAiGatewayChatModelClient client = new PythonAiGatewayChatModelClient(
                new PythonAiGatewayProperties("", "", 5000, 120000, false),
                new ObjectMapper()
        );
        RecordingSseEmitter emitter = new RecordingSseEmitter();

        client.streamChatToEmitter(plainTextRequest(true), "fallback", emitter);

        String data = emitter.joinedData();
        assertTrue(data.contains("python_gateway_not_configured"));
        assertTrue(data.contains("[DONE]"));
    }

    @Test
    void shouldNormalizeUnexpectedPythonGatewayStreamClose() throws Exception {
        PythonAiGatewayChatModelClient client = new PythonAiGatewayChatModelClient(
                new PythonAiGatewayProperties("http://localhost:8001", "", 5000, 120000, false),
                new ObjectMapper()
        );
        RecordingSseEmitter emitter = new RecordingSseEmitter();
        Method method = PythonAiGatewayChatModelClient.class.getDeclaredMethod(
                "sendStreamErrorAndComplete",
                SseEmitter.class,
                ChatCompletionRequest.class,
                Throwable.class
        );
        method.setAccessible(true);

        method.invoke(client, emitter, plainTextRequest(true), new java.io.IOException("EOF reached while reading"));

        String data = emitter.joinedData();
        assertTrue(data.contains("python_gateway_stream_closed"));
        assertTrue(data.contains("Python AI 网关流式连接提前关闭"));
        assertTrue(data.contains("[DONE]"));
    }

    @Test
    void shouldResolveUpstreamBindingForPythonGatewayPayload() throws Exception {
        OpenAiConfigService openAiConfigService = mock(OpenAiConfigService.class);
        when(openAiConfigService.getEnabledUpstreamById("vendor-a")).thenReturn(OpenAiUpstreamItem.builder()
                .id("vendor-a")
                .name("Vendor A")
                .baseUrl("https://vendor.example.com/v1")
                .apiKey("sk-vendor")
                .enabled(true)
                .build());
        PythonAiGatewayChatModelClient client = new PythonAiGatewayChatModelClient(
                new PythonAiGatewayProperties("http://localhost:8001", "", 5000, 120000, false),
                new ObjectMapper()
        );
        client.setOpenAiConfigService(openAiConfigService);
        ChatCompletionRequest request = ChatCompletionRequest.builder()
                .stream(true)
                .model("logical-model")
                .messages(List.of(Map.of("role", "user", "content", "hello")))
                .params(Map.of(
                        "upstream_id", "vendor-a",
                        "base_model_id", "real-model"
                ))
                .build();

        Map<String, Object> payload = buildPayload(client, request, true);

        assertEquals("real-model", payload.get("model"));
        assertEquals("vendor-a", payload.get("upstream_id"));
        assertEquals("https://vendor.example.com/v1", payload.get("base_url"));
        assertEquals("sk-vendor", payload.get("api_key"));
    }

    @Test
    void shouldMergeModelConfigBeforeResolvingPythonGatewayPayload() throws Exception {
        OpenAiConfigService openAiConfigService = mock(OpenAiConfigService.class);
        ModelConfigRepository modelConfigRepository = mock(ModelConfigRepository.class);
        when(modelConfigRepository.findById("logical-model")).thenReturn(ModelConfig.builder()
                .id("logical-model")
                .baseModelId("real-model")
                .paramsJson(Map.of("upstream_id", "vendor-a", "temperature", 0.2))
                .isActive(true)
                .build());
        when(openAiConfigService.getEnabledUpstreamById("vendor-a")).thenReturn(OpenAiUpstreamItem.builder()
                .id("vendor-a")
                .name("Vendor A")
                .baseUrl("https://vendor.example.com")
                .apiKey("sk-vendor")
                .enabled(true)
                .build());
        PythonAiGatewayChatModelClient client = new PythonAiGatewayChatModelClient(
                new PythonAiGatewayProperties("http://localhost:8001", "", 5000, 120000, false),
                new ObjectMapper()
        );
        client.setOpenAiConfigService(openAiConfigService);
        client.setModelConfigRepository(modelConfigRepository);
        ChatCompletionRequest request = ChatCompletionRequest.builder()
                .stream(false)
                .model("logical-model")
                .messages(List.of(Map.of("role", "user", "content", "hello")))
                .params(Map.of())
                .build();

        Map<String, Object> payload = buildPayload(client, request, false);

        assertEquals("real-model", payload.get("model"));
        assertEquals("vendor-a", payload.get("upstream_id"));
        assertEquals("https://vendor.example.com", payload.get("base_url"));
        assertEquals("sk-vendor", payload.get("api_key"));
        assertEquals(0.2, payload.get("temperature"));
    }

    @Test
    void shouldResolveUpstreamIdFromModelProviderWhenModelConfigHasNoExplicitBinding() throws Exception {
        OpenAiConfigService openAiConfigService = mock(OpenAiConfigService.class);
        ModelConfigRepository modelConfigRepository = mock(ModelConfigRepository.class);
        when(modelConfigRepository.findById("logical-model")).thenReturn(ModelConfig.builder()
                .id("logical-model")
                .baseModelId("real-model")
                .provider("qianyu.work")
                .paramsJson(Map.of("temperature", 0.2))
                .isActive(true)
                .build());
        when(openAiConfigService.getConfig()).thenReturn(com.mygpt.javabackend.openai.dto.OpenAiConfigResponse.builder()
                .openaiUpstreams(List.of(OpenAiUpstreamItem.builder()
                        .id("upstream-qianyu")
                        .name("qianyu.work")
                        .baseUrl("https://vendor.example.com")
                        .apiKey("sk-vendor")
                        .enabled(true)
                        .build()))
                .build());
        when(openAiConfigService.getEnabledUpstreamById("upstream-qianyu")).thenReturn(OpenAiUpstreamItem.builder()
                .id("upstream-qianyu")
                .name("qianyu.work")
                .baseUrl("https://vendor.example.com")
                .apiKey("sk-vendor")
                .enabled(true)
                .build());
        PythonAiGatewayChatModelClient client = new PythonAiGatewayChatModelClient(
                new PythonAiGatewayProperties("http://localhost:8001", "", 5000, 120000, false),
                new ObjectMapper()
        );
        client.setOpenAiConfigService(openAiConfigService);
        client.setModelConfigRepository(modelConfigRepository);
        ChatCompletionRequest request = ChatCompletionRequest.builder()
                .stream(false)
                .model("logical-model")
                .messages(List.of(Map.of("role", "user", "content", "hello")))
                .params(Map.of())
                .build();

        Map<String, Object> payload = buildPayload(client, request, false);

        assertEquals("real-model", payload.get("model"));
        assertEquals("upstream-qianyu", payload.get("upstream_id"));
        assertEquals("https://vendor.example.com", payload.get("base_url"));
        assertEquals("sk-vendor", payload.get("api_key"));
    }

    @Test
    void shouldAttachUpstreamFailoverForActualStreamPayloadWhenRequestStreamFlagIsFalse() throws Exception {
        OpenAiConfigService openAiConfigService = mock(OpenAiConfigService.class);
        ModelConfigRepository modelConfigRepository = mock(ModelConfigRepository.class);
        when(modelConfigRepository.findActiveModels()).thenReturn(List.of(
                ModelConfig.builder()
                        .id("vendor-a/logical-model")
                        .baseModelId("logical-model")
                        .provider("Vendor A")
                        .paramsJson(Map.of("upstream_id", "vendor-a", "route_weight", 900))
                        .isActive(true)
                        .build(),
                ModelConfig.builder()
                        .id("vendor-b/logical-model")
                        .baseModelId("logical-model")
                        .provider("Vendor B")
                        .paramsJson(Map.of("upstream_id", "vendor-b", "route_weight", 100))
                        .isActive(true)
                        .build()
        ));
        when(openAiConfigService.getEnabledUpstreamById("vendor-a")).thenReturn(OpenAiUpstreamItem.builder()
                .id("vendor-a")
                .name("Vendor A")
                .baseUrl("https://vendor-a.example.com/v1")
                .apiKey("sk-vendor-a")
                .enabled(true)
                .build());
        when(openAiConfigService.getEnabledUpstreamById("vendor-b")).thenReturn(OpenAiUpstreamItem.builder()
                .id("vendor-b")
                .name("Vendor B")
                .baseUrl("https://vendor-b.example.com/v1")
                .apiKey("sk-vendor-b")
                .enabled(true)
                .build());
        PythonAiGatewayChatModelClient client = new PythonAiGatewayChatModelClient(
                new PythonAiGatewayProperties("http://localhost:8001", "", 5000, 120000, false),
                new ObjectMapper()
        );
        client.setOpenAiConfigService(openAiConfigService);
        client.setModelConfigRepository(modelConfigRepository);
        ChatCompletionRequest request = ChatCompletionRequest.builder()
                .stream(false)
                .model("logical-model")
                .messages(List.of(Map.of("role", "user", "content", "hello")))
                .params(Map.of())
                .build();

        Map<String, Object> payload = buildPayload(client, request, true);

        @SuppressWarnings("unchecked")
        Map<String, Object> failover = (Map<String, Object>) payload.get("upstream_failover");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> candidates = (List<Map<String, Object>>) failover.get("candidates");
        assertTrue((Boolean) failover.get("enabled"));
        assertEquals(2, candidates.size());
        assertTrue(candidates.stream().anyMatch(item -> "vendor-a".equals(item.get("upstream_id"))));
        assertTrue(candidates.stream().anyMatch(item -> "vendor-b".equals(item.get("upstream_id"))));
    }

    @Test
    void shouldEmbedDatabaseBackedMcpConfigIntoPythonGatewayPayload() throws Exception {
        McpService mcpService = mock(McpService.class);
        when(mcpService.listEnabledServersForGateway(anyString())).thenReturn(List.of(
                McpServerItem.builder()
                        .id("mcp_server_alpha")
                        .name("Image Tools")
                        .baseUrl("https://mcp.example.com")
                        .transport("http")
                        .authType("bearer")
                        .bearerToken("secret-token")
                        .headers(Map.of("X-Trace-Id", "trace-1"))
                        .timeoutSeconds(45)
                        .enabled(true)
                        .toolMetadata(List.of(Map.of(
                                "name", "mcp_generate_image",
                                "capability", "image.generation.submit",
                                "task", Map.of(
                                        "async", true,
                                        "resultCapability", "image.generation.query"
                                )
                        )))
                        .build()
        ));
        PythonAiGatewayChatModelClient client = new PythonAiGatewayChatModelClient(
                new PythonAiGatewayProperties("http://localhost:8001", "", 5000, 120000, true),
                new ObjectMapper()
        );
        client.setMcpService(mcpService);
        ChatCompletionRequest request = ChatCompletionRequest.builder()
                .stream(false)
                .model("gpt-4o-mini")
                .messages(List.of(Map.of("role", "user", "content", "hello")))
                .params(Map.of())
                .build();

        Map<String, Object> payload = buildPayload(client, request, false);

        @SuppressWarnings("unchecked")
        Map<String, Object> mcpConfig = (Map<String, Object>) payload.get("mcp_config");
        @SuppressWarnings("unchecked")
        Map<String, Object> mcpServers = (Map<String, Object>) mcpConfig.get("mcpServers");
        @SuppressWarnings("unchecked")
        Map<String, Object> serverConfig = (Map<String, Object>) mcpServers.get("Image_Tools");
        @SuppressWarnings("unchecked")
        Map<String, Object> headers = (Map<String, Object>) serverConfig.get("headers");

        assertEquals("streamable_http", serverConfig.get("transport"));
        assertEquals("https://mcp.example.com", serverConfig.get("url"));
        assertEquals("Bearer secret-token", headers.get("Authorization"));
        assertEquals("trace-1", headers.get("X-Trace-Id"));
        assertEquals(45, serverConfig.get("timeout_seconds"));
        assertEquals(List.of(Map.of(
                "name", "mcp_generate_image",
                "capability", "image.generation.submit",
                "task", Map.of(
                        "async", true,
                        "resultCapability", "image.generation.query"
                )
        )), serverConfig.get("tools"));
    }

    @Test
    void shouldAttachEnabledWebSearchConfigIntoPythonGatewayPayload() throws Exception {
        PythonAiGatewayProperties properties = new PythonAiGatewayProperties("http://localhost:8001", "", 5000, 120000, false) {
            @Override
            public boolean isWebSearchEnabled() {
                return true;
            }

            @Override
            public Map<String, Object> getWebSearchConfig() {
                return Map.of(
                        "enabled", true,
                        "provider", "tavily",
                        "api_key", "tvly-test",
                        "max_results", 5,
                        "search_depth", "basic",
                        "include_raw_content", false,
                        "timeout_seconds", 20
                );
            }
        };
        PythonAiGatewayChatModelClient client = new PythonAiGatewayChatModelClient(properties, new ObjectMapper());

        Map<String, Object> payload = buildPayload(client, plainTextRequest(false), false);

        @SuppressWarnings("unchecked")
        Map<String, Object> webSearchConfig = (Map<String, Object>) payload.get("web_search_config");
        assertEquals(true, webSearchConfig.get("enabled"));
        assertEquals("tavily", webSearchConfig.get("provider"));
        assertEquals("tvly-test", webSearchConfig.get("api_key"));
        assertEquals(5, webSearchConfig.get("max_results"));
    }

    @Test
    void shouldUseCapturedUserIdForStreamMcpPayloadWhenSecurityContextIsMissing() throws Exception {
        McpService mcpService = mock(McpService.class);
        when(mcpService.listEnabledServersForGateway("user_1")).thenReturn(List.of(
                McpServerItem.builder()
                        .id("search_mcp")
                        .name("Search MCP")
                        .baseUrl("https://search.example.com/mcp")
                        .transport("streamable_http")
                        .authType("none")
                        .enabled(true)
                        .build()
        ));
        PythonAiGatewayChatModelClient client = new PythonAiGatewayChatModelClient(
                new PythonAiGatewayProperties("http://localhost:8001", "", 5000, 120000, true),
                new ObjectMapper()
        );
        client.setMcpService(mcpService);
        SecurityContextHolder.clearContext();

        Map<String, Object> payload = buildPayload(client, plainTextRequest(true), true, "user_1");

        @SuppressWarnings("unchecked")
        Map<String, Object> mcpConfig = (Map<String, Object>) payload.get("mcp_config");
        @SuppressWarnings("unchecked")
        Map<String, Object> mcpServers = (Map<String, Object>) mcpConfig.get("mcpServers");
        assertTrue(mcpServers.containsKey("Search_MCP"));
    }

    @Test
    void shouldUseSecurityContextUserForNonStreamMcpPayload() throws Exception {
        McpService mcpService = mock(McpService.class);
        when(mcpService.listEnabledServersForGateway("user_1")).thenReturn(List.of(
                McpServerItem.builder()
                        .id("search_mcp")
                        .name("Search MCP")
                        .baseUrl("https://search.example.com/mcp")
                        .transport("streamable_http")
                        .authType("none")
                        .enabled(true)
                        .build()
        ));
        PythonAiGatewayChatModelClient client = new PythonAiGatewayChatModelClient(
                new PythonAiGatewayProperties("http://localhost:8001", "", 5000, 120000, true),
                new ObjectMapper()
        );
        client.setMcpService(mcpService);
        authenticateUser("user_1");

        Map<String, Object> payload = buildPayload(client, plainTextRequest(false), false);

        @SuppressWarnings("unchecked")
        Map<String, Object> mcpConfig = (Map<String, Object>) payload.get("mcp_config");
        @SuppressWarnings("unchecked")
        Map<String, Object> mcpServers = (Map<String, Object>) mcpConfig.get("mcpServers");
        assertTrue(mcpServers.containsKey("Search_MCP"));
    }

    private ChatCompletionRequest plainTextRequest(boolean stream) {
        return ChatCompletionRequest.builder()
                .stream(stream)
                .model("gpt-4o-mini")
                .messages(List.of(Map.of("role", "user", "content", "hello")))
                .params(Map.of())
                .build();
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> buildPayload(PythonAiGatewayChatModelClient client, ChatCompletionRequest request, boolean stream) throws Exception {
        Method method = PythonAiGatewayChatModelClient.class.getDeclaredMethod("buildChatPayload", ChatCompletionRequest.class, boolean.class);
        method.setAccessible(true);
        return (Map<String, Object>) method.invoke(client, request, stream);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> buildPayload(PythonAiGatewayChatModelClient client, ChatCompletionRequest request, boolean stream, String userId) throws Exception {
        Method method = PythonAiGatewayChatModelClient.class.getDeclaredMethod("buildChatPayload", ChatCompletionRequest.class, boolean.class, String.class);
        method.setAccessible(true);
        return (Map<String, Object>) method.invoke(client, request, stream, userId);
    }

    private void authenticateUser(String userId) {
        UserPrincipal principal = new UserPrincipal(
                userId,
                userId + "@example.com",
                "",
                "User",
                "user",
                "active",
                Map.of()
        );
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken(principal, null));
    }

    private static class RecordingSseEmitter extends SseEmitter {
        private final List<String> data = new java.util.concurrent.CopyOnWriteArrayList<>();

        private RecordingSseEmitter() {
            super(0L);
        }

        @Override
        public void send(SseEventBuilder builder) {
            for (Object item : builder.build()) {
                data.add(extractData(item));
            }
        }

        @Override
        public void send(Object object, MediaType mediaType) {
            data.add(String.valueOf(object));
        }

        private String joinedData() {
            return String.join("\n", data);
        }

        private String extractData(Object item) {
            StringBuilder builder = new StringBuilder(String.valueOf(item));
            Class<?> current = item.getClass();
            while (current != null) {
                for (java.lang.reflect.Field field : current.getDeclaredFields()) {
                    try {
                        field.setAccessible(true);
                        Object value = field.get(item);
                        if (value != null) {
                            builder.append('\n').append(value);
                        }
                    } catch (Exception ignored) {
                        // 测试只需要尽量抓取 Spring 内部 SSE 事件中的 data 字段，失败时保留原始对象文本。
                    }
                }
                current = current.getSuperclass();
            }
            return builder.toString();
        }
    }
}
