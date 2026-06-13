package com.mygpt.javabackend.rag.service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import com.mygpt.javabackend.common.exception.BusinessException;
import com.mygpt.javabackend.rag.dto.RagRuntimeConfig;
import com.mygpt.javabackend.rag.dto.RetrievalDebugQueryRequest;
import com.mygpt.javabackend.rag.dto.RetrievalDebugQueryResponse;
import com.mygpt.javabackend.rag.dto.RetrievalQueryCollectionRequest;
import com.mygpt.javabackend.rag.dto.RetrievalQueryDocRequest;
import com.mygpt.javabackend.rag.dto.RetrievalQueryResultItemResponse;
import com.mygpt.javabackend.rag.entity.RagDocumentChunk;
import com.mygpt.javabackend.rag.repository.RagDocumentChunkRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/**
 * 负责基于 Qdrant 的向量检索。
 */
@Service
@Slf4j
public class RetrievalService {

    private static final Pattern TOKEN_SPLIT_PATTERN = Pattern.compile("[\\s\\p{Punct}，。！？；：、（）【】《》“”‘’]+");
    private static final double BM25_K1 = 1.2D;
    private static final double BM25_B = 0.75D;
    private static final int STRUCTURAL_WINDOW_FETCH_LIMIT = 40;
    private static final int STRUCTURAL_WINDOW_CHUNK_LIMIT = 12;
    private static final int STRUCTURAL_WINDOW_CHAR_BUDGET = 9000;
    private static final int NEIGHBOR_WINDOW_RADIUS = 2;

    private final RetrievalConfigService retrievalConfigService;
    private final PythonAiGatewayRagClient pythonAiGatewayRagClient;
    private final RagDocumentChunkRepository ragDocumentChunkRepository;
    private final RagSparseIndexService ragSparseIndexService;

    @Autowired
    public RetrievalService(
            RetrievalConfigService retrievalConfigService,
            PythonAiGatewayRagClient pythonAiGatewayRagClient,
            RagDocumentChunkRepository ragDocumentChunkRepository,
            RagSparseIndexService ragSparseIndexService
    ) {
        this.retrievalConfigService = retrievalConfigService;
        this.pythonAiGatewayRagClient = pythonAiGatewayRagClient;
        this.ragDocumentChunkRepository = ragDocumentChunkRepository;
        this.ragSparseIndexService = ragSparseIndexService;
    }

    public RetrievalService(
            RetrievalConfigService retrievalConfigService,
            PythonAiGatewayRagClient pythonAiGatewayRagClient
    ) {
        this(retrievalConfigService, pythonAiGatewayRagClient, null, null);
    }

    public RetrievalService(
            RetrievalConfigService retrievalConfigService,
            PythonAiGatewayRagClient pythonAiGatewayRagClient,
            RagDocumentChunkRepository ragDocumentChunkRepository
    ) {
        this(retrievalConfigService, pythonAiGatewayRagClient, ragDocumentChunkRepository, null);
    }

    public List<RetrievalQueryResultItemResponse> queryDoc(String userId, RetrievalQueryDocRequest request) {
        int limit = resolveLimit(request.getK());
        return queryKnowledgeIds(userId, List.of(request.getCollectionName()), request.getQuery(), limit);
    }

    public List<RetrievalQueryResultItemResponse> queryCollection(String userId, RetrievalQueryCollectionRequest request) {
        int limit = resolveLimit(request.getK());
        List<String> knowledgeIds = new ArrayList<>();
        for (String item : request.getCollectionNames().split(",")) {
            if (StringUtils.hasText(item)) {
                knowledgeIds.add(item.trim());
            }
        }
        if (knowledgeIds.isEmpty()) {
            throw new BusinessException("collection_names不能为空");
        }
        return queryKnowledgeIds(userId, knowledgeIds, request.getQuery(), limit);
    }

    public List<RetrievalQueryResultItemResponse> queryKnowledgeContext(
            List<String> knowledgeIds,
            String query,
            Integer k
    ) {
        return queryKnowledgeIds("chat_context", knowledgeIds, query, resolveKnowledgeContextLimit(k));
    }

    public RetrievalDebugQueryResponse debugQuery(String userId, RetrievalDebugQueryRequest request) {
        List<RetrievalQueryResultItemResponse> items = queryKnowledgeIds(
                userId,
                List.of(request.getKnowledgeId().trim()),
                request.getQuery(),
                resolveLimit(request.getK())
        );
        return RetrievalDebugQueryResponse.builder()
                .knowledgeId(request.getKnowledgeId().trim())
                .query(request.getQuery().trim())
                .requestedK(request.getK())
                .resultCount(items.size())
                .items(items)
                .build();
    }

    private List<RetrievalQueryResultItemResponse> queryKnowledgeIds(
            String userId,
            List<String> knowledgeIds,
            String query,
            int limit
    ) {
        if (!StringUtils.hasText(query)) {
            throw new BusinessException("query不能为空");
        }

        RagRuntimeConfig runtimeConfig = retrievalConfigService.getRuntimeConfig();
        double scoreThreshold = runtimeConfig.getScoreThreshold() == null ? 0.0D : runtimeConfig.getScoreThreshold();
        String trimmedQuery = query.trim();
        List<RetrievalQueryResultItemResponse> vectorItems = List.of();
        try {
            vectorItems = pythonAiGatewayRagClient.query(
                    userId,
                    trimmedQuery,
                    knowledgeIds,
                    List.of(),
                    limit,
                    scoreThreshold,
                    runtimeConfig
            );
        } catch (Exception exception) {
            log.warn("Python 向量检索失败，尝试本地 chunk 词法兜底: knowledgeIds={}, message={}", knowledgeIds, exception.getMessage());
        }
        List<RetrievalQueryResultItemResponse> lexicalItems = fallbackSparseIndexSearch(knowledgeIds, trimmedQuery, limit);
        if (lexicalItems.isEmpty()) {
            lexicalItems = fallbackLocalChunkSearch(knowledgeIds, trimmedQuery, limit);
        }
        return expandAdjacentChunkWindows(mergeHybridCandidates(vectorItems, lexicalItems, limit));
    }

    private int resolveLimit(Integer requestedK) {
        if (requestedK != null && requestedK > 0) {
            return Math.min(requestedK, 20);
        }
        Integer configuredTopK = retrievalConfigService.getRuntimeConfig().getTopK();
        return Math.min(configuredTopK == null ? 4 : configuredTopK, 20);
    }

    private int resolveKnowledgeContextLimit(Integer requestedK) {
        if (requestedK != null && requestedK > 0) {
            return Math.min(requestedK, 200);
        }
        Integer candidatePoolSize = retrievalConfigService.getRuntimeConfig().getCandidatePoolSize();
        return Math.min(candidatePoolSize == null ? 30 : candidatePoolSize, 200);
    }

    private List<RetrievalQueryResultItemResponse> mergeHybridCandidates(
            List<RetrievalQueryResultItemResponse> vectorItems,
            List<RetrievalQueryResultItemResponse> lexicalItems,
            int limit
    ) {
        Map<String, RetrievalQueryResultItemResponse> merged = new java.util.LinkedHashMap<>();
        int safeLimit = Math.max(1, limit);
        List<RetrievalQueryResultItemResponse> safeVectorItems = vectorItems == null ? List.of() : vectorItems;
        List<RetrievalQueryResultItemResponse> safeLexicalItems = lexicalItems == null ? List.of() : lexicalItems;
        int lexicalQuota = safeLexicalItems.isEmpty() ? 0 : Math.min(safeLexicalItems.size(), Math.max(4, safeLimit / 2));
        int vectorQuota = Math.max(0, safeLimit - lexicalQuota);

        for (RetrievalQueryResultItemResponse item : safeVectorItems.stream().limit(vectorQuota).toList()) {
            if (item == null || !StringUtils.hasText(item.getContent())) {
                continue;
            }
            merged.put(candidateKey(item), item);
        }
        for (RetrievalQueryResultItemResponse item : safeLexicalItems.stream().limit(lexicalQuota).toList()) {
            if (item == null || !StringUtils.hasText(item.getContent())) {
                continue;
            }
            merged.putIfAbsent(candidateKey(item), item);
        }
        for (RetrievalQueryResultItemResponse item : safeVectorItems) {
            if (merged.size() >= safeLimit) {
                break;
            }
            if (item == null || !StringUtils.hasText(item.getContent())) {
                continue;
            }
            merged.putIfAbsent(candidateKey(item), item);
        }
        for (RetrievalQueryResultItemResponse item : safeLexicalItems) {
            if (merged.size() >= safeLimit) {
                break;
            }
            if (item == null || !StringUtils.hasText(item.getContent())) {
                continue;
            }
            merged.putIfAbsent(candidateKey(item), item);
        }
        return merged.values().stream()
                .limit(safeLimit)
                .toList();
    }

    private String candidateKey(RetrievalQueryResultItemResponse item) {
        Map<String, Object> metadata = item.getMetadata() == null ? Map.of() : item.getMetadata();
        String embeddingRef = stringValue(metadata.get("embedding_ref"));
        if (StringUtils.hasText(embeddingRef)) {
            return "embedding:" + embeddingRef;
        }
        return "chunk:"
                + stringValue(metadata.get("knowledge_id"))
                + ":"
                + stringValue(metadata.get("file_id"))
                + ":"
                + stringValue(metadata.get("chunk_no"));
    }

    private List<RetrievalQueryResultItemResponse> fallbackLocalChunkSearch(
            List<String> knowledgeIds,
            String query,
            int limit
    ) {
        if (ragDocumentChunkRepository == null || knowledgeIds == null || knowledgeIds.isEmpty()) {
            return List.of();
        }
        List<String> normalizedKnowledgeIds = knowledgeIds.stream()
                .filter(StringUtils::hasText)
                .map(String::trim)
                .distinct()
                .toList();
        if (normalizedKnowledgeIds.isEmpty()) {
            return List.of();
        }

        List<RagDocumentChunk> chunks = ragDocumentChunkRepository.findByKnowledgeIds(
                normalizedKnowledgeIds,
                Math.min(Math.max(limit * 100, 1000), 5000)
        );
        if (chunks == null || chunks.isEmpty()) {
            return List.of();
        }

        Set<String> queryTerms = queryTerms(query);
        return scoreChunksWithBm25(chunks, query, queryTerms).stream()
                .filter(item -> item.score() > 0D)
                .sorted(Comparator
                        .comparingDouble(ScoredChunk::score)
                        .reversed()
                        .thenComparing(item -> item.chunk().getKnowledgeId())
                        .thenComparing(item -> item.chunk().getFileId())
                        .thenComparing(item -> item.chunk().getChunkNo() == null ? 0 : item.chunk().getChunkNo()))
                .limit(Math.max(1, limit))
                .map(this::toFallbackResult)
                .toList();
    }

    private List<RetrievalQueryResultItemResponse> fallbackSparseIndexSearch(
            List<String> knowledgeIds,
            String query,
            int limit
    ) {
        if (ragSparseIndexService == null) {
            return List.of();
        }
        try {
            return ragSparseIndexService.search(knowledgeIds, query, limit);
        } catch (Exception exception) {
            log.warn("本地 sparse 倒排索引检索失败，降级为 chunk 实时 BM25: knowledgeIds={}, message={}", knowledgeIds, exception.getMessage());
            return List.of();
        }
    }

    private RetrievalQueryResultItemResponse toFallbackResult(ScoredChunk item) {
        RagDocumentChunk chunk = item.chunk();
        Map<String, Object> metadata = new java.util.LinkedHashMap<>();
        if (chunk.getMetaJson() != null) {
            metadata.putAll(chunk.getMetaJson());
        }
        metadata.put("knowledge_id", chunk.getKnowledgeId());
        metadata.put("file_id", chunk.getFileId());
        metadata.put("filename", filename(chunk));
        metadata.put("chunk_no", chunk.getChunkNo() == null ? 0 : chunk.getChunkNo());
        metadata.put("embedding_ref", chunk.getEmbeddingRef() == null ? "" : chunk.getEmbeddingRef());
        metadata.put("retriever_provider", "java_local_chunk_bm25_sparse");
        metadata.put("sparse_score", item.score());
        metadata.put("sparse_algorithm", "bm25_k1_1.2_b_0.75");
        return RetrievalQueryResultItemResponse.builder()
                .content(chunk.getContentText())
                .score(item.score())
                .metadata(metadata)
                .build();
    }

    private List<RetrievalQueryResultItemResponse> expandAdjacentChunkWindows(
            List<RetrievalQueryResultItemResponse> items
    ) {
        if (ragDocumentChunkRepository == null || items == null || items.isEmpty()) {
            return items == null ? List.of() : items;
        }
        return items.stream()
                .map(this::expandAdjacentChunkWindow)
                .toList();
    }

    private RetrievalQueryResultItemResponse expandAdjacentChunkWindow(RetrievalQueryResultItemResponse item) {
        Map<String, Object> metadata = item.getMetadata() == null ? Map.of() : item.getMetadata();
        String knowledgeId = stringValue(metadata.get("knowledge_id"));
        String fileId = stringValue(metadata.get("file_id"));
        Integer chunkNo = intValue(metadata.get("chunk_no"));
        if (!StringUtils.hasText(knowledgeId) || !StringUtils.hasText(fileId) || chunkNo == null) {
            return item;
        }

        RetrievalQueryResultItemResponse structuralWindow = expandStructuralChunkWindow(item, metadata, knowledgeId, fileId, chunkNo);
        if (structuralWindow != item) {
            return structuralWindow;
        }

        List<RagDocumentChunk> window = ragDocumentChunkRepository.findWindowByKnowledgeIdAndFileId(
                knowledgeId,
                fileId,
                Math.max(0, chunkNo - NEIGHBOR_WINDOW_RADIUS),
                chunkNo + NEIGHBOR_WINDOW_RADIUS
        );
        if (window == null || window.size() <= 1) {
            return item;
        }

        return buildExpandedWindowResult(item, metadata, chunkNo, window, "neighbor_window");
    }

    private RetrievalQueryResultItemResponse expandStructuralChunkWindow(
            RetrievalQueryResultItemResponse item,
            Map<String, Object> metadata,
            String knowledgeId,
            String fileId,
            int chunkNo
    ) {
        String parentId = stringValue(metadata.get("parent_id"));
        if (!StringUtils.hasText(parentId)) {
            return item;
        }
        List<RagDocumentChunk> parentWindow = ragDocumentChunkRepository.findByKnowledgeIdAndFileIdAndParentId(
                knowledgeId,
                fileId,
                parentId,
                STRUCTURAL_WINDOW_FETCH_LIMIT
        );
        if (parentWindow == null || parentWindow.size() <= 1) {
            return item;
        }
        return buildExpandedWindowResult(item, metadata, chunkNo, parentWindow, "parent_section");
    }

    private RetrievalQueryResultItemResponse buildExpandedWindowResult(
            RetrievalQueryResultItemResponse item,
            Map<String, Object> metadata,
            int chunkNo,
            List<RagDocumentChunk> rawWindow,
            String strategy
    ) {
        List<RagDocumentChunk> window = trimWindow(rawWindow, chunkNo);
        if (window.size() <= 1) {
            return item;
        }
        String content = window.stream()
                .map(RagDocumentChunk::getContentText)
                .filter(StringUtils::hasText)
                .map(String::trim)
                .distinct()
                .collect(java.util.stream.Collectors.joining("\n\n"));
        if (!StringUtils.hasText(content)) {
            return item;
        }

        Map<String, Object> nextMetadata = new java.util.LinkedHashMap<>(metadata);
        int chunkStart = window.stream()
                .map(RagDocumentChunk::getChunkNo)
                .filter(value -> value != null)
                .min(Integer::compareTo)
                .orElse(chunkNo);
        int chunkEnd = window.stream()
                .map(RagDocumentChunk::getChunkNo)
                .filter(value -> value != null)
                .max(Integer::compareTo)
                .orElse(chunkNo);
        nextMetadata.put("chunk_start", chunkStart);
        nextMetadata.put("chunk_end", chunkEnd);
        nextMetadata.put("window_expanded", true);
        nextMetadata.put("window_expanded_items", window.size());
        nextMetadata.put("window_expansion_strategy", strategy);
        nextMetadata.put("window_truncated", rawWindow.size() > window.size());
        nextMetadata.put("retriever_provider", stringValue(metadata.get("retriever_provider")));
        return RetrievalQueryResultItemResponse.builder()
                .content(content)
                .score(item.getScore())
                .metadata(nextMetadata)
                .build();
    }

    private List<RagDocumentChunk> trimWindow(List<RagDocumentChunk> rawWindow, int chunkNo) {
        if (rawWindow == null || rawWindow.isEmpty()) {
            return List.of();
        }
        List<RagDocumentChunk> ordered = rawWindow.stream()
                .filter(chunk -> chunk != null && StringUtils.hasText(chunk.getContentText()))
                .sorted(Comparator.comparing(chunk -> chunk.getChunkNo() == null ? 0 : chunk.getChunkNo()))
                .toList();
        if (ordered.isEmpty()) {
            return List.of();
        }
        int hitIndex = 0;
        for (int index = 0; index < ordered.size(); index += 1) {
            if ((ordered.get(index).getChunkNo() == null ? 0 : ordered.get(index).getChunkNo()) == chunkNo) {
                hitIndex = index;
                break;
            }
        }
        int startIndex = Math.max(0, hitIndex - STRUCTURAL_WINDOW_CHUNK_LIMIT / 2);
        int endIndex = Math.min(ordered.size(), startIndex + STRUCTURAL_WINDOW_CHUNK_LIMIT);
        startIndex = Math.max(0, endIndex - STRUCTURAL_WINDOW_CHUNK_LIMIT);

        List<RagDocumentChunk> selected = new ArrayList<>();
        int totalChars = 0;
        for (RagDocumentChunk chunk : ordered.subList(startIndex, endIndex)) {
            int chunkChars = chunk.getContentText().trim().length();
            if (!selected.isEmpty() && totalChars + chunkChars > STRUCTURAL_WINDOW_CHAR_BUDGET) {
                break;
            }
            selected.add(chunk);
            totalChars += chunkChars;
        }
        return selected;
    }

    private String filename(RagDocumentChunk chunk) {
        Object value = chunk.getMetaJson() == null ? null : chunk.getMetaJson().get("filename");
        return value == null ? "" : String.valueOf(value);
    }

    private String stringValue(Object value) {
        return value == null ? "" : String.valueOf(value).trim();
    }

    private Integer intValue(Object value) {
        if (value instanceof Number number) {
            return number.intValue();
        }
        try {
            return value == null ? null : Integer.parseInt(String.valueOf(value).trim());
        } catch (NumberFormatException exception) {
            return null;
        }
    }

    private List<ScoredChunk> scoreChunksWithBm25(List<RagDocumentChunk> chunks, String query, Set<String> queryTerms) {
        if (queryTerms.isEmpty()) {
            return List.of();
        }
        List<ChunkTermStats> stats = new ArrayList<>();
        Map<String, Integer> documentFrequency = new java.util.HashMap<>();
        int totalLength = 0;

        for (RagDocumentChunk chunk : chunks) {
            Map<String, Integer> termFrequency = termFrequency(chunk.getContentText(), queryTerms);
            int documentLength = Math.max(1, contentTerms(chunk.getContentText()).size());
            totalLength += documentLength;
            for (String term : termFrequency.keySet()) {
                documentFrequency.merge(term, 1, Integer::sum);
            }
            stats.add(new ChunkTermStats(chunk, termFrequency, documentLength));
        }

        int documentCount = Math.max(1, stats.size());
        double averageDocumentLength = Math.max(1D, totalLength / (double) documentCount);
        String normalizedQuery = query == null ? "" : query.toLowerCase(Locale.ROOT).trim();
        List<ScoredChunk> scored = new ArrayList<>();
        for (ChunkTermStats item : stats) {
            double score = 0D;
            for (String term : queryTerms) {
                int termFrequency = item.termFrequency().getOrDefault(term, 0);
                if (termFrequency <= 0) {
                    continue;
                }
                int df = documentFrequency.getOrDefault(term, 0);
                double idf = Math.log(1D + (documentCount - df + 0.5D) / (df + 0.5D));
                double denominator = termFrequency + BM25_K1 * (1D - BM25_B + BM25_B * item.documentLength() / averageDocumentLength);
                score += idf * ((termFrequency * (BM25_K1 + 1D)) / denominator);
            }
            if (StringUtils.hasText(normalizedQuery) && stringValue(item.chunk().getContentText()).toLowerCase(Locale.ROOT).contains(normalizedQuery)) {
                score += 2D;
            }
            score *= structuralContentWeight(item.chunk());
            scored.add(new ScoredChunk(item.chunk(), score));
        }
        return scored;
    }

    private double structuralContentWeight(RagDocumentChunk chunk) {
        Map<String, Object> metadata = chunk.getMetaJson() == null ? Map.of() : chunk.getMetaJson();
        String contentType = stringValue(metadata.get("content_type")).toLowerCase(Locale.ROOT);
        if ("toc".equals(contentType)) {
            return 0.45D;
        }
        if ("heading".equals(contentType)) {
            return 0.7D;
        }
        if ("table".equals(contentType)) {
            return 1.05D;
        }
        return structuralContentWeight(chunk.getContentText());
    }

    private double structuralContentWeight(String content) {
        String normalized = stringValue(content);
        if (!StringUtils.hasText(normalized)) {
            return 1D;
        }
        boolean looksLikeToc = normalized.contains("目录")
                || normalized.matches("(?s).*\\d+\\.\\d+\\s+[^\\n]{2,40}\\s+\\d{2,3}.*");
        if (looksLikeToc) {
            return 0.55D;
        }
        String[] lines = normalized.split("\\R+");
        int meaningfulLines = 0;
        int shortListLines = 0;
        for (String line : lines) {
            String text = line.trim();
            if (!StringUtils.hasText(text)) {
                continue;
            }
            meaningfulLines += 1;
            boolean hasSentencePunctuation = text.contains("。") || text.contains(".") || text.contains("；") || text.contains(";");
            boolean listLike = text.length() <= 32 && !hasSentencePunctuation;
            if (listLike) {
                shortListLines += 1;
            }
        }
        if (meaningfulLines >= 8 && shortListLines >= meaningfulLines * 0.75D) {
            return 0.75D;
        }
        return 1D;
    }

    private Map<String, Integer> termFrequency(String content, Set<String> queryTerms) {
        Map<String, Integer> termFrequency = new java.util.HashMap<>();
        for (String term : contentTerms(content)) {
            if (queryTerms.contains(term)) {
                termFrequency.merge(term, 1, Integer::sum);
            }
        }
        return termFrequency;
    }

    private List<String> contentTerms(String content) {
        if (!StringUtils.hasText(content)) {
            return List.of();
        }
        List<String> terms = new ArrayList<>();
        String normalized = content.toLowerCase(Locale.ROOT);
        for (String token : TOKEN_SPLIT_PATTERN.split(normalized)) {
            if (StringUtils.hasText(token)) {
                terms.add(token.trim());
            }
        }
        for (int index = 0; index + 2 <= normalized.length(); index++) {
            String gram = normalized.substring(index, index + 2).trim();
            if (StringUtils.hasText(gram) && !TOKEN_SPLIT_PATTERN.matcher(gram).matches()) {
                terms.add(gram);
            }
        }
        return terms;
    }

    private Set<String> queryTerms(String query) {
        LinkedHashSet<String> terms = new LinkedHashSet<>();
        String normalized = query == null ? "" : query.toLowerCase(Locale.ROOT);
        for (String token : TOKEN_SPLIT_PATTERN.split(normalized)) {
            if (StringUtils.hasText(token)) {
                terms.add(token.trim());
            }
        }
        for (int index = 0; index + 2 <= normalized.length(); index++) {
            String gram = normalized.substring(index, index + 2).trim();
            if (StringUtils.hasText(gram) && !TOKEN_SPLIT_PATTERN.matcher(gram).matches()) {
                terms.add(gram);
            }
        }
        return terms;
    }

    private record ScoredChunk(RagDocumentChunk chunk, double score) {
    }

    private record ChunkTermStats(RagDocumentChunk chunk, Map<String, Integer> termFrequency, int documentLength) {
    }

}
