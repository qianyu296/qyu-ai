package com.mygpt.javabackend.auth.repository;

import com.mygpt.javabackend.auth.entity.AuthToken;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/**
 * 管理 auth_token 表中的 API Key 等认证令牌记录。
 */
@Mapper
public interface AuthTokenRepository {

    /**
     * 查询当前用户仍然有效的 API Key。
     */
    @Select("""
            SELECT
                id,
                user_id,
                token_type,
                token_value,
                expires_at,
                created_at,
                revoked
            FROM auth_token
            WHERE user_id = #{userId}
              AND token_type = 'api_key'
              AND revoked = 0
            ORDER BY created_at DESC
            LIMIT 1
            """)
    AuthToken findActiveApiKeyByUserId(String userId);

    /**
     * 新建一条 API Key 记录。
     */
    @Insert("""
            INSERT INTO auth_token (
                id,
                user_id,
                token_type,
                token_value,
                expires_at,
                created_at,
                revoked
            ) VALUES (
                #{id},
                #{userId},
                #{tokenType},
                #{tokenValue},
                #{expiresAt},
                #{createdAt},
                #{revoked}
            )
            """)
    int insert(AuthToken authToken);

    /**
     * 将当前用户已有的 API Key 标记为失效，避免一人持有多把有效 key。
     */
    @Update("""
            UPDATE auth_token
            SET revoked = 1
            WHERE user_id = #{userId}
              AND token_type = 'api_key'
              AND revoked = 0
            """)
    int revokeActiveApiKeysByUserId(String userId);
}
