package com.mygpt.javabackend.auth.repository;

import java.util.Map;

import com.mygpt.javabackend.auth.entity.AuthUser;
import com.mygpt.javabackend.common.util.JsonMapTypeHandler;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Result;
import org.apache.ibatis.annotations.ResultMap;
import org.apache.ibatis.annotations.Results;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/**
 * 负责认证模块的用户基础读写操作。
 */
@Mapper
public interface UserRepository {

    /**
     * 根据邮箱查询有效用户，用于登录和注册查重。
     */
    @Select("""
            SELECT
                id,
                email,
                password_hash,
                name,
                role,
                status,
                profile_image_url,
                timezone,
                permissions_json,
                last_login_at,
                created_at,
                updated_at,
                deleted
            FROM sys_user
            WHERE email = #{email}
              AND deleted = 0
            LIMIT 1
            """)
    @Results(id = "authUserResultMap", value = {
            @Result(property = "id", column = "id"),
            @Result(property = "email", column = "email"),
            @Result(property = "passwordHash", column = "password_hash"),
            @Result(property = "name", column = "name"),
            @Result(property = "role", column = "role"),
            @Result(property = "status", column = "status"),
            @Result(property = "profileImageUrl", column = "profile_image_url"),
            @Result(property = "timezone", column = "timezone"),
            @Result(
                    property = "permissionsJson",
                    column = "permissions_json",
                    javaType = Map.class,
                    typeHandler = JsonMapTypeHandler.class
            ),
            @Result(property = "lastLoginAt", column = "last_login_at"),
            @Result(property = "createdAt", column = "created_at"),
            @Result(property = "updatedAt", column = "updated_at"),
            @Result(property = "deleted", column = "deleted")
    })
    AuthUser findByEmail(String email);

    /**
     * 根据主键查询用户，用于登录态恢复和 token 对应用户加载。
     */
    @Select("""
            SELECT
                id,
                email,
                password_hash,
                name,
                role,
                status,
                profile_image_url,
                timezone,
                permissions_json,
                last_login_at,
                created_at,
                updated_at,
                deleted
            FROM sys_user
            WHERE id = #{id}
              AND deleted = 0
            LIMIT 1
            """)
    @Results(id = "authUserByIdResultMap", value = {
            @Result(property = "id", column = "id"),
            @Result(property = "email", column = "email"),
            @Result(property = "passwordHash", column = "password_hash"),
            @Result(property = "name", column = "name"),
            @Result(property = "role", column = "role"),
            @Result(property = "status", column = "status"),
            @Result(property = "profileImageUrl", column = "profile_image_url"),
            @Result(property = "timezone", column = "timezone"),
            @Result(
                    property = "permissionsJson",
                    column = "permissions_json",
                    javaType = Map.class,
                    typeHandler = JsonMapTypeHandler.class
            ),
            @Result(property = "lastLoginAt", column = "last_login_at"),
            @Result(property = "createdAt", column = "created_at"),
            @Result(property = "updatedAt", column = "updated_at"),
            @Result(property = "deleted", column = "deleted")
    })
    AuthUser findById(String id);

    /**
     * 查询全部未删除用户，供第二阶段后台用户管理接口复用。
     */
    @Select("""
            SELECT
                id,
                email,
                password_hash,
                name,
                role,
                status,
                profile_image_url,
                timezone,
                permissions_json,
                last_login_at,
                created_at,
                updated_at,
                deleted
            FROM sys_user
            WHERE deleted = 0
            ORDER BY created_at DESC, id ASC
            """)
    @ResultMap("authUserResultMap")
    java.util.List<AuthUser> findAllActiveUsers();

    /**
     * 新增用户记录，注册成功后可直接用于自动登录。
     */
    @Insert("""
            INSERT INTO sys_user (
                id,
                email,
                password_hash,
                name,
                role,
                status,
                profile_image_url,
                timezone,
                permissions_json,
                last_login_at,
                created_at,
                updated_at,
                deleted
            ) VALUES (
                #{id},
                #{email},
                #{passwordHash},
                #{name},
                #{role},
                #{status},
                #{profileImageUrl},
                #{timezone},
                #{permissionsJson, typeHandler=com.mygpt.javabackend.common.util.JsonMapTypeHandler},
                #{lastLoginAt},
                #{createdAt},
                #{updatedAt},
                #{deleted}
            )
            """)
    int insert(AuthUser authUser);

    /**
     * 记录最近登录时间，便于后续做登录态分析和账户审计。
     */
    @Update("""
            UPDATE sys_user
            SET last_login_at = #{lastLoginAt},
                updated_at = #{updatedAt}
            WHERE id = #{id}
            """)
    int updateLoginInfo(AuthUser authUser);

    /**
     * 更新当前用户可编辑的基础资料字段，当前阶段仅开放昵称和头像地址。
     */
    @Update("""
            UPDATE sys_user
            SET name = #{name},
                profile_image_url = #{profileImageUrl},
                updated_at = #{updatedAt}
            WHERE id = #{id}
              AND deleted = 0
            """)
    int updateProfile(AuthUser authUser);

    /**
     * 更新当前用户密码，密码入库前应由服务层完成哈希处理。
     */
    @Update("""
            UPDATE sys_user
            SET password_hash = #{passwordHash},
                updated_at = #{updatedAt}
            WHERE id = #{id}
              AND deleted = 0
            """)
    int updatePassword(AuthUser authUser);

    /**
     * 更新当前用户时区设置。
     */
    @Update("""
            UPDATE sys_user
            SET timezone = #{timezone},
                updated_at = #{updatedAt}
            WHERE id = #{id}
              AND deleted = 0
            """)
    int updateTimezone(AuthUser authUser);

    /**
     * 供管理员更新用户基础资料、角色、状态和权限快照。
     * 密码字段采用动态更新，避免未传时覆盖旧哈希。
     */
    @Update("""
            <script>
            UPDATE sys_user
            <set>
                email = #{email},
                name = #{name},
                role = #{role},
                status = #{status},
                profile_image_url = #{profileImageUrl},
                timezone = #{timezone},
                permissions_json = #{permissionsJson, typeHandler=com.mygpt.javabackend.common.util.JsonMapTypeHandler},
                <if test="passwordHash != null and passwordHash != ''">
                    password_hash = #{passwordHash},
                </if>
                updated_at = #{updatedAt}
            </set>
            WHERE id = #{id}
              AND deleted = 0
            </script>
            """)
    int updateByAdmin(AuthUser authUser);

    /**
     * 管理员单独更新用户角色。
     */
    @Update("""
            UPDATE sys_user
            SET role = #{role},
                updated_at = #{updatedAt}
            WHERE id = #{id}
              AND deleted = 0
            """)
    int updateRoleById(@Param("id") String id, @Param("role") String role, @Param("updatedAt") Long updatedAt);

    /**
     * 逻辑删除指定用户。
     */
    @Update("""
            UPDATE sys_user
            SET deleted = 1,
                updated_at = #{updatedAt}
            WHERE id = #{id}
              AND deleted = 0
            """)
    int softDeleteById(@Param("id") String id, @Param("updatedAt") Long updatedAt);

    /**
     * 统计当前有效用户数量，用于前端启动时判断是否进入首次引导流程。
     */
    @Select("""
            SELECT COUNT(1)
            FROM sys_user
            WHERE deleted = 0
            """)
    int countActiveUsers();

    /**
     * 统计当前有效管理员数量，供启动引导判断是否需要创建初始管理员。
     */
    @Select("""
            SELECT COUNT(1)
            FROM sys_user
            WHERE deleted = 0
              AND role = 'admin'
            """)
    int countActiveAdmins();
}
