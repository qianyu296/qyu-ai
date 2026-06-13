package com.mygpt.javabackend.membership.repository;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface MembershipUsageDailyRepository {

    @Select("""
            SELECT COALESCE(used_count, 0)
            FROM membership_usage_daily
            WHERE user_id = #{userId}
              AND usage_date = #{usageDate}
              AND usage_type = #{usageType}
            LIMIT 1
            """)
    Integer findUsedCount(
            @Param("userId") String userId,
            @Param("usageDate") String usageDate,
            @Param("usageType") String usageType
    );

    @Insert("""
            INSERT INTO membership_usage_daily (
                id, user_id, usage_date, usage_type, used_count, created_at, updated_at
            ) VALUES (
                #{id}, #{userId}, #{usageDate}, #{usageType}, 0, #{now}, #{now}
            )
            ON DUPLICATE KEY UPDATE updated_at = updated_at
            """)
    int ensureRow(
            @Param("id") String id,
            @Param("userId") String userId,
            @Param("usageDate") String usageDate,
            @Param("usageType") String usageType,
            @Param("now") Long now
    );

    @Update("""
            UPDATE membership_usage_daily
            SET used_count = used_count + #{delta},
                updated_at = #{now}
            WHERE user_id = #{userId}
              AND usage_date = #{usageDate}
              AND usage_type = #{usageType}
              AND (#{limitCount} < 0 OR used_count + #{delta} <= #{limitCount})
            """)
    int incrementWithinLimit(
            @Param("userId") String userId,
            @Param("usageDate") String usageDate,
            @Param("usageType") String usageType,
            @Param("delta") int delta,
            @Param("limitCount") int limitCount,
            @Param("now") Long now
    );
}
