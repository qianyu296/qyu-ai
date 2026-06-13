package com.mygpt.javabackend.rag.service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executor;

import com.mygpt.javabackend.common.exception.BusinessException;
import com.mygpt.javabackend.common.security.AuthorizationService;
import com.mygpt.javabackend.common.security.UserPrincipal;
import com.mygpt.javabackend.file.dto.FileItemResponse;
import com.mygpt.javabackend.file.entity.FileRecord;
import com.mygpt.javabackend.file.repository.FileRecordRepository;
import com.mygpt.javabackend.membership.service.MembershipService;
import com.mygpt.javabackend.rag.dto.KnowledgeAccessUpdateRequest;
import com.mygpt.javabackend.rag.dto.KnowledgeChunkItemResponse;
import com.mygpt.javabackend.rag.dto.KnowledgeCreateRequest;
import com.mygpt.javabackend.rag.dto.KnowledgeFileItemResponse;
import com.mygpt.javabackend.rag.dto.KnowledgeFileRequest;
import com.mygpt.javabackend.rag.dto.KnowledgeGraphEdge;
import com.mygpt.javabackend.rag.dto.KnowledgeGraphNode;
import com.mygpt.javabackend.rag.dto.KnowledgeGraphResponse;
import com.mygpt.javabackend.rag.dto.KnowledgeOperationResponse;
import com.mygpt.javabackend.rag.dto.KnowledgeRelationRequest;
import com.mygpt.javabackend.rag.dto.KnowledgeRelationResponse;
import com.mygpt.javabackend.rag.dto.KnowledgeResponse;
import com.mygpt.javabackend.rag.dto.KnowledgeUpdateRequest;
import com.mygpt.javabackend.rag.entity.KnowledgeBase;
import com.mygpt.javabackend.rag.entity.RagDocumentChunk;
import com.mygpt.javabackend.rag.entity.KnowledgeFileRel;
import com.mygpt.javabackend.rag.entity.KnowledgeRelation;
import com.mygpt.javabackend.rag.repository.KnowledgeBaseRepository;
import com.mygpt.javabackend.rag.repository.KnowledgeFileRelRepository;
import com.mygpt.javabackend.rag.repository.KnowledgeRelationRepository;
import com.mygpt.javabackend.rag.repository.RagDocumentChunkRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/**
 * 负责第二阶段知识库主流程。
 * 当前先实现“知识库主表 + 文件关联”的最小闭环，不在这里提前耦合切片和检索逻辑。
 */
@Service
@Slf4j
public class KnowledgeService {

    private static final int PAGE_SIZE = 20;
    private static final int GRAPH_FILE_LIMIT = 1000;
    private static final int GRAPH_DEFAULT_CHUNK_LIMIT = 120;
    private static final int GRAPH_MAX_CHUNK_LIMIT = 500;

    private final KnowledgeBaseRepository knowledgeBaseRepository;
    private final KnowledgeFileRelRepository knowledgeFileRelRepository;
    private final FileRecordRepository fileRecordRepository;
    private final DocumentChunkService documentChunkService;
    private final RagDocumentChunkRepository ragDocumentChunkRepository;
    private final KnowledgeRelationRepository knowledgeRelationRepository;
    private final AuthorizationService authorizationService;
    private final MembershipService membershipService;
    private final Executor applicationTaskExecutor;

    public KnowledgeService(
            KnowledgeBaseRepository knowledgeBaseRepository,
            KnowledgeFileRelRepository knowledgeFileRelRepository,
            FileRecordRepository fileRecordRepository,
            DocumentChunkService documentChunkService,
            RagDocumentChunkRepository ragDocumentChunkRepository,
            KnowledgeRelationRepository knowledgeRelationRepository,
            AuthorizationService authorizationService,
            MembershipService membershipService,
            @Qualifier("applicationTaskExecutor") Executor applicationTaskExecutor
    ) {
        this.knowledgeBaseRepository = knowledgeBaseRepository;
        this.knowledgeFileRelRepository = knowledgeFileRelRepository;
        this.fileRecordRepository = fileRecordRepository;
        this.documentChunkService = documentChunkService;
        this.ragDocumentChunkRepository = ragDocumentChunkRepository;
        this.knowledgeRelationRepository = knowledgeRelationRepository;
        this.authorizationService = authorizationService;
        this.membershipService = membershipService;
        this.applicationTaskExecutor = applicationTaskExecutor;
    }

    /**
     * 创建知识库。
     */
    public KnowledgeResponse createKnowledge(String userId, KnowledgeCreateRequest request) {
        membershipService.assertUserCanUseKnowledge(userId);
        long now = Instant.now().toEpochMilli();
        KnowledgeBase knowledgeBase = KnowledgeBase.builder()
                .id("kb_" + UUID.randomUUID().toString().replace("-", ""))
                .userId(userId)
                .name(request.getName().trim())
                .description(blankToNull(request.getDescription()))
                .accessGrantsJson(request.getAccessGrants() == null ? Collections.emptyList() : request.getAccessGrants())
                .dataJson(Collections.emptyMap())
                .createdAt(now)
                .updatedAt(now)
                .deleted(false)
                .build();
        knowledgeBaseRepository.insert(knowledgeBase);
        return toResponse(knowledgeBase);
    }

    /**
     * 获取当前用户的知识库列表。
     */
    public List<KnowledgeResponse> getKnowledgeList(String userId, Integer page) {
        return knowledgeBaseRepository.findListByUserId(userId, offset(page), PAGE_SIZE).stream()
                .map(this::toResponse)
                .toList();
    }

    /**
     * 按名称或描述搜索当前用户知识库。
     */
    public List<KnowledgeResponse> searchKnowledge(String userId, String query, Integer page) {
        String queryLike = "%" + (StringUtils.hasText(query) ? query.trim() : "") + "%";
        return knowledgeBaseRepository.searchByUserId(userId, queryLike, offset(page), PAGE_SIZE).stream()
                .map(this::toResponse)
                .toList();
    }

    /**
     * 搜索当前用户知识库中的文件。
     */
    public List<KnowledgeFileItemResponse> searchKnowledgeFiles(String userId, String query, Integer page) {
        String queryLike = "%" + (StringUtils.hasText(query) ? query.trim() : "") + "%";
        return knowledgeFileRelRepository.searchFilesByUserId(userId, queryLike, offset(page), PAGE_SIZE);
    }

    /**
     * 获取单个知识库详情。
     */
    public KnowledgeResponse getKnowledgeById(String userId, String knowledgeId) {
        return toResponse(requireKnowledge(userId, knowledgeId));
    }

    /**
     * 获取知识库文件列表。
     */
    public List<KnowledgeFileItemResponse> getKnowledgeFiles(String userId, String knowledgeId, Integer page) {
        requireKnowledge(userId, knowledgeId);
        return knowledgeFileRelRepository.findFilesByKnowledgeId(knowledgeId, offset(page), PAGE_SIZE);
    }

    /**
     * 获取当前用户可添加到指定知识库的已有文件。
     * 返回值只包含文件元数据，不返回 extracted_text，避免下拉列表接口暴露文件正文。
     */
    public List<FileItemResponse> getAttachableFiles(String userId, String knowledgeId) {
        requireKnowledge(userId, knowledgeId);
        return fileRecordRepository.findAttachableByUserIdExcludingKnowledge(userId, knowledgeId).stream()
                .map(this::toFileItemResponse)
                .toList();
    }

    /**
     * 获取知识库分块预览。
     */
    public List<KnowledgeChunkItemResponse> getKnowledgeChunks(
            String userId,
            String knowledgeId,
            Integer page,
            Integer pageSize
    ) {
        requireKnowledge(userId, knowledgeId);
        int safePage = page == null || page < 1 ? 1 : page;
        int safePageSize = pageSize == null || pageSize < 1 ? 20 : Math.min(pageSize, 100);
        return documentChunkService.previewKnowledgeChunks(knowledgeId, safePage, safePageSize).stream()
                .map(this::toChunkItemResponse)
                .toList();
    }

    /**
     * 构建知识库图谱。第一版以知识库、文件、chunk 三类节点为主，供前端 AntV G6 展示。
     */
    public KnowledgeGraphResponse getKnowledgeGraph(UserPrincipal principal, String knowledgeId, Integer chunkLimit) {
        KnowledgeBase knowledgeBase = requireKnowledgeForRead(principal, knowledgeId);
        // chunk_limit=0 表示只返回知识库和文件节点，避免大文档图谱一次性渲染过多 chunk。
        int safeChunkLimit = chunkLimit == null
                ? GRAPH_DEFAULT_CHUNK_LIMIT
                : Math.max(0, Math.min(chunkLimit, GRAPH_MAX_CHUNK_LIMIT));

        List<KnowledgeFileItemResponse> files = knowledgeFileRelRepository.findFilesByKnowledgeId(
                knowledgeId,
                0,
                GRAPH_FILE_LIMIT
        );
        List<RagDocumentChunk> chunks = safeChunkLimit <= 0
                ? List.of()
                : ragDocumentChunkRepository.findPreviewByKnowledgeId(
                        knowledgeId,
                        0,
                        safeChunkLimit
                );
        int totalChunkCount = files.stream()
                .map(KnowledgeFileItemResponse::getChunkCount)
                .filter(java.util.Objects::nonNull)
                .mapToInt(Integer::intValue)
                .sum();

        List<KnowledgeGraphNode> nodes = new ArrayList<>();
        List<KnowledgeGraphEdge> edges = new ArrayList<>();

        String knowledgeNodeId = "knowledge:" + knowledgeBase.getId();
        nodes.add(KnowledgeGraphNode.builder()
                .id(knowledgeNodeId)
                .type("knowledge")
                .label(knowledgeBase.getName())
                .data(mapOf(
                        "knowledge_id", knowledgeBase.getId(),
                        "description", knowledgeBase.getDescription(),
                        "file_count", files.size(),
                        "chunk_count", totalChunkCount,
                        "visible_chunk_count", chunks.size(),
                        "owner_user_id", knowledgeBase.getUserId()
                ))
                .build());

        for (KnowledgeFileItemResponse file : files) {
            String fileNodeId = "file:" + file.getFileId();
            nodes.add(KnowledgeGraphNode.builder()
                    .id(fileNodeId)
                    .type("file")
                    .label(StringUtils.hasText(file.getFilename()) ? file.getFilename() : file.getFileId())
                    .data(mapOf(
                            "knowledge_id", file.getKnowledgeId(),
                            "file_id", file.getFileId(),
                            "status", file.getStatus(),
                            "process_status", file.getProcessStatus(),
                            "content_type", file.getContentType(),
                            "size", file.getSize(),
                            "chunk_count", file.getChunkCount(),
                            "embedding_error", file.getEmbeddingError(),
                            "indexed_at", file.getIndexedAt()
                    ))
                    .build());
            edges.add(KnowledgeGraphEdge.builder()
                    .id(knowledgeNodeId + "->" + fileNodeId)
                    .source(knowledgeNodeId)
                    .target(fileNodeId)
                    .type("contains")
                    .label("contains")
                    .data(Map.of("relation", "knowledge_contains_file"))
                    .build());
        }

        for (RagDocumentChunk chunk : chunks) {
            String chunkNodeId = "chunk:" + chunk.getId();
            String fileNodeId = "file:" + chunk.getFileId();
            String contentText = chunk.getContentText();
            nodes.add(KnowledgeGraphNode.builder()
                    .id(chunkNodeId)
                    .type("chunk")
                    .label(buildGraphChunkLabel(contentText, chunk.getChunkNo()))
                    .data(mapOf(
                            "knowledge_id", chunk.getKnowledgeId(),
                            "file_id", chunk.getFileId(),
                            "chunk_id", chunk.getId(),
                            "chunk_no", chunk.getChunkNo(),
                            "node_label", "Chunk",
                            "embedding_ref", chunk.getEmbeddingRef(),
                            "content_preview", buildPreview(contentText),
                            "content_text", contentText,
                            "char_count", contentText == null ? 0 : contentText.length()
                    ))
                    .build());
            edges.add(KnowledgeGraphEdge.builder()
                    .id(fileNodeId + "->" + chunkNodeId)
                    .source(fileNodeId)
                    .target(chunkNodeId)
                    .type("contains")
                    .label("contains")
                    .data(Map.of("relation", "file_contains_chunk"))
                    .build());
        }

        Set<String> visibleNodeIds = new HashSet<>(nodes.stream().map(KnowledgeGraphNode::getId).toList());
        for (KnowledgeRelation relation : loadKnowledgeRelations(knowledgeId)) {
            if (!visibleNodeIds.contains(relation.getSourceNodeId()) || !visibleNodeIds.contains(relation.getTargetNodeId())) {
                continue;
            }
            Map<String, Object> relationData = mapOf(
                    "relation", relation.getRelationType(),
                    "relation_id", relation.getId(),
                    "relation_type", relation.getRelationType(),
                    "manual", true,
                    "description", relation.getDescription()
            );
            if (relation.getDataJson() != null) {
                relationData.putAll(relation.getDataJson());
            }
            edges.add(KnowledgeGraphEdge.builder()
                    .id("relation:" + relation.getId())
                    .source(relation.getSourceNodeId())
                    .target(relation.getTargetNodeId())
                    .type(relation.getRelationType())
                    .label(StringUtils.hasText(relation.getLabel()) ? relation.getLabel() : relation.getRelationType())
                    .data(relationData)
                    .build());
        }

        return KnowledgeGraphResponse.builder()
                .knowledgeId(knowledgeBase.getId())
                .nodes(nodes)
                .edges(edges)
                .build();
    }

    /**
     * 查询知识库人工关系，读取权限与图谱读取保持一致。
     */
    public List<KnowledgeRelationResponse> getKnowledgeRelations(UserPrincipal principal, String knowledgeId) {
        requireKnowledgeForRead(principal, knowledgeId);
        return loadKnowledgeRelations(knowledgeId).stream()
                .map(this::toRelationResponse)
                .toList();
    }

    /**
     * 创建人工关系。这里校验节点必须属于当前知识库图谱，避免产生悬空边。
     */
    public KnowledgeRelationResponse createKnowledgeRelation(
            UserPrincipal principal,
            String knowledgeId,
            KnowledgeRelationRequest request
    ) {
        requireKnowledgeForWrite(principal, knowledgeId);

        String sourceNodeId = request.getSourceNodeId().trim();
        String targetNodeId = request.getTargetNodeId().trim();
        if (sourceNodeId.equals(targetNodeId)) {
            throw new BusinessException("不能将节点关联到自身");
        }

        Set<String> validNodeIds = loadGraphNodeIds(knowledgeId);
        if (!validNodeIds.contains(sourceNodeId) || !validNodeIds.contains(targetNodeId)) {
            throw new BusinessException("关系节点不属于当前知识库图谱");
        }

        long now = Instant.now().toEpochMilli();
        KnowledgeRelation relation = KnowledgeRelation.builder()
                .id("kr_" + UUID.randomUUID().toString().replace("-", ""))
                .knowledgeId(knowledgeId)
                .sourceNodeId(sourceNodeId)
                .targetNodeId(targetNodeId)
                .relationType(normalizeRelationType(request.getRelationType()))
                .label(blankToNull(request.getLabel()))
                .description(blankToNull(request.getDescription()))
                .dataJson(request.getData() == null ? Collections.emptyMap() : request.getData())
                .createdAt(now)
                .updatedAt(now)
                .deleted(false)
                .build();

        knowledgeRelationRepository.ensureTable();
        knowledgeRelationRepository.insert(relation);
        return toRelationResponse(relation);
    }

    /**
     * 删除人工关系，仅删除关系本身，不影响知识库、文件或 chunk。
     */
    public KnowledgeOperationResponse deleteKnowledgeRelation(
            UserPrincipal principal,
            String knowledgeId,
            String relationId
    ) {
        requireKnowledgeForWrite(principal, knowledgeId);
        knowledgeRelationRepository.ensureTable();
        KnowledgeRelation relation = knowledgeRelationRepository.findByIdAndKnowledgeId(relationId, knowledgeId);
        if (relation == null) {
            throw new BusinessException("关系不存在");
        }
        knowledgeRelationRepository.softDeleteByIdAndKnowledgeId(relationId, knowledgeId, Instant.now().toEpochMilli());
        return KnowledgeOperationResponse.success();
    }

    /**
     * 更新知识库基础信息。
     */
    public KnowledgeResponse updateKnowledge(String userId, String knowledgeId, KnowledgeUpdateRequest request) {
        KnowledgeBase existing = requireKnowledge(userId, knowledgeId);
        existing.setName(request.getName().trim());
        existing.setDescription(blankToNull(request.getDescription()));
        existing.setDataJson(request.getData() == null ? Collections.emptyMap() : request.getData());
        existing.setAccessGrantsJson(request.getAccessGrants() == null ? Collections.emptyList() : request.getAccessGrants());
        existing.setUpdatedAt(Instant.now().toEpochMilli());
        knowledgeBaseRepository.updateByIdAndUserId(existing);
        return toResponse(existing);
    }

    /**
     * 更新知识库权限配置。
     */
    public KnowledgeResponse updateKnowledgeAccess(String userId, String knowledgeId, KnowledgeAccessUpdateRequest request) {
        KnowledgeBase existing = requireKnowledge(userId, knowledgeId);
        existing.setAccessGrantsJson(request.getAccessGrants() == null ? Collections.emptyList() : request.getAccessGrants());
        existing.setUpdatedAt(Instant.now().toEpochMilli());
        knowledgeBaseRepository.updateAccessByIdAndUserId(existing);
        return toResponse(existing);
    }

    /**
     * 向知识库添加文件，并立即建立最小可用切片索引。
     */
    public KnowledgeOperationResponse addFile(String userId, String knowledgeId, KnowledgeFileRequest request) {
        membershipService.assertUserCanUseKnowledge(userId);
        requireKnowledge(userId, knowledgeId);
        FileRecord fileRecord = requireOwnedFile(userId, request.getFileId());

        KnowledgeFileRel existingRel = knowledgeFileRelRepository.findByKnowledgeIdAndFileId(knowledgeId, request.getFileId());
        if (existingRel != null) {
            knowledgeFileRelRepository.updateStatusByKnowledgeIdAndFileId(
                    knowledgeId,
                    request.getFileId(),
                    "processing",
                    Instant.now().toEpochMilli()
            );
            documentChunkService.markFileProcessing(fileRecord, knowledgeId, "add_file");
            submitFileIndexTask(userId, knowledgeId, request.getFileId(), "add_file");
            return KnowledgeOperationResponse.success();
        }
        membershipService.assertUserCanAddKnowledgeFile(userId, request.getFileId());
        long now = Instant.now().toEpochMilli();
        knowledgeFileRelRepository.insert(KnowledgeFileRel.builder()
                .id("kfr_" + UUID.randomUUID().toString().replace("-", ""))
                .knowledgeId(knowledgeId)
                .fileId(request.getFileId())
                .status("processing")
                .createdAt(now)
                .updatedAt(now)
                .build());
        documentChunkService.markFileProcessing(fileRecord, knowledgeId, "add_file");
        submitFileIndexTask(userId, knowledgeId, request.getFileId(), "add_file");
        return KnowledgeOperationResponse.success();
    }

    /**
     * 更新知识库文件关系，并重新建立索引。
     */
    public KnowledgeOperationResponse updateFile(String userId, String knowledgeId, KnowledgeFileRequest request) {
        membershipService.assertUserCanUseKnowledge(userId);
        requireKnowledge(userId, knowledgeId);
        FileRecord fileRecord = requireOwnedFile(userId, request.getFileId());

        KnowledgeFileRel existingRel = knowledgeFileRelRepository.findByKnowledgeIdAndFileId(knowledgeId, request.getFileId());
        if (existingRel == null) {
            throw new BusinessException("知识库中不存在该文件");
        }

        knowledgeFileRelRepository.updateStatusByKnowledgeIdAndFileId(
                knowledgeId,
                request.getFileId(),
                "processing",
                Instant.now().toEpochMilli()
        );
        documentChunkService.markFileProcessing(fileRecord, knowledgeId, "update_file");
        submitFileIndexTask(userId, knowledgeId, request.getFileId(), "update_file");
        return KnowledgeOperationResponse.success();
    }

    /**
     * 从知识库移除文件。
     */
    public KnowledgeOperationResponse removeFile(String userId, String knowledgeId, KnowledgeFileRequest request) {
        requireKnowledge(userId, knowledgeId);
        FileRecord fileRecord = requireOwnedFile(userId, request.getFileId());
        KnowledgeFileRel existingRel = knowledgeFileRelRepository.findByKnowledgeIdAndFileId(knowledgeId, request.getFileId());
        if (existingRel == null) {
            throw new BusinessException("知识库中不存在该文件");
        }
        documentChunkService.deleteFileChunks(knowledgeId, fileRecord);
        knowledgeFileRelRepository.deleteByKnowledgeIdAndFileId(knowledgeId, request.getFileId());
        return KnowledgeOperationResponse.success();
    }

    /**
     * 重置知识库索引。
     */
    public KnowledgeOperationResponse resetKnowledge(String userId, String knowledgeId) {
        requireKnowledge(userId, knowledgeId);
        List<FileRecord> fileRecords = loadKnowledgeFiles(userId, knowledgeId);
        documentChunkService.resetKnowledge(knowledgeId, fileRecords);
        for (FileRecord fileRecord : fileRecords) {
            knowledgeFileRelRepository.updateStatusByKnowledgeIdAndFileId(
                    knowledgeId,
                    fileRecord.getId(),
                    "parsed",
                    Instant.now().toEpochMilli()
            );
        }
        return KnowledgeOperationResponse.success();
    }

    /**
     * 重建知识库索引。
     */
    public KnowledgeOperationResponse reindexKnowledge(String userId, String knowledgeId) {
        requireKnowledge(userId, knowledgeId);
        List<FileRecord> fileRecords = loadKnowledgeFiles(userId, knowledgeId);
        documentChunkService.resetKnowledge(knowledgeId, fileRecords);
        for (FileRecord fileRecord : fileRecords) {
            documentChunkService.markFileProcessing(fileRecord, knowledgeId, "reindex");
            knowledgeFileRelRepository.updateStatusByKnowledgeIdAndFileId(
                    knowledgeId,
                    fileRecord.getId(),
                    "processing",
                    Instant.now().toEpochMilli()
            );
        }
        submitKnowledgeReindexTask(userId, knowledgeId, fileRecords.stream().map(FileRecord::getId).toList());
        return KnowledgeOperationResponse.success();
    }

    /**
     * 删除知识库，并清理该知识库关联的切片、向量和文件关系。
     */
    public KnowledgeOperationResponse deleteKnowledge(String userId, String knowledgeId) {
        requireKnowledge(userId, knowledgeId);
        List<FileRecord> fileRecords = loadKnowledgeFiles(userId, knowledgeId);
        documentChunkService.resetKnowledge(knowledgeId, fileRecords);
        knowledgeFileRelRepository.deleteByKnowledgeId(knowledgeId);
        knowledgeRelationRepository.ensureTable();
        knowledgeRelationRepository.softDeleteByKnowledgeId(knowledgeId, Instant.now().toEpochMilli());
        knowledgeBaseRepository.softDeleteByIdAndUserId(knowledgeId, userId, Instant.now().toEpochMilli());
        return KnowledgeOperationResponse.success();
    }

    private KnowledgeBase requireKnowledge(String userId, String knowledgeId) {
        KnowledgeBase knowledgeBase = knowledgeBaseRepository.findByIdAndUserId(knowledgeId, userId);
        if (knowledgeBase == null) {
            throw new BusinessException("知识库不存在");
        }
        return knowledgeBase;
    }

    private KnowledgeBase requireKnowledgeForRead(UserPrincipal principal, String knowledgeId) {
        KnowledgeBase knowledgeBase = knowledgeBaseRepository.findById(knowledgeId);
        if (knowledgeBase == null) {
            throw new BusinessException("知识库不存在");
        }
        authorizationService.requireResourcePermission(
                principal,
                knowledgeBase.getUserId(),
                knowledgeBase.getAccessGrantsJson(),
                "read"
        );
        return knowledgeBase;
    }

    private KnowledgeBase requireKnowledgeForWrite(UserPrincipal principal, String knowledgeId) {
        KnowledgeBase knowledgeBase = knowledgeBaseRepository.findById(knowledgeId);
        if (knowledgeBase == null) {
            throw new BusinessException("知识库不存在");
        }
        authorizationService.requireResourcePermission(
                principal,
                knowledgeBase.getUserId(),
                knowledgeBase.getAccessGrantsJson(),
                "write"
        );
        return knowledgeBase;
    }

    private FileRecord requireOwnedFile(String userId, String fileId) {
        FileRecord fileRecord = fileRecordRepository.findByIdAndUserId(fileId, userId);
        if (fileRecord == null) {
            throw new BusinessException("文件不存在");
        }
        return fileRecord;
    }

    private FileItemResponse toFileItemResponse(FileRecord fileRecord) {
        return FileItemResponse.builder()
                .id(fileRecord.getId())
                .filename(fileRecord.getFilename())
                .contentType(fileRecord.getContentType())
                .size(fileRecord.getSize())
                .status(fileRecord.getProcessStatus())
                .metadata(fileRecord.getMetadataJson())
                .createdAt(fileRecord.getCreatedAt())
                .updatedAt(fileRecord.getUpdatedAt())
                .build();
    }

    private KnowledgeResponse toResponse(KnowledgeBase knowledgeBase) {
        return KnowledgeResponse.builder()
                .id(knowledgeBase.getId())
                .name(knowledgeBase.getName())
                .description(knowledgeBase.getDescription())
                .accessGrants(knowledgeBase.getAccessGrantsJson())
                .data(knowledgeBase.getDataJson())
                .createdAt(knowledgeBase.getCreatedAt())
                .updatedAt(knowledgeBase.getUpdatedAt())
                .build();
    }

    private int offset(Integer page) {
        int pageNumber = page == null || page < 1 ? 1 : page;
        return (pageNumber - 1) * PAGE_SIZE;
    }

    private String blankToNull(String value) {
        return StringUtils.hasText(value) ? value.trim() : null;
    }

    private List<FileRecord> loadKnowledgeFiles(String userId, String knowledgeId) {
        return knowledgeFileRelRepository.findFilesByKnowledgeId(knowledgeId, 0, 1000).stream()
                .map(item -> requireOwnedFile(userId, item.getFileId()))
                .toList();
    }

    private String resolveKnowledgeFileStatus(FileRecord fileRecord, int chunkCount) {
        String processStatus = fileRecord.getProcessStatus();
        if (StringUtils.hasText(processStatus)) {
            return processStatus.trim();
        }
        return chunkCount > 0 ? "indexed" : "parsed";
    }

    /**
     * 提交单文件后台索引任务。任务内重新读取文件记录，避免使用 HTTP 请求线程中的旧状态快照。
     */
    private void submitFileIndexTask(String userId, String knowledgeId, String fileId, String operation) {
        applicationTaskExecutor.execute(() -> runFileIndexTask(userId, knowledgeId, fileId, operation));
    }

    /**
     * 重建索引按文件串行执行，避免同一个知识库内多个大文件同时打满 embedding 服务。
     */
    private void submitKnowledgeReindexTask(String userId, String knowledgeId, List<String> fileIds) {
        applicationTaskExecutor.execute(() -> {
            for (String fileId : fileIds) {
                runFileIndexTask(userId, knowledgeId, fileId, "reindex");
            }
        });
    }

    private void runFileIndexTask(String userId, String knowledgeId, String fileId, String operation) {
        try {
            FileRecord fileRecord = fileRecordRepository.findByIdAndUserId(fileId, userId);
            if (fileRecord == null) {
                return;
            }
            int chunkCount = documentChunkService.indexFile(knowledgeId, fileRecord);
            knowledgeFileRelRepository.updateStatusByKnowledgeIdAndFileId(
                    knowledgeId,
                    fileId,
                    resolveKnowledgeFileStatus(fileRecord, chunkCount),
                    Instant.now().toEpochMilli()
            );
        } catch (Exception exception) {
            log.warn("知识库后台索引任务失败: knowledgeId={}, fileId={}, operation={}, message={}",
                    knowledgeId,
                    fileId,
                    operation,
                    exception.getMessage());
            knowledgeFileRelRepository.updateStatusByKnowledgeIdAndFileId(
                    knowledgeId,
                    fileId,
                    "embedding_failed",
                    Instant.now().toEpochMilli()
            );
        }
    }

    private int intValue(Object value) {
        if (value instanceof Number number) {
            return number.intValue();
        }
        try {
            return value == null ? 0 : Integer.parseInt(String.valueOf(value));
        } catch (NumberFormatException exception) {
            return 0;
        }
    }

    private KnowledgeChunkItemResponse toChunkItemResponse(RagDocumentChunk chunk) {
        String filename = chunk.getMetaJson() == null ? null : stringValue(chunk.getMetaJson().get("filename"));
        String contentText = chunk.getContentText();
        return KnowledgeChunkItemResponse.builder()
                .chunkId(chunk.getId())
                .knowledgeId(chunk.getKnowledgeId())
                .fileId(chunk.getFileId())
                .filename(filename)
                .chunkNo(chunk.getChunkNo())
                .embeddingRef(chunk.getEmbeddingRef())
                .charCount(contentText == null ? 0 : contentText.length())
                .contentPreview(buildPreview(contentText))
                .contentText(contentText)
                .build();
    }

    private List<KnowledgeRelation> loadKnowledgeRelations(String knowledgeId) {
        knowledgeRelationRepository.ensureTable();
        return knowledgeRelationRepository.findByKnowledgeId(knowledgeId);
    }

    private Set<String> loadGraphNodeIds(String knowledgeId) {
        Set<String> nodeIds = new HashSet<>();
        nodeIds.add("knowledge:" + knowledgeId);
        knowledgeFileRelRepository.findFilesByKnowledgeId(knowledgeId, 0, GRAPH_FILE_LIMIT)
                .forEach(file -> nodeIds.add("file:" + file.getFileId()));
        ragDocumentChunkRepository.findPreviewByKnowledgeId(knowledgeId, 0, GRAPH_MAX_CHUNK_LIMIT)
                .forEach(chunk -> nodeIds.add("chunk:" + chunk.getId()));
        return nodeIds;
    }

    private KnowledgeRelationResponse toRelationResponse(KnowledgeRelation relation) {
        return KnowledgeRelationResponse.builder()
                .id(relation.getId())
                .knowledgeId(relation.getKnowledgeId())
                .sourceNodeId(relation.getSourceNodeId())
                .targetNodeId(relation.getTargetNodeId())
                .relationType(relation.getRelationType())
                .label(relation.getLabel())
                .description(relation.getDescription())
                .data(relation.getDataJson())
                .createdAt(relation.getCreatedAt())
                .updatedAt(relation.getUpdatedAt())
                .build();
    }

    private String normalizeRelationType(String relationType) {
        String normalized = StringUtils.hasText(relationType) ? relationType.trim() : "related";
        if (Set.of("related", "references", "depends_on", "similar", "supplements", "conflicts").contains(normalized)) {
            return normalized;
        }
        throw new BusinessException("关系类型不支持");
    }

    private String buildPreview(String contentText) {
        if (!StringUtils.hasText(contentText)) {
            return "";
        }
        String normalized = contentText.replaceAll("\\s+", " ").trim();
        return normalized.length() <= 160 ? normalized : normalized.substring(0, 160) + "...";
    }

    private String buildGraphChunkLabel(String contentText, Integer chunkNo) {
        if (!StringUtils.hasText(contentText)) {
            return "片段 #" + chunkNo;
        }
        String normalized = contentText.replaceAll("\\s+", " ").trim();
        return normalized.length() <= 22 ? normalized : normalized.substring(0, 22) + "...";
    }

    private String stringValue(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    private Map<String, Object> mapOf(Object... pairs) {
        Map<String, Object> result = new LinkedHashMap<>();
        for (int index = 0; index + 1 < pairs.length; index += 2) {
            Object key = pairs[index];
            if (key != null) {
                result.put(String.valueOf(key), pairs[index + 1]);
            }
        }
        return result;
    }
}
