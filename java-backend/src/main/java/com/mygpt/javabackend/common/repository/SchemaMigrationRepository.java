package com.mygpt.javabackend.common.repository;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface SchemaMigrationRepository {

    @Select("""
            SELECT COUNT(1)
            FROM information_schema.columns
            WHERE table_schema = DATABASE()
              AND table_name = 'sys_user'
              AND column_name = 'profile_image_url'
              AND data_type IN ('varchar', 'char', 'tinytext', 'text')
            """)
    int countProfileImageUrlColumnsNeedingLargeText();

    @Update("ALTER TABLE sys_user MODIFY COLUMN profile_image_url MEDIUMTEXT NULL COMMENT '头像地址'")
    int enlargeUserProfileImageUrlColumn();

    @Update("""
            CREATE TABLE IF NOT EXISTS membership_plan (
                code varchar(32) NOT NULL COMMENT '会员等级代码',
                name varchar(64) NOT NULL COMMENT '会员等级名称',
                status varchar(32) NOT NULL DEFAULT 'active' COMMENT '状态：active / disabled',
                chat_enabled tinyint(1) NOT NULL DEFAULT 1 COMMENT '是否允许对话',
                image_generation_enabled tinyint(1) NOT NULL DEFAULT 0 COMMENT '是否允许图像生成',
                knowledge_enabled tinyint(1) NOT NULL DEFAULT 0 COMMENT '是否允许知识库',
                knowledge_document_limit int NOT NULL DEFAULT 0 COMMENT '知识库文档上限，-1 表示不限',
                daily_image_limit int NOT NULL DEFAULT 0 COMMENT '每日图像生成次数，-1 表示不限',
                allowed_model_ids_json json NULL COMMENT '可用模型白名单，空数组表示全部模型',
                benefits_json json NULL COMMENT '扩展权益配置',
                created_at bigint NOT NULL,
                updated_at bigint NOT NULL,
                PRIMARY KEY (code)
            ) COMMENT='会员等级权益配置'
            """)
    int createMembershipPlanTable();

    @Update("""
            CREATE TABLE IF NOT EXISTS user_membership (
                id varchar(64) NOT NULL,
                user_id varchar(64) NOT NULL,
                plan_code varchar(32) NOT NULL,
                status varchar(32) NOT NULL DEFAULT 'active',
                starts_at bigint NULL,
                expires_at bigint NULL,
                benefit_overrides_json json NULL,
                source varchar(32) NOT NULL DEFAULT 'admin',
                created_by varchar(64) NULL,
                updated_by varchar(64) NULL,
                created_at bigint NOT NULL,
                updated_at bigint NOT NULL,
                deleted tinyint(1) NOT NULL DEFAULT 0,
                PRIMARY KEY (id),
                UNIQUE KEY uk_user_membership_user_id (user_id),
                KEY idx_user_membership_plan_code (plan_code),
                KEY idx_user_membership_expires_at (expires_at)
            ) COMMENT='用户当前会员状态'
            """)
    int createUserMembershipTable();

    @Update("""
            CREATE TABLE IF NOT EXISTS membership_usage_daily (
                id varchar(64) NOT NULL,
                user_id varchar(64) NOT NULL,
                usage_date varchar(10) NOT NULL,
                usage_type varchar(64) NOT NULL,
                used_count int NOT NULL DEFAULT 0,
                created_at bigint NOT NULL,
                updated_at bigint NOT NULL,
                PRIMARY KEY (id),
                UNIQUE KEY uk_membership_usage_daily_user_type_date (user_id, usage_date, usage_type),
                KEY idx_membership_usage_daily_date_type (usage_date, usage_type)
            ) COMMENT='会员每日用量'
            """)
    int createMembershipUsageDailyTable();

    @Update("""
            CREATE TABLE IF NOT EXISTS membership_order (
                id varchar(64) NOT NULL,
                user_id varchar(64) NOT NULL,
                plan_code varchar(32) NOT NULL,
                period_months int NULL,
                amount decimal(12,2) NULL,
                currency varchar(16) NOT NULL DEFAULT 'CNY',
                status varchar(32) NOT NULL DEFAULT 'pending',
                payment_channel varchar(64) NULL,
                external_order_no varchar(128) NULL,
                paid_at bigint NULL,
                metadata_json json NULL,
                created_at bigint NOT NULL,
                updated_at bigint NOT NULL,
                PRIMARY KEY (id),
                KEY idx_membership_order_user_id (user_id),
                KEY idx_membership_order_status (status),
                KEY idx_membership_order_external_no (external_order_no)
            ) COMMENT='会员订单预留表'
            """)
    int createMembershipOrderTable();

    @Update("""
            CREATE TABLE IF NOT EXISTS membership_activation_code (
                id varchar(64) NOT NULL,
                code varchar(64) NOT NULL COMMENT '可兑换激活码明文',
                plan_code varchar(32) NOT NULL COMMENT '兑换后生效的会员等级',
                duration_days int NULL COMMENT '兑换后增加的有效天数，NULL 或 -1 表示长期有效',
                status varchar(32) NOT NULL DEFAULT 'active' COMMENT '状态：active / disabled / used',
                code_expires_at bigint NULL COMMENT '激活码自身过期时间',
                used_by_user_id varchar(64) NULL COMMENT '使用者用户 ID',
                used_by_email varchar(128) NULL COMMENT '使用者邮箱快照',
                used_at bigint NULL COMMENT '使用时间',
                note varchar(512) NULL COMMENT '管理员备注',
                source varchar(32) NOT NULL DEFAULT 'admin',
                created_by varchar(64) NULL,
                updated_by varchar(64) NULL,
                created_at bigint NOT NULL,
                updated_at bigint NOT NULL,
                deleted tinyint(1) NOT NULL DEFAULT 0,
                PRIMARY KEY (id),
                UNIQUE KEY uk_membership_activation_code_code (code),
                KEY idx_membership_activation_code_status (status, deleted),
                KEY idx_membership_activation_code_plan_code (plan_code),
                KEY idx_membership_activation_code_used_by (used_by_user_id),
                KEY idx_membership_activation_code_created_at (created_at)
            ) COMMENT='会员激活码'
            """)
    int createMembershipActivationCodeTable();

    @Update("""
            CREATE TABLE IF NOT EXISTS membership_audit_log (
                id varchar(64) NOT NULL,
                actor_user_id varchar(64) NULL,
                actor_email varchar(128) NULL,
                action varchar(64) NOT NULL,
                target_type varchar(64) NOT NULL,
                target_id varchar(128) NOT NULL,
                before_json json NULL,
                after_json json NULL,
                reason varchar(512) NULL,
                ip_address varchar(64) NULL,
                user_agent varchar(512) NULL,
                created_at bigint NOT NULL,
                PRIMARY KEY (id),
                KEY idx_membership_audit_actor (actor_user_id),
                KEY idx_membership_audit_target (target_type, target_id),
                KEY idx_membership_audit_created_at (created_at)
            ) COMMENT='会员变更审计日志'
            """)
    int createMembershipAuditLogTable();

    @Update("""
            CREATE TABLE IF NOT EXISTS chat_stream_session (
                id varchar(64) NOT NULL,
                user_id varchar(64) NOT NULL,
                chat_id varchar(64) NOT NULL,
                assistant_message_id varchar(128) NOT NULL,
                request_json json NULL,
                status varchar(32) NOT NULL DEFAULT 'running',
                selected_model varchar(255) NULL,
                current_upstream_id varchar(128) NULL,
                partial_content longtext NULL,
                last_seq int NOT NULL DEFAULT 0,
                attempt_count int NOT NULL DEFAULT 0,
                error_type varchar(128) NULL,
                error_message varchar(1024) NULL,
                created_at bigint NOT NULL,
                updated_at bigint NOT NULL,
                expires_at bigint NOT NULL,
                PRIMARY KEY (id),
                KEY idx_chat_stream_user_chat (user_id, chat_id, assistant_message_id),
                KEY idx_chat_stream_status_expires (status, expires_at)
            ) COMMENT='聊天 SSE 可恢复流式会话'
            """)
    int createChatStreamSessionTable();

    @Update("""
            CREATE TABLE IF NOT EXISTS chat_stream_event (
                id varchar(96) NOT NULL,
                stream_id varchar(64) NOT NULL,
                seq int NOT NULL,
                event_json json NOT NULL,
                content_delta mediumtext NULL,
                created_at bigint NOT NULL,
                PRIMARY KEY (id),
                UNIQUE KEY uk_chat_stream_event_seq (stream_id, seq),
                KEY idx_chat_stream_event_stream_seq (stream_id, seq)
            ) COMMENT='聊天 SSE 可恢复事件'
            """)
    int createChatStreamEventTable();
}
