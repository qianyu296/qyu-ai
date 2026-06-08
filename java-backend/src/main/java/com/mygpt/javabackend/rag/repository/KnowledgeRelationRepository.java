package com.mygpt.javabackend.rag.repository;

import java.util.List;
import java.util.Map;

import com.mygpt.javabackend.common.util.JsonMapTypeHandler;
import com.mygpt.javabackend.rag.entity.KnowledgeRelation;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Result;
import org.apache.ibatis.annotations.Results;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/**
 * 负责知识图谱人工关系表的建表、查询与软删除。
 */
@Mapper
public interface KnowledgeRelationRepository {

    /**
     * 确保人工关系表存在，便于旧环境平滑升级。
     */
    @Update("""
            CREATE TABLE IF NOT EXISTS knowledge_relation (
                id VARCHAR(64) NOT NULL PRIMARY KEY,
                knowledge_id VARCHAR(64) NOT NULL,
                source_node_id VARCHAR(255) NOT NULL,
                target_node_id VARCHAR(255) NOT NULL,
                relation_type VARCHAR(64) NOT NULL,
                label VARCHAR(128) NULL,
                description TEXT NULL,
                data_json JSON NULL,
                created_at BIGINT NOT NULL,
                updated_at BIGINT NOT NULL,
                deleted TINYINT(1) NOT NULL DEFAULT 0,
                INDEX idx_knowledge_relation_kb (knowledge_id, deleted),
                INDEX idx_knowledge_relation_source (knowledge_id, source_node_id, deleted),
                INDEX idx_knowledge_relation_target (knowledge_id, target_node_id, deleted)
            )
            """)
    void ensureTable();

    /**
     * 新增一条人工维护的知识节点关系。
     */
    @Insert("""
            INSERT INTO knowledge_relation (
                id,
                knowledge_id,
                source_node_id,
                target_node_id,
                relation_type,
                label,
                description,
                data_json,
                created_at,
                updated_at,
                deleted
            ) VALUES (
                #{id},
                #{knowledgeId},
                #{sourceNodeId},
                #{targetNodeId},
                #{relationType},
                #{label},
                #{description},
                #{dataJson, typeHandler=com.mygpt.javabackend.common.util.JsonMapTypeHandler},
                #{createdAt},
                #{updatedAt},
                #{deleted}
            )
            """)
    int insert(KnowledgeRelation relation);

    /**
     * 查询某知识库下全部未删除的人工关系。
     */
    @Select("""
            SELECT
                id,
                knowledge_id,
                source_node_id,
                target_node_id,
                relation_type,
                label,
                description,
                data_json,
                created_at,
                updated_at,
                deleted
            FROM knowledge_relation
            WHERE knowledge_id = #{knowledgeId}
              AND deleted = 0
            ORDER BY updated_at DESC, created_at DESC, id ASC
            """)
    @Results(id = "knowledgeRelationResultMap", value = {
            @Result(property = "id", column = "id"),
            @Result(property = "knowledgeId", column = "knowledge_id"),
            @Result(property = "sourceNodeId", column = "source_node_id"),
            @Result(property = "targetNodeId", column = "target_node_id"),
            @Result(property = "relationType", column = "relation_type"),
            @Result(property = "label", column = "label"),
            @Result(property = "description", column = "description"),
            @Result(property = "dataJson", column = "data_json", javaType = Map.class, typeHandler = JsonMapTypeHandler.class),
            @Result(property = "createdAt", column = "created_at"),
            @Result(property = "updatedAt", column = "updated_at"),
            @Result(property = "deleted", column = "deleted")
    })
    List<KnowledgeRelation> findByKnowledgeId(@Param("knowledgeId") String knowledgeId);

    /**
     * 查询知识库下的单条人工关系，删除前用于确认归属。
     */
    @Select("""
            SELECT
                id,
                knowledge_id,
                source_node_id,
                target_node_id,
                relation_type,
                label,
                description,
                data_json,
                created_at,
                updated_at,
                deleted
            FROM knowledge_relation
            WHERE id = #{id}
              AND knowledge_id = #{knowledgeId}
              AND deleted = 0
            LIMIT 1
            """)
    @Results(id = "knowledgeRelationByIdResultMap", value = {
            @Result(property = "id", column = "id"),
            @Result(property = "knowledgeId", column = "knowledge_id"),
            @Result(property = "sourceNodeId", column = "source_node_id"),
            @Result(property = "targetNodeId", column = "target_node_id"),
            @Result(property = "relationType", column = "relation_type"),
            @Result(property = "label", column = "label"),
            @Result(property = "description", column = "description"),
            @Result(property = "dataJson", column = "data_json", javaType = Map.class, typeHandler = JsonMapTypeHandler.class),
            @Result(property = "createdAt", column = "created_at"),
            @Result(property = "updatedAt", column = "updated_at"),
            @Result(property = "deleted", column = "deleted")
    })
    KnowledgeRelation findByIdAndKnowledgeId(@Param("id") String id, @Param("knowledgeId") String knowledgeId);

    /**
     * 软删除单条人工关系，保留审计恢复的可能性。
     */
    @Update("""
            UPDATE knowledge_relation
            SET deleted = 1,
                updated_at = #{updatedAt}
            WHERE id = #{id}
              AND knowledge_id = #{knowledgeId}
              AND deleted = 0
            """)
    int softDeleteByIdAndKnowledgeId(
            @Param("id") String id,
            @Param("knowledgeId") String knowledgeId,
            @Param("updatedAt") Long updatedAt
    );

    /**
     * 软删除整个知识库的人工关系，和知识库删除保持一致。
     */
    @Update("""
            UPDATE knowledge_relation
            SET deleted = 1,
                updated_at = #{updatedAt}
            WHERE knowledge_id = #{knowledgeId}
              AND deleted = 0
            """)
    int softDeleteByKnowledgeId(@Param("knowledgeId") String knowledgeId, @Param("updatedAt") Long updatedAt);
}
