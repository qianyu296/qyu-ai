package com.mygpt.javabackend.system.repository;

import java.util.Map;

import com.mygpt.javabackend.common.util.JsonMapTypeHandler;
import com.mygpt.javabackend.system.entity.SystemConfigEntry;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Result;
import org.apache.ibatis.annotations.Results;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/**
 * 负责读取和保存 system_config 表中的平台配置。
 */
@Mapper
public interface SystemConfigRepository {

    /**
     * 按配置键读取配置项。
     */
    @Select("""
            SELECT
                id,
                config_key,
                config_value,
                description,
                created_at,
                updated_at
            FROM system_config
            WHERE config_key = #{configKey}
            LIMIT 1
            """)
    @Results(id = "systemConfigEntryResultMap", value = {
            @Result(property = "id", column = "id"),
            @Result(property = "configKey", column = "config_key"),
            @Result(property = "configValue", column = "config_value", javaType = Map.class, typeHandler = JsonMapTypeHandler.class),
            @Result(property = "description", column = "description"),
            @Result(property = "createdAt", column = "created_at"),
            @Result(property = "updatedAt", column = "updated_at")
    })
    SystemConfigEntry findByConfigKey(@Param("configKey") String configKey);

    /**
     * 插入新的配置项。
     */
    @Insert("""
            INSERT INTO system_config (
                id,
                config_key,
                config_value,
                description,
                created_at,
                updated_at
            ) VALUES (
                #{id},
                #{configKey},
                #{configValue, typeHandler=com.mygpt.javabackend.common.util.JsonMapTypeHandler},
                #{description},
                #{createdAt},
                #{updatedAt}
            )
            """)
    int insert(SystemConfigEntry entry);

    /**
     * 按配置键更新配置值。
     */
    @Update("""
            UPDATE system_config
            SET config_value = #{configValue, typeHandler=com.mygpt.javabackend.common.util.JsonMapTypeHandler},
                description = #{description},
                updated_at = #{updatedAt}
            WHERE config_key = #{configKey}
            """)
    int updateByConfigKey(SystemConfigEntry entry);
}
