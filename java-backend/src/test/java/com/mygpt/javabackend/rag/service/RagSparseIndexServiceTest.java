package com.mygpt.javabackend.rag.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;

import com.mygpt.javabackend.rag.dto.RetrievalQueryResultItemResponse;
import com.mygpt.javabackend.rag.entity.RagDocumentChunk;
import com.mygpt.javabackend.rag.entity.RagSparseDocument;
import com.mygpt.javabackend.rag.entity.RagSparseDocumentStats;
import com.mygpt.javabackend.rag.entity.RagSparsePosting;
import com.mygpt.javabackend.rag.entity.RagSparseTermFrequency;
import com.mygpt.javabackend.rag.repository.RagSparseIndexRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class RagSparseIndexServiceTest {

    @Test
    void shouldBuildPersistentSparsePostingsForChunks() {
        RagSparseIndexRepository repository = mock(RagSparseIndexRepository.class);
        RagSparseIndexService service = new RagSparseIndexService(repository, new SparseTextAnalyzer());
        RagDocumentChunk chunk = RagDocumentChunk.builder()
                .id("chunk_1")
                .knowledgeId("kb_1")
                .fileId("file_1")
                .chunkNo(3)
                .contentText("仓库管理模块支持新增仓库和查询仓库。")
                .build();

        service.replaceFileIndex("kb_1", "file_1", List.of(chunk));

        verify(repository, atLeastOnce()).ensureDocumentTable();
        verify(repository, atLeastOnce()).ensurePostingTable();
        verify(repository).deletePostingsByKnowledgeIdAndFileId("kb_1", "file_1");
        verify(repository).deleteDocumentsByKnowledgeIdAndFileId("kb_1", "file_1");
        ArgumentCaptor<List<RagSparseDocument>> documentsCaptor = ArgumentCaptor.forClass(List.class);
        ArgumentCaptor<List<RagSparsePosting>> postingsCaptor = ArgumentCaptor.forClass(List.class);
        verify(repository).batchInsertDocuments(documentsCaptor.capture());
        verify(repository).batchInsertPostings(postingsCaptor.capture());
        assertEquals("chunk_1", documentsCaptor.getValue().get(0).getChunkId());
        assertEquals("kb_1", postingsCaptor.getValue().get(0).getKnowledgeId());
    }

    @Test
    void shouldScoreSparsePostingsWithBm25() {
        RagSparseIndexRepository repository = mock(RagSparseIndexRepository.class);
        RagSparseIndexService service = new RagSparseIndexService(repository, new SparseTextAnalyzer());
        when(repository.findPostings(eq(List.of("kb_1")), anyList(), anyInt())).thenReturn(List.of(
                RagSparsePosting.builder()
                        .knowledgeId("kb_1")
                        .termText("仓库")
                        .chunkId("chunk_1")
                        .termFrequency(2)
                        .documentLength(18)
                        .fileId("file_1")
                        .chunkNo(7)
                        .contentText("仓库管理模块的用例包括新增仓库、编辑仓库和查询仓库。")
                        .embeddingRef("emb_1")
                        .metaJson(Map.of("filename", "用例.md"))
                        .build(),
                RagSparsePosting.builder()
                        .knowledgeId("kb_1")
                        .termText("管理")
                        .chunkId("chunk_1")
                        .termFrequency(1)
                        .documentLength(18)
                        .fileId("file_1")
                        .chunkNo(7)
                        .contentText("仓库管理模块的用例包括新增仓库、编辑仓库和查询仓库。")
                        .embeddingRef("emb_1")
                        .metaJson(Map.of("filename", "用例.md"))
                        .build()
        ));
        when(repository.findDocumentFrequencies(eq(List.of("kb_1")), anyList())).thenReturn(List.of(
                RagSparseTermFrequency.builder().termText("仓库").documentFrequency(1).build(),
                RagSparseTermFrequency.builder().termText("管理").documentFrequency(1).build()
        ));
        when(repository.findDocumentStats(List.of("kb_1"))).thenReturn(
                RagSparseDocumentStats.builder().documentCount(3).averageDocumentLength(20D).build()
        );

        List<RetrievalQueryResultItemResponse> result = service.search(List.of("kb_1"), "仓库管理模块的用例", 3);

        assertEquals(1, result.size());
        assertEquals("java_mysql_sparse_bm25", result.get(0).getMetadata().get("retriever_provider"));
        assertEquals("mysql_inverted_index", result.get(0).getMetadata().get("sparse_index_provider"));
        assertEquals("file_1", result.get(0).getMetadata().get("file_id"));
    }
}
