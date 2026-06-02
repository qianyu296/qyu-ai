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
