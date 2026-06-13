package com.mygpt.javabackend.openai.repository;

import java.util.List;

import com.mygpt.javabackend.common.security.EncryptedStringTypeHandler;
import com.mygpt.javabackend.openai.entity.OpenAiUpstream;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Result;
import org.apache.ibatis.annotations.Results;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/**
 * 负责 OpenAI 上游渠道表的建表、查询和覆盖保存。
 */
@Mapper
public interface OpenAiUpstreamRepository {

    @Update("""
            CREATE TABLE IF NOT EXISTS openai_upstream (
                id VARCHAR(64) NOT NULL PRIMARY KEY,
                name VARCHAR(255) NOT NULL,
                base_url TEXT NOT NULL,
                api_key TEXT NOT NULL,
                enabled TINYINT(1) NOT NULL DEFAULT 1,
                is_default TINYINT(1) NOT NULL DEFAULT 0,
                is_deleted TINYINT(1) NOT NULL DEFAULT 0,
                created_at BIGINT NOT NULL,
                updated_at BIGINT NOT NULL
            )
            """)
    void ensureTable();

    @Select("""
            SELECT
                id,
                name,
                base_url,
                api_key,
                enabled,
                is_default,
                is_deleted,
                created_at,
                updated_at
            FROM openai_upstream
            WHERE is_deleted = 0
            ORDER BY is_default DESC, updated_at DESC, created_at DESC, id ASC
            """)
    @Results(id = "openAiUpstreamResultMap", value = {
            @Result(property = "id", column = "id"),
            @Result(property = "name", column = "name"),
            @Result(property = "baseUrl", column = "base_url"),
            // api_key 列在落库时加密、读取时解密，由 EncryptedStringTypeHandler 透明处理。
            @Result(property = "apiKey", column = "api_key", typeHandler = EncryptedStringTypeHandler.class),
            @Result(property = "enabled", column = "enabled"),
            @Result(property = "isDefault", column = "is_default"),
            @Result(property = "isDeleted", column = "is_deleted"),
            @Result(property = "createdAt", column = "created_at"),
            @Result(property = "updatedAt", column = "updated_at")
    })
    List<OpenAiUpstream> findAllNotDeleted();

    @Select("""
            SELECT COUNT(1)
            FROM openai_upstream
            WHERE is_deleted = 0
            """)
    int countNotDeleted();

    @Delete("DELETE FROM openai_upstream")
    int deleteAll();

    @Insert("""
            INSERT INTO openai_upstream (
                id,
                name,
                base_url,
                api_key,
                enabled,
                is_default,
                is_deleted,
                created_at,
                updated_at
            ) VALUES (
                #{id},
                #{name},
                #{baseUrl},
                #{apiKey,typeHandler=com.mygpt.javabackend.common.security.EncryptedStringTypeHandler},
                #{enabled},
                #{isDefault},
                #{isDeleted},
                #{createdAt},
                #{updatedAt}
            )
            """)
    int insert(OpenAiUpstream upstream);

    /**
     * 读取所有行的原始 api_key（不经解密 TypeHandler），供迁移任务判断是否仍为明文。
     */
    @Select("SELECT id AS id, api_key AS apiKey FROM openai_upstream")
    @Results({
            @Result(property = "id", column = "id"),
            @Result(property = "apiKey", column = "apiKey")
    })
    List<OpenAiUpstream> findRawApiKeys();

    /**
     * 按 id 重写单行 api_key，写入时经 EncryptedStringTypeHandler 加密。
     */
    @Update("""
            UPDATE openai_upstream
            SET api_key = #{apiKey,typeHandler=com.mygpt.javabackend.common.security.EncryptedStringTypeHandler}
            WHERE id = #{id}
            """)
    int updateApiKeyById(@Param("id") String id, @Param("apiKey") String apiKey);
}
