package com.mygpt.javabackend.model.repository;

import java.util.List;
import java.util.Map;

import com.mygpt.javabackend.common.util.JsonListTypeHandler;
import com.mygpt.javabackend.common.util.JsonMapTypeHandler;
import com.mygpt.javabackend.model.entity.ModelConfig;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Result;
import org.apache.ibatis.annotations.ResultMap;
import org.apache.ibatis.annotations.Results;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/**
 * 负责读取模型配置表中的第一阶段展示字段。
 */
@Mapper
public interface ModelConfigRepository {

    /**
     * 查询当前启用且未删除的模型列表。
     */
    @Select("""
            SELECT
                id,
                base_model_id,
                name,
                provider,
                description,
                profile_image_url,
                meta_json,
                params_json,
                access_grants_json,
                is_active,
                is_deleted,
                created_at,
                updated_at
            FROM model_config
            WHERE is_active = 1
              AND is_deleted = 0
            ORDER BY updated_at DESC, created_at DESC, id ASC
            """)
    @Results(id = "modelConfigResultMap", value = {
            @Result(property = "id", column = "id"),
            @Result(property = "baseModelId", column = "base_model_id"),
            @Result(property = "name", column = "name"),
            @Result(property = "provider", column = "provider"),
            @Result(property = "description", column = "description"),
            @Result(property = "profileImageUrl", column = "profile_image_url"),
            @Result(property = "metaJson", column = "meta_json", javaType = Map.class, typeHandler = JsonMapTypeHandler.class),
            @Result(property = "paramsJson", column = "params_json", javaType = Map.class, typeHandler = JsonMapTypeHandler.class),
            @Result(property = "accessGrantsJson", column = "access_grants_json", javaType = List.class, typeHandler = JsonListTypeHandler.class),
            @Result(property = "isActive", column = "is_active"),
            @Result(property = "isDeleted", column = "is_deleted"),
            @Result(property = "createdAt", column = "created_at"),
            @Result(property = "updatedAt", column = "updated_at")
    })
    List<ModelConfig> findActiveModels();

    /**
     * 查询全部未删除模型，供第二阶段后台管理接口做筛选、排序和标签聚合。
     */
    @Select("""
            SELECT
                id,
                base_model_id,
                name,
                provider,
                description,
                profile_image_url,
                meta_json,
                params_json,
                access_grants_json,
                is_active,
                is_deleted,
                created_at,
                updated_at
            FROM model_config
            WHERE is_deleted = 0
            ORDER BY updated_at DESC, created_at DESC, id ASC
            """)
    @ResultMap("modelConfigResultMap")
    List<ModelConfig> findAllNotDeleted();

    /**
     * 查询单个模型配置，用于模型头像接口读取头像地址。
     */
    @Select("""
            SELECT
                id,
                base_model_id,
                name,
                provider,
                description,
                profile_image_url,
                meta_json,
                params_json,
                access_grants_json,
                is_active,
                is_deleted,
                created_at,
                updated_at
            FROM model_config
            WHERE id = #{id}
              AND is_deleted = 0
            LIMIT 1
            """)
    @Results(id = "modelConfigByIdResultMap", value = {
            @Result(property = "id", column = "id"),
            @Result(property = "baseModelId", column = "base_model_id"),
            @Result(property = "name", column = "name"),
            @Result(property = "provider", column = "provider"),
            @Result(property = "description", column = "description"),
            @Result(property = "profileImageUrl", column = "profile_image_url"),
            @Result(property = "metaJson", column = "meta_json", javaType = Map.class, typeHandler = JsonMapTypeHandler.class),
            @Result(property = "paramsJson", column = "params_json", javaType = Map.class, typeHandler = JsonMapTypeHandler.class),
            @Result(property = "accessGrantsJson", column = "access_grants_json", javaType = List.class, typeHandler = JsonListTypeHandler.class),
            @Result(property = "isActive", column = "is_active"),
            @Result(property = "isDeleted", column = "is_deleted"),
            @Result(property = "createdAt", column = "created_at"),
            @Result(property = "updatedAt", column = "updated_at")
    })
    ModelConfig findById(String id);

    /**
     * 按主键查询模型配置，不过滤逻辑删除状态。
     * 创建模型时需要识别历史软删除记录，否则同一个 ID 再次添加会撞上 MySQL 主键。
     */
    @Select("""
            SELECT
                id,
                base_model_id,
                name,
                provider,
                description,
                profile_image_url,
                meta_json,
                params_json,
                access_grants_json,
                is_active,
                is_deleted,
                created_at,
                updated_at
            FROM model_config
            WHERE id = #{id}
            LIMIT 1
            """)
    @ResultMap("modelConfigResultMap")
    ModelConfig findAnyById(String id);

    /**
     * 新增模型配置。
     */
    @Insert("""
            INSERT INTO model_config (
                id,
                base_model_id,
                name,
                provider,
                description,
                profile_image_url,
                meta_json,
                params_json,
                access_grants_json,
                is_active,
                is_deleted,
                created_at,
                updated_at
            ) VALUES (
                #{id},
                #{baseModelId},
                #{name},
                #{provider},
                #{description},
                #{profileImageUrl},
                #{metaJson, typeHandler=com.mygpt.javabackend.common.util.JsonMapTypeHandler},
                #{paramsJson, typeHandler=com.mygpt.javabackend.common.util.JsonMapTypeHandler},
                #{accessGrantsJson, typeHandler=com.mygpt.javabackend.common.util.JsonListTypeHandler},
                #{isActive},
                #{isDeleted},
                #{createdAt},
                #{updatedAt}
            )
            """)
    int insert(ModelConfig modelConfig);

    /**
     * 恢复并覆盖一条历史软删除模型配置。
     * 这条 SQL 不带 is_deleted = 0 条件，专门用于“删除后重新添加同 ID 模型”的场景。
     */
    @Update("""
            UPDATE model_config
            SET base_model_id = #{baseModelId},
                name = #{name},
                provider = #{provider},
                description = #{description},
                profile_image_url = #{profileImageUrl},
                meta_json = #{metaJson, typeHandler=com.mygpt.javabackend.common.util.JsonMapTypeHandler},
                params_json = #{paramsJson, typeHandler=com.mygpt.javabackend.common.util.JsonMapTypeHandler},
                access_grants_json = #{accessGrantsJson, typeHandler=com.mygpt.javabackend.common.util.JsonListTypeHandler},
                is_active = #{isActive},
                is_deleted = 0,
                created_at = #{createdAt},
                updated_at = #{updatedAt}
            WHERE id = #{id}
            """)
    int restoreDeleted(ModelConfig modelConfig);

    /**
     * 更新模型主体配置。
     */
    @Update("""
            UPDATE model_config
            SET base_model_id = #{baseModelId},
                name = #{name},
                provider = #{provider},
                description = #{description},
                profile_image_url = #{profileImageUrl},
                meta_json = #{metaJson, typeHandler=com.mygpt.javabackend.common.util.JsonMapTypeHandler},
                params_json = #{paramsJson, typeHandler=com.mygpt.javabackend.common.util.JsonMapTypeHandler},
                access_grants_json = #{accessGrantsJson, typeHandler=com.mygpt.javabackend.common.util.JsonListTypeHandler},
                is_active = #{isActive},
                updated_at = #{updatedAt}
            WHERE id = #{id}
              AND is_deleted = 0
            """)
    int update(ModelConfig modelConfig);

    /**
     * 单独更新模型授权配置，供访问控制接口使用。
     */
    @Update("""
            UPDATE model_config
            SET access_grants_json = #{accessGrantsJson, typeHandler=com.mygpt.javabackend.common.util.JsonListTypeHandler},
                updated_at = #{updatedAt}
            WHERE id = #{id}
              AND is_deleted = 0
            """)
    int updateAccessGrantsById(
            @Param("id") String id,
            @Param("accessGrantsJson") List<Object> accessGrantsJson,
            @Param("updatedAt") Long updatedAt
    );

    /**
     * 更新模型启用状态。
     */
    @Update("""
            UPDATE model_config
            SET is_active = #{isActive},
                updated_at = #{updatedAt}
            WHERE id = #{id}
              AND is_deleted = 0
            """)
    int updateActiveStatusById(
            @Param("id") String id,
            @Param("isActive") Boolean isActive,
            @Param("updatedAt") Long updatedAt
    );

    /**
     * 逻辑删除单个模型。
     */
    @Update("""
            UPDATE model_config
            SET is_deleted = 1,
                updated_at = #{updatedAt}
            WHERE id = #{id}
              AND is_deleted = 0
            """)
    int softDeleteById(@Param("id") String id, @Param("updatedAt") Long updatedAt);

    /**
     * 逻辑删除全部模型配置。
     */
    @Update("""
            UPDATE model_config
            SET is_deleted = 1,
                updated_at = #{updatedAt}
            WHERE is_deleted = 0
            """)
    int softDeleteAll(@Param("updatedAt") Long updatedAt);
}
