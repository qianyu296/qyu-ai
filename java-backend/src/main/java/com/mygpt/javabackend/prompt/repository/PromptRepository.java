package com.mygpt.javabackend.prompt.repository;

import java.util.List;
import java.util.Map;

import com.mygpt.javabackend.common.util.JsonListTypeHandler;
import com.mygpt.javabackend.common.util.JsonMapTypeHandler;
import com.mygpt.javabackend.prompt.entity.Prompt;
import org.apache.ibatis.annotations.*;

/**
 * 负责 Prompt 的最小 CRUD 和建表。
 */
@Mapper
public interface PromptRepository {

    @Update("""
            CREATE TABLE IF NOT EXISTS prompt (
                id VARCHAR(64) NOT NULL PRIMARY KEY,
                command VARCHAR(255) NOT NULL,
                user_id VARCHAR(64) NOT NULL,
                name TEXT NOT NULL,
                content LONGTEXT NOT NULL,
                data_json JSON NULL,
                meta_json JSON NULL,
                access_grants_json JSON NULL,
                version_id VARCHAR(64) NULL,
                is_active TINYINT(1) NOT NULL DEFAULT 1,
                created_at BIGINT NOT NULL,
                updated_at BIGINT NOT NULL
            )
            """)
    void ensureTable();

    @Select("""
            SELECT COUNT(1)
            FROM information_schema.statistics
            WHERE table_schema = DATABASE()
              AND table_name = 'prompt'
              AND index_name = #{indexName}
            """)
    int countIndex(@Param("indexName") String indexName);

    @Update("CREATE UNIQUE INDEX uk_prompt_command ON prompt (command)")
    int createUniqueCommandIndex();

    @Update("CREATE INDEX idx_prompt_user_updated ON prompt (user_id, updated_at DESC, created_at DESC)")
    int createUserUpdatedIndex();

    @Select("""
            SELECT
                id,
                command,
                user_id,
                name,
                content,
                data_json,
                meta_json,
                access_grants_json,
                version_id,
                is_active,
                created_at,
                updated_at
            FROM prompt
            WHERE user_id = #{userId}
            ORDER BY updated_at DESC, created_at DESC, id ASC
            """)
    @Results(id = "promptResultMap", value = {
            @Result(property = "id", column = "id"),
            @Result(property = "command", column = "command"),
            @Result(property = "userId", column = "user_id"),
            @Result(property = "name", column = "name"),
            @Result(property = "content", column = "content"),
            @Result(property = "data", column = "data_json", javaType = Map.class, typeHandler = JsonMapTypeHandler.class),
            @Result(property = "meta", column = "meta_json", javaType = Map.class, typeHandler = JsonMapTypeHandler.class),
            @Result(property = "accessGrants", column = "access_grants_json", javaType = List.class, typeHandler = JsonListTypeHandler.class),
            @Result(property = "versionId", column = "version_id"),
            @Result(property = "isActive", column = "is_active"),
            @Result(property = "createdAt", column = "created_at"),
            @Result(property = "updatedAt", column = "updated_at")
    })
    List<Prompt> findByUserId(@Param("userId") String userId);

    @Select("""
            SELECT
                id,
                command,
                user_id,
                name,
                content,
                data_json,
                meta_json,
                access_grants_json,
                version_id,
                is_active,
                created_at,
                updated_at
            FROM prompt
            WHERE id = #{id}
            LIMIT 1
            """)
    @Results(id = "promptByIdResultMap", value = {
            @Result(property = "id", column = "id"),
            @Result(property = "command", column = "command"),
            @Result(property = "userId", column = "user_id"),
            @Result(property = "name", column = "name"),
            @Result(property = "content", column = "content"),
            @Result(property = "data", column = "data_json", javaType = Map.class, typeHandler = JsonMapTypeHandler.class),
            @Result(property = "meta", column = "meta_json", javaType = Map.class, typeHandler = JsonMapTypeHandler.class),
            @Result(property = "accessGrants", column = "access_grants_json", javaType = List.class, typeHandler = JsonListTypeHandler.class),
            @Result(property = "versionId", column = "version_id"),
            @Result(property = "isActive", column = "is_active"),
            @Result(property = "createdAt", column = "created_at"),
            @Result(property = "updatedAt", column = "updated_at")
    })
    Prompt findById(@Param("id") String id);

    @Select("""
            SELECT
                id,
                command,
                user_id,
                name,
                content,
                data_json,
                meta_json,
                access_grants_json,
                version_id,
                is_active,
                created_at,
                updated_at
            FROM prompt
            WHERE command = #{command}
            LIMIT 1
            """)
    @Results(id = "promptByCommandResultMap", value = {
            @Result(property = "id", column = "id"),
            @Result(property = "command", column = "command"),
            @Result(property = "userId", column = "user_id"),
            @Result(property = "name", column = "name"),
            @Result(property = "content", column = "content"),
            @Result(property = "data", column = "data_json", javaType = Map.class, typeHandler = JsonMapTypeHandler.class),
            @Result(property = "meta", column = "meta_json", javaType = Map.class, typeHandler = JsonMapTypeHandler.class),
            @Result(property = "accessGrants", column = "access_grants_json", javaType = List.class, typeHandler = JsonListTypeHandler.class),
            @Result(property = "versionId", column = "version_id"),
            @Result(property = "isActive", column = "is_active"),
            @Result(property = "createdAt", column = "created_at"),
            @Result(property = "updatedAt", column = "updated_at")
    })
    Prompt findByCommand(@Param("command") String command);

    @Select("""
            SELECT
                id,
                command,
                user_id,
                name,
                content,
                data_json,
                meta_json,
                access_grants_json,
                version_id,
                is_active,
                created_at,
                updated_at
            FROM prompt
            WHERE user_id = #{userId}
              AND command = #{command}
            LIMIT 1
            """)
    @ResultMap("promptByCommandResultMap")
    Prompt findByUserIdAndCommand(@Param("userId") String userId, @Param("command") String command);

    @Insert("""
            INSERT INTO prompt (
                id,
                command,
                user_id,
                name,
                content,
                data_json,
                meta_json,
                access_grants_json,
                version_id,
                is_active,
                created_at,
                updated_at
            ) VALUES (
                #{id},
                #{command},
                #{userId},
                #{name},
                #{content},
                #{data, typeHandler=com.mygpt.javabackend.common.util.JsonMapTypeHandler},
                #{meta, typeHandler=com.mygpt.javabackend.common.util.JsonMapTypeHandler},
                #{accessGrants, typeHandler=com.mygpt.javabackend.common.util.JsonListTypeHandler},
                #{versionId},
                #{isActive},
                #{createdAt},
                #{updatedAt}
            )
            """)
    int insert(Prompt prompt);

    @Update("""
            UPDATE prompt
            SET command = #{command},
                name = #{name},
                content = #{content},
                data_json = #{data, typeHandler=com.mygpt.javabackend.common.util.JsonMapTypeHandler},
                meta_json = #{meta, typeHandler=com.mygpt.javabackend.common.util.JsonMapTypeHandler},
                access_grants_json = #{accessGrants, typeHandler=com.mygpt.javabackend.common.util.JsonListTypeHandler},
                is_active = #{isActive},
                updated_at = #{updatedAt}
            WHERE id = #{id}
            """)
    int update(Prompt prompt);

    @Update("""
            UPDATE prompt
            SET is_active = #{isActive},
                updated_at = #{updatedAt}
            WHERE id = #{id}
            """)
    int updateActiveStatusById(@Param("id") String id, @Param("isActive") Boolean isActive, @Param("updatedAt") Long updatedAt);

    @Delete("DELETE FROM prompt WHERE id = #{id}")
    int deleteById(@Param("id") String id);
}
