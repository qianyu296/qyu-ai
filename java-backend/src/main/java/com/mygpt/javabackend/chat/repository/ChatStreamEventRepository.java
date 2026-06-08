package com.mygpt.javabackend.chat.repository;

import java.util.List;
import java.util.Map;

import com.mygpt.javabackend.chat.entity.ChatStreamEventRecord;
import com.mygpt.javabackend.common.util.JsonObjectTypeHandler;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Result;
import org.apache.ibatis.annotations.Results;
import org.apache.ibatis.annotations.Select;

/**
 * 聊天流式事件持久化，用于断线 replay。
 */
@Mapper
public interface ChatStreamEventRepository {

    @Insert("""
            INSERT INTO chat_stream_event (
                id,
                stream_id,
                seq,
                event_json,
                content_delta,
                created_at
            ) VALUES (
                #{id},
                #{streamId},
                #{seq},
                #{eventJson, typeHandler=com.mygpt.javabackend.common.util.JsonObjectTypeHandler},
                #{contentDelta},
                #{createdAt}
            )
            ON DUPLICATE KEY UPDATE
                event_json = VALUES(event_json),
                content_delta = VALUES(content_delta)
            """)
    int insert(ChatStreamEventRecord record);

    @Select("""
            SELECT
                id,
                stream_id,
                seq,
                event_json,
                content_delta,
                created_at
            FROM chat_stream_event
            WHERE stream_id = #{streamId}
              AND seq > #{afterSeq}
            ORDER BY seq ASC
            LIMIT #{limit}
            """)
    @Results(id = "chatStreamEventResultMap", value = {
            @Result(property = "id", column = "id"),
            @Result(property = "streamId", column = "stream_id"),
            @Result(property = "seq", column = "seq"),
            @Result(property = "eventJson", column = "event_json", javaType = Map.class, typeHandler = JsonObjectTypeHandler.class),
            @Result(property = "contentDelta", column = "content_delta"),
            @Result(property = "createdAt", column = "created_at")
    })
    List<ChatStreamEventRecord> findAfterSeq(
            @Param("streamId") String streamId,
            @Param("afterSeq") int afterSeq,
            @Param("limit") int limit
    );

    @Delete("""
            DELETE e
            FROM chat_stream_event e
            LEFT JOIN chat_stream_session s ON s.id = e.stream_id
            WHERE s.id IS NULL
               OR s.expires_at < #{now}
            """)
    int deleteExpired(@Param("now") long now);
}
