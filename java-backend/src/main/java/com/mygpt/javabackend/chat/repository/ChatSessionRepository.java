package com.mygpt.javabackend.chat.repository;

import java.util.List;
import java.util.Map;

import com.mygpt.javabackend.chat.entity.ChatSession;
import com.mygpt.javabackend.common.util.JsonListTypeHandler;
import com.mygpt.javabackend.common.util.JsonObjectTypeHandler;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Result;
import org.apache.ibatis.annotations.ResultMap;
import org.apache.ibatis.annotations.Results;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/**
 * 负责 chat_session 表的第一阶段读写。
 */
@Mapper
public interface ChatSessionRepository {

    @Select("""
            SELECT COUNT(1)
            FROM information_schema.statistics
            WHERE table_schema = DATABASE()
              AND table_name = 'chat_session'
              AND index_name = #{indexName}
            """)
    int countIndex(@Param("indexName") String indexName);

    @Update("""
            CREATE INDEX idx_chat_session_list
            ON chat_session (user_id, deleted, archived, pinned, updated_at)
            """)
    int createListIndex();

    @Update("""
            CREATE INDEX idx_chat_session_all_list
            ON chat_session (user_id, deleted, updated_at)
            """)
    int createAllListIndex();

    /**
     * 新增会话主记录。
     */
    @Insert("""
            INSERT INTO chat_session (
                id,
                user_id,
                title,
                folder_id,
                share_id,
                pinned,
                archived,
                models_json,
                params_json,
                chat_snapshot_json,
                tags_json,
                files_json,
                system_prompt,
                created_at,
                updated_at,
                deleted
            ) VALUES (
                #{id},
                #{userId},
                #{title},
                #{folderId},
                #{shareId},
                #{pinned},
                #{archived},
                #{modelsJson, typeHandler=com.mygpt.javabackend.common.util.JsonListTypeHandler},
                #{paramsJson, typeHandler=com.mygpt.javabackend.common.util.JsonObjectTypeHandler},
                #{chatSnapshotJson, typeHandler=com.mygpt.javabackend.common.util.JsonObjectTypeHandler},
                #{tagsJson, typeHandler=com.mygpt.javabackend.common.util.JsonListTypeHandler},
                #{filesJson, typeHandler=com.mygpt.javabackend.common.util.JsonListTypeHandler},
                #{systemPrompt},
                #{createdAt},
                #{updatedAt},
                #{deleted}
            )
            """)
    int insert(ChatSession chatSession);

    /**
     * 根据会话 ID 和用户 ID 查询有效会话详情。
     */
    @Select("""
            SELECT
                id,
                user_id,
                title,
                folder_id,
                share_id,
                pinned,
                archived,
                models_json,
                params_json,
                chat_snapshot_json,
                tags_json,
                files_json,
                system_prompt,
                created_at,
                updated_at,
                deleted
            FROM chat_session
            WHERE id = #{id}
              AND user_id = #{userId}
              AND deleted = 0
            LIMIT 1
            """)
    @Results(id = "chatSessionResultMap", value = {
            @Result(property = "id", column = "id"),
            @Result(property = "userId", column = "user_id"),
            @Result(property = "title", column = "title"),
            @Result(property = "folderId", column = "folder_id"),
            @Result(property = "shareId", column = "share_id"),
            @Result(property = "pinned", column = "pinned"),
            @Result(property = "archived", column = "archived"),
            @Result(property = "modelsJson", column = "models_json", javaType = List.class, typeHandler = JsonListTypeHandler.class),
            @Result(property = "paramsJson", column = "params_json", javaType = Map.class, typeHandler = JsonObjectTypeHandler.class),
            @Result(property = "chatSnapshotJson", column = "chat_snapshot_json", javaType = Map.class, typeHandler = JsonObjectTypeHandler.class),
            @Result(property = "tagsJson", column = "tags_json", javaType = List.class, typeHandler = JsonListTypeHandler.class),
            @Result(property = "filesJson", column = "files_json", javaType = List.class, typeHandler = JsonListTypeHandler.class),
            @Result(property = "systemPrompt", column = "system_prompt"),
            @Result(property = "createdAt", column = "created_at"),
            @Result(property = "updatedAt", column = "updated_at"),
            @Result(property = "deleted", column = "deleted")
    })
    ChatSession findByIdAndUserId(String id, String userId);

    /**
     * 查询当前用户会话列表。
     */
    @Select("""
            <script>
            SELECT
                id,
                user_id,
                title,
                folder_id,
                share_id,
                pinned,
                archived,
                models_json,
                tags_json,
                created_at,
                updated_at
            FROM chat_session
            WHERE user_id = #{userId}
              AND deleted = 0
              AND archived = 0
              <if test="includePinned == false">
                AND (pinned = 0 OR pinned IS NULL)
              </if>
            ORDER BY updated_at DESC
            LIMIT #{limit} OFFSET #{offset}
            </script>
            """)
    @Results(id = "chatSessionListResultMap", value = {
            @Result(property = "id", column = "id"),
            @Result(property = "userId", column = "user_id"),
            @Result(property = "title", column = "title"),
            @Result(property = "folderId", column = "folder_id"),
            @Result(property = "shareId", column = "share_id"),
            @Result(property = "pinned", column = "pinned"),
            @Result(property = "archived", column = "archived"),
            @Result(property = "modelsJson", column = "models_json", javaType = List.class, typeHandler = JsonListTypeHandler.class),
            @Result(property = "tagsJson", column = "tags_json", javaType = List.class, typeHandler = JsonListTypeHandler.class),
            @Result(property = "createdAt", column = "created_at"),
            @Result(property = "updatedAt", column = "updated_at")
    })
    List<ChatSession> findListByUserId(String userId, boolean includePinned, int offset, int limit);

    /**
     * 查询当前用户全部会话列表，包括已归档会话。
     */
    @Select("""
            SELECT
                id,
                user_id,
                title,
                folder_id,
                share_id,
                pinned,
                archived,
                models_json,
                tags_json,
                created_at,
                updated_at
            FROM chat_session
            WHERE user_id = #{userId}
              AND deleted = 0
            ORDER BY updated_at DESC
            LIMIT #{limit} OFFSET #{offset}
            """)
    @ResultMap("chatSessionListResultMap")
    List<ChatSession> findAllListByUserId(String userId, int offset, int limit);

    /**
     * 查询当前用户已归档会话列表。
     */
    @Select("""
            SELECT
                id,
                user_id,
                title,
                folder_id,
                share_id,
                pinned,
                archived,
                models_json,
                tags_json,
                created_at,
                updated_at
            FROM chat_session
            WHERE user_id = #{userId}
              AND deleted = 0
              AND archived = 1
            ORDER BY updated_at DESC
            LIMIT #{limit} OFFSET #{offset}
            """)
    @ResultMap("chatSessionListResultMap")
    List<ChatSession> findArchivedListByUserId(String userId, int offset, int limit);

    /**
     * 查询当前用户已置顶会话列表。
     */
    @Select("""
            SELECT
                id,
                user_id,
                title,
                folder_id,
                share_id,
                pinned,
                archived,
                models_json,
                tags_json,
                created_at,
                updated_at
            FROM chat_session
            WHERE user_id = #{userId}
              AND deleted = 0
              AND pinned = 1
            ORDER BY updated_at DESC
            LIMIT #{limit} OFFSET #{offset}
            """)
    @ResultMap("chatSessionListResultMap")
    List<ChatSession> findPinnedListByUserId(String userId, int offset, int limit);

    /**
     * 按标题、system prompt 和消息正文搜索当前用户会话。
     * 消息正文以 chat_message 表为唯一真源（快照已瘦身不再含正文），故对该表做 EXISTS 子查询匹配，
     * 比旧的 CAST(chat_snapshot_json AS CHAR) LIKE 既更准确（不匹配 JSON 键名/转义），也避免读取大快照列。
     */
    @Select("""
            SELECT
                id,
                user_id,
                title,
                folder_id,
                share_id,
                pinned,
                archived,
                models_json,
                tags_json,
                created_at,
                updated_at
            FROM chat_session cs
            WHERE user_id = #{userId}
              AND deleted = 0
              AND (
                    title LIKE CONCAT('%', #{text}, '%')
                 OR system_prompt LIKE CONCAT('%', #{text}, '%')
                 OR EXISTS (
                        SELECT 1
                        FROM chat_message cm
                        WHERE cm.chat_id = cs.id
                          AND cm.user_id = cs.user_id
                          AND cm.content LIKE CONCAT('%', #{text}, '%')
                    )
              )
            ORDER BY updated_at DESC
            LIMIT #{limit} OFFSET #{offset}
            """)
    @ResultMap("chatSessionListResultMap")
    List<ChatSession> searchByUserId(
            @Param("userId") String userId,
            @Param("text") String text,
            @Param("offset") int offset,
            @Param("limit") int limit
    );

    /**
     * 更新当前会话快照及会话元信息。
     */
    @Update("""
            UPDATE chat_session
            SET title = #{title},
                folder_id = #{folderId},
                models_json = #{modelsJson, typeHandler=com.mygpt.javabackend.common.util.JsonListTypeHandler},
                params_json = #{paramsJson, typeHandler=com.mygpt.javabackend.common.util.JsonObjectTypeHandler},
                chat_snapshot_json = #{chatSnapshotJson, typeHandler=com.mygpt.javabackend.common.util.JsonObjectTypeHandler},
                tags_json = #{tagsJson, typeHandler=com.mygpt.javabackend.common.util.JsonListTypeHandler},
                files_json = #{filesJson, typeHandler=com.mygpt.javabackend.common.util.JsonListTypeHandler},
                system_prompt = #{systemPrompt},
                updated_at = #{updatedAt}
            WHERE id = #{id}
              AND user_id = #{userId}
              AND deleted = 0
            """)
    int updateByIdAndUserId(ChatSession chatSession);

    /**
     * 更新单个会话置顶状态。
     */
    @Update("""
            UPDATE chat_session
            SET pinned = #{pinned},
                updated_at = #{updatedAt}
            WHERE id = #{id}
              AND user_id = #{userId}
              AND deleted = 0
            """)
    int updatePinnedByIdAndUserId(
            @Param("id") String id,
            @Param("userId") String userId,
            @Param("pinned") Boolean pinned,
            @Param("updatedAt") Long updatedAt
    );

    /**
     * 更新单个会话归档状态。
     */
    @Update("""
            UPDATE chat_session
            SET archived = #{archived},
                updated_at = #{updatedAt}
            WHERE id = #{id}
              AND user_id = #{userId}
              AND deleted = 0
            """)
    int updateArchivedByIdAndUserId(
            @Param("id") String id,
            @Param("userId") String userId,
            @Param("archived") Boolean archived,
            @Param("updatedAt") Long updatedAt
    );

    /**
     * 批量更新当前用户全部会话的归档状态。
     */
    @Update("""
            UPDATE chat_session
            SET archived = #{archived},
                updated_at = #{updatedAt}
            WHERE user_id = #{userId}
              AND deleted = 0
            """)
    int updateArchivedByUserId(
            @Param("userId") String userId,
            @Param("archived") Boolean archived,
            @Param("updatedAt") Long updatedAt
    );

    /**
     * 逻辑删除当前会话。
     */
    @Update("""
            UPDATE chat_session
            SET deleted = 1,
                updated_at = #{updatedAt}
            WHERE id = #{id}
              AND user_id = #{userId}
              AND deleted = 0
            """)
    int softDeleteByIdAndUserId(String id, String userId, Long updatedAt);
}
