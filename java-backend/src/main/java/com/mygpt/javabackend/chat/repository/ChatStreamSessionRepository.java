package com.mygpt.javabackend.chat.repository;

import java.util.Map;

import com.mygpt.javabackend.chat.entity.ChatStreamSessionRecord;
import com.mygpt.javabackend.common.util.JsonObjectTypeHandler;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Result;
import org.apache.ibatis.annotations.Results;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;
import org.apache.ibatis.annotations.Delete;

/**
 * 聊天流式会话恢复状态读写。
 */
@Mapper
public interface ChatStreamSessionRepository {

    @Insert("""
            INSERT INTO chat_stream_session (
                id,
                user_id,
                chat_id,
                assistant_message_id,
                request_json,
                status,
                selected_model,
                current_upstream_id,
                partial_content,
                last_seq,
                attempt_count,
                error_type,
                error_message,
                created_at,
                updated_at,
                expires_at
            ) VALUES (
                #{id},
                #{userId},
                #{chatId},
                #{assistantMessageId},
                #{requestJson, typeHandler=com.mygpt.javabackend.common.util.JsonObjectTypeHandler},
                #{status},
                #{selectedModel},
                #{currentUpstreamId},
                #{partialContent},
                #{lastSeq},
                #{attemptCount},
                #{errorType},
                #{errorMessage},
                #{createdAt},
                #{updatedAt},
                #{expiresAt}
            )
            """)
    int insert(ChatStreamSessionRecord record);

    @Select("""
            SELECT
                id,
                user_id,
                chat_id,
                assistant_message_id,
                request_json,
                status,
                selected_model,
                current_upstream_id,
                partial_content,
                last_seq,
                attempt_count,
                error_type,
                error_message,
                created_at,
                updated_at,
                expires_at
            FROM chat_stream_session
            WHERE id = #{id}
              AND user_id = #{userId}
            LIMIT 1
            """)
    @Results(id = "chatStreamSessionResultMap", value = {
            @Result(property = "id", column = "id"),
            @Result(property = "userId", column = "user_id"),
            @Result(property = "chatId", column = "chat_id"),
            @Result(property = "assistantMessageId", column = "assistant_message_id"),
            @Result(property = "requestJson", column = "request_json", javaType = Map.class, typeHandler = JsonObjectTypeHandler.class),
            @Result(property = "status", column = "status"),
            @Result(property = "selectedModel", column = "selected_model"),
            @Result(property = "currentUpstreamId", column = "current_upstream_id"),
            @Result(property = "partialContent", column = "partial_content"),
            @Result(property = "lastSeq", column = "last_seq"),
            @Result(property = "attemptCount", column = "attempt_count"),
            @Result(property = "errorType", column = "error_type"),
            @Result(property = "errorMessage", column = "error_message"),
            @Result(property = "createdAt", column = "created_at"),
            @Result(property = "updatedAt", column = "updated_at"),
            @Result(property = "expiresAt", column = "expires_at")
    })
    ChatStreamSessionRecord findByIdAndUserId(@Param("id") String id, @Param("userId") String userId);

    @Update("""
            UPDATE chat_stream_session
            SET partial_content = #{partialContent},
                last_seq = #{lastSeq},
                current_upstream_id = COALESCE(#{currentUpstreamId}, current_upstream_id),
                updated_at = #{updatedAt}
            WHERE id = #{id}
              AND user_id = #{userId}
            """)
    int updateProgress(
            @Param("id") String id,
            @Param("userId") String userId,
            @Param("partialContent") String partialContent,
            @Param("lastSeq") int lastSeq,
            @Param("currentUpstreamId") String currentUpstreamId,
            @Param("updatedAt") long updatedAt
    );

    @Update("""
            UPDATE chat_stream_session
            SET status = #{status},
                last_seq = #{lastSeq},
                attempt_count = #{attemptCount},
                error_type = #{errorType},
                error_message = #{errorMessage},
                updated_at = #{updatedAt}
            WHERE id = #{id}
              AND user_id = #{userId}
            """)
    int updateStatus(
            @Param("id") String id,
            @Param("userId") String userId,
            @Param("status") String status,
            @Param("lastSeq") int lastSeq,
            @Param("attemptCount") int attemptCount,
            @Param("errorType") String errorType,
            @Param("errorMessage") String errorMessage,
            @Param("updatedAt") long updatedAt
    );

    @Delete("""
            DELETE FROM chat_stream_session
            WHERE expires_at < #{now}
            """)
    int deleteExpired(@Param("now") long now);
}
