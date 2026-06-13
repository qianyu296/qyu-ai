package com.mygpt.javabackend.rag.repository;

import java.util.List;
import java.util.Map;

import com.mygpt.javabackend.common.util.JsonMapTypeHandler;
import com.mygpt.javabackend.rag.entity.RagDocumentChunk;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Result;
import org.apache.ibatis.annotations.ResultMap;
import org.apache.ibatis.annotations.Results;
import org.apache.ibatis.annotations.Select;

/**
 * 负责 rag_document_chunk 表的读写。
 */
@Mapper
public interface RagDocumentChunkRepository {

    /**
     * 批量插入单个文件的文档分片。
     */
    @Insert("""
            <script>
            INSERT INTO rag_document_chunk (
                id,
                knowledge_id,
                file_id,
                chunk_no,
                content_text,
                embedding_ref,
                meta_json,
                created_at
            ) VALUES
            <foreach collection="chunks" item="item" separator=",">
                (
                    #{item.id},
                    #{item.knowledgeId},
                    #{item.fileId},
                    #{item.chunkNo},
                    #{item.contentText},
                    #{item.embeddingRef},
                    #{item.metaJson, typeHandler=com.mygpt.javabackend.common.util.JsonMapTypeHandler},
                    #{item.createdAt}
                )
            </foreach>
            </script>
            """)
    int batchInsert(@Param("chunks") List<RagDocumentChunk> chunks);

    @Results(id = "ragDocumentChunkResultMap", value = {
            @Result(property = "id", column = "id"),
            @Result(property = "knowledgeId", column = "knowledge_id"),
            @Result(property = "fileId", column = "file_id"),
            @Result(property = "chunkNo", column = "chunk_no"),
            @Result(property = "contentText", column = "content_text"),
            @Result(property = "embeddingRef", column = "embedding_ref"),
            @Result(property = "metaJson", column = "meta_json", javaType = Map.class, typeHandler = JsonMapTypeHandler.class),
            @Result(property = "createdAt", column = "created_at")
    })

    /**
     * 查询某知识库下的分块预览。
     */
    @Select("""
            SELECT
                id,
                knowledge_id,
                file_id,
                chunk_no,
                content_text,
                embedding_ref,
                meta_json,
                created_at
            FROM rag_document_chunk
            WHERE knowledge_id = #{knowledgeId}
            ORDER BY file_id ASC, chunk_no ASC
            LIMIT #{limit} OFFSET #{offset}
            """)
    List<RagDocumentChunk> findPreviewByKnowledgeId(
            @Param("knowledgeId") String knowledgeId,
            @Param("offset") int offset,
            @Param("limit") int limit
    );

    /**
     * 查询多个知识库下的分块，用于向量召回失败时提供本地词法兜底候选。
     */
    @Select("""
            <script>
            SELECT
                id,
                knowledge_id,
                file_id,
                chunk_no,
                content_text,
                embedding_ref,
                meta_json,
                created_at
            FROM rag_document_chunk
            WHERE knowledge_id IN
            <foreach collection="knowledgeIds" item="knowledgeId" open="(" separator="," close=")">
                #{knowledgeId}
            </foreach>
            ORDER BY created_at DESC
            LIMIT #{limit}
            </script>
            """)
    @ResultMap("ragDocumentChunkResultMap")
    List<RagDocumentChunk> findByKnowledgeIds(
            @Param("knowledgeIds") List<String> knowledgeIds,
            @Param("limit") int limit
    );

    /**
     * 查询命中分块前后的窗口，避免章节内容在 chunk 边界处断开。
     */
    @Select("""
            SELECT
                id,
                knowledge_id,
                file_id,
                chunk_no,
                content_text,
                embedding_ref,
                meta_json,
                created_at
            FROM rag_document_chunk
            WHERE knowledge_id = #{knowledgeId}
              AND file_id = #{fileId}
              AND chunk_no BETWEEN #{startChunkNo} AND #{endChunkNo}
            ORDER BY chunk_no ASC
            """)
    @ResultMap("ragDocumentChunkResultMap")
    List<RagDocumentChunk> findWindowByKnowledgeIdAndFileId(
            @Param("knowledgeId") String knowledgeId,
            @Param("fileId") String fileId,
            @Param("startChunkNo") int startChunkNo,
            @Param("endChunkNo") int endChunkNo
    );

    /**
     * 按结构父节点查询同一章节/同一结构块内的分片，用于检索命中后的结构感知上下文扩展。
     */
    @Select("""
            SELECT
                id,
                knowledge_id,
                file_id,
                chunk_no,
                content_text,
                embedding_ref,
                meta_json,
                created_at
            FROM rag_document_chunk
            WHERE knowledge_id = #{knowledgeId}
              AND file_id = #{fileId}
              AND JSON_UNQUOTE(JSON_EXTRACT(meta_json, '$.parent_id')) = #{parentId}
            ORDER BY chunk_no ASC
            LIMIT #{limit}
            """)
    @ResultMap("ragDocumentChunkResultMap")
    List<RagDocumentChunk> findByKnowledgeIdAndFileIdAndParentId(
            @Param("knowledgeId") String knowledgeId,
            @Param("fileId") String fileId,
            @Param("parentId") String parentId,
            @Param("limit") int limit
    );

    /**
     * 查询某知识库下指定文件的分块，用于构建文件到分块的局部知识图谱。
     */
    @Select("""
            SELECT
                id,
                knowledge_id,
                file_id,
                chunk_no,
                content_text,
                embedding_ref,
                meta_json,
                created_at
            FROM rag_document_chunk
            WHERE knowledge_id = #{knowledgeId}
              AND file_id = #{fileId}
            ORDER BY chunk_no ASC
            LIMIT #{limit}
            """)
    @Results(id = "ragDocumentChunkByFileResultMap", value = {
            @Result(property = "id", column = "id"),
            @Result(property = "knowledgeId", column = "knowledge_id"),
            @Result(property = "fileId", column = "file_id"),
            @Result(property = "chunkNo", column = "chunk_no"),
            @Result(property = "contentText", column = "content_text"),
            @Result(property = "embeddingRef", column = "embedding_ref"),
            @Result(property = "metaJson", column = "meta_json", javaType = Map.class, typeHandler = JsonMapTypeHandler.class),
            @Result(property = "createdAt", column = "created_at")
    })
    List<RagDocumentChunk> findByKnowledgeIdAndFileId(
            @Param("knowledgeId") String knowledgeId,
            @Param("fileId") String fileId,
            @Param("limit") int limit
    );

    /**
     * 删除知识库某个文件的全部分片。
     */
    @Delete("""
            DELETE FROM rag_document_chunk
            WHERE knowledge_id = #{knowledgeId}
              AND file_id = #{fileId}
            """)
    int deleteByKnowledgeIdAndFileId(@Param("knowledgeId") String knowledgeId, @Param("fileId") String fileId);

    /**
     * 删除整个知识库的全部分片。
     */
    @Delete("""
            DELETE FROM rag_document_chunk
            WHERE knowledge_id = #{knowledgeId}
            """)
    int deleteByKnowledgeId(@Param("knowledgeId") String knowledgeId);
}
