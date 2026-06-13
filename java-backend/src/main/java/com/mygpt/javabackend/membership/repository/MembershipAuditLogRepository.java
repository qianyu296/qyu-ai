package com.mygpt.javabackend.membership.repository;

import java.util.List;
import java.util.Map;

import com.mygpt.javabackend.common.util.JsonMapTypeHandler;
import com.mygpt.javabackend.membership.entity.MembershipAuditLog;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Result;
import org.apache.ibatis.annotations.Results;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface MembershipAuditLogRepository {

    @Insert("""
            INSERT INTO membership_audit_log (
                id, actor_user_id, actor_email, action, target_type, target_id,
                before_json, after_json, reason, ip_address, user_agent, created_at
            ) VALUES (
                #{id}, #{actorUserId}, #{actorEmail}, #{action}, #{targetType}, #{targetId},
                #{beforeJson, typeHandler=com.mygpt.javabackend.common.util.JsonMapTypeHandler},
                #{afterJson, typeHandler=com.mygpt.javabackend.common.util.JsonMapTypeHandler},
                #{reason}, #{ipAddress}, #{userAgent}, #{createdAt}
            )
            """)
    int insert(MembershipAuditLog log);

    @Select("""
            SELECT id, actor_user_id, actor_email, action, target_type, target_id,
                   before_json, after_json, reason, ip_address, user_agent, created_at
            FROM membership_audit_log
            ORDER BY created_at DESC
            LIMIT #{limit} OFFSET #{offset}
            """)
    @Results(id = "membershipAuditLogResultMap", value = {
            @Result(property = "id", column = "id"),
            @Result(property = "actorUserId", column = "actor_user_id"),
            @Result(property = "actorEmail", column = "actor_email"),
            @Result(property = "action", column = "action"),
            @Result(property = "targetType", column = "target_type"),
            @Result(property = "targetId", column = "target_id"),
            @Result(property = "beforeJson", column = "before_json", javaType = Map.class, typeHandler = JsonMapTypeHandler.class),
            @Result(property = "afterJson", column = "after_json", javaType = Map.class, typeHandler = JsonMapTypeHandler.class),
            @Result(property = "reason", column = "reason"),
            @Result(property = "ipAddress", column = "ip_address"),
            @Result(property = "userAgent", column = "user_agent"),
            @Result(property = "createdAt", column = "created_at")
    })
    List<MembershipAuditLog> findRecent(@Param("offset") int offset, @Param("limit") int limit);
}
