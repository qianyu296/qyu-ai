package com.mygpt.javabackend.membership.repository;

import java.util.List;
import java.util.Map;

import com.mygpt.javabackend.common.util.JsonMapTypeHandler;
import com.mygpt.javabackend.membership.entity.MembershipOrder;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Result;
import org.apache.ibatis.annotations.Results;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface MembershipOrderRepository {

    @Select("""
            SELECT id, user_id, plan_code, period_months, amount, currency, status,
                   payment_channel, external_order_no, paid_at, metadata_json, created_at, updated_at
            FROM membership_order
            ORDER BY created_at DESC
            LIMIT #{limit} OFFSET #{offset}
            """)
    @Results(id = "membershipOrderResultMap", value = {
            @Result(property = "id", column = "id"),
            @Result(property = "userId", column = "user_id"),
            @Result(property = "planCode", column = "plan_code"),
            @Result(property = "periodMonths", column = "period_months"),
            @Result(property = "amount", column = "amount"),
            @Result(property = "currency", column = "currency"),
            @Result(property = "status", column = "status"),
            @Result(property = "paymentChannel", column = "payment_channel"),
            @Result(property = "externalOrderNo", column = "external_order_no"),
            @Result(property = "paidAt", column = "paid_at"),
            @Result(property = "metadataJson", column = "metadata_json", javaType = Map.class, typeHandler = JsonMapTypeHandler.class),
            @Result(property = "createdAt", column = "created_at"),
            @Result(property = "updatedAt", column = "updated_at")
    })
    List<MembershipOrder> findRecent(@Param("offset") int offset, @Param("limit") int limit);
}
