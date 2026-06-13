package com.mygpt.javabackend.rag.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;

import com.mygpt.javabackend.file.entity.FileRecord;
import com.mygpt.javabackend.file.repository.FileRecordRepository;
import com.mygpt.javabackend.file.service.FileTextExtractionService;
import com.mygpt.javabackend.rag.dto.RagRuntimeConfig;
import com.mygpt.javabackend.rag.entity.RagDocumentChunk;
import com.mygpt.javabackend.rag.repository.RagDocumentChunkRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class DocumentChunkServiceTest {

    @Test
    void shouldPersistPythonIndexedChunksAndUpdateFileStatus() {
        RagDocumentChunkRepository chunkRepository = mock(RagDocumentChunkRepository.class);
        FileRecordRepository fileRecordRepository = mock(FileRecordRepository.class);
        FileTextExtractionService fileTextExtractionService = mock(FileTextExtractionService.class);
        RetrievalConfigService retrievalConfigService = mock(RetrievalConfigService.class);
        PythonAiGatewayRagClient ragClient = mock(PythonAiGatewayRagClient.class);
        RagSparseIndexService sparseIndexService = mock(RagSparseIndexService.class);
        when(retrievalConfigService.getRuntimeConfig()).thenReturn(RagRuntimeConfig.builder().build());
        when(ragClient.indexFile(any(), any(), any(), any(), any())).thenReturn(
                new PythonAiGatewayRagClient.RagIndexFileResult(
                        "indexed",
                        "llamaindex_qdrant",
                        "rag_document_chunk_BAAI_bge-m3",
                        1,
                        List.of(new PythonAiGatewayRagClient.RagChunkPayload(
                                "chunk_1",
                                0,
                                "Redis cache purge",
                                "emb_1",
                                Map.of("knowledge_id", "kb_1", "file_id", "file_1", "filename", "guide.md")
                        ))
                )
        );
        DocumentChunkService service = new DocumentChunkService(
                chunkRepository,
                fileRecordRepository,
                fileTextExtractionService,
                retrievalConfigService,
                ragClient,
                sparseIndexService
        );
        FileRecord fileRecord = FileRecord.builder()
                .id("file_1")
                .userId("user_1")
                .filename("guide.md")
                .contentType("text/markdown")
                .extractedText("Redis cache purge")
                .build();

        int chunkCount = service.indexFile("kb_1", fileRecord);

        assertEquals(1, chunkCount);
        ArgumentCaptor<List<RagDocumentChunk>> captor = ArgumentCaptor.forClass(List.class);
        verify(chunkRepository).batchInsert(captor.capture());
        RagDocumentChunk chunk = captor.getValue().get(0);
        assertEquals("chunk_1", chunk.getId());
        assertEquals("emb_1", chunk.getEmbeddingRef());
        assertEquals("kb_1", chunk.getKnowledgeId());
        assertEquals("file_1", chunk.getFileId());
        assertEquals("Redis cache purge", chunk.getContentText());
        verify(sparseIndexService).replaceFileIndex(eq("kb_1"), eq("file_1"), any());
        verify(fileRecordRepository, atLeastOnce()).updateProcessInfo(fileRecord);
        assertEquals("indexed", fileRecord.getProcessStatus());
        assertEquals(1, fileRecord.getProcessResultJson().get("chunk_count"));
    }

    @Test
    void shouldMarkEmbeddingFailedWhenPythonIndexingThrows() {
        RagDocumentChunkRepository chunkRepository = mock(RagDocumentChunkRepository.class);
        FileRecordRepository fileRecordRepository = mock(FileRecordRepository.class);
        FileTextExtractionService fileTextExtractionService = mock(FileTextExtractionService.class);
        RetrievalConfigService retrievalConfigService = mock(RetrievalConfigService.class);
        PythonAiGatewayRagClient ragClient = mock(PythonAiGatewayRagClient.class);
        when(retrievalConfigService.getRuntimeConfig()).thenReturn(RagRuntimeConfig.builder().build());
        when(ragClient.indexFile(any(), any(), any(), any(), any())).thenThrow(new IllegalStateException("Python RAG 请求失败"));
        DocumentChunkService service = new DocumentChunkService(
                chunkRepository,
                fileRecordRepository,
                fileTextExtractionService,
                retrievalConfigService,
                ragClient
        );
        FileRecord fileRecord = FileRecord.builder()
                .id("file_1")
                .userId("user_1")
                .filename("guide.md")
                .contentType("text/markdown")
                .extractedText("Redis cache purge")
                .build();

        int chunkCount = service.indexFile("kb_1", fileRecord);

        assertEquals(0, chunkCount);
        verify(fileRecordRepository, atLeastOnce()).updateProcessInfo(fileRecord);
        assertEquals("embedding_failed", fileRecord.getProcessStatus());
        assertEquals("Python RAG 请求失败", fileRecord.getProcessResultJson().get("embedding_error"));
    }

    @Test
    void shouldMarkFileProcessingBeforeBackgroundIndexStarts() {
        RagDocumentChunkRepository chunkRepository = mock(RagDocumentChunkRepository.class);
        FileRecordRepository fileRecordRepository = mock(FileRecordRepository.class);
        FileTextExtractionService fileTextExtractionService = mock(FileTextExtractionService.class);
        RetrievalConfigService retrievalConfigService = mock(RetrievalConfigService.class);
        PythonAiGatewayRagClient ragClient = mock(PythonAiGatewayRagClient.class);
        DocumentChunkService service = new DocumentChunkService(
                chunkRepository,
                fileRecordRepository,
                fileTextExtractionService,
                retrievalConfigService,
                ragClient
        );
        FileRecord fileRecord = FileRecord.builder()
                .id("file_1")
                .userId("user_1")
                .filename("guide.md")
                .contentType("text/markdown")
                .extractedText("Redis cache purge")
                .processResultJson(Map.of("embedding_error", "old error"))
                .build();

        service.markFileProcessing(fileRecord, "kb_1", "reindex");

        verify(fileRecordRepository).updateProcessInfo(fileRecord);
        assertEquals("processing", fileRecord.getProcessStatus());
        assertEquals("kb_1", fileRecord.getProcessResultJson().get("knowledge_id"));
        assertEquals("reindex", fileRecord.getProcessResultJson().get("index_operation"));
        assertEquals("processing", fileRecord.getProcessResultJson().get("index_status"));
        assertEquals(false, fileRecord.getProcessResultJson().containsKey("embedding_error"));
    }
}
