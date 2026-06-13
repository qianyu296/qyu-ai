package com.mygpt.javabackend.rag.repository;

import java.util.List;
import java.util.Map;

import com.mygpt.javabackend.common.util.JsonMapTypeHandler;
import com.mygpt.javabackend.rag.dto.KnowledgeFileItemResponse;
import com.mygpt.javabackend.rag.entity.KnowledgeFileRel;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Result;
import org.apache.ibatis.annotations.Results;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/**
 * 负责 knowledge_file_rel 表的读写。
 */
@Mapper
public interface KnowledgeFileRelRepository {

    /**
     * 新增知识库文件关联。
     */
    @Insert("""
            INSERT INTO knowledge_file_rel (
                id,
                knowledge_id,
                file_id,
                status,
                created_at,
                updated_at
            ) VALUES (
                #{id},
                #{knowledgeId},
                #{fileId},
                #{status},
                #{createdAt},
                #{updatedAt}
            )
            """)
    int insert(KnowledgeFileRel knowledgeFileRel);

    /**
     * 查询单条知识库文件关联。
     */
    @Select("""
            SELECT
                id,
                knowledge_id,
                file_id,
                status,
                created_at,
                updated_at
            FROM knowledge_file_rel
            WHERE knowledge_id = #{knowledgeId}
              AND file_id = #{fileId}
            LIMIT 1
            """)
    @Results(id = "knowledgeFileRelResultMap", value = {
            @Result(property = "id", column = "id"),
            @Result(property = "knowledgeId", column = "knowledge_id"),
            @Result(property = "fileId", column = "file_id"),
            @Result(property = "status", column = "status"),
            @Result(property = "createdAt", column = "created_at"),
            @Result(property = "updatedAt", column = "updated_at")
    })
    KnowledgeFileRel findByKnowledgeIdAndFileId(
            @Param("knowledgeId") String knowledgeId,
            @Param("fileId") String fileId
    );

    /**
     * 查询某知识库的文件列表。
     * 这里直接关联 file_record，减少 service 层逐条补文件名的额外查询。
     */
    @Select("""
            SELECT
                r.file_id,
                f.filename,
                r.knowledge_id,
                r.status,
                f.content_type,
                f.size,
                f.process_status,
                f.process_result_json,
                r.created_at,
                r.updated_at
            FROM knowledge_file_rel r
            INNER JOIN knowledge_base k ON k.id = r.knowledge_id
            INNER JOIN file_record f ON f.id = r.file_id
            WHERE r.knowledge_id = #{knowledgeId}
              AND k.deleted = 0
              AND f.user_id = k.user_id
              AND f.deleted = 0
            ORDER BY r.updated_at DESC, r.created_at DESC
            LIMIT #{limit} OFFSET #{offset}
            """)
    @Results(id = "knowledgeFileItemResultMap", value = {
            @Result(property = "fileId", column = "file_id"),
            @Result(property = "filename", column = "filename"),
            @Result(property = "knowledgeId", column = "knowledge_id"),
            @Result(property = "status", column = "status"),
            @Result(property = "contentType", column = "content_type"),
            @Result(property = "size", column = "size"),
            @Result(property = "processStatus", column = "process_status"),
            @Result(property = "processResult", column = "process_result_json", javaType = Map.class, typeHandler = JsonMapTypeHandler.class),
            @Result(property = "createdAt", column = "created_at"),
            @Result(property = "updatedAt", column = "updated_at")
    })
    List<KnowledgeFileItemResponse> findFilesByKnowledgeId(
            @Param("knowledgeId") String knowledgeId,
            @Param("offset") int offset,
            @Param("limit") int limit
    );

    /**
     * 按文件名搜索当前用户已加入知识库的文件。
     */
    @Select("""
            SELECT
                r.file_id,
                f.filename,
                r.knowledge_id,
                r.status,
                f.content_type,
                f.size,
                f.process_status,
                f.process_result_json,
                r.created_at,
                r.updated_at
            FROM knowledge_file_rel r
            INNER JOIN knowledge_base k ON k.id = r.knowledge_id
            INNER JOIN file_record f ON f.id = r.file_id
            WHERE k.user_id = #{userId}
              AND k.deleted = 0
              AND f.user_id = #{userId}
              AND f.deleted = 0
              AND f.filename LIKE #{queryLike}
            ORDER BY r.updated_at DESC, r.created_at DESC
            LIMIT #{limit} OFFSET #{offset}
            """)
    @Results(id = "knowledgeSearchFileItemResultMap", value = {
            @Result(property = "fileId", column = "file_id"),
            @Result(property = "filename", column = "filename"),
            @Result(property = "knowledgeId", column = "knowledge_id"),
            @Result(property = "status", column = "status"),
            @Result(property = "contentType", column = "content_type"),
            @Result(property = "size", column = "size"),
            @Result(property = "processStatus", column = "process_status"),
            @Result(property = "processResult", column = "process_result_json", javaType = Map.class, typeHandler = JsonMapTypeHandler.class),
            @Result(property = "createdAt", column = "created_at"),
            @Result(property = "updatedAt", column = "updated_at")
    })
    List<KnowledgeFileItemResponse> searchFilesByUserId(
            @Param("userId") String userId,
            @Param("queryLike") String queryLike,
            @Param("offset") int offset,
            @Param("limit") int limit
    );

    /**
     * 统计用户全部知识库中已关联的去重文件数量，用于会员知识库额度控制。
     */
    @Select("""
            SELECT COUNT(DISTINCT r.file_id)
            FROM knowledge_file_rel r
            INNER JOIN knowledge_base k ON k.id = r.knowledge_id
            INNER JOIN file_record f ON f.id = r.file_id
            WHERE k.user_id = #{userId}
              AND k.deleted = 0
              AND f.user_id = #{userId}
              AND f.deleted = 0
            """)
    int countDistinctFilesByUserId(@Param("userId") String userId);

    /**
     * 更新知识库文件关联状态。
     */
    @Update("""
            UPDATE knowledge_file_rel
            SET status = #{status},
                updated_at = #{updatedAt}
            WHERE knowledge_id = #{knowledgeId}
              AND file_id = #{fileId}
            """)
    int updateStatusByKnowledgeIdAndFileId(
            @Param("knowledgeId") String knowledgeId,
            @Param("fileId") String fileId,
            @Param("status") String status,
            @Param("updatedAt") Long updatedAt
    );

    /**
     * 删除知识库文件关联。
     */
    @Delete("""
            DELETE FROM knowledge_file_rel
            WHERE knowledge_id = #{knowledgeId}
              AND file_id = #{fileId}
            """)
    int deleteByKnowledgeIdAndFileId(
            @Param("knowledgeId") String knowledgeId,
            @Param("fileId") String fileId
    );

    /**
     * 删除某知识库下的全部文件关联。
     */
    @Delete("""
            DELETE FROM knowledge_file_rel
            WHERE knowledge_id = #{knowledgeId}
            """)
    int deleteByKnowledgeId(@Param("knowledgeId") String knowledgeId);
}
