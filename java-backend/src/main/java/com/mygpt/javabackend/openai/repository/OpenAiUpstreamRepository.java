package com.mygpt.javabackend.openai.repository;

import java.util.List;

import com.mygpt.javabackend.openai.entity.OpenAiUpstream;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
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
            @Result(property = "apiKey", column = "api_key"),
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
                #{apiKey},
                #{enabled},
                #{isDefault},
                #{isDeleted},
                #{createdAt},
                #{updatedAt}
            )
            """)
    int insert(OpenAiUpstream upstream);
}
