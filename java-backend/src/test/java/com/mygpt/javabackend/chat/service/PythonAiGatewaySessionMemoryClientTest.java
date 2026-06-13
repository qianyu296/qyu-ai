package com.mygpt.javabackend.chat.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mygpt.javabackend.model.service.PythonAiGatewayProperties;
import com.mygpt.javabackend.openai.dto.OpenAiConfigResponse;
import com.mygpt.javabackend.openai.dto.OpenAiUpstreamItem;
import com.mygpt.javabackend.openai.service.OpenAiConfigService;
import com.mygpt.javabackend.rag.dto.RagRuntimeConfig;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class PythonAiGatewaySessionMemoryClientTest {

    private HttpServer server;

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void shouldSendIndexPayloadToPythonGatewayAndMapItems() throws Exception {
        AtomicReference<String> authorization = new AtomicReference<>();
        AtomicReference<Map<String, Object>> payloadRef = new AtomicReference<>();
        server = startServer("/internal/session-memory/index", exchange -> {
            authorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
            payloadRef.set(readJson(exchange));
            writeJson(exchange, """
                    {
                      "status": "indexed",
                      "provider": "llamaindex_qdrant_session_memory",
                      "collectionName": "chat_session_message_BAAI_bge-m3",
                      "indexedCount": 1,
                      "items": [
                        {
                          "messageId": "m1",
                          "embeddingRef": "session_msg:123",
                          "contentHash": "hash_1",
                          "role": "user",
                          "messageTs": 1717000001,
                          "vectorDimension": 1024,
                          "metadata": {
                            "chat_id": "chat_1"
                          }
                        }
                      ]
                    }
                    """);
        });

        OpenAiConfigService openAiConfigService = mock(OpenAiConfigService.class);
        when(openAiConfigService.getEffectiveGatewayConfig()).thenReturn(gatewayConfig());
        PythonAiGatewaySessionMemoryClient client = new PythonAiGatewaySessionMemoryClient(
                new PythonAiGatewayProperties(baseUrl(), "internal-token", 5000, 120000, false),
                new ObjectMapper(),
                openAiConfigService
        );

        PythonAiGatewaySessionMemoryClient.SessionMemoryIndexResult result = client.index(
                "user_1",
                "chat_1",
                List.of(new PythonAiGatewaySessionMemoryClient.SessionMemoryIndexPayload(
                        "m1",
                        "user",
                        "Redis cache purge",
                        1717000001L,
                        "hash_1",
                        "session_msg:123",
                        Map.of("chat_id", "chat_1")
                )),
                runtimeConfig()
        );

        assertEquals("Bearer internal-token", authorization.get());
        assertEquals("chat_1", payloadRef.get().get("chatId"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> messages = (List<Map<String, Object>>) payloadRef.get().get("messages");
        assertEquals("m1", messages.get(0).get("messageId"));
        @SuppressWarnings("unchecked")
        Map<String, Object> runtime = (Map<String, Object>) payloadRef.get().get("runtime");
        assertEquals("BAAI/bge-m3", runtime.get("embeddingModel"));
        @SuppressWarnings("unchecked")
        Map<String, Object> openaiConfig = (Map<String, Object>) runtime.get("openaiConfig");
        @SuppressWarnings("unchecked")
        Map<String, Object> gatewayOpenaiConfig = (Map<String, Object>) runtime.get("gatewayOpenaiConfig");
        assertTrue(openaiConfig.isEmpty());
        assertEquals("upstream_1", gatewayOpenaiConfig.get("OPENAI_DEFAULT_UPSTREAM_ID"));
        assertEquals("indexed", result.status());
        assertEquals(1, result.items().size());
        assertEquals(1024, result.items().get(0).vectorDimension());
    }

    @Test
    void shouldQueryPythonGatewayWithExcludedMessageIds() throws Exception {
        AtomicReference<Map<String, Object>> payloadRef = new AtomicReference<>();
        server = startServer("/internal/session-memory/query", exchange -> {
            payloadRef.set(readJson(exchange));
            writeJson(exchange, """
                    {
                      "status": "hit",
                      "provider": "llamaindex_qdrant_session_memory",
                      "collectionName": "chat_session_message_BAAI_bge-m3",
                      "scoreThreshold": 0.35,
                      "candidates": [
                        {
                          "source_id": "SM1",
                          "type": "chat_session_message",
                          "chat_id": "chat_1",
                          "message_id": "m1",
                          "role": "user",
                          "timestamp": 1717000001,
                          "score": 0.91,
                          "content": "Redis cache purge",
                          "metadata": {
                            "embedding_ref": "session_msg:123",
                            "semantic_memory": true
                          }
                        }
                      ]
                    }
                    """);
        });

        OpenAiConfigService openAiConfigService = mock(OpenAiConfigService.class);
        when(openAiConfigService.getEffectiveGatewayConfig()).thenReturn(gatewayConfig());
        PythonAiGatewaySessionMemoryClient client = new PythonAiGatewaySessionMemoryClient(
                new PythonAiGatewayProperties(baseUrl(), "internal-token", 5000, 120000, false),
                new ObjectMapper(),
                openAiConfigService
        );

        PythonAiGatewaySessionMemoryClient.SessionMemoryQueryResult result = client.query(
                "user_1",
                "chat_1",
                "Redis 缓存",
                4,
                0.35D,
                List.of("m9", "m10"),
                runtimeConfig()
        );

        @SuppressWarnings("unchecked")
        List<String> excluded = (List<String>) payloadRef.get().get("excludedMessageIds");
        assertEquals(List.of("m9", "m10"), excluded);
        assertEquals("Redis 缓存", payloadRef.get().get("query"));
        assertEquals("hit", result.status());
        assertEquals(1, result.candidates().size());
        assertEquals("m1", result.candidates().get(0).get("message_id"));
    }

    @Test
    void shouldNotRequireResolvedEmbeddingConnectionForMockEngine() throws Exception {
        server = startServer("/internal/session-memory/query", exchange -> writeJson(exchange, """
                {"status":"miss","provider":"llamaindex_qdrant_session_memory","collectionName":"chat_session_message_mock","scoreThreshold":0.0,"candidates":[]}
                """));
        OpenAiConfigService openAiConfigService = mock(OpenAiConfigService.class);
        when(openAiConfigService.getEffectiveGatewayConfig()).thenReturn(gatewayConfig());
        PythonAiGatewaySessionMemoryClient client = new PythonAiGatewaySessionMemoryClient(
                new PythonAiGatewayProperties(baseUrl(), "internal-token", 5000, 120000, false),
                new ObjectMapper(),
                openAiConfigService
        );
        RagRuntimeConfig runtimeConfig = RagRuntimeConfig.builder()
                .provider("qdrant")
                .enabled(true)
                .collectionName("chat_session_message")
                .embeddingEngine("mock")
                .embeddingModel("mock-embedding")
                .qdrantUrl(":memory:")
                .build();

        PythonAiGatewaySessionMemoryClient.SessionMemoryQueryResult result = client.query(
                "user_1",
                "chat_1",
                "test",
                1,
                0D,
                List.of(),
                runtimeConfig
        );

        assertTrue(result.candidates().isEmpty());
        assertFalse(client.isConfigured() == false);
    }

    private OpenAiConfigResponse gatewayConfig() {
        return OpenAiConfigResponse.builder()
                .openaiDefaultUpstreamId("upstream_1")
                .openaiUpstreams(List.of(
                        OpenAiUpstreamItem.builder()
                                .id("upstream_1")
                                .name("SiliconFlow")
                                .baseUrl("https://api.siliconflow.cn/v1")
                                .apiKey("sk-embedding")
                                .enabled(true)
                                .build()
                ))
                .build();
    }

    private RagRuntimeConfig runtimeConfig() {
        return RagRuntimeConfig.builder()
                .provider("qdrant")
                .enabled(true)
                .collectionName("chat_session_message")
                .embeddingEngine("openai")
                .embeddingModel("BAAI/bge-m3")
                .qdrantUrl("http://127.0.0.1:6333")
                .qdrantApiKey("")
                .build();
    }

    private String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    private HttpServer startServer(String path, ExchangeHandler handler) throws IOException {
        HttpServer httpServer = HttpServer.create(new InetSocketAddress(0), 0);
        httpServer.createContext(path, exchange -> {
            try {
                handler.handle(exchange);
            } finally {
                exchange.close();
            }
        });
        httpServer.start();
        return httpServer;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> readJson(HttpExchange exchange) throws IOException {
        byte[] bytes = exchange.getRequestBody().readAllBytes();
        return new ObjectMapper().readValue(bytes, Map.class);
    }

    private void writeJson(HttpExchange exchange, String json) throws IOException {
        byte[] body = json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(200, body.length);
        try (OutputStream outputStream = exchange.getResponseBody()) {
            outputStream.write(body);
        }
    }

    @FunctionalInterface
    private interface ExchangeHandler {
        void handle(HttpExchange exchange) throws IOException;
    }
}
