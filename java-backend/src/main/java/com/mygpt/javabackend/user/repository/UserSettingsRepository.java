package com.mygpt.javabackend.user.repository;

import java.util.Map;

import com.mygpt.javabackend.common.util.JsonMapTypeHandler;
import com.mygpt.javabackend.user.entity.UserSettings;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Result;
import org.apache.ibatis.annotations.Results;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/**
 * 负责 user_settings 表的基础读写。
 */
@Mapper
public interface UserSettingsRepository {

    /**
     * 根据用户 ID 查询设置记录。
     */
    @Select("""
            SELECT
                id,
                user_id,
                settings_json,
                created_at,
                updated_at
            FROM user_settings
            WHERE user_id = #{userId}
            LIMIT 1
            """)
    @Results(id = "userSettingsResultMap", value = {
            @Result(property = "id", column = "id"),
            @Result(property = "userId", column = "user_id"),
            @Result(
                    property = "settingsJson",
                    column = "settings_json",
                    javaType = Map.class,
                    typeHandler = JsonMapTypeHandler.class
            ),
            @Result(property = "createdAt", column = "created_at"),
            @Result(property = "updatedAt", column = "updated_at")
    })
    UserSettings findByUserId(String userId);

    /**
     * 新增用户设置记录。
     */
    @Insert("""
            INSERT INTO user_settings (
                id,
                user_id,
                settings_json,
                created_at,
                updated_at
            ) VALUES (
                #{id},
                #{userId},
                #{settingsJson, typeHandler=com.mygpt.javabackend.common.util.JsonMapTypeHandler},
                #{createdAt},
                #{updatedAt}
            )
            """)
    int insert(UserSettings userSettings);

    /**
     * 更新整包用户设置 JSON。
     */
    @Update("""
            UPDATE user_settings
            SET settings_json = #{settingsJson, typeHandler=com.mygpt.javabackend.common.util.JsonMapTypeHandler},
                updated_at = #{updatedAt}
            WHERE user_id = #{userId}
            """)
    int updateByUserId(UserSettings userSettings);
}
