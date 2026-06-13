package com.mygpt.javabackend.rag.service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.mygpt.javabackend.file.entity.FileRecord;
import com.mygpt.javabackend.file.repository.FileRecordRepository;
import com.mygpt.javabackend.file.service.FileTextExtractionService;
import com.mygpt.javabackend.rag.dto.RagRuntimeConfig;
import com.mygpt.javabackend.rag.entity.RagDocumentChunk;
import com.mygpt.javabackend.rag.repository.RagDocumentChunkRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/**
 * 负责知识库文件文本抽取、MySQL 分块落库，以及调用 Python RAG 运行时完成索引写入/删除。
 */
@Service
@Slf4j
public class DocumentChunkService {

    private final RagDocumentChunkRepository ragDocumentChunkRepository;
    private final FileRecordRepository fileRecordRepository;
    private final FileTextExtractionService fileTextExtractionService;
    private final RetrievalConfigService retrievalConfigService;
    private final PythonAiGatewayRagClient pythonAiGatewayRagClient;
    private final RagSparseIndexService ragSparseIndexService;

    @Autowired
    public DocumentChunkService(
            RagDocumentChunkRepository ragDocumentChunkRepository,
            FileRecordRepository fileRecordRepository,
            FileTextExtractionService fileTextExtractionService,
            RetrievalConfigService retrievalConfigService,
            PythonAiGatewayRagClient pythonAiGatewayRagClient,
            RagSparseIndexService ragSparseIndexService
    ) {
        this.ragDocumentChunkRepository = ragDocumentChunkRepository;
        this.fileRecordRepository = fileRecordRepository;
        this.fileTextExtractionService = fileTextExtractionService;
        this.retrievalConfigService = retrievalConfigService;
        this.pythonAiGatewayRagClient = pythonAiGatewayRagClient;
        this.ragSparseIndexService = ragSparseIndexService;
    }

    DocumentChunkService(
            RagDocumentChunkRepository ragDocumentChunkRepository,
            FileRecordRepository fileRecordRepository,
            FileTextExtractionService fileTextExtractionService,
            RetrievalConfigService retrievalConfigService,
            PythonAiGatewayRagClient pythonAiGatewayRagClient
    ) {
        this(
                ragDocumentChunkRepository,
                fileRecordRepository,
                fileTextExtractionService,
                retrievalConfigService,
                pythonAiGatewayRagClient,
                null
        );
    }

    public int indexFile(String knowledgeId, FileRecord fileRecord) {
        deleteFileChunksSilently(knowledgeId, fileRecord);

        String extractedText = ensureExtractedText(fileRecord);
        fileRecord.setExtractedText(extractedText);
        try {
            RagRuntimeConfig runtimeConfig = retrievalConfigService.getRuntimeConfig();
            PythonAiGatewayRagClient.RagIndexFileResult result = pythonAiGatewayRagClient.indexFile(
                    fileRecord.getUserId(),
                    knowledgeId,
                    fileRecord,
                    extractedText,
                    runtimeConfig
            );
            List<RagDocumentChunk> chunks = toChunks(knowledgeId, fileRecord, result.chunks());
            if (chunks.isEmpty()) {
                updateFileRecordStatus(fileRecord, "parsed", 0, null);
                return 0;
            }
            ragDocumentChunkRepository.batchInsert(chunks);
            replaceSparseIndex(knowledgeId, fileRecord.getId(), chunks);
            updateFileRecordStatus(fileRecord, "indexed", chunks.size(), null);
            return chunks.size();
        } catch (Exception exception) {
            updateFileRecordStatus(fileRecord, "embedding_failed", 0, exception.getMessage());
            return 0;
        }
    }

    public int reindexKnowledge(String knowledgeId, List<FileRecord> fileRecords) {
        resetKnowledge(knowledgeId, fileRecords);
        int totalChunks = 0;
        for (FileRecord fileRecord : fileRecords) {
            totalChunks += indexFile(knowledgeId, fileRecord);
        }
        return totalChunks;
    }

    /**
     * 后台索引任务入队后立即标记文件状态，避免前端继续显示旧的 indexed/parsed 状态。
     * 实际分块数量和错误信息会在 indexFile 完成后由 updateFileRecordStatus 覆盖。
     */
    public void markFileProcessing(FileRecord fileRecord, String knowledgeId, String operation) {
        Map<String, Object> result = fileRecord.getProcessResultJson() == null
                ? new LinkedHashMap<>()
                : new LinkedHashMap<>(fileRecord.getProcessResultJson());
        long now = Instant.now().toEpochMilli();
        result.put("knowledge_id", knowledgeId);
        result.put("index_operation", operation);
        result.put("index_started_at", now);
        result.put("index_status", "processing");
        result.remove("embedding_error");

        fileRecord.setProcessStatus("processing");
        fileRecord.setProcessResultJson(result);
        fileRecord.setUpdatedAt(now);
        fileRecordRepository.updateProcessInfo(fileRecord);
    }

    public void resetKnowledge(String knowledgeId, List<FileRecord> fileRecords) {
        for (FileRecord fileRecord : fileRecords) {
            deleteFileChunksSilently(knowledgeId, fileRecord);
        }
        deleteKnowledgeSparseIndex(knowledgeId);
        ragDocumentChunkRepository.deleteByKnowledgeId(knowledgeId);
        for (FileRecord fileRecord : fileRecords) {
            updateFileRecordStatus(fileRecord, "parsed", 0, null);
        }
    }

    public void deleteFileChunks(String knowledgeId, FileRecord fileRecord) {
        pythonAiGatewayRagClient.deleteFile(
                fileRecord.getUserId(),
                knowledgeId,
                fileRecord.getId(),
                retrievalConfigService.getRuntimeConfig()
        );
        deleteFileSparseIndex(knowledgeId, fileRecord.getId());
        ragDocumentChunkRepository.deleteByKnowledgeIdAndFileId(knowledgeId, fileRecord.getId());
        updateFileRecordStatus(fileRecord, "parsed", 0, null);
    }

    public List<RagDocumentChunk> previewKnowledgeChunks(String knowledgeId, int page, int pageSize) {
        if (!StringUtils.hasText(knowledgeId)) {
            return List.of();
        }
        int safePage = Math.max(1, page);
        int safePageSize = Math.max(1, Math.min(pageSize, 100));
        int offset = (safePage - 1) * safePageSize;
        return ragDocumentChunkRepository.findPreviewByKnowledgeId(knowledgeId, offset, safePageSize);
    }

    private List<RagDocumentChunk> toChunks(
            String knowledgeId,
            FileRecord fileRecord,
            List<PythonAiGatewayRagClient.RagChunkPayload> chunkPayloads
    ) {
        if (chunkPayloads == null || chunkPayloads.isEmpty()) {
            return List.of();
        }
        List<RagDocumentChunk> chunks = new ArrayList<>();
        long now = Instant.now().toEpochMilli();
        for (PythonAiGatewayRagClient.RagChunkPayload payload : chunkPayloads) {
            String content = payload.content() == null ? null : payload.content().trim();
            if (!StringUtils.hasText(content)) {
                continue;
            }
            chunks.add(RagDocumentChunk.builder()
                    .id(StringUtils.hasText(payload.chunkId())
                            ? payload.chunkId()
                            : "chunk_" + UUID.randomUUID().toString().replace("-", ""))
                    .knowledgeId(knowledgeId)
                    .fileId(fileRecord.getId())
                    .chunkNo(payload.chunkNo() == null ? 0 : payload.chunkNo())
                    .contentText(content)
                    .embeddingRef(payload.embeddingRef())
                    .metaJson(payload.metadata() == null ? new LinkedHashMap<>() : new LinkedHashMap<>(payload.metadata()))
                    .createdAt(now)
                    .build());
        }
        return chunks;
    }

    private void deleteFileChunksSilently(String knowledgeId, FileRecord fileRecord) {
        try {
            deleteFileChunks(knowledgeId, fileRecord);
        } catch (Exception ignored) {
            deleteFileSparseIndex(knowledgeId, fileRecord.getId());
            ragDocumentChunkRepository.deleteByKnowledgeIdAndFileId(knowledgeId, fileRecord.getId());
        }
    }

    private void replaceSparseIndex(String knowledgeId, String fileId, List<RagDocumentChunk> chunks) {
        if (ragSparseIndexService != null) {
            try {
                ragSparseIndexService.replaceFileIndex(knowledgeId, fileId, chunks);
            } catch (Exception exception) {
                log.warn("本地 sparse 索引更新失败: knowledgeId={}, fileId={}, message={}", knowledgeId, fileId, exception.getMessage());
            }
        }
    }

    private void deleteFileSparseIndex(String knowledgeId, String fileId) {
        if (ragSparseIndexService != null) {
            try {
                ragSparseIndexService.deleteFileIndex(knowledgeId, fileId);
            } catch (Exception exception) {
                log.warn("本地 sparse 文件索引删除失败: knowledgeId={}, fileId={}, message={}", knowledgeId, fileId, exception.getMessage());
            }
        }
    }

    private void deleteKnowledgeSparseIndex(String knowledgeId) {
        if (ragSparseIndexService != null) {
            try {
                ragSparseIndexService.deleteKnowledgeIndex(knowledgeId);
            } catch (Exception exception) {
                log.warn("本地 sparse 知识库索引删除失败: knowledgeId={}, message={}", knowledgeId, exception.getMessage());
            }
        }
    }

    private void updateFileRecordStatus(FileRecord fileRecord, String processStatus, int chunkCount, String errorMessage) {
        Map<String, Object> result = fileRecord.getProcessResultJson() == null
                ? new LinkedHashMap<>()
                : new LinkedHashMap<>(fileRecord.getProcessResultJson());
        long now = Instant.now().toEpochMilli();
        result.put("chunk_count", chunkCount);
        result.put("indexed_at", now);
        result.put("index_finished_at", now);
        result.put("index_status", processStatus);
        Long startedAt = longValue(result.get("index_started_at"));
        if (startedAt != null && startedAt > 0 && now >= startedAt) {
            result.put("index_elapsed_ms", now - startedAt);
        }
        if (StringUtils.hasText(errorMessage)) {
            result.put("embedding_error", errorMessage);
        } else {
            result.remove("embedding_error");
        }

        fileRecord.setProcessStatus(processStatus);
        fileRecord.setProcessResultJson(result);
        fileRecord.setUpdatedAt(now);
        fileRecordRepository.updateProcessInfo(fileRecord);
    }

    private String ensureExtractedText(FileRecord fileRecord) {
        return fileTextExtractionService.ensureExtractedText(fileRecord);
    }

    private Long longValue(Object value) {
        if (value instanceof Number number) {
            return number.longValue();
        }
        try {
            return value == null ? null : Long.parseLong(String.valueOf(value));
        } catch (NumberFormatException exception) {
            return null;
        }
    }
}
