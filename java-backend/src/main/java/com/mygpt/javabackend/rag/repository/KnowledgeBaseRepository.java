package com.mygpt.javabackend.rag.repository;

import java.util.List;
import java.util.Map;

import com.mygpt.javabackend.common.util.JsonListTypeHandler;
import com.mygpt.javabackend.common.util.JsonMapTypeHandler;
import com.mygpt.javabackend.rag.entity.KnowledgeBase;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Result;
import org.apache.ibatis.annotations.Results;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/**
 * 负责 knowledge_base 表的读写。
 */
@Mapper
public interface KnowledgeBaseRepository {

    /**
     * 新增知识库。
     */
    @Insert("""
            INSERT INTO knowledge_base (
                id,
                user_id,
                name,
                description,
                access_grants_json,
                data_json,
                created_at,
                updated_at,
                deleted
            ) VALUES (
                #{id},
                #{userId},
                #{name},
                #{description},
                #{accessGrantsJson, typeHandler=com.mygpt.javabackend.common.util.JsonListTypeHandler},
                #{dataJson, typeHandler=com.mygpt.javabackend.common.util.JsonMapTypeHandler},
                #{createdAt},
                #{updatedAt},
                #{deleted}
            )
            """)
    int insert(KnowledgeBase knowledgeBase);

    /**
     * 查询当前用户的单个知识库。
     */
    @Select("""
            SELECT
                id,
                user_id,
                name,
                description,
                access_grants_json,
                data_json,
                created_at,
                updated_at,
                deleted
            FROM knowledge_base
            WHERE id = #{id}
              AND user_id = #{userId}
              AND deleted = 0
            LIMIT 1
            """)
    @Results(id = "knowledgeBaseResultMap", value = {
            @Result(property = "id", column = "id"),
            @Result(property = "userId", column = "user_id"),
            @Result(property = "name", column = "name"),
            @Result(property = "description", column = "description"),
            @Result(property = "accessGrantsJson", column = "access_grants_json", javaType = List.class, typeHandler = JsonListTypeHandler.class),
            @Result(property = "dataJson", column = "data_json", javaType = Map.class, typeHandler = JsonMapTypeHandler.class),
            @Result(property = "createdAt", column = "created_at"),
            @Result(property = "updatedAt", column = "updated_at"),
            @Result(property = "deleted", column = "deleted")
    })
    KnowledgeBase findByIdAndUserId(@Param("id") String id, @Param("userId") String userId);

    /**
     * 按知识库 ID 查询资源本身，供统一资源鉴权服务判断 owner 与 access_grants。
     */
    @Select("""
            SELECT
                id,
                user_id,
                name,
                description,
                access_grants_json,
                data_json,
                created_at,
                updated_at,
                deleted
            FROM knowledge_base
            WHERE id = #{id}
              AND deleted = 0
            LIMIT 1
            """)
    @Results(id = "knowledgeBaseByIdResultMap", value = {
            @Result(property = "id", column = "id"),
            @Result(property = "userId", column = "user_id"),
            @Result(property = "name", column = "name"),
            @Result(property = "description", column = "description"),
            @Result(property = "accessGrantsJson", column = "access_grants_json", javaType = List.class, typeHandler = JsonListTypeHandler.class),
            @Result(property = "dataJson", column = "data_json", javaType = Map.class, typeHandler = JsonMapTypeHandler.class),
            @Result(property = "createdAt", column = "created_at"),
            @Result(property = "updatedAt", column = "updated_at"),
            @Result(property = "deleted", column = "deleted")
    })
    KnowledgeBase findById(@Param("id") String id);

    /**
     * 查询当前用户的知识库列表。
     */
    @Select("""
            SELECT
                id,
                user_id,
                name,
                description,
                access_grants_json,
                data_json,
                created_at,
                updated_at,
                deleted
            FROM knowledge_base
            WHERE user_id = #{userId}
              AND deleted = 0
            ORDER BY updated_at DESC, created_at DESC
            LIMIT #{limit} OFFSET #{offset}
            """)
    @Results(id = "knowledgeBaseListResultMap", value = {
            @Result(property = "id", column = "id"),
            @Result(property = "userId", column = "user_id"),
            @Result(property = "name", column = "name"),
            @Result(property = "description", column = "description"),
            @Result(property = "accessGrantsJson", column = "access_grants_json", javaType = List.class, typeHandler = JsonListTypeHandler.class),
            @Result(property = "dataJson", column = "data_json", javaType = Map.class, typeHandler = JsonMapTypeHandler.class),
            @Result(property = "createdAt", column = "created_at"),
            @Result(property = "updatedAt", column = "updated_at"),
            @Result(property = "deleted", column = "deleted")
    })
    List<KnowledgeBase> findListByUserId(
            @Param("userId") String userId,
            @Param("offset") int offset,
            @Param("limit") int limit
    );

    /**
     * 按名称或描述搜索知识库。
     */
    @Select("""
            SELECT
                id,
                user_id,
                name,
                description,
                access_grants_json,
                data_json,
                created_at,
                updated_at,
                deleted
            FROM knowledge_base
            WHERE user_id = #{userId}
              AND deleted = 0
              AND (name LIKE #{queryLike} OR description LIKE #{queryLike})
            ORDER BY updated_at DESC, created_at DESC
            LIMIT #{limit} OFFSET #{offset}
            """)
    @Results(id = "knowledgeBaseSearchResultMap", value = {
            @Result(property = "id", column = "id"),
            @Result(property = "userId", column = "user_id"),
            @Result(property = "name", column = "name"),
            @Result(property = "description", column = "description"),
            @Result(property = "accessGrantsJson", column = "access_grants_json", javaType = List.class, typeHandler = JsonListTypeHandler.class),
            @Result(property = "dataJson", column = "data_json", javaType = Map.class, typeHandler = JsonMapTypeHandler.class),
            @Result(property = "createdAt", column = "created_at"),
            @Result(property = "updatedAt", column = "updated_at"),
            @Result(property = "deleted", column = "deleted")
    })
    List<KnowledgeBase> searchByUserId(
            @Param("userId") String userId,
            @Param("queryLike") String queryLike,
            @Param("offset") int offset,
            @Param("limit") int limit
    );

    /**
     * 更新知识库基础信息。
     */
    @Update("""
            UPDATE knowledge_base
            SET name = #{name},
                description = #{description},
                access_grants_json = #{accessGrantsJson, typeHandler=com.mygpt.javabackend.common.util.JsonListTypeHandler},
                data_json = #{dataJson, typeHandler=com.mygpt.javabackend.common.util.JsonMapTypeHandler},
                updated_at = #{updatedAt}
            WHERE id = #{id}
              AND user_id = #{userId}
              AND deleted = 0
            """)
    int updateByIdAndUserId(KnowledgeBase knowledgeBase);

    /**
     * 仅更新知识库权限。
     */
    @Update("""
            UPDATE knowledge_base
            SET access_grants_json = #{accessGrantsJson, typeHandler=com.mygpt.javabackend.common.util.JsonListTypeHandler},
                updated_at = #{updatedAt}
            WHERE id = #{id}
              AND user_id = #{userId}
              AND deleted = 0
            """)
    int updateAccessByIdAndUserId(KnowledgeBase knowledgeBase);

    /**
     * 软删除知识库。
     */
    @Update("""
            UPDATE knowledge_base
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
}
