package com.mygpt.javabackend.membership.repository;

import java.util.List;
import java.util.Map;

import com.mygpt.javabackend.common.util.JsonListTypeHandler;
import com.mygpt.javabackend.common.util.JsonMapTypeHandler;
import com.mygpt.javabackend.membership.entity.MembershipPlan;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Result;
import org.apache.ibatis.annotations.ResultMap;
import org.apache.ibatis.annotations.Results;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface MembershipPlanRepository {

    @Select("""
            SELECT code, name, status, chat_enabled, image_generation_enabled, knowledge_enabled,
                   knowledge_document_limit, daily_image_limit, allowed_model_ids_json, benefits_json,
                   created_at, updated_at
            FROM membership_plan
            ORDER BY FIELD(code, 'normal', 'vip', 'svip'), code
            """)
    @Results(id = "membershipPlanResultMap", value = {
            @Result(property = "code", column = "code"),
            @Result(property = "name", column = "name"),
            @Result(property = "status", column = "status"),
            @Result(property = "chatEnabled", column = "chat_enabled"),
            @Result(property = "imageGenerationEnabled", column = "image_generation_enabled"),
            @Result(property = "knowledgeEnabled", column = "knowledge_enabled"),
            @Result(property = "knowledgeDocumentLimit", column = "knowledge_document_limit"),
            @Result(property = "dailyImageLimit", column = "daily_image_limit"),
            @Result(property = "allowedModelIdsJson", column = "allowed_model_ids_json", javaType = List.class, typeHandler = JsonListTypeHandler.class),
            @Result(property = "benefitsJson", column = "benefits_json", javaType = Map.class, typeHandler = JsonMapTypeHandler.class),
            @Result(property = "createdAt", column = "created_at"),
            @Result(property = "updatedAt", column = "updated_at")
    })
    List<MembershipPlan> findAll();

    @Select("""
            SELECT code, name, status, chat_enabled, image_generation_enabled, knowledge_enabled,
                   knowledge_document_limit, daily_image_limit, allowed_model_ids_json, benefits_json,
                   created_at, updated_at
            FROM membership_plan
            WHERE code = #{code}
            LIMIT 1
            """)
    @ResultMap("membershipPlanResultMap")
    MembershipPlan findByCode(String code);

    @Insert("""
            INSERT INTO membership_plan (
                code, name, status, chat_enabled, image_generation_enabled, knowledge_enabled,
                knowledge_document_limit, daily_image_limit, allowed_model_ids_json, benefits_json,
                created_at, updated_at
            ) VALUES (
                #{code}, #{name}, #{status}, #{chatEnabled}, #{imageGenerationEnabled}, #{knowledgeEnabled},
                #{knowledgeDocumentLimit}, #{dailyImageLimit},
                #{allowedModelIdsJson, typeHandler=com.mygpt.javabackend.common.util.JsonListTypeHandler},
                #{benefitsJson, typeHandler=com.mygpt.javabackend.common.util.JsonMapTypeHandler},
                #{createdAt}, #{updatedAt}
            )
            """)
    int insert(MembershipPlan plan);

    @Update("""
            UPDATE membership_plan
            SET name = #{name},
                status = #{status},
                chat_enabled = #{chatEnabled},
                image_generation_enabled = #{imageGenerationEnabled},
                knowledge_enabled = #{knowledgeEnabled},
                knowledge_document_limit = #{knowledgeDocumentLimit},
                daily_image_limit = #{dailyImageLimit},
                allowed_model_ids_json = #{allowedModelIdsJson, typeHandler=com.mygpt.javabackend.common.util.JsonListTypeHandler},
                benefits_json = #{benefitsJson, typeHandler=com.mygpt.javabackend.common.util.JsonMapTypeHandler},
                updated_at = #{updatedAt}
            WHERE code = #{code}
            """)
    int update(MembershipPlan plan);
}
