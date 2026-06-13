package com.mygpt.javabackend.file.repository;

import java.util.List;
import java.util.Map;

import com.mygpt.javabackend.common.util.JsonMapTypeHandler;
import com.mygpt.javabackend.file.entity.FileRecord;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Result;
import org.apache.ibatis.annotations.ResultMap;
import org.apache.ibatis.annotations.Results;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/**
 * 负责 file_record 表的第一阶段读写。
 */
@Mapper
public interface FileRecordRepository {

    /**
     * 写入新上传的文件记录。
     */
    @Insert("""
            INSERT INTO file_record (
                id,
                user_id,
                filename,
                storage_type,
                storage_path,
                content_type,
                size,
                metadata_json,
                extracted_text,
                process_status,
                process_result_json,
                created_at,
                updated_at,
                deleted
            ) VALUES (
                #{id},
                #{userId},
                #{filename},
                #{storageType},
                #{storagePath},
                #{contentType},
                #{size},
                #{metadataJson, typeHandler=com.mygpt.javabackend.common.util.JsonMapTypeHandler},
                #{extractedText},
                #{processStatus},
                #{processResultJson, typeHandler=com.mygpt.javabackend.common.util.JsonMapTypeHandler},
                #{createdAt},
                #{updatedAt},
                #{deleted}
            )
            """)
    int insert(FileRecord fileRecord);

    /**
     * 查询当前用户的单个文件。
     */
    @Select("""
            SELECT
                id,
                user_id,
                filename,
                storage_type,
                storage_path,
                content_type,
                size,
                metadata_json,
                extracted_text,
                process_status,
                process_result_json,
                created_at,
                updated_at,
                deleted
            FROM file_record
            WHERE id = #{id}
              AND user_id = #{userId}
              AND deleted = 0
            LIMIT 1
            """)
    @Results(id = "fileRecordResultMap", value = {
            @Result(property = "id", column = "id"),
            @Result(property = "userId", column = "user_id"),
            @Result(property = "filename", column = "filename"),
            @Result(property = "storageType", column = "storage_type"),
            @Result(property = "storagePath", column = "storage_path"),
            @Result(property = "contentType", column = "content_type"),
            @Result(property = "size", column = "size"),
            @Result(property = "metadataJson", column = "metadata_json", javaType = Map.class, typeHandler = JsonMapTypeHandler.class),
            @Result(property = "extractedText", column = "extracted_text"),
            @Result(property = "processStatus", column = "process_status"),
            @Result(property = "processResultJson", column = "process_result_json", javaType = Map.class, typeHandler = JsonMapTypeHandler.class),
            @Result(property = "createdAt", column = "created_at"),
            @Result(property = "updatedAt", column = "updated_at"),
            @Result(property = "deleted", column = "deleted")
    })
    FileRecord findByIdAndUserId(@Param("id") String id, @Param("userId") String userId);

    /**
     * 查询单个文件，不校验用户。
     * 文件内容下载接口需要兼容浏览器直接访问，因此这里提供公开读取元数据的能力。
     */
    @Select("""
            SELECT
                id,
                user_id,
                filename,
                storage_type,
                storage_path,
                content_type,
                size,
                metadata_json,
                extracted_text,
                process_status,
                process_result_json,
                created_at,
                updated_at,
                deleted
            FROM file_record
            WHERE id = #{id}
              AND deleted = 0
            LIMIT 1
            """)
    @Results(id = "publicFileRecordResultMap", value = {
            @Result(property = "id", column = "id"),
            @Result(property = "userId", column = "user_id"),
            @Result(property = "filename", column = "filename"),
            @Result(property = "storageType", column = "storage_type"),
            @Result(property = "storagePath", column = "storage_path"),
            @Result(property = "contentType", column = "content_type"),
            @Result(property = "size", column = "size"),
            @Result(property = "metadataJson", column = "metadata_json", javaType = Map.class, typeHandler = JsonMapTypeHandler.class),
            @Result(property = "extractedText", column = "extracted_text"),
            @Result(property = "processStatus", column = "process_status"),
            @Result(property = "processResultJson", column = "process_result_json", javaType = Map.class, typeHandler = JsonMapTypeHandler.class),
            @Result(property = "createdAt", column = "created_at"),
            @Result(property = "updatedAt", column = "updated_at"),
            @Result(property = "deleted", column = "deleted")
    })
    FileRecord findById(@Param("id") String id);

    /**
     * 返回当前用户的文件列表。
     */
    @Select("""
            SELECT
                id,
                user_id,
                filename,
                storage_type,
                storage_path,
                content_type,
                size,
                metadata_json,
                extracted_text,
                process_status,
                process_result_json,
                created_at,
                updated_at,
                deleted
            FROM file_record
            WHERE user_id = #{userId}
              AND deleted = 0
            ORDER BY updated_at DESC, created_at DESC
            """)
    @Results(id = "fileRecordListResultMap", value = {
            @Result(property = "id", column = "id"),
            @Result(property = "userId", column = "user_id"),
            @Result(property = "filename", column = "filename"),
            @Result(property = "storageType", column = "storage_type"),
            @Result(property = "storagePath", column = "storage_path"),
            @Result(property = "contentType", column = "content_type"),
            @Result(property = "size", column = "size"),
            @Result(property = "metadataJson", column = "metadata_json", javaType = Map.class, typeHandler = JsonMapTypeHandler.class),
            @Result(property = "extractedText", column = "extracted_text"),
            @Result(property = "processStatus", column = "process_status"),
            @Result(property = "processResultJson", column = "process_result_json", javaType = Map.class, typeHandler = JsonMapTypeHandler.class),
            @Result(property = "createdAt", column = "created_at"),
            @Result(property = "updatedAt", column = "updated_at"),
            @Result(property = "deleted", column = "deleted")
    })
    List<FileRecord> findListByUserId(@Param("userId") String userId);

    /**
     * 按文件名搜索当前用户文件。
     */
    @Select("""
            SELECT
                id,
                user_id,
                filename,
                storage_type,
                storage_path,
                content_type,
                size,
                metadata_json,
                extracted_text,
                process_status,
                process_result_json,
                created_at,
                updated_at,
                deleted
            FROM file_record
            WHERE user_id = #{userId}
              AND deleted = 0
              AND filename LIKE #{filenameLike}
            ORDER BY updated_at DESC, created_at DESC
            LIMIT #{limit} OFFSET #{skip}
            """)
    @ResultMap("fileRecordListResultMap")
    List<FileRecord> searchByUserId(
            @Param("userId") String userId,
            @Param("filenameLike") String filenameLike,
            @Param("skip") int skip,
            @Param("limit") int limit
    );

    /**
     * 查询当前用户尚未加入指定知识库的文件。
     * 该查询用于知识库“选择已有文件”下拉框，必须同时限制文件归属用户并排除当前知识库已有文件，
     * 避免前端拿到其他用户上传文件或重复展示已挂载文件。
     */
    @Select("""
            SELECT
                id,
                user_id,
                filename,
                storage_type,
                storage_path,
                content_type,
                size,
                metadata_json,
                extracted_text,
                process_status,
                process_result_json,
                created_at,
                updated_at,
                deleted
            FROM file_record f
            WHERE f.user_id = #{userId}
              AND f.deleted = 0
              AND NOT EXISTS (
                  SELECT 1
                  FROM knowledge_file_rel r
                  WHERE r.knowledge_id = #{knowledgeId}
                    AND r.file_id = f.id
              )
            ORDER BY f.updated_at DESC, f.created_at DESC
            """)
    @ResultMap("fileRecordListResultMap")
    List<FileRecord> findAttachableByUserIdExcludingKnowledge(
            @Param("userId") String userId,
            @Param("knowledgeId") String knowledgeId
    );

    /**
     * 更新文件处理状态和结果。
     */
    @Update("""
            UPDATE file_record
            SET extracted_text = #{extractedText},
                process_status = #{processStatus},
                process_result_json = #{processResultJson, typeHandler=com.mygpt.javabackend.common.util.JsonMapTypeHandler},
                updated_at = #{updatedAt}
            WHERE id = #{id}
              AND user_id = #{userId}
              AND deleted = 0
            """)
    int updateProcessInfo(FileRecord fileRecord);

    /**
     * 更新文件提取文本。
     */
    @Update("""
            UPDATE file_record
            SET extracted_text = #{content},
                updated_at = #{updatedAt}
            WHERE id = #{id}
              AND user_id = #{userId}
              AND deleted = 0
            """)
    int updateExtractedTextByIdAndUserId(
            @Param("id") String id,
            @Param("userId") String userId,
            @Param("content") String content,
            @Param("updatedAt") Long updatedAt
    );

    /**
     * 逻辑删除当前用户的单个文件。
     */
    @Update("""
            UPDATE file_record
            SET deleted = 1,
                updated_at = #{updatedAt}
            WHERE id = #{id}
              AND user_id = #{userId}
              AND deleted = 0
            """)
    int softDeleteByIdAndUserId(
            @Param("id") String id,
            @Param("userId") String userId,
            @Param("updatedAt") Long updatedAt
    );

    /**
     * 逻辑删除当前用户全部文件。
     */
    @Update("""
            UPDATE file_record
            SET deleted = 1,
                updated_at = #{updatedAt}
            WHERE user_id = #{userId}
              AND deleted = 0
            """)
    int softDeleteAllByUserId(@Param("userId") String userId, @Param("updatedAt") Long updatedAt);
}
