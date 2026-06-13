package com.mygpt.javabackend.membership.repository;

import java.util.Map;

import com.mygpt.javabackend.common.util.JsonMapTypeHandler;
import com.mygpt.javabackend.membership.entity.UserMembership;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Result;
import org.apache.ibatis.annotations.ResultMap;
import org.apache.ibatis.annotations.Results;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface UserMembershipRepository {

    @Select("""
            SELECT id, user_id, plan_code, status, starts_at, expires_at, benefit_overrides_json,
                   source, created_by, updated_by, created_at, updated_at, deleted
            FROM user_membership
            WHERE user_id = #{userId}
              AND deleted = 0
            LIMIT 1
            """)
    @Results(id = "userMembershipResultMap", value = {
            @Result(property = "id", column = "id"),
            @Result(property = "userId", column = "user_id"),
            @Result(property = "planCode", column = "plan_code"),
            @Result(property = "status", column = "status"),
            @Result(property = "startsAt", column = "starts_at"),
            @Result(property = "expiresAt", column = "expires_at"),
            @Result(property = "benefitOverridesJson", column = "benefit_overrides_json", javaType = Map.class, typeHandler = JsonMapTypeHandler.class),
            @Result(property = "source", column = "source"),
            @Result(property = "createdBy", column = "created_by"),
            @Result(property = "updatedBy", column = "updated_by"),
            @Result(property = "createdAt", column = "created_at"),
            @Result(property = "updatedAt", column = "updated_at"),
            @Result(property = "deleted", column = "deleted")
    })
    UserMembership findByUserId(String userId);

    @Select("""
            SELECT id, user_id, plan_code, status, starts_at, expires_at, benefit_overrides_json,
                   source, created_by, updated_by, created_at, updated_at, deleted
            FROM user_membership
            WHERE id = #{id}
            LIMIT 1
            """)
    @ResultMap("userMembershipResultMap")
    UserMembership findById(String id);

    @Insert("""
            INSERT INTO user_membership (
                id, user_id, plan_code, status, starts_at, expires_at, benefit_overrides_json,
                source, created_by, updated_by, created_at, updated_at, deleted
            ) VALUES (
                #{id}, #{userId}, #{planCode}, #{status}, #{startsAt}, #{expiresAt},
                #{benefitOverridesJson, typeHandler=com.mygpt.javabackend.common.util.JsonMapTypeHandler},
                #{source}, #{createdBy}, #{updatedBy}, #{createdAt}, #{updatedAt}, #{deleted}
            )
            """)
    int insert(UserMembership membership);

    @Insert("""
            INSERT INTO user_membership (
                id, user_id, plan_code, status, starts_at, expires_at, benefit_overrides_json,
                source, created_by, updated_by, created_at, updated_at, deleted
            ) VALUES (
                #{id}, #{userId}, #{planCode}, #{status}, #{startsAt}, #{expiresAt},
                #{benefitOverridesJson, typeHandler=com.mygpt.javabackend.common.util.JsonMapTypeHandler},
                #{source}, #{createdBy}, #{updatedBy}, #{createdAt}, #{updatedAt}, #{deleted}
            )
            ON DUPLICATE KEY UPDATE updated_at = updated_at
            """)
    int insertIgnore(UserMembership membership);

    @Update("""
            UPDATE user_membership
            SET plan_code = #{planCode},
                status = #{status},
                starts_at = #{startsAt},
                expires_at = #{expiresAt},
                benefit_overrides_json = #{benefitOverridesJson, typeHandler=com.mygpt.javabackend.common.util.JsonMapTypeHandler},
                source = #{source},
                updated_by = #{updatedBy},
                updated_at = #{updatedAt},
                deleted = #{deleted}
            WHERE id = #{id}
            """)
    int update(UserMembership membership);
}
