package com.mygpt.javabackend.chat.repository;

import java.util.List;
import java.util.Map;

import com.mygpt.javabackend.chat.entity.ChatMessageRecord;
import com.mygpt.javabackend.common.util.JsonObjectTypeHandler;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Result;
import org.apache.ibatis.annotations.ResultMap;
import org.apache.ibatis.annotations.Results;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/**
 * 会话消息分页表读写。
 */
@Mapper
public interface ChatMessageRepository {

    @Update("""
            CREATE TABLE IF NOT EXISTS chat_message (
                id VARCHAR(64) NOT NULL PRIMARY KEY,
                chat_id VARCHAR(64) NOT NULL,
                user_id VARCHAR(64) NOT NULL,
                message_id VARCHAR(128) NOT NULL,
                parent_id VARCHAR(128) NULL,
                role VARCHAR(32) NOT NULL,
                content LONGTEXT NULL,
                model VARCHAR(255) NULL,
                model_name VARCHAR(255) NULL,
                message_ts BIGINT NOT NULL,
                done TINYINT(1) NOT NULL DEFAULT 1,
                depth INT NOT NULL DEFAULT 0,
                raw_json JSON NULL,
                created_at BIGINT NOT NULL,
                updated_at BIGINT NOT NULL,
                UNIQUE KEY uk_chat_message (chat_id, message_id),
                KEY idx_chat_message_page (chat_id, user_id, message_ts, message_id)
            )
            """)
    void ensureTable();

    @Select("""
            SELECT COUNT(1)
            FROM information_schema.columns
            WHERE table_schema = DATABASE()
              AND table_name = 'chat_message'
              AND column_name = #{columnName}
            """)
    int countColumn(@Param("columnName") String columnName);

    @Select("""
            SELECT COUNT(1)
            FROM information_schema.statistics
            WHERE table_schema = DATABASE()
              AND table_name = 'chat_message'
              AND index_name = #{indexName}
            """)
    int countIndex(@Param("indexName") String indexName);

    @Update("ALTER TABLE chat_message ADD COLUMN chat_id VARCHAR(64) NOT NULL DEFAULT ''")
    int addChatIdColumn();

    @Update("ALTER TABLE chat_message ADD COLUMN user_id VARCHAR(64) NOT NULL DEFAULT ''")
    int addUserIdColumn();

    @Update("ALTER TABLE chat_message ADD COLUMN message_id VARCHAR(128) NOT NULL DEFAULT ''")
    int addMessageIdColumn();

    @Update("ALTER TABLE chat_message ADD COLUMN parent_id VARCHAR(128) NULL")
    int addParentIdColumn();

    @Update("ALTER TABLE chat_message ADD COLUMN role VARCHAR(32) NOT NULL DEFAULT 'user'")
    int addRoleColumn();

    @Update("ALTER TABLE chat_message ADD COLUMN content LONGTEXT NULL")
    int addContentColumn();

    @Update("ALTER TABLE chat_message ADD COLUMN model VARCHAR(255) NULL")
    int addModelColumn();

    @Update("ALTER TABLE chat_message ADD COLUMN model_name VARCHAR(255) NULL")
    int addModelNameColumn();

    @Update("ALTER TABLE chat_message ADD COLUMN message_ts BIGINT NOT NULL DEFAULT 0")
    int addMessageTsColumn();

    @Update("ALTER TABLE chat_message ADD COLUMN done TINYINT(1) NOT NULL DEFAULT 1")
    int addDoneColumn();

    @Update("ALTER TABLE chat_message ADD COLUMN depth INT NOT NULL DEFAULT 0")
    int addDepthColumn();

    @Update("ALTER TABLE chat_message ADD COLUMN raw_json JSON NULL")
    int addRawJsonColumn();

    @Update("ALTER TABLE chat_message ADD COLUMN created_at BIGINT NOT NULL DEFAULT 0")
    int addCreatedAtColumn();

    @Update("ALTER TABLE chat_message ADD COLUMN updated_at BIGINT NOT NULL DEFAULT 0")
    int addUpdatedAtColumn();

    @Update("CREATE UNIQUE INDEX uk_chat_message ON chat_message (chat_id, message_id)")
    int addUniqueMessageIndex();

    @Update("CREATE INDEX idx_chat_message_page ON chat_message (chat_id, user_id, message_ts, message_id)")
    int addPageIndex();

    @Select("""
            SELECT COUNT(1)
            FROM chat_message
            WHERE chat_id = #{chatId}
              AND user_id = #{userId}
            """)
    int countByChatIdAndUserId(@Param("chatId") String chatId, @Param("userId") String userId);

    @Delete("""
            DELETE FROM chat_message
            WHERE chat_id = #{chatId}
              AND user_id = #{userId}
            """)
    int deleteByChatIdAndUserId(@Param("chatId") String chatId, @Param("userId") String userId);

    @Insert("""
            INSERT INTO chat_message (
                id,
                chat_id,
                user_id,
                message_id,
                parent_id,
                role,
                content,
                model,
                model_name,
                message_ts,
                done,
                depth,
                raw_json,
                created_at,
                updated_at
            ) VALUES (
                #{id},
                #{chatId},
                #{userId},
                #{messageId},
                #{parentId},
                #{role},
                #{content},
                #{model},
                #{modelName},
                #{messageTs},
                #{done},
                #{depth},
                #{rawJson, typeHandler=com.mygpt.javabackend.common.util.JsonObjectTypeHandler},
                #{createdAt},
                #{updatedAt}
            )
            ON DUPLICATE KEY UPDATE
                parent_id = VALUES(parent_id),
                role = VALUES(role),
                content = VALUES(content),
                model = VALUES(model),
                model_name = VALUES(model_name),
                message_ts = VALUES(message_ts),
                done = VALUES(done),
                depth = VALUES(depth),
                raw_json = VALUES(raw_json),
                updated_at = VALUES(updated_at)
            """)
    int upsert(ChatMessageRecord record);

    /**
     * 流式 worker 完成时的兜底回写。
     * 前端崩溃、刷新或重复发起请求时，chat_stream_* 已经记录了完整输出，
     * 但正式 chat_message 可能仍停留在空 assistant 占位符。这里仅更新已有
     * assistant 行，并且只在当前内容为空、未完成或比流式内容更短时覆盖，
     * 避免把前端已经保存好的更完整消息写短。
     */
    @Update("""
            UPDATE chat_message
            SET content = #{content},
                done = 1,
                model = COALESCE(NULLIF(model, ''), NULLIF(#{model}, '')),
                updated_at = #{updatedAt}
            WHERE chat_id = #{chatId}
              AND user_id = #{userId}
              AND message_id = #{messageId}
              AND role = 'assistant'
              AND (
                    content IS NULL
                    OR content = ''
                    OR done = 0
                    OR CHAR_LENGTH(content) < CHAR_LENGTH(#{content})
              )
            """)
    int updateCompletedAssistantContent(
            @Param("chatId") String chatId,
            @Param("userId") String userId,
            @Param("messageId") String messageId,
            @Param("content") String content,
            @Param("model") String model,
            @Param("updatedAt") long updatedAt
    );

    @Select("""
            <script>
            SELECT *
            FROM (
                SELECT
                    id,
                    chat_id,
                    user_id,
                    message_id,
                    parent_id,
                    role,
                    content,
                    model,
                    model_name,
                    message_ts,
                    done,
                    depth,
                    raw_json,
                    created_at,
                    updated_at
                FROM chat_message
                WHERE chat_id = #{chatId}
                  AND user_id = #{userId}
                  <if test="before != null">
                    AND message_ts &lt; #{before}
                  </if>
                ORDER BY message_ts DESC, message_id DESC
                LIMIT #{limit}
            ) page_items
            ORDER BY message_ts ASC, message_id ASC
            </script>
            """)
    @Results(id = "chatMessageRecordResultMap", value = {
            @Result(property = "id", column = "id"),
            @Result(property = "chatId", column = "chat_id"),
            @Result(property = "userId", column = "user_id"),
            @Result(property = "messageId", column = "message_id"),
            @Result(property = "parentId", column = "parent_id"),
            @Result(property = "role", column = "role"),
            @Result(property = "content", column = "content"),
            @Result(property = "model", column = "model"),
            @Result(property = "modelName", column = "model_name"),
            @Result(property = "messageTs", column = "message_ts"),
            @Result(property = "done", column = "done"),
            @Result(property = "depth", column = "depth"),
            @Result(property = "rawJson", column = "raw_json", javaType = Map.class, typeHandler = JsonObjectTypeHandler.class),
            @Result(property = "createdAt", column = "created_at"),
            @Result(property = "updatedAt", column = "updated_at")
    })
    List<ChatMessageRecord> findPage(
            @Param("chatId") String chatId,
            @Param("userId") String userId,
            @Param("before") Long before,
            @Param("limit") int limit
    );

    @Select("""
            SELECT
                id,
                chat_id,
                user_id,
                message_id,
                parent_id,
                role,
                content,
                model,
                model_name,
                message_ts,
                done,
                depth,
                raw_json,
                created_at,
                updated_at
            FROM chat_message
            WHERE chat_id = #{chatId}
              AND user_id = #{userId}
              AND message_id = #{messageId}
            LIMIT 1
            """)
    @ResultMap("chatMessageRecordResultMap")
    ChatMessageRecord findByMessageId(
            @Param("chatId") String chatId,
            @Param("userId") String userId,
            @Param("messageId") String messageId
    );

    @Select("""
            SELECT *
            FROM (
                SELECT
                    id,
                    chat_id,
                    user_id,
                    message_id,
                    parent_id,
                    role,
                    content,
                    model,
                    model_name,
                    message_ts,
                    done,
                    depth,
                    raw_json,
                    created_at,
                    updated_at
                FROM chat_message
                WHERE chat_id = #{chatId}
                  AND user_id = #{userId}
                  AND (
                        message_ts < #{anchorTs}
                     OR (message_ts = #{anchorTs} AND message_id < #{anchorMessageId})
                  )
                ORDER BY message_ts DESC, message_id DESC
                LIMIT #{limit}
            ) page_items
            ORDER BY message_ts ASC, message_id ASC
            """)
    @ResultMap("chatMessageRecordResultMap")
    List<ChatMessageRecord> findWindowBefore(
            @Param("chatId") String chatId,
            @Param("userId") String userId,
            @Param("anchorTs") Long anchorTs,
            @Param("anchorMessageId") String anchorMessageId,
            @Param("limit") int limit
    );

    @Select("""
            SELECT
                id,
                chat_id,
                user_id,
                message_id,
                parent_id,
                role,
                content,
                model,
                model_name,
                message_ts,
                done,
                depth,
                raw_json,
                created_at,
                updated_at
            FROM chat_message
            WHERE chat_id = #{chatId}
              AND user_id = #{userId}
              AND (
                    message_ts > #{anchorTs}
                 OR (message_ts = #{anchorTs} AND message_id > #{anchorMessageId})
              )
            ORDER BY message_ts ASC, message_id ASC
            LIMIT #{limit}
            """)
    @ResultMap("chatMessageRecordResultMap")
    List<ChatMessageRecord> findWindowAfter(
            @Param("chatId") String chatId,
            @Param("userId") String userId,
            @Param("anchorTs") Long anchorTs,
            @Param("anchorMessageId") String anchorMessageId,
            @Param("limit") int limit
    );

    @Select("""
            SELECT *
            FROM (
                SELECT
                    id,
                    chat_id,
                    user_id,
                    message_id,
                    parent_id,
                    role,
                    content,
                    model,
                    model_name,
                    message_ts,
                    done,
                    depth,
                    raw_json,
                    created_at,
                    updated_at
                FROM chat_message
                WHERE chat_id = #{chatId}
                  AND user_id = #{userId}
                  AND role <> 'tool'
                  AND content IS NOT NULL
                  AND TRIM(content) <> ''
                ORDER BY message_ts DESC, message_id DESC
                LIMIT #{limit}
            ) recent_items
            ORDER BY message_ts ASC, message_id ASC
            """)
    @ResultMap("chatMessageRecordResultMap")
    List<ChatMessageRecord> findRecentComplete(
            @Param("chatId") String chatId,
            @Param("userId") String userId,
            @Param("limit") int limit
    );

    @Select("""
            SELECT COUNT(1)
            FROM chat_message
            WHERE chat_id = #{chatId}
              AND user_id = #{userId}
              AND role <> 'tool'
              AND content IS NOT NULL
              AND TRIM(content) <> ''
              AND (
                    message_ts < #{anchorTs}
                 OR (message_ts = #{anchorTs} AND message_id < #{anchorMessageId})
              )
            """)
    int countOlderThan(
            @Param("chatId") String chatId,
            @Param("userId") String userId,
            @Param("anchorTs") Long anchorTs,
            @Param("anchorMessageId") String anchorMessageId
    );

    @Select("""
            SELECT
                id,
                chat_id,
                user_id,
                message_id,
                parent_id,
                role,
                content,
                model,
                model_name,
                message_ts,
                done,
                depth,
                raw_json,
                created_at,
                updated_at
            FROM chat_message
            WHERE chat_id = #{chatId}
              AND user_id = #{userId}
              AND role <> 'tool'
              AND content IS NOT NULL
              AND TRIM(content) <> ''
              AND (
                    message_ts < #{anchorTs}
                 OR (message_ts = #{anchorTs} AND message_id < #{anchorMessageId})
              )
            ORDER BY message_ts ASC, message_id ASC
            LIMIT #{limit}
            """)
    @ResultMap("chatMessageRecordResultMap")
    List<ChatMessageRecord> findIndexableBefore(
            @Param("chatId") String chatId,
            @Param("userId") String userId,
            @Param("anchorTs") Long anchorTs,
            @Param("anchorMessageId") String anchorMessageId,
            @Param("limit") int limit
    );
}
