# TypeScript 类型定义

> 以下类型定义必须严格遵循，所有 API 调用和组件 Props 都基于这些类型。
> 文件名与导出类型一一对应，放在 `src/types/` 下。

---

## 文件：`src/types/api.ts` — API 通用类型

```ts
// 统一的错误响应
export interface ApiError {
  detail: string | Array<{ msg: string }>
}

// 分页参数
export interface PaginationParams {
  page?: number
  query?: string
  order_by?: string
  direction?: 'asc' | 'desc'
}

// 分页响应基础
export interface PaginatedResponse<T> {
  items: T[]
  total: number
  page: number
  per_page: number
}
```

---

## 文件：`src/types/auth.ts` — 认证相关

```ts
export interface SignInRequest {
  email: string
  password: string
}

export interface SignUpRequest {
  name: string
  email: string
  password: string
  profile_image_url?: string
}

export interface SessionUser {
  id: string
  name: string
  email: string
  role: 'admin' | 'user' | 'pending'
  permissions: Record<string, boolean>
  profile_image_url: string | null
  created_at: number
  updated_at: number
}

export interface SignInResponse {
  token: string
  token_type: 'Bearer'
  id: string
  name: string
  email: string
  role: string
  profile_image_url: string | null
}

export interface UpdateProfileRequest {
  name: string
  profile_image_url?: string
}

export interface UpdatePasswordRequest {
  password: string
  new_password: string
}

export interface UpdateTimezoneRequest {
  timezone: string
}

export interface ApiKeyResponse {
  api_key: string
}
```

---

## 文件：`src/types/user.ts` — 用户相关

```ts
export interface User {
  id: string
  name: string
  email: string
  role: 'admin' | 'user' | 'pending'
  profile_image_url: string | null
  status: 'active' | 'disabled'
  last_active_at: number
  created_at: number
  updated_at: number
}

export interface UserSettings {
  ui: Record<string, unknown>
  models: Record<string, unknown>
  options: Record<string, unknown>
  [key: string]: unknown
}

export interface UserInfo {
  id: string
  name: string
  email: string
  role: string
  profile_image_url: string | null
}

export interface UserGroup {
  id: string
  name: string
  description: string
  permissions: Record<string, boolean>
}
```

---

## 文件：`src/types/model.ts` — 模型相关

```ts
export interface ModelCapabilities {
  vision: boolean
  file_upload: boolean
  web_search: boolean
  image_generation: boolean
  code_interpreter: boolean
  terminal: boolean
  citations: boolean
  usage: boolean
}

export interface ModelMeta {
  description?: string
  profile_image_url?: string
  capabilities?: ModelCapabilities
  [key: string]: unknown
}

export interface Model {
  id: string
  name: string
  owned_by?: string
  provider?: string
  base_model_id?: string | null
  info?: {
    meta: ModelMeta
    [key: string]: unknown
  }
  meta?: ModelMeta
  params?: Record<string, unknown>
  access_grants?: string[]
  is_active?: boolean
  created_at?: number
  updated_at?: number
}

export interface ModelsResponse {
  data: Model[]
}

export interface CreateModelRequest {
  id: string
  base_model_id: string | null
  name: string
  meta: ModelMeta
  params?: Record<string, unknown>
  access_grants?: string[]
  is_active?: boolean
}
```

---

## 文件：`src/types/chat.ts` — 聊天核心类型

```ts
import type { Model } from './model'
import type { KnowledgeContextEvent } from './knowledge'

// 消息角色
export type MessageRole = 'user' | 'assistant' | 'system' | 'tool'

// 单条消息结构（树中的节点）
export interface MessageNode {
  id: string
  parentId: string | null
  childrenIds: string[]
  role: MessageRole
  content: string
  model?: string
  modelName?: string
  modelItem?: Model | null
  timestamp: number
  done: boolean
  files?: ChatFile[]
  error?: string | null
  usage?: {
    prompt_tokens: number
    completion_tokens: number
    total_tokens: number
  } | null
  info?: Record<string, unknown>
  filter_ids?: string[]
}

// Chat 的快照历史结构（树形结构）
export interface ChatHistory {
  currentId: string | null
  messages: Record<string, MessageNode>
}

// 扁平消息（方便列表渲染）
export interface FlatMessage {
  id: string
  parentId: string | null
  childrenIds: string[]
  role: MessageRole
  content: string
  model?: string
  modelName?: string
  modelItem?: Model | null
  timestamp: number
  done: boolean
  files?: ChatFile[]
  error?: string | null
  usage?: MessageNode['usage']
  info?: Record<string, unknown>
  depth: number // 树深度，用于缩进
}

// Chat 完整结构
export interface Chat {
  id: string
  title: string
  models: string[]
  system: string
  params: Record<string, unknown>
  filter_ids?: string[]
  history: ChatHistory
  messages: FlatMessage[]        // 扁平消息列表
  tags: ChatTag[]
  files: ChatFile[]
  timestamp: number
  folder_id?: string | null
  share_id?: string | null
  pinned?: boolean
  archived?: boolean
  created_at?: number
  updated_at?: number
  has_more_messages?: boolean
  next_messages_before?: number | null
}

export interface ChatMessagesPageResponse {
  items: FlatMessage[]
  hasMore: boolean
  nextBefore: number | null
}

export interface ChatContextStatus {
  used_tokens: number
  budget_tokens: number
  dropped_messages: number
  compressed: boolean
  has_summary: boolean
  compression_planned?: boolean
  tokenizer?: string
  used_percent: number
  raw_history_tokens_before?: number
  raw_history_tokens_after?: number
  compressed_tokens?: number
  compression_ratio?: number
  compression_reason?: string
  covered_message_ids?: string[]
  history_tokens?: number
  summary_tokens?: number
  memory_budget_status?: string
  memory_truncated?: boolean
  rag_tokens?: number
  rag_budget_tokens?: number
  non_rag_budget_tokens?: number
  non_rag_used_tokens?: number
  rag_provider?: string
  rag_status?: string
  rag_error?: unknown
  query_rewrite_status?: string
  rewritten_query?: string
  rerank_status?: string
  rerank_provider?: string
  selected_rag_items?: number
  retrieval_query?: string
  rag_retrieval_status?: string
  rag_retriever_provider?: string
  rag_retriever_status?: string
  rag_retriever_items?: number
  rag_truncated_items?: number
  rag_dropped_items?: number
  rag_budget_status?: string
  postprocess_provider?: string
  postprocess_status?: string
  merged_rag_items?: number
  window_expanded_rag_items?: number
  tool_tokens_reserved?: number
  session_memory_provider?: string
  session_memory_status?: string
  session_memory_scope?: string
  session_memory_items?: number
  session_memory_tokens?: number
  session_memory_budget_status?: string
  session_memory_score_threshold?: number
  session_memory_error?: unknown
  history_page_need_more?: boolean
  memory_provider?: string
  memory_status?: string
  memory_algorithm?: string
  memory_error?: unknown
  memory_cache?: ChatContextCacheStatus
  recent_window_cache?: ChatContextCacheStatus
  orchestrator?: string
}

export interface ChatContextCacheStatus {
  provider?: string
  status?: string
  hit?: boolean
  reads?: number
  writes?: number
  rebuilds?: number
  write_status?: string
  error?: unknown
}

export interface ChatCompressionEvent {
  status: 'compressing'
  dropped_messages: number
  used_tokens: number
  budget_tokens: number
  tokenizer?: string
}

// Chat 创建/更新请求
export interface SaveChatRequest {
  chat: {
    id?: string
    title?: string
    models?: string[]
    system?: string
    params?: Record<string, unknown>
    history: ChatHistory
    messages: FlatMessage[]
    tags?: ChatTag[]
    files?: ChatFile[]
    timestamp?: number
  }
  folder_id?: string | null
}

// Chat 列表项（侧边栏展示）
export interface ChatListItem {
  id: string
  title: string
  user_id: string
  models: string[]
  updated_at: number
  created_at: number
  archived: boolean
  pinned: boolean
  share_id: string | null
  folder_id: string | null
  tags: ChatTag[]
}

export interface ChatTag {
  id?: string
  name: string
}

export interface ChatFile {
  id: string
  filename: string
  content_type: string
  size: number
  url?: string
  status?: string
}

export interface ChatFolder {
  id: string
  user_id: string
  name: string
  sort_no: number
  created_at: number
  updated_at: number
}

// 新建 Chat 的返回
export interface NewChatResponse {
  id: string
  title: string
  chat: {
    history: ChatHistory
    messages: FlatMessage[]
  }
  updated_at: number
}

// 聊天补全请求（发送消息）
export interface ChatCompletionRequest {
  stream: boolean
  model: string
  messages: Array<{
    role: string
    content: string
  }>
  params?: {
    temperature?: number
    top_p?: number
    top_k?: number
    max_tokens?: number
    reasoning_effort?: 'low' | 'medium' | 'high' | 'xhigh'
    stop?: string[]
    knowledge_ids?: string[]
    [key: string]: unknown
  }
  files?: ChatFile[]
  filter_ids?: string[]
  tool_ids?: string[]
  skill_ids?: string[]
  terminal_id?: string | null
  tool_servers?: unknown[]
  features?: Record<string, unknown>
  variables?: Record<string, string>
  model_item?: unknown
  session_id?: string
  chat_id: string
  folder_id?: string | null
  id: string                          // 助手消息的预分配 ID
  message_ids?: Record<string, string>
  parent_id: string                   // 用户消息的 ID
  user_message: {
    id: string
    role: 'user'
    content: string
    parentId: string | null
    childrenIds: string[]
  }
  background_tasks?: {
    title_generation: boolean
    tags_generation: boolean
    follow_up_generation: boolean
  }
  stream_options?: {
    include_usage: boolean
  }
}

// SSE 流式响应 delta
export interface StreamDelta {
  type?: 'mcp_tool_start' | 'mcp_tool_result' | string
  category?: string
  status?: string
  message?: string
  error_message?: string
  error?: string | {
    message?: string
    type?: string
    code?: string
  }
  server_id?: string
  server_name?: string
  tool_name?: string
  polling_tool_name?: string
  arguments?: Record<string, unknown>
  result?: Record<string, unknown>
  poll_count?: number
  taskPending?: boolean
  completed?: boolean
  failed?: boolean
  timed_out?: boolean
  clear_card?: boolean
  archived_file?: ChatFile
  context_status?: ChatContextStatus
  context_compression?: ChatCompressionEvent
  knowledge_context?: KnowledgeContextEvent
  choices?: Array<{
    index: number
    delta: {
      role?: string
      content?: string
    }
    finish_reason?: string | null
  }>
  usage?: {
    prompt_tokens: number
    completion_tokens: number
    total_tokens: number
  }
}
```

---

## 文件：`src/types/knowledge.ts` — 知识库上下文事件

```ts
export interface KnowledgeContextSource {
  source_id: string
  knowledge_id: string | null
  file_id: string | null
  filename: string | null
  chunk_start: number | null
  chunk_end: number | null
  score: number | null
  content_preview: string
  embedding_ref: string | null
  rerank_score?: number | null
  lexical_score?: number | null
  similarity_cutoff?: number | null
  retriever_provider?: string
  retriever_score?: number | null
  truncated?: boolean
  merged_embedding_refs?: string[]
  postprocessed?: string
  metadata_window_key?: string
}

export interface KnowledgeContextEvent {
  status: 'hit' | 'miss' | 'error' | 'python'
  query: string
  knowledge_ids?: string[]
  result_count?: number
  citations?: Array<Record<string, unknown>>
  items: KnowledgeContextSource[]
  rewritten_query?: string
  query_rewrite_status?: string
  rerank_status?: string
  rerank_provider?: string
  retriever_provider?: string
  retriever_status?: string
  retriever_items?: number
  selected_rag_items?: number
  truncated_items?: number
  dropped_items?: number
  budget_status?: string
  postprocess_provider?: string
  postprocess_status?: string
  merged_items?: number
  window_expanded_items?: number
  error?: unknown
}
```

---

## 文件：`src/types/file.ts` — 文件相关

```ts
export interface FileRecord {
  id: string
  filename: string
  content_type: string
  size: number
  status: string
  metadata?: Record<string, unknown>
  extracted_text?: string
  created_at: number
  updated_at: number
}

export interface FileProcessStatus {
  status: 'uploaded' | 'processing' | 'parsing' | 'completed' | 'failed'
  progress: number
  message?: string
}

export interface UpdateFileContentRequest {
  content: string
}
```

---

## 文件：`src/types/knowledge.ts` — 知识库相关

```ts
export interface KnowledgeBase {
  id: string
  user_id: string
  name: string
  description: string
  access_grants: string[]
  data?: Record<string, unknown>
  created_at: number
  updated_at: number
}

export interface CreateKnowledgeRequest {
  name: string
  description: string
  access_grants?: string[]
}

export interface AddFileToKnowledgeRequest {
  file_id: string
}

export interface KnowledgeFile {
  id: string
  knowledge_id: string
  file_id: string
  filename: string
  status: 'indexed' | 'failed'
  created_at: number
}
```

---

## 文件：`src/types/system.ts` — 系统配置

```ts
export interface BackendConfig {
  status: boolean
  name: string
  version: string
  default_locale: string
  enable_signup: boolean
  features: {
    enable_web_search: boolean
    enable_image_generation: boolean
    enable_notes: boolean
    enable_audio: boolean
    enable_knowledge: boolean
    [key: string]: boolean
  }
  [key: string]: unknown
}

export interface VersionResponse {
  version: string
  ui: string
}

export interface CommunitySharingResponse {
  enabled: boolean
}
```

---

## 文件：`src/types/prompt.ts` — Prompt 模板

```ts
export interface Prompt {
  id: string
  command: string
  name: string
  content: string
  data?: Record<string, unknown>
  meta?: Record<string, unknown>
  access_grants?: string[]
  version_id?: string
  is_active: boolean
  created_at: number
  updated_at: number
}

export interface PromptHistory {
  id: string
  prompt_id: string
  parent_id: string | null
  snapshot: Record<string, unknown>
  commit_message: string
  user_id: string
  created_at: number
}
```

---

## 文件：`src/types/index.ts` — 统一导出

```ts
export * from './api'
export * from './auth'
export * from './user'
export * from './model'
export * from './chat'
export * from './file'
export * from './knowledge'
export * from './system'
export * from './prompt'
```

---

## 关键类型使用说明

### Chat 树形结构重建

后端返回的是 `ChatHistory` 树形结构（`Record<string, MessageNode>`），前端需要转换为 `FlatMessage[]` 用于渲染。转换逻辑放在 `composables/useChat.ts` 中：

```
1. 从 root (parentId === null 的消息) 开始
2. 遍历 childrenIds，按深度递归展开
3. 每条 FlatMessage 带上 depth 字段
4. 按 timestamp 排序
```

### SSE 流式响应解析

`composables/useSSE.ts` 负责解析 `text/event-stream`：
- 按 `\n\n` 分割事件
- 解析 `data: ` 前缀
- `[DONE]` 表示流结束
- 非 `[DONE]` 的数据按 JSON 解析为 `StreamDelta`

### 模型选择器的模型分组

前端将 `Model[]` 按 `owned_by` 分组展示（openai / ollama / custom 等），在 `ModelSelector.vue` 中实现。
