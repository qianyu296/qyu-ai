package com.mygpt.javabackend.membership.repository;

import java.util.List;

import com.mygpt.javabackend.membership.entity.MembershipActivationCode;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Result;
import org.apache.ibatis.annotations.ResultMap;
import org.apache.ibatis.annotations.Results;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface MembershipActivationCodeRepository {

    @Select("""
            <script>
            SELECT id, code, plan_code, duration_days, status, code_expires_at,
                   used_by_user_id, used_by_email, used_at, note, source,
                   created_by, updated_by, created_at, updated_at, deleted
            FROM membership_activation_code
            WHERE deleted = 0
            <if test="status != null and status != ''">
              AND status = #{status}
            </if>
            <if test="query != null and query != ''">
              AND (
                LOWER(code) LIKE CONCAT('%', LOWER(#{query}), '%')
                OR LOWER(plan_code) LIKE CONCAT('%', LOWER(#{query}), '%')
                OR LOWER(COALESCE(used_by_email, '')) LIKE CONCAT('%', LOWER(#{query}), '%')
                OR LOWER(COALESCE(note, '')) LIKE CONCAT('%', LOWER(#{query}), '%')
              )
            </if>
            ORDER BY created_at DESC, id ASC
            LIMIT #{limit} OFFSET #{offset}
            </script>
            """)
    @Results(id = "membershipActivationCodeResultMap", value = {
            @Result(property = "id", column = "id"),
            @Result(property = "code", column = "code"),
            @Result(property = "planCode", column = "plan_code"),
            @Result(property = "durationDays", column = "duration_days"),
            @Result(property = "status", column = "status"),
            @Result(property = "codeExpiresAt", column = "code_expires_at"),
            @Result(property = "usedByUserId", column = "used_by_user_id"),
            @Result(property = "usedByEmail", column = "used_by_email"),
            @Result(property = "usedAt", column = "used_at"),
            @Result(property = "note", column = "note"),
            @Result(property = "source", column = "source"),
            @Result(property = "createdBy", column = "created_by"),
            @Result(property = "updatedBy", column = "updated_by"),
            @Result(property = "createdAt", column = "created_at"),
            @Result(property = "updatedAt", column = "updated_at"),
            @Result(property = "deleted", column = "deleted")
    })
    List<MembershipActivationCode> findRecent(
            @Param("query") String query,
            @Param("status") String status,
            @Param("offset") int offset,
            @Param("limit") int limit
    );

    @Select("""
            SELECT id, code, plan_code, duration_days, status, code_expires_at,
                   used_by_user_id, used_by_email, used_at, note, source,
                   created_by, updated_by, created_at, updated_at, deleted
            FROM membership_activation_code
            WHERE id = #{id}
              AND deleted = 0
            LIMIT 1
            """)
    @ResultMap("membershipActivationCodeResultMap")
    MembershipActivationCode findById(String id);

    @Select("""
            SELECT id, code, plan_code, duration_days, status, code_expires_at,
                   used_by_user_id, used_by_email, used_at, note, source,
                   created_by, updated_by, created_at, updated_at, deleted
            FROM membership_activation_code
            WHERE code = #{code}
              AND deleted = 0
            LIMIT 1
            """)
    @ResultMap("membershipActivationCodeResultMap")
    MembershipActivationCode findByCode(String code);

    @Insert("""
            INSERT INTO membership_activation_code (
                id, code, plan_code, duration_days, status, code_expires_at,
                used_by_user_id, used_by_email, used_at, note, source,
                created_by, updated_by, created_at, updated_at, deleted
            ) VALUES (
                #{id}, #{code}, #{planCode}, #{durationDays}, #{status}, #{codeExpiresAt},
                #{usedByUserId}, #{usedByEmail}, #{usedAt}, #{note}, #{source},
                #{createdBy}, #{updatedBy}, #{createdAt}, #{updatedAt}, #{deleted}
            )
            """)
    int insert(MembershipActivationCode activationCode);

    @Update("""
            UPDATE membership_activation_code
            SET plan_code = #{planCode},
                duration_days = #{durationDays},
                status = #{status},
                code_expires_at = #{codeExpiresAt},
                note = #{note},
                updated_by = #{updatedBy},
                updated_at = #{updatedAt}
            WHERE id = #{id}
              AND deleted = 0
            """)
    int update(MembershipActivationCode activationCode);

    @Update("""
            UPDATE membership_activation_code
            SET status = 'used',
                used_by_user_id = #{userId},
                used_by_email = #{email},
                used_at = #{now},
                updated_by = #{userId},
                updated_at = #{now}
            WHERE id = #{id}
              AND deleted = 0
              AND status = 'active'
              AND used_by_user_id IS NULL
              AND (code_expires_at IS NULL OR code_expires_at = 0 OR code_expires_at > #{now})
            """)
    int markUsed(
            @Param("id") String id,
            @Param("userId") String userId,
            @Param("email") String email,
            @Param("now") long now
    );

    @Update("""
            UPDATE membership_activation_code
            SET deleted = 1,
                status = 'disabled',
                updated_by = #{actorUserId},
                updated_at = #{updatedAt}
            WHERE id = #{id}
              AND deleted = 0
            """)
    int softDelete(
            @Param("id") String id,
            @Param("actorUserId") String actorUserId,
            @Param("updatedAt") long updatedAt
    );
}
