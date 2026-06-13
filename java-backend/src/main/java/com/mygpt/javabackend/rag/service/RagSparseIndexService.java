package com.mygpt.javabackend.rag.service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import com.mygpt.javabackend.rag.dto.RetrievalQueryResultItemResponse;
import com.mygpt.javabackend.rag.entity.RagDocumentChunk;
import com.mygpt.javabackend.rag.entity.RagSparseDocument;
import com.mygpt.javabackend.rag.entity.RagSparseDocumentStats;
import com.mygpt.javabackend.rag.entity.RagSparsePosting;
import com.mygpt.javabackend.rag.entity.RagSparseTermFrequency;
import com.mygpt.javabackend.rag.repository.RagSparseIndexRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/**
 * 负责维护和查询本地持久化 sparse/BM25 倒排索引。
 * 该服务是当前企业级 sparse 的本地实现：索引阶段写 posting，查询阶段只读取命中 term 的 posting。
 */
@Service
@Slf4j
public class RagSparseIndexService {

    private static final int POSTING_BATCH_SIZE = 1000;
    private static final int MAX_POSTINGS_PER_QUERY = 10000;
    private static final double BM25_K1 = 1.2D;
    private static final double BM25_B = 0.75D;

    private final RagSparseIndexRepository sparseIndexRepository;
    private final SparseTextAnalyzer sparseTextAnalyzer;

    public RagSparseIndexService(
            RagSparseIndexRepository sparseIndexRepository,
            SparseTextAnalyzer sparseTextAnalyzer
    ) {
        this.sparseIndexRepository = sparseIndexRepository;
        this.sparseTextAnalyzer = sparseTextAnalyzer;
    }

    /**
     * 用最新 chunk 列表替换某个知识库文件的 sparse 索引。
     */
    public void replaceFileIndex(String knowledgeId, String fileId, List<RagDocumentChunk> chunks) {
        if (!StringUtils.hasText(knowledgeId) || !StringUtils.hasText(fileId)) {
            return;
        }
        ensureTables();
        deleteFileIndex(knowledgeId, fileId);
        if (chunks == null || chunks.isEmpty()) {
            return;
        }

        long now = Instant.now().toEpochMilli();
        List<RagSparseDocument> documents = new ArrayList<>();
        List<RagSparsePosting> postings = new ArrayList<>();
        for (RagDocumentChunk chunk : chunks) {
            List<String> terms = sparseTextAnalyzer.documentTerms(chunk.getContentText());
            if (terms.isEmpty()) {
                continue;
            }
            documents.add(RagSparseDocument.builder()
                    .chunkId(chunk.getId())
                    .knowledgeId(knowledgeId)
                    .fileId(fileId)
                    .chunkNo(chunk.getChunkNo() == null ? 0 : chunk.getChunkNo())
                    .documentLength(terms.size())
                    .createdAt(now)
                    .updatedAt(now)
                    .build());

            Map<String, Integer> termFrequency = new LinkedHashMap<>();
            for (String term : terms) {
                termFrequency.merge(term, 1, Integer::sum);
            }
            for (Map.Entry<String, Integer> entry : termFrequency.entrySet()) {
                postings.add(RagSparsePosting.builder()
                        .knowledgeId(knowledgeId)
                        .termText(entry.getKey())
                        .chunkId(chunk.getId())
                        .termFrequency(entry.getValue())
                        .createdAt(now)
                        .build());
            }
        }

        if (!documents.isEmpty()) {
            sparseIndexRepository.batchInsertDocuments(documents);
        }
        for (int start = 0; start < postings.size(); start += POSTING_BATCH_SIZE) {
            sparseIndexRepository.batchInsertPostings(postings.subList(start, Math.min(start + POSTING_BATCH_SIZE, postings.size())));
        }
    }

    /**
     * 删除某个知识库文件的 sparse 索引。
     */
    public void deleteFileIndex(String knowledgeId, String fileId) {
        if (!StringUtils.hasText(knowledgeId) || !StringUtils.hasText(fileId)) {
            return;
        }
        ensureTables();
        sparseIndexRepository.deletePostingsByKnowledgeIdAndFileId(knowledgeId, fileId);
        sparseIndexRepository.deleteDocumentsByKnowledgeIdAndFileId(knowledgeId, fileId);
    }

    /**
     * 删除整个知识库的 sparse 索引。
     */
    public void deleteKnowledgeIndex(String knowledgeId) {
        if (!StringUtils.hasText(knowledgeId)) {
            return;
        }
        ensureTables();
        sparseIndexRepository.deletePostingsByKnowledgeId(knowledgeId);
        sparseIndexRepository.deleteDocumentsByKnowledgeId(knowledgeId);
    }

    /**
     * 对指定知识库执行 sparse/BM25 检索。
     */
    public List<RetrievalQueryResultItemResponse> search(List<String> knowledgeIds, String query, int limit) {
        List<String> normalizedKnowledgeIds = normalizeKnowledgeIds(knowledgeIds);
        if (normalizedKnowledgeIds.isEmpty() || !StringUtils.hasText(query)) {
            return List.of();
        }
        Set<String> queryTerms = sparseTextAnalyzer.queryTerms(query);
        if (queryTerms.isEmpty()) {
            return List.of();
        }

        ensureTables();
        List<String> terms = queryTerms.stream().toList();
        int postingLimit = Math.min(Math.max(limit * 250, 1000), MAX_POSTINGS_PER_QUERY);
        List<RagSparsePosting> postings = sparseIndexRepository.findPostings(normalizedKnowledgeIds, terms, postingLimit);
        if (postings == null || postings.isEmpty()) {
            return List.of();
        }

        Map<String, Integer> documentFrequency = loadDocumentFrequency(normalizedKnowledgeIds, terms);
        RagSparseDocumentStats stats = sparseIndexRepository.findDocumentStats(normalizedKnowledgeIds);
        int documentCount = stats == null || stats.getDocumentCount() == null || stats.getDocumentCount() <= 0
                ? Math.max(1, postings.stream().map(RagSparsePosting::getChunkId).distinct().toList().size())
                : stats.getDocumentCount();
        double averageDocumentLength = stats == null || stats.getAverageDocumentLength() == null || stats.getAverageDocumentLength() <= 0D
                ? 1D
                : stats.getAverageDocumentLength();

        Map<String, SparseCandidate> candidates = new LinkedHashMap<>();
        for (RagSparsePosting posting : postings) {
            if (posting == null || !StringUtils.hasText(posting.getChunkId())) {
                continue;
            }
            candidates.computeIfAbsent(posting.getChunkId(), ignored -> new SparseCandidate(posting))
                    .add(posting);
        }

        String normalizedQuery = query.toLowerCase(Locale.ROOT).trim();
        return candidates.values().stream()
                .map(candidate -> scoreCandidate(candidate, queryTerms, documentFrequency, documentCount, averageDocumentLength, normalizedQuery))
                .filter(candidate -> candidate.score() > 0D)
                .sorted(Comparator
                        .comparingDouble(ScoredSparseCandidate::score)
                        .reversed()
                        .thenComparing(candidate -> stringValue(candidate.candidate().posting().getKnowledgeId()))
                        .thenComparing(candidate -> stringValue(candidate.candidate().posting().getFileId()))
                        .thenComparing(candidate -> candidate.candidate().posting().getChunkNo() == null ? 0 : candidate.candidate().posting().getChunkNo()))
                .limit(Math.max(1, limit))
                .map(this::toResult)
                .toList();
    }

    private void ensureTables() {
        sparseIndexRepository.ensureDocumentTable();
        sparseIndexRepository.ensurePostingTable();
    }

    private Map<String, Integer> loadDocumentFrequency(List<String> knowledgeIds, List<String> terms) {
        Map<String, Integer> result = new LinkedHashMap<>();
        List<RagSparseTermFrequency> rows = sparseIndexRepository.findDocumentFrequencies(knowledgeIds, terms);
        if (rows == null) {
            return result;
        }
        for (RagSparseTermFrequency row : rows) {
            if (StringUtils.hasText(row.getTermText())) {
                result.put(row.getTermText(), row.getDocumentFrequency() == null ? 0 : row.getDocumentFrequency());
            }
        }
        return result;
    }

    private ScoredSparseCandidate scoreCandidate(
            SparseCandidate candidate,
            Set<String> queryTerms,
            Map<String, Integer> documentFrequency,
            int documentCount,
            double averageDocumentLength,
            String normalizedQuery
    ) {
        int documentLength = Math.max(1, candidate.posting().getDocumentLength() == null ? 1 : candidate.posting().getDocumentLength());
        double score = 0D;
        for (String term : queryTerms) {
            int tf = candidate.termFrequency().getOrDefault(term, 0);
            if (tf <= 0) {
                continue;
            }
            int df = Math.max(1, documentFrequency.getOrDefault(term, 1));
            double idf = Math.log(1D + (documentCount - df + 0.5D) / (df + 0.5D));
            double denominator = tf + BM25_K1 * (1D - BM25_B + BM25_B * documentLength / averageDocumentLength);
            score += idf * ((tf * (BM25_K1 + 1D)) / denominator);
        }
        if (StringUtils.hasText(normalizedQuery)
                && stringValue(candidate.posting().getContentText()).toLowerCase(Locale.ROOT).contains(normalizedQuery)) {
            score += 2D;
        }
        score *= structuralContentWeight(candidate.posting());
        return new ScoredSparseCandidate(candidate, score);
    }

    private RetrievalQueryResultItemResponse toResult(ScoredSparseCandidate item) {
        RagSparsePosting posting = item.candidate().posting();
        Map<String, Object> metadata = new LinkedHashMap<>();
        if (posting.getMetaJson() != null) {
            metadata.putAll(posting.getMetaJson());
        }
        metadata.put("knowledge_id", posting.getKnowledgeId());
        metadata.put("file_id", posting.getFileId());
        metadata.put("filename", filename(posting));
        metadata.put("chunk_no", posting.getChunkNo() == null ? 0 : posting.getChunkNo());
        metadata.put("embedding_ref", posting.getEmbeddingRef() == null ? "" : posting.getEmbeddingRef());
        metadata.put("retriever_provider", "java_mysql_sparse_bm25");
        metadata.put("sparse_score", item.score());
        metadata.put("sparse_algorithm", "mysql_inverted_index_bm25_k1_1.2_b_0.75");
        metadata.put("sparse_index_provider", "mysql_inverted_index");
        return RetrievalQueryResultItemResponse.builder()
                .content(posting.getContentText())
                .score(item.score())
                .metadata(metadata)
                .build();
    }

    private double structuralContentWeight(RagSparsePosting posting) {
        Map<String, Object> metadata = posting.getMetaJson() == null ? Map.of() : posting.getMetaJson();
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
        return structuralContentWeight(posting.getContentText());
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

    private String filename(RagSparsePosting posting) {
        Object value = posting.getMetaJson() == null ? null : posting.getMetaJson().get("filename");
        return value == null ? "" : String.valueOf(value);
    }

    private String stringValue(Object value) {
        return value == null ? "" : String.valueOf(value).trim();
    }

    private List<String> normalizeKnowledgeIds(List<String> knowledgeIds) {
        if (knowledgeIds == null) {
            return List.of();
        }
        return knowledgeIds.stream()
                .filter(StringUtils::hasText)
                .map(String::trim)
                .distinct()
                .toList();
    }

    private record SparseCandidate(RagSparsePosting posting, Map<String, Integer> termFrequency) {

        private SparseCandidate(RagSparsePosting posting) {
            this(posting, new LinkedHashMap<>());
        }

        private void add(RagSparsePosting posting) {
            termFrequency.merge(
                    posting.getTermText(),
                    posting.getTermFrequency() == null ? 0 : posting.getTermFrequency(),
                    Integer::sum
            );
        }
    }

    private record ScoredSparseCandidate(SparseCandidate candidate, double score) {
    }
}
