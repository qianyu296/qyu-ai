package com.mygpt.javabackend.chat.repository;

import com.mygpt.javabackend.chat.entity.ChatMessageVectorState;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/**
 * 会话消息向量索引状态表读写。
 */
@Mapper
public interface ChatMessageVectorStateRepository {

    @Update("""
            CREATE TABLE IF NOT EXISTS chat_message_vector_state (
                id VARCHAR(64) NOT NULL PRIMARY KEY,
                chat_id VARCHAR(64) NOT NULL,
                user_id VARCHAR(64) NOT NULL,
                message_id VARCHAR(128) NOT NULL,
                embedding_ref VARCHAR(180) NOT NULL,
                content_hash VARCHAR(64) NOT NULL,
                embedding_model VARCHAR(255) NOT NULL,
                vector_status VARCHAR(32) NOT NULL,
                vector_dimension INT NULL,
                qdrant_collection VARCHAR(255) NOT NULL,
                retry_count INT NOT NULL DEFAULT 0,
                last_error TEXT NULL,
                indexed_at BIGINT NULL,
                created_at BIGINT NOT NULL,
                updated_at BIGINT NOT NULL,
                UNIQUE KEY uk_chat_message_vector (chat_id, user_id, message_id),
                KEY idx_chat_vector_status (vector_status, updated_at),
                KEY idx_chat_vector_scope (chat_id, user_id, vector_status)
            )
            """)
    void ensureTable();

    @Select("""
            SELECT COUNT(1)
            FROM information_schema.columns
            WHERE table_schema = DATABASE()
              AND table_name = 'chat_message_vector_state'
              AND column_name = #{columnName}
            """)
    int countColumn(@Param("columnName") String columnName);

    @Select("""
            SELECT COUNT(1)
            FROM information_schema.statistics
            WHERE table_schema = DATABASE()
              AND table_name = 'chat_message_vector_state'
              AND index_name = #{indexName}
            """)
    int countIndex(@Param("indexName") String indexName);

    @Update("ALTER TABLE chat_message_vector_state ADD COLUMN vector_dimension INT NULL")
    int addVectorDimensionColumn();

    @Update("CREATE UNIQUE INDEX uk_chat_message_vector ON chat_message_vector_state (chat_id, user_id, message_id)")
    int addUniqueMessageVectorIndex();

    @Update("CREATE INDEX idx_chat_vector_status ON chat_message_vector_state (vector_status, updated_at)")
    int addStatusIndex();

    @Update("CREATE INDEX idx_chat_vector_scope ON chat_message_vector_state (chat_id, user_id, vector_status)")
    int addScopeIndex();

    @Select("""
            SELECT
                id,
                chat_id AS chatId,
                user_id AS userId,
                message_id AS messageId,
                embedding_ref AS embeddingRef,
                content_hash AS contentHash,
                embedding_model AS embeddingModel,
                vector_status AS vectorStatus,
                vector_dimension AS vectorDimension,
                qdrant_collection AS qdrantCollection,
                retry_count AS retryCount,
                last_error AS lastError,
                indexed_at AS indexedAt,
                created_at AS createdAt,
                updated_at AS updatedAt
            FROM chat_message_vector_state
            WHERE chat_id = #{chatId}
              AND user_id = #{userId}
              AND message_id = #{messageId}
            LIMIT 1
            """)
    ChatMessageVectorState findByMessageId(
            @Param("chatId") String chatId,
            @Param("userId") String userId,
            @Param("messageId") String messageId
    );

    @Insert("""
            INSERT INTO chat_message_vector_state (
                id,
                chat_id,
                user_id,
                message_id,
                embedding_ref,
                content_hash,
                embedding_model,
                vector_status,
                vector_dimension,
                qdrant_collection,
                retry_count,
                last_error,
                indexed_at,
                created_at,
                updated_at
            ) VALUES (
                #{id},
                #{chatId},
                #{userId},
                #{messageId},
                #{embeddingRef},
                #{contentHash},
                #{embeddingModel},
                #{vectorStatus},
                #{vectorDimension},
                #{qdrantCollection},
                #{retryCount},
                #{lastError},
                #{indexedAt},
                #{createdAt},
                #{updatedAt}
            )
            ON DUPLICATE KEY UPDATE
                embedding_ref = VALUES(embedding_ref),
                content_hash = VALUES(content_hash),
                embedding_model = VALUES(embedding_model),
                vector_status = VALUES(vector_status),
                vector_dimension = VALUES(vector_dimension),
                qdrant_collection = VALUES(qdrant_collection),
                retry_count = VALUES(retry_count),
                last_error = VALUES(last_error),
                indexed_at = VALUES(indexed_at),
                updated_at = VALUES(updated_at)
            """)
    int upsert(ChatMessageVectorState state);

    @Delete("""
            DELETE FROM chat_message_vector_state
            WHERE chat_id = #{chatId}
              AND user_id = #{userId}
            """)
    int deleteByChatIdAndUserId(@Param("chatId") String chatId, @Param("userId") String userId);
}
