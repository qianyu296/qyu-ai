import type { Model } from './model'
import type { KnowledgeContextEvent } from './knowledge'

export type MessageRole = 'user' | 'assistant' | 'system' | 'tool'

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

export interface ChatHistory {
  currentId: string | null
  messages: Record<string, MessageNode>
}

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
  depth: number
}

export interface Chat {
  id: string
  title: string
  models: string[]
  system: string
  params: Record<string, unknown>
  filter_ids?: string[]
  history: ChatHistory
  messages: FlatMessage[]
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

export interface McpImageGenerationEvent {
  type?: 'mcp_tool_start' | 'mcp_tool_result'
  category?: 'image' | string
  media_type?: 'image' | 'audio' | 'video' | string
  mediaType?: 'image' | 'audio' | 'video' | string
  status?: 'generating' | 'done' | 'pending' | 'timeout' | 'unavailable' | 'error' | string
  message?: string
  error_message?: string
  server_id?: string
  server_name?: string
  tool_name?: string
  polling_tool_name?: string
  serverId?: string
  serverName?: string
  toolName?: string
  pollingToolName?: string
  arguments?: Record<string, unknown>
  result?: Record<string, unknown>
  task_ids?: string[]
  taskIds?: string[]
  poll_count?: number
  pollCount?: number
  taskPending?: boolean
  completed?: boolean
  failed?: boolean
  timed_out?: boolean
  timedOut?: boolean
  clear_card?: boolean
  clearCard?: boolean
  archived_file?: ChatFile
  archivedFile?: ChatFile
}

export interface SaveChatRequest {
  chat: {
    id?: string
    title?: string
    models?: string[]
    system?: string
    params?: Record<string, unknown>
    history: ChatHistory
    messages: FlatMessage[]
    messages_complete?: boolean
    tags?: ChatTag[]
    files?: ChatFile[]
    timestamp?: number
  }
  folder_id?: string | null
}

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

export interface NewChatResponse {
  id: string
  title: string
  chat: {
    history: ChatHistory
    messages: FlatMessage[]
  }
  updated_at: number
}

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
  tool_ids?: string[]
  skill_ids?: string[]
  terminal_id?: string | null
  tool_servers?: unknown[]
  web_search_enabled?: boolean
  features?: Record<string, unknown>
  variables?: Record<string, string>
  model_item?: unknown
  session_id?: string
  chat_id: string
  folder_id?: string | null
  id: string
  message_ids?: Record<string, string>
  parent_id: string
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
  filter_ids?: string[]
}

export interface StreamDelta {
  type?: 'mcp_tool_start' | 'mcp_tool_result' | string
  stream_id?: string
  stream_seq?: number
  chat_id?: string
  assistant_message_id?: string
  from_upstream_id?: string
  to_upstream_id?: string
  attempt?: number
  category?: string
  media_type?: string
  mediaType?: string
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
  task_ids?: string[]
  taskIds?: string[]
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
