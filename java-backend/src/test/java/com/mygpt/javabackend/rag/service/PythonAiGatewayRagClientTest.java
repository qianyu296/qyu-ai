package com.mygpt.javabackend.rag.service;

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
import com.mygpt.javabackend.file.entity.FileRecord;
import com.mygpt.javabackend.model.service.PythonAiGatewayProperties;
import com.mygpt.javabackend.openai.dto.OpenAiConfigResponse;
import com.mygpt.javabackend.openai.dto.OpenAiUpstreamItem;
import com.mygpt.javabackend.openai.service.OpenAiConfigService;
import com.mygpt.javabackend.rag.dto.EmbeddingConnectionTestResponse;
import com.mygpt.javabackend.rag.dto.RagRuntimeConfig;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class PythonAiGatewayRagClientTest {

    private HttpServer server;

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void shouldSendIndexPayloadToPythonGatewayAndMapChunks() throws Exception {
        AtomicReference<String> authorization = new AtomicReference<>();
        AtomicReference<Map<String, Object>> payloadRef = new AtomicReference<>();
        server = startServer("/internal/rag/index-file", exchange -> {
            authorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
            payloadRef.set(readJson(exchange));
            writeJson(exchange, """
                    {
                      "status": "indexed",
                      "provider": "llamaindex_qdrant",
                      "collectionName": "rag_document_chunk_BAAI_bge-m3",
                      "chunkCount": 1,
                      "chunks": [
                        {
                          "chunkId": "chunk_1",
                          "chunkNo": 0,
                          "content": "Redis cache purge",
                          "embeddingRef": "emb_1",
                          "metadata": {
                            "knowledge_id": "kb_1",
                            "file_id": "file_1",
                            "filename": "guide.md"
                          }
                        }
                      ]
                    }
                    """);
        });

        OpenAiConfigService openAiConfigService = mock(OpenAiConfigService.class);
        when(openAiConfigService.getEffectiveGatewayConfig()).thenReturn(gatewayConfig());
        PythonAiGatewayRagClient client = new PythonAiGatewayRagClient(
                new PythonAiGatewayProperties(baseUrl(), "internal-token", 5000, 120000, false),
                new ObjectMapper(),
                openAiConfigService
        );

        PythonAiGatewayRagClient.RagIndexFileResult result = client.indexFile(
                "user_1",
                "kb_1",
                FileRecord.builder()
                        .id("file_1")
                        .userId("user_1")
                        .filename("guide.md")
                        .contentType("text/markdown")
                        .metadataJson(Map.of("source", "upload"))
                        .build(),
                "Redis cache purge",
                runtimeConfig()
        );

        assertEquals("Bearer internal-token", authorization.get());
        assertEquals("kb_1", payloadRef.get().get("knowledgeId"));
        assertEquals("file_1", payloadRef.get().get("fileId"));
        @SuppressWarnings("unchecked")
        Map<String, Object> runtime = (Map<String, Object>) payloadRef.get().get("runtime");
        assertEquals("BAAI/bge-m3", runtime.get("embeddingModel"));
        @SuppressWarnings("unchecked")
        Map<String, Object> openaiConfig = (Map<String, Object>) runtime.get("openaiConfig");
        @SuppressWarnings("unchecked")
        Map<String, Object> gatewayOpenaiConfig = (Map<String, Object>) runtime.get("gatewayOpenaiConfig");
        assertTrue(openaiConfig.isEmpty());
        assertEquals("upstream_1", gatewayOpenaiConfig.get("OPENAI_DEFAULT_UPSTREAM_ID"));
        assertEquals(1, result.chunkCount());
        assertEquals("emb_1", result.chunks().get(0).embeddingRef());
    }

    @Test
    void shouldQueryPythonGatewayWithKnowledgeAndFileFilters() throws Exception {
        AtomicReference<Map<String, Object>> payloadRef = new AtomicReference<>();
        server = startServer("/internal/rag/query", exchange -> {
            payloadRef.set(readJson(exchange));
            writeJson(exchange, """
                    {
                      "status": "hit",
                      "provider": "llamaindex_qdrant",
                      "collectionName": "rag_document_chunk_BAAI_bge-m3",
                      "items": [
                        {
                          "content": "Redis cache purge",
                          "score": 0.91,
                          "metadata": {
                            "knowledge_id": "kb_1",
                            "file_id": "file_1",
                            "embedding_ref": "emb_1"
                          }
                        }
                      ]
                    }
                    """);
        });

        OpenAiConfigService openAiConfigService = mock(OpenAiConfigService.class);
        when(openAiConfigService.getEffectiveGatewayConfig()).thenReturn(gatewayConfig());
        PythonAiGatewayRagClient client = new PythonAiGatewayRagClient(
                new PythonAiGatewayProperties(baseUrl(), "internal-token", 5000, 120000, false),
                new ObjectMapper(),
                openAiConfigService
        );

        List<com.mygpt.javabackend.rag.dto.RetrievalQueryResultItemResponse> items = client.query(
                "user_1",
                "Redis 缓存",
                List.of("kb_1"),
                List.of("file_1"),
                4,
                0.6D,
                runtimeConfig()
        );

        @SuppressWarnings("unchecked")
        List<String> knowledgeIds = (List<String>) payloadRef.get().get("knowledgeIds");
        @SuppressWarnings("unchecked")
        List<String> fileIds = (List<String>) payloadRef.get().get("fileIds");
        assertEquals(List.of("kb_1"), knowledgeIds);
        assertEquals(List.of("file_1"), fileIds);
        assertEquals("Redis 缓存", payloadRef.get().get("query"));
        assertEquals(1, items.size());
        assertEquals("Redis cache purge", items.get(0).getContent());
        assertEquals(0.91D, items.get(0).getScore());
        assertEquals("file_1", items.get(0).getMetadata().get("file_id"));
    }

    @Test
    void shouldNotRequireResolvedEmbeddingConnectionForMockEngine() throws Exception {
        server = startServer("/internal/rag/query", exchange -> writeJson(exchange, """
                {"status":"miss","provider":"llamaindex_qdrant","collectionName":"rag_document_chunk_mock","items":[]}
                """));
        OpenAiConfigService openAiConfigService = mock(OpenAiConfigService.class);
        when(openAiConfigService.getEffectiveGatewayConfig()).thenReturn(gatewayConfig());
        PythonAiGatewayRagClient client = new PythonAiGatewayRagClient(
                new PythonAiGatewayProperties(baseUrl(), "internal-token", 5000, 120000, false),
                new ObjectMapper(),
                openAiConfigService
        );
        RagRuntimeConfig runtimeConfig = RagRuntimeConfig.builder()
                .provider("qdrant")
                .enabled(true)
                .chunkSize(200)
                .chunkOverlap(20)
                .collectionName("rag_document_chunk")
                .embeddingEngine("mock")
                .embeddingModel("mock-embedding")
                .qdrantUrl(":memory:")
                .build();

        List<com.mygpt.javabackend.rag.dto.RetrievalQueryResultItemResponse> items = client.query(
                "user_1",
                "test",
                List.of(),
                List.of(),
                1,
                0D,
                runtimeConfig
        );

        assertTrue(items.isEmpty());
        assertFalse(client.isConfigured() == false);
    }

    @Test
    void shouldSendEmbeddingTestPayloadToPythonGateway() throws Exception {
        AtomicReference<Map<String, Object>> payloadRef = new AtomicReference<>();
        server = startServer("/internal/rag/embedding-test", exchange -> {
            payloadRef.set(readJson(exchange));
            writeJson(exchange, """
                    {
                      "success": true,
                      "message": "Embedding 连接测试成功",
                      "sourceType": "python_runtime",
                      "resolvedBaseUrl": "https://api.siliconflow.cn/v1",
                      "upstreamId": "",
                      "upstreamName": "",
                      "model": "BAAI/bge-m3",
                      "vectorDimension": 1024
                    }
                    """);
        });

        OpenAiConfigService openAiConfigService = mock(OpenAiConfigService.class);
        when(openAiConfigService.getEffectiveGatewayConfig()).thenReturn(gatewayConfig());
        PythonAiGatewayRagClient client = new PythonAiGatewayRagClient(
                new PythonAiGatewayProperties(baseUrl(), "internal-token", 5000, 120000, false),
                new ObjectMapper(),
                openAiConfigService
        );

        EmbeddingConnectionTestResponse response = client.testEmbeddingConnection(
                "user_1",
                "diagnostics probe",
                runtimeConfig()
        );

        assertEquals("diagnostics probe", payloadRef.get().get("sampleText"));
        @SuppressWarnings("unchecked")
        Map<String, Object> runtime = (Map<String, Object>) payloadRef.get().get("runtime");
        assertEquals("BAAI/bge-m3", runtime.get("embeddingModel"));
        assertEquals(30, runtime.get("candidatePoolSize"));
        assertEquals("http", runtime.get("rerankingProvider"));
        assertEquals("bge-reranker-base", runtime.get("rerankingModel"));
        assertEquals(Boolean.TRUE, response.getSuccess());
        assertEquals(1024, response.getVectorDimension());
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
                .chunkSize(200)
                .chunkOverlap(20)
                .collectionName("rag_document_chunk")
                .embeddingEngine("openai")
                .embeddingModel("BAAI/bge-m3")
                .qdrantUrl("http://127.0.0.1:6333")
                .qdrantApiKey("")
                .topK(4)
                .candidatePoolSize(30)
                .scoreThreshold(0D)
                .rerankingProvider("http")
                .rerankingModel("bge-reranker-base")
                .rerankingBaseUrl("http://127.0.0.1:9000")
                .rerankingApiKey("rerank-test")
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
