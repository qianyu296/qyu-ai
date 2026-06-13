package com.mygpt.javabackend.rag.repository;

import java.util.List;
import java.util.Map;

import com.mygpt.javabackend.common.util.JsonMapTypeHandler;
import com.mygpt.javabackend.rag.entity.RagSparseDocument;
import com.mygpt.javabackend.rag.entity.RagSparseDocumentStats;
import com.mygpt.javabackend.rag.entity.RagSparsePosting;
import com.mygpt.javabackend.rag.entity.RagSparseTermFrequency;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Result;
import org.apache.ibatis.annotations.ResultMap;
import org.apache.ibatis.annotations.Results;
import org.apache.ibatis.annotations.Select;

/**
 * 负责持久化 sparse/BM25 倒排索引。
 * 该索引与 rag_document_chunk 同步维护，查询时按 term 读取 posting，避免每次检索扫描完整 chunk 表。
 */
@Mapper
public interface RagSparseIndexRepository {

    /**
     * 创建 chunk 级统计表，用于 BM25 的文档长度和平均长度计算。
     */
    @Insert("""
            CREATE TABLE IF NOT EXISTS rag_sparse_document (
                chunk_id VARCHAR(64) PRIMARY KEY,
                knowledge_id VARCHAR(64) NOT NULL,
                file_id VARCHAR(64) NOT NULL,
                chunk_no INT NOT NULL,
                document_length INT NOT NULL,
                created_at BIGINT NOT NULL,
                updated_at BIGINT NOT NULL,
                KEY idx_rag_sparse_document_knowledge_id (knowledge_id),
                KEY idx_rag_sparse_document_file_id (file_id),
                KEY idx_rag_sparse_document_knowledge_file (knowledge_id, file_id)
            ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
            """)
    void ensureDocumentTable();

    /**
     * 创建 term posting 表，主键按 knowledge + term + chunk 定位单条 posting。
     */
    @Insert("""
            CREATE TABLE IF NOT EXISTS rag_sparse_term_posting (
                knowledge_id VARCHAR(64) NOT NULL,
                term_text VARCHAR(191) NOT NULL,
                chunk_id VARCHAR(64) NOT NULL,
                term_frequency INT NOT NULL,
                created_at BIGINT NOT NULL,
                PRIMARY KEY (knowledge_id, term_text, chunk_id),
                KEY idx_rag_sparse_posting_chunk_id (chunk_id),
                KEY idx_rag_sparse_posting_knowledge_chunk (knowledge_id, chunk_id)
            ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
            """)
    void ensurePostingTable();

    /**
     * 批量写入 chunk 文档统计。
     */
    @Insert("""
            <script>
            INSERT INTO rag_sparse_document (
                chunk_id,
                knowledge_id,
                file_id,
                chunk_no,
                document_length,
                created_at,
                updated_at
            ) VALUES
            <foreach collection="documents" item="item" separator=",">
                (
                    #{item.chunkId},
                    #{item.knowledgeId},
                    #{item.fileId},
                    #{item.chunkNo},
                    #{item.documentLength},
                    #{item.createdAt},
                    #{item.updatedAt}
                )
            </foreach>
            </script>
            """)
    int batchInsertDocuments(@Param("documents") List<RagSparseDocument> documents);

    /**
     * 批量写入倒排 posting。
     */
    @Insert("""
            <script>
            INSERT INTO rag_sparse_term_posting (
                knowledge_id,
                term_text,
                chunk_id,
                term_frequency,
                created_at
            ) VALUES
            <foreach collection="postings" item="item" separator=",">
                (
                    #{item.knowledgeId},
                    #{item.termText},
                    #{item.chunkId},
                    #{item.termFrequency},
                    #{item.createdAt}
                )
            </foreach>
            </script>
            """)
    int batchInsertPostings(@Param("postings") List<RagSparsePosting> postings);

    /**
     * 按查询 terms 读取 posting，并联表带回 chunk 内容。
     */
    @Select("""
            <script>
            SELECT
                p.knowledge_id,
                p.term_text,
                p.chunk_id,
                p.term_frequency,
                d.document_length,
                c.file_id,
                c.chunk_no,
                c.content_text,
                c.embedding_ref,
                c.meta_json,
                p.created_at
            FROM rag_sparse_term_posting p
            INNER JOIN rag_sparse_document d ON d.chunk_id = p.chunk_id
            INNER JOIN rag_document_chunk c ON c.id = p.chunk_id
            WHERE p.knowledge_id IN
            <foreach collection="knowledgeIds" item="knowledgeId" open="(" separator="," close=")">
                #{knowledgeId}
            </foreach>
              AND p.term_text IN
            <foreach collection="terms" item="term" open="(" separator="," close=")">
                #{term}
            </foreach>
            ORDER BY p.term_frequency DESC, p.created_at DESC
            LIMIT #{limit}
            </script>
            """)
    @Results(id = "ragSparsePostingResultMap", value = {
            @Result(property = "knowledgeId", column = "knowledge_id"),
            @Result(property = "termText", column = "term_text"),
            @Result(property = "chunkId", column = "chunk_id"),
            @Result(property = "termFrequency", column = "term_frequency"),
            @Result(property = "documentLength", column = "document_length"),
            @Result(property = "fileId", column = "file_id"),
            @Result(property = "chunkNo", column = "chunk_no"),
            @Result(property = "contentText", column = "content_text"),
            @Result(property = "embeddingRef", column = "embedding_ref"),
            @Result(property = "metaJson", column = "meta_json", javaType = Map.class, typeHandler = JsonMapTypeHandler.class),
            @Result(property = "createdAt", column = "created_at")
    })
    List<RagSparsePosting> findPostings(
            @Param("knowledgeIds") List<String> knowledgeIds,
            @Param("terms") List<String> terms,
            @Param("limit") int limit
    );

    /**
     * 查询 BM25 需要的文档总数和平均文档长度。
     */
    @Select("""
            <script>
            SELECT
                COUNT(*) AS document_count,
                COALESCE(AVG(document_length), 0) AS average_document_length
            FROM rag_sparse_document
            WHERE knowledge_id IN
            <foreach collection="knowledgeIds" item="knowledgeId" open="(" separator="," close=")">
                #{knowledgeId}
            </foreach>
            </script>
            """)
    @Results(id = "ragSparseDocumentStatsResultMap", value = {
            @Result(property = "documentCount", column = "document_count"),
            @Result(property = "averageDocumentLength", column = "average_document_length")
    })
    RagSparseDocumentStats findDocumentStats(@Param("knowledgeIds") List<String> knowledgeIds);

    /**
     * 查询每个 term 命中的文档数，用于 BM25 IDF。
     */
    @Select("""
            <script>
            SELECT
                term_text,
                COUNT(DISTINCT chunk_id) AS document_frequency
            FROM rag_sparse_term_posting
            WHERE knowledge_id IN
            <foreach collection="knowledgeIds" item="knowledgeId" open="(" separator="," close=")">
                #{knowledgeId}
            </foreach>
              AND term_text IN
            <foreach collection="terms" item="term" open="(" separator="," close=")">
                #{term}
            </foreach>
            GROUP BY term_text
            </script>
            """)
    @Results(id = "ragSparseTermFrequencyResultMap", value = {
            @Result(property = "termText", column = "term_text"),
            @Result(property = "documentFrequency", column = "document_frequency")
    })
    List<RagSparseTermFrequency> findDocumentFrequencies(
            @Param("knowledgeIds") List<String> knowledgeIds,
            @Param("terms") List<String> terms
    );

    /**
     * 删除某文件关联的 sparse document 统计。
     */
    @Delete("""
            DELETE FROM rag_sparse_document
            WHERE knowledge_id = #{knowledgeId}
              AND file_id = #{fileId}
            """)
    int deleteDocumentsByKnowledgeIdAndFileId(@Param("knowledgeId") String knowledgeId, @Param("fileId") String fileId);

    /**
     * 删除某文件关联的 sparse posting。
     */
    @Delete("""
            DELETE FROM rag_sparse_term_posting
            WHERE knowledge_id = #{knowledgeId}
              AND chunk_id IN (
                  SELECT id
                  FROM rag_document_chunk
                  WHERE knowledge_id = #{knowledgeId}
                    AND file_id = #{fileId}
              )
            """)
    int deletePostingsByKnowledgeIdAndFileId(@Param("knowledgeId") String knowledgeId, @Param("fileId") String fileId);

    /**
     * 删除整个知识库的 sparse document 统计。
     */
    @Delete("""
            DELETE FROM rag_sparse_document
            WHERE knowledge_id = #{knowledgeId}
            """)
    int deleteDocumentsByKnowledgeId(@Param("knowledgeId") String knowledgeId);

    /**
     * 删除整个知识库的 sparse posting。
     */
    @Delete("""
            DELETE FROM rag_sparse_term_posting
            WHERE knowledge_id = #{knowledgeId}
            """)
    int deletePostingsByKnowledgeId(@Param("knowledgeId") String knowledgeId);
}
