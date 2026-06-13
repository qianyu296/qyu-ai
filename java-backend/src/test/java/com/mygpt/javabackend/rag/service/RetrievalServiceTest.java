package com.mygpt.javabackend.rag.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;

import com.mygpt.javabackend.common.exception.BusinessException;
import com.mygpt.javabackend.rag.dto.RagRuntimeConfig;
import com.mygpt.javabackend.rag.dto.RetrievalQueryCollectionRequest;
import com.mygpt.javabackend.rag.dto.RetrievalQueryResultItemResponse;
import com.mygpt.javabackend.rag.entity.RagDocumentChunk;
import com.mygpt.javabackend.rag.repository.RagDocumentChunkRepository;
import org.junit.jupiter.api.Test;

class RetrievalServiceTest {

    @Test
    void shouldDelegateCollectionQueryToPythonGateway() {
        RetrievalConfigService retrievalConfigService = mock(RetrievalConfigService.class);
        PythonAiGatewayRagClient ragClient = mock(PythonAiGatewayRagClient.class);
        when(retrievalConfigService.getRuntimeConfig()).thenReturn(
                RagRuntimeConfig.builder()
                        .topK(4)
                        .scoreThreshold(0.6D)
                        .build()
        );
        List<RetrievalQueryResultItemResponse> expected = List.of(
                RetrievalQueryResultItemResponse.builder().content("hit").score(0.9D).build()
        );
        when(ragClient.query("user_1", "Redis purge", List.of("kb_1", "kb_2"), List.of(), 5, 0.6D, retrievalConfigService.getRuntimeConfig()))
                .thenReturn(expected);
        RetrievalService service = new RetrievalService(retrievalConfigService, ragClient);

        List<RetrievalQueryResultItemResponse> result = service.queryCollection(
                "user_1",
                RetrievalQueryCollectionRequest.builder()
                        .collectionNames(" kb_1 , kb_2 ")
                        .query("Redis purge")
                        .k(5)
                        .build()
        );

        assertEquals(expected, result);
        verify(ragClient).query("user_1", "Redis purge", List.of("kb_1", "kb_2"), List.of(), 5, 0.6D, retrievalConfigService.getRuntimeConfig());
    }

    @Test
    void shouldUseConfiguredTopKWhenRequestDoesNotProvideK() {
        RetrievalConfigService retrievalConfigService = mock(RetrievalConfigService.class);
        PythonAiGatewayRagClient ragClient = mock(PythonAiGatewayRagClient.class);
        RagRuntimeConfig runtimeConfig = RagRuntimeConfig.builder()
                .topK(9)
                .candidatePoolSize(30)
                .scoreThreshold(0D)
                .build();
        when(retrievalConfigService.getRuntimeConfig()).thenReturn(runtimeConfig);
        when(ragClient.query("chat_context", "总结", List.of("kb_1"), List.of(), 30, 0D, runtimeConfig))
                .thenReturn(List.of());
        RetrievalService service = new RetrievalService(retrievalConfigService, ragClient);

        service.queryKnowledgeContext(List.of("kb_1"), "总结", null);

        verify(ragClient).query("chat_context", "总结", List.of("kb_1"), List.of(), 30, 0D, runtimeConfig);
    }

    @Test
    void shouldFallbackToLocalChunkSearchWhenVectorRetrievalMisses() {
        RetrievalConfigService retrievalConfigService = mock(RetrievalConfigService.class);
        PythonAiGatewayRagClient ragClient = mock(PythonAiGatewayRagClient.class);
        RagDocumentChunkRepository chunkRepository = mock(RagDocumentChunkRepository.class);
        RagRuntimeConfig runtimeConfig = RagRuntimeConfig.builder()
                .topK(4)
                .candidatePoolSize(30)
                .scoreThreshold(0D)
                .build();
        when(retrievalConfigService.getRuntimeConfig()).thenReturn(runtimeConfig);
        when(ragClient.query("chat_context", "任务书里面有什么东西", List.of("kb_1"), List.of(), 30, 0D, runtimeConfig))
                .thenReturn(List.of());
        when(chunkRepository.findByKnowledgeIds(eq(List.of("kb_1")), anyInt())).thenReturn(List.of(
                RagDocumentChunk.builder()
                        .id("chunk_1")
                        .knowledgeId("kb_1")
                        .fileId("file_1")
                        .chunkNo(2)
                        .contentText("任务书包含项目目标、交付物和验收要求。")
                        .embeddingRef("emb_1")
                        .metaJson(Map.of("filename", "任务书.md"))
                        .build()
        ));
        RetrievalService service = new RetrievalService(retrievalConfigService, ragClient, chunkRepository);

        List<RetrievalQueryResultItemResponse> result = service.queryKnowledgeContext(
                List.of("kb_1"),
                "任务书里面有什么东西",
                null
        );

        assertEquals(1, result.size());
        assertEquals("任务书包含项目目标、交付物和验收要求。", result.get(0).getContent());
        assertEquals("kb_1", result.get(0).getMetadata().get("knowledge_id"));
        assertEquals("java_local_chunk_bm25_sparse", result.get(0).getMetadata().get("retriever_provider"));
    }

    @Test
    void shouldUsePersistentSparseIndexBeforeRealtimeChunkScan() {
        RetrievalConfigService retrievalConfigService = mock(RetrievalConfigService.class);
        PythonAiGatewayRagClient ragClient = mock(PythonAiGatewayRagClient.class);
        RagDocumentChunkRepository chunkRepository = mock(RagDocumentChunkRepository.class);
        RagSparseIndexService sparseIndexService = mock(RagSparseIndexService.class);
        RagRuntimeConfig runtimeConfig = RagRuntimeConfig.builder()
                .topK(4)
                .candidatePoolSize(30)
                .scoreThreshold(0D)
                .build();
        when(retrievalConfigService.getRuntimeConfig()).thenReturn(runtimeConfig);
        when(ragClient.query("chat_context", "仓库管理模块的用例", List.of("kb_1"), List.of(), 30, 0D, runtimeConfig))
                .thenReturn(List.of());
        when(sparseIndexService.search(List.of("kb_1"), "仓库管理模块的用例", 30)).thenReturn(List.of(
                RetrievalQueryResultItemResponse.builder()
                        .content("仓库管理模块的用例包括新增仓库和查询仓库。")
                        .score(3.2D)
                        .metadata(Map.of(
                                "knowledge_id", "kb_1",
                                "file_id", "file_1",
                                "chunk_no", 1,
                                "retriever_provider", "java_mysql_sparse_bm25"
                        ))
                        .build()
        ));
        RetrievalService service = new RetrievalService(retrievalConfigService, ragClient, chunkRepository, sparseIndexService);

        List<RetrievalQueryResultItemResponse> result = service.queryKnowledgeContext(
                List.of("kb_1"),
                "仓库管理模块的用例",
                null
        );

        assertEquals(1, result.size());
        assertEquals("java_mysql_sparse_bm25", result.get(0).getMetadata().get("retriever_provider"));
        verify(chunkRepository, never()).findByKnowledgeIds(eq(List.of("kb_1")), anyInt());
    }

    @Test
    void shouldExpandRetrievalHitByParentSectionBeforeNeighborWindow() {
        RetrievalConfigService retrievalConfigService = mock(RetrievalConfigService.class);
        PythonAiGatewayRagClient ragClient = mock(PythonAiGatewayRagClient.class);
        RagDocumentChunkRepository chunkRepository = mock(RagDocumentChunkRepository.class);
        RagRuntimeConfig runtimeConfig = RagRuntimeConfig.builder()
                .topK(4)
                .candidatePoolSize(30)
                .scoreThreshold(0D)
                .build();
        when(retrievalConfigService.getRuntimeConfig()).thenReturn(runtimeConfig);
        when(ragClient.query("chat_context", "数据库表设计", List.of("kb_1"), List.of(), 30, 0D, runtimeConfig))
                .thenReturn(List.of(
                        RetrievalQueryResultItemResponse.builder()
                                .content("第3张表：商品表")
                                .score(0.88D)
                                .metadata(Map.of(
                                        "knowledge_id", "kb_1",
                                        "file_id", "file_1",
                                        "chunk_no", 3,
                                        "parent_id", "kb_1:file_1:section_tables",
                                        "retriever_provider", "llamaindex_qdrant"
                                ))
                                .build()
                ));
        when(chunkRepository.findByKnowledgeIdAndFileIdAndParentId(
                eq("kb_1"),
                eq("file_1"),
                eq("kb_1:file_1:section_tables"),
                anyInt()
        )).thenReturn(List.of(
                sectionChunk(1, "第1张表：用户表"),
                sectionChunk(2, "第2张表：角色表"),
                sectionChunk(3, "第3张表：商品表"),
                sectionChunk(4, "第4张表：仓库表"),
                sectionChunk(5, "第5张表：库存表")
        ));
        RetrievalService service = new RetrievalService(retrievalConfigService, ragClient, chunkRepository);

        List<RetrievalQueryResultItemResponse> result = service.queryKnowledgeContext(
                List.of("kb_1"),
                "数据库表设计",
                null
        );

        assertEquals(1, result.size());
        assertTrue(result.get(0).getContent().contains("第1张表：用户表"));
        assertTrue(result.get(0).getContent().contains("第5张表：库存表"));
        assertEquals("parent_section", result.get(0).getMetadata().get("window_expansion_strategy"));
        assertEquals(5, result.get(0).getMetadata().get("window_expanded_items"));
        verify(chunkRepository, never()).findWindowByKnowledgeIdAndFileId(eq("kb_1"), eq("file_1"), anyInt(), anyInt());
    }

    @Test
    void shouldKeepSparseCandidatesWhenVectorPoolIsFull() {
        RetrievalConfigService retrievalConfigService = mock(RetrievalConfigService.class);
        PythonAiGatewayRagClient ragClient = mock(PythonAiGatewayRagClient.class);
        RagDocumentChunkRepository chunkRepository = mock(RagDocumentChunkRepository.class);
        RagRuntimeConfig runtimeConfig = RagRuntimeConfig.builder()
                .topK(4)
                .candidatePoolSize(6)
                .scoreThreshold(0D)
                .build();
        when(retrievalConfigService.getRuntimeConfig()).thenReturn(runtimeConfig);
        List<RetrievalQueryResultItemResponse> vectorItems = java.util.stream.IntStream.range(0, 6)
                .mapToObj(index -> RetrievalQueryResultItemResponse.builder()
                        .content("向量候选 " + index)
                        .score(0.9D - index * 0.01D)
                        .metadata(Map.of(
                                "knowledge_id", "kb_1",
                                "file_id", "file_v",
                                "chunk_no", index,
                                "embedding_ref", "vec_" + index
                        ))
                        .build())
                .toList();
        when(ragClient.query("chat_context", "仓库管理模块的用例", List.of("kb_1"), List.of(), 6, 0D, runtimeConfig))
                .thenReturn(vectorItems);
        when(chunkRepository.findByKnowledgeIds(eq(List.of("kb_1")), anyInt())).thenReturn(List.of(
                RagDocumentChunk.builder()
                        .id("chunk_sparse")
                        .knowledgeId("kb_1")
                        .fileId("file_sparse")
                        .chunkNo(88)
                        .contentText("仓库管理模块的用例包括新增仓库、编辑仓库、删除仓库和查询仓库。")
                        .embeddingRef("sparse_1")
                        .metaJson(Map.of("filename", "用例.md"))
                        .build()
        ));
        RetrievalService service = new RetrievalService(retrievalConfigService, ragClient, chunkRepository);

        List<RetrievalQueryResultItemResponse> result = service.queryKnowledgeContext(
                List.of("kb_1"),
                "仓库管理模块的用例",
                6
        );

        assertEquals(6, result.size());
        assertEquals(1, result.stream()
                .filter(item -> "java_local_chunk_bm25_sparse".equals(item.getMetadata().get("retriever_provider")))
                .count());
    }

    @Test
    void shouldRejectEmptyCollectionNames() {
        RetrievalConfigService retrievalConfigService = mock(RetrievalConfigService.class);
        PythonAiGatewayRagClient ragClient = mock(PythonAiGatewayRagClient.class);
        when(retrievalConfigService.getRuntimeConfig()).thenReturn(
                RagRuntimeConfig.builder()
                        .topK(4)
                        .candidatePoolSize(30)
                        .scoreThreshold(0D)
                        .build()
        );
        RetrievalService service = new RetrievalService(retrievalConfigService, ragClient);

        assertThrows(BusinessException.class, () -> service.queryCollection(
                "user_1",
                RetrievalQueryCollectionRequest.builder()
                        .collectionNames(" , ")
                        .query("Redis purge")
                        .build()
        ));
    }

    private RagDocumentChunk sectionChunk(int chunkNo, String content) {
        return RagDocumentChunk.builder()
                .id("chunk_" + chunkNo)
                .knowledgeId("kb_1")
                .fileId("file_1")
                .chunkNo(chunkNo)
                .contentText(content)
                .embeddingRef("emb_" + chunkNo)
                .metaJson(Map.of("parent_id", "kb_1:file_1:section_tables"))
                .build();
    }
}
