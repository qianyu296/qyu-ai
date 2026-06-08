-- Create database if not exists
CREATE DATABASE IF NOT EXISTS my_open_gpt CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
USE my_open_gpt;

-- Users
CREATE TABLE IF NOT EXISTS sys_user (
  id VARCHAR(64) PRIMARY KEY COMMENT '用户ID',
  email VARCHAR(128) NOT NULL COMMENT '登录邮箱',
  password_hash VARCHAR(255) NOT NULL COMMENT '密码哈希',
  name VARCHAR(64) COMMENT '昵称',
  role VARCHAR(32) NOT NULL COMMENT '角色：admin / user / pending',
  status VARCHAR(32) NOT NULL COMMENT '状态：active / disabled',
  profile_image_url VARCHAR(512) COMMENT '头像地址',
  timezone VARCHAR(64) COMMENT '时区',
  permissions_json JSON COMMENT '权限快照',
  last_login_at BIGINT COMMENT '最后登录时间',
  created_at BIGINT NOT NULL COMMENT '创建时间',
  updated_at BIGINT NOT NULL COMMENT '更新时间',
  deleted TINYINT(1) NOT NULL DEFAULT 0 COMMENT '逻辑删除',
  CONSTRAINT uk_sys_user_email UNIQUE (email),
  KEY idx_sys_user_role (role)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='用户表';

-- Default administrator
-- Account: admin@example.com
-- Password: 123456
-- The password is stored as a BCrypt hash and this seed will not overwrite an existing account.
INSERT INTO sys_user (
  id,
  email,
  password_hash,
  name,
  role,
  status,
  profile_image_url,
  timezone,
  permissions_json,
  last_login_at,
  created_at,
  updated_at,
  deleted
)
SELECT
  'admin_default',
  'admin@example.com',
  '$2a$10$tAKoqs2RrZiWYhfDLYTv2eN4o0sIWE9F2X9hbCmP524wbUQ5ooJ9u',
  'Administrator',
  'admin',
  'active',
  '/static/qyu-user-avatar.svg',
  'Asia/Shanghai',
  JSON_OBJECT(),
  NULL,
  CAST(UNIX_TIMESTAMP(CURRENT_TIMESTAMP(3)) * 1000 AS UNSIGNED),
  CAST(UNIX_TIMESTAMP(CURRENT_TIMESTAMP(3)) * 1000 AS UNSIGNED),
  0
WHERE NOT EXISTS (
  SELECT 1
  FROM sys_user
  WHERE id = 'admin_default'
     OR email = 'admin@example.com'
);

-- User Settings
CREATE TABLE IF NOT EXISTS user_settings (
  id VARCHAR(64) PRIMARY KEY COMMENT '主键',
  user_id VARCHAR(64) NOT NULL COMMENT '用户ID',
  settings_json JSON COMMENT '用户设置',
  created_at BIGINT NOT NULL COMMENT '创建时间',
  updated_at BIGINT NOT NULL COMMENT '更新时间',
  CONSTRAINT uk_user_settings_user_id UNIQUE (user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='用户设置表';

-- Auth Tokens
CREATE TABLE IF NOT EXISTS auth_token (
  id VARCHAR(64) PRIMARY KEY COMMENT '主键',
  user_id VARCHAR(64) NOT NULL COMMENT '用户ID',
  token_type VARCHAR(32) NOT NULL COMMENT 'access / refresh / api_key',
  token_value VARCHAR(255) NOT NULL COMMENT 'token摘要',
  expires_at BIGINT NOT NULL COMMENT '过期时间',
  created_at BIGINT NOT NULL COMMENT '创建时间',
  revoked TINYINT(1) NOT NULL DEFAULT 0 COMMENT '是否撤销',
  KEY idx_auth_token_user_id (user_id),
  KEY idx_auth_token_expires_at (expires_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='认证令牌表';

-- Chat Folders
CREATE TABLE IF NOT EXISTS chat_folder (
  id VARCHAR(64) PRIMARY KEY COMMENT '文件夹ID',
  user_id VARCHAR(64) NOT NULL COMMENT '所属用户',
  name VARCHAR(128) NOT NULL COMMENT '文件夹名',
  sort_no INT NOT NULL DEFAULT 0 COMMENT '排序',
  created_at BIGINT NOT NULL COMMENT '创建时间',
  updated_at BIGINT NOT NULL COMMENT '更新时间',
  deleted TINYINT(1) NOT NULL DEFAULT 0 COMMENT '逻辑删除',
  KEY idx_chat_folder_user_id (user_id),
  KEY idx_chat_folder_sort_no (sort_no)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='会话文件夹表';

-- Chat Sessions
CREATE TABLE IF NOT EXISTS chat_session (
  id VARCHAR(64) PRIMARY KEY COMMENT '会话ID',
  user_id VARCHAR(64) NOT NULL COMMENT '所属用户',
  title VARCHAR(255) COMMENT '会话标题',
  folder_id VARCHAR(64) COMMENT '文件夹ID',
  share_id VARCHAR(64) COMMENT '分享ID',
  pinned TINYINT(1) NOT NULL DEFAULT 0 COMMENT '是否置顶',
  archived TINYINT(1) NOT NULL DEFAULT 0 COMMENT '是否归档',
  models_json JSON COMMENT '使用模型列表',
  params_json JSON COMMENT '会话参数',
  chat_snapshot_json JSON COMMENT '完整chat快照',
  tags_json JSON COMMENT '标签列表',
  files_json JSON COMMENT '附件列表',
  system_prompt TEXT COMMENT 'system内容',
  created_at BIGINT NOT NULL COMMENT '创建时间',
  updated_at BIGINT NOT NULL COMMENT '更新时间',
  deleted TINYINT(1) NOT NULL DEFAULT 0 COMMENT '逻辑删除',
  KEY idx_chat_session_user_id (user_id),
  KEY idx_chat_session_folder_id (folder_id),
  KEY idx_chat_session_updated_at (updated_at),
  KEY idx_chat_session_archived (archived),
  KEY idx_chat_session_pinned (pinned),
  CONSTRAINT uk_chat_session_share_id UNIQUE (share_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='聊天会话表';

-- Chat Messages
CREATE TABLE IF NOT EXISTS chat_message (
  id VARCHAR(64) PRIMARY KEY COMMENT '消息ID',
  chat_id VARCHAR(64) NOT NULL COMMENT '会话ID',
  user_id VARCHAR(64) NOT NULL COMMENT '用户ID',
  parent_id VARCHAR(64) COMMENT '父消息ID',
  role VARCHAR(32) NOT NULL COMMENT 'user / assistant / system / tool',
  model VARCHAR(128) COMMENT '响应模型',
  content_text LONGTEXT COMMENT '文本内容',
  message_json JSON COMMENT '原始消息结构',
  done TINYINT(1) NOT NULL DEFAULT 0 COMMENT '是否完成',
  created_at BIGINT NOT NULL COMMENT '创建时间',
  updated_at BIGINT NOT NULL COMMENT '更新时间',
  deleted TINYINT(1) NOT NULL DEFAULT 0 COMMENT '逻辑删除',
  KEY idx_chat_message_chat_id (chat_id),
  KEY idx_chat_message_parent_id (parent_id),
  KEY idx_chat_message_created_at (created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='聊天消息表';

-- Chat Shares
CREATE TABLE IF NOT EXISTS chat_share (
  id VARCHAR(64) PRIMARY KEY COMMENT '主键',
  chat_id VARCHAR(64) NOT NULL COMMENT '会话ID',
  share_id VARCHAR(64) NOT NULL COMMENT '对外分享ID',
  owner_user_id VARCHAR(64) NOT NULL COMMENT '分享者',
  access_grants_json JSON COMMENT '授权列表',
  created_at BIGINT NOT NULL COMMENT '创建时间',
  updated_at BIGINT NOT NULL COMMENT '更新时间',
  deleted TINYINT(1) NOT NULL DEFAULT 0 COMMENT '逻辑删除',
  CONSTRAINT uk_chat_share_share_id UNIQUE (share_id),
  CONSTRAINT uk_chat_share_chat_id UNIQUE (chat_id),
  KEY idx_chat_share_owner_user_id (owner_user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='会话分享表';

-- Chat Tags
CREATE TABLE IF NOT EXISTS chat_tag (
  id VARCHAR(64) PRIMARY KEY COMMENT '主键',
  chat_id VARCHAR(64) NOT NULL COMMENT '会话ID',
  user_id VARCHAR(64) NOT NULL COMMENT '用户ID',
  tag_name VARCHAR(64) NOT NULL COMMENT '标签名',
  created_at BIGINT NOT NULL COMMENT '创建时间',
  KEY idx_chat_tag_chat_id (chat_id),
  KEY idx_chat_tag_user_id (user_id),
  KEY idx_chat_tag_tag_name (tag_name)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='聊天标签表';

-- Model Config
CREATE TABLE IF NOT EXISTS model_config (
  id VARCHAR(128) PRIMARY KEY COMMENT '模型ID',
  base_model_id VARCHAR(128) COMMENT '基础模型ID',
  name VARCHAR(128) NOT NULL COMMENT '展示名',
  provider VARCHAR(64) NOT NULL COMMENT 'openai / ollama / custom',
  description VARCHAR(512) COMMENT '描述',
  profile_image_url VARCHAR(512) COMMENT '头像URL',
  meta_json JSON COMMENT '元信息',
  params_json JSON COMMENT '默认参数',
  access_grants_json JSON COMMENT '访问授权',
  is_active TINYINT(1) NOT NULL DEFAULT 1 COMMENT '是否启用',
  is_deleted TINYINT(1) NOT NULL DEFAULT 0 COMMENT '是否删除',
  created_at BIGINT NOT NULL COMMENT '创建时间',
  updated_at BIGINT NOT NULL COMMENT '更新时间',
  KEY idx_model_config_is_active (is_active),
  KEY idx_model_config_base_model_id (base_model_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='模型配置表';

-- File Records
CREATE TABLE IF NOT EXISTS file_record (
  id VARCHAR(64) PRIMARY KEY COMMENT '文件ID',
  user_id VARCHAR(64) NOT NULL COMMENT '上传者',
  filename VARCHAR(255) NOT NULL COMMENT '原始文件名',
  storage_type VARCHAR(32) NOT NULL COMMENT 'local / minio',
  storage_path VARCHAR(512) NOT NULL COMMENT '存储路径',
  content_type VARCHAR(128) COMMENT 'MIME',
  size BIGINT NOT NULL DEFAULT 0 COMMENT '文件大小',
  metadata_json JSON COMMENT '上传元数据',
  extracted_text LONGTEXT COMMENT '提取文本',
  process_status VARCHAR(32) NOT NULL COMMENT 'uploaded / processing / completed / failed',
  process_result_json JSON COMMENT '处理结果',
  created_at BIGINT NOT NULL COMMENT '创建时间',
  updated_at BIGINT NOT NULL COMMENT '更新时间',
  deleted TINYINT(1) NOT NULL DEFAULT 0 COMMENT '逻辑删除',
  KEY idx_file_record_user_id (user_id),
  KEY idx_file_record_process_status (process_status),
  KEY idx_file_record_filename (filename)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='文件记录表';

-- System Config
CREATE TABLE IF NOT EXISTS system_config (
  id VARCHAR(64) PRIMARY KEY COMMENT '主键',
  config_key VARCHAR(128) NOT NULL COMMENT '配置键',
  config_value JSON COMMENT '配置值',
  description VARCHAR(255) COMMENT '描述',
  created_at BIGINT NOT NULL COMMENT '创建时间',
  updated_at BIGINT NOT NULL COMMENT '更新时间',
  CONSTRAINT uk_system_config_key UNIQUE (config_key)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='系统配置表';

-- Knowledge Base
CREATE TABLE IF NOT EXISTS knowledge_base (
  id VARCHAR(64) PRIMARY KEY COMMENT '知识库ID',
  user_id VARCHAR(64) NOT NULL COMMENT '创建人',
  name VARCHAR(128) NOT NULL COMMENT '知识库名称',
  description VARCHAR(512) COMMENT '描述',
  access_grants_json JSON COMMENT '访问授权配置',
  data_json JSON COMMENT '扩展数据',
  created_at BIGINT NOT NULL COMMENT '创建时间',
  updated_at BIGINT NOT NULL COMMENT '更新时间',
  deleted TINYINT(1) NOT NULL DEFAULT 0 COMMENT '逻辑删除',
  KEY idx_knowledge_base_user_id (user_id),
  KEY idx_knowledge_base_name (name),
  KEY idx_knowledge_base_updated_at (updated_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='知识库主表';

-- Knowledge File Relations
CREATE TABLE IF NOT EXISTS knowledge_file_rel (
  id VARCHAR(64) PRIMARY KEY COMMENT '主键',
  knowledge_id VARCHAR(64) NOT NULL COMMENT '知识库ID',
  file_id VARCHAR(64) NOT NULL COMMENT '文件ID',
  status VARCHAR(32) NOT NULL COMMENT 'indexed / processing / failed',
  created_at BIGINT NOT NULL COMMENT '创建时间',
  updated_at BIGINT NOT NULL COMMENT '更新时间',
  CONSTRAINT uk_knowledge_file_rel UNIQUE (knowledge_id, file_id),
  KEY idx_knowledge_file_rel_knowledge_id (knowledge_id),
  KEY idx_knowledge_file_rel_file_id (file_id),
  KEY idx_knowledge_file_rel_status (status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='知识库文件关联表';

-- RAG Document Chunks
CREATE TABLE IF NOT EXISTS rag_document_chunk (
  id VARCHAR(64) PRIMARY KEY COMMENT '分片ID',
  knowledge_id VARCHAR(64) NOT NULL COMMENT '知识库ID',
  file_id VARCHAR(64) NOT NULL COMMENT '文件ID',
  chunk_no INT NOT NULL COMMENT '分片序号',
  content_text LONGTEXT NOT NULL COMMENT '分片文本',
  embedding_ref VARCHAR(255) COMMENT '向量引用或外部向量主键',
  meta_json JSON COMMENT '分片元数据',
  created_at BIGINT NOT NULL COMMENT '创建时间',
  CONSTRAINT uk_rag_document_chunk UNIQUE (file_id, chunk_no),
  KEY idx_rag_document_chunk_knowledge_id (knowledge_id),
  KEY idx_rag_document_chunk_file_id (file_id),
  KEY idx_rag_document_chunk_embedding_ref (embedding_ref)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='RAG文档切片表';

-- Prompts
CREATE TABLE IF NOT EXISTS prompt (
  id VARCHAR(64) PRIMARY KEY COMMENT '主键',
  user_id VARCHAR(64) NOT NULL COMMENT '所属用户',
  command VARCHAR(128) NOT NULL COMMENT '命令名',
  name VARCHAR(128) NOT NULL COMMENT '展示名',
  content TEXT NOT NULL COMMENT '提示内容',
  data_json JSON COMMENT '扩展数据',
  meta_json JSON COMMENT '元信息',
  access_grants_json JSON COMMENT '访问授权',
  version_id VARCHAR(64) COMMENT '版本ID',
  is_active TINYINT(1) NOT NULL DEFAULT 1 COMMENT '是否启用',
  created_at BIGINT NOT NULL COMMENT '创建时间',
  updated_at BIGINT NOT NULL COMMENT '更新时间',
  deleted TINYINT(1) NOT NULL DEFAULT 0 COMMENT '逻辑删除',
  CONSTRAINT uk_prompt_command UNIQUE (user_id, command),
  KEY idx_prompt_user_id (user_id),
  KEY idx_prompt_is_active (is_active)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='提示词表';
