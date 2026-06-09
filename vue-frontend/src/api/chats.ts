import type {
  Chat,
  ChatCompletionRequest,
  ChatContextStatus,
  ChatFolder,
  ChatMessagesPageResponse,
  ChatListItem,
  ChatTag,
  NewChatResponse,
  SaveChatRequest,
} from '@/types'
import { apiClient, fetchChatCompletion, fetchChatStreamResume } from './client'

export function normalizeChatTitle(value: unknown, fallback = 'Untitled Chat') {
  if (typeof value !== 'string') {
    return fallback
  }

  const title = value.trim()
  if (!title || ['null', 'undefined', 'nil'].includes(title.toLowerCase())) {
    return fallback
  }
  return title
}

function normalizeChatListItem(item: ChatListItem): ChatListItem {
  return {
    ...item,
    title: normalizeChatTitle(item.title),
  }
}

function normalizeChatListPayload(payload: unknown): ChatListItem[] {
  if (Array.isArray(payload)) {
    return (payload as ChatListItem[]).map(normalizeChatListItem)
  }

  if (payload && typeof payload === 'object') {
    if ('items' in payload && Array.isArray((payload as { items?: unknown[] }).items)) {
      return (payload as { items: ChatListItem[] }).items.map(normalizeChatListItem)
    }

    if ('data' in payload && Array.isArray((payload as { data?: unknown[] }).data)) {
      return (payload as { data: ChatListItem[] }).data.map(normalizeChatListItem)
    }
  }

  return []
}

function normalizeChatPayload(payload: unknown): Chat {
  if (!payload || typeof payload !== 'object') {
    throw new Error('Invalid chat payload')
  }

  if ('chat' in payload && payload.chat && typeof payload.chat === 'object') {
    const wrapper = payload as {
      id?: string
      title?: string
      updated_at?: number
      created_at?: number
      chat: Partial<Chat>
    }

    return {
      id: wrapper.id ?? wrapper.chat.id ?? '',
      title: normalizeChatTitle(wrapper.title ?? wrapper.chat.title),
      models: [...(wrapper.chat.models ?? [])],
      system: wrapper.chat.system ?? '',
      params: { ...(wrapper.chat.params ?? {}) },
      history: wrapper.chat.history ?? {
        currentId: null,
        messages: {},
      },
      messages: [...(wrapper.chat.messages ?? [])],
      tags: [...(wrapper.chat.tags ?? [])],
      files: [...(wrapper.chat.files ?? [])],
      timestamp: wrapper.chat.timestamp ?? wrapper.updated_at ?? Date.now(),
      folder_id: wrapper.chat.folder_id ?? null,
      share_id: wrapper.chat.share_id ?? null,
      pinned: wrapper.chat.pinned ?? false,
      archived: wrapper.chat.archived ?? false,
      created_at: wrapper.chat.created_at ?? wrapper.created_at,
      updated_at: wrapper.chat.updated_at ?? wrapper.updated_at,
      has_more_messages: Boolean(wrapper.chat.has_more_messages),
      next_messages_before: typeof wrapper.chat.next_messages_before === 'number' ? wrapper.chat.next_messages_before : null,
    }
  }

  const chat = payload as Chat
  return {
    ...chat,
    title: normalizeChatTitle(chat.title),
  }
}

export const chatApi = {
  async list(params?: Record<string, string | number | boolean>): Promise<ChatListItem[]> {
    const response = await apiClient.get<unknown>('/chats/', params)
    return normalizeChatListPayload(response)
  },

  async listArchived(page = 1): Promise<ChatListItem[]> {
    const response = await apiClient.get<unknown>('/chats/archived', { page })
    return normalizeChatListPayload(response)
  },

  async listShared(page = 1): Promise<ChatListItem[]> {
    const response = await apiClient.get<unknown>('/chats/shared', { page })
    return normalizeChatListPayload(response)
  },

  async listByFolder(folderId: string): Promise<ChatListItem[]> {
    const response = await apiClient.get<unknown>(`/chats/folder/${folderId}`)
    return normalizeChatListPayload(response)
  },

  async search(text: string, page = 1): Promise<ChatListItem[]> {
    const response = await apiClient.get<unknown>('/chats/search', { text, page })
    return normalizeChatListPayload(response)
  },

  async get(chatId: string): Promise<Chat> {
    const response = await apiClient.get<unknown>(`/chats/${chatId}`)
    return normalizeChatPayload(response)
  },

  async getMessages(chatId: string, before?: number | null, limit = 30): Promise<ChatMessagesPageResponse> {
    return apiClient.get(`/chats/${chatId}/messages`, {
      ...(before ? { before } : {}),
      limit,
    })
  },

  getContextStatus(body: {
    chat_id: string
    model: string
    params?: Record<string, unknown>
    messages?: Array<{ role: string; content: string }>
    id?: string
    parent_id?: string | null
    user_message?: {
      id: string
      role: 'user'
      content: string
      parentId: string | null
      childrenIds: string[]
    }
  }): Promise<ChatContextStatus> {
    return apiClient.chatPost('/chat/context/status', body)
  },

  completed(body: {
    model: string
    chat_id: string
    id: string
    messages?: Array<Record<string, unknown>>
  }): Promise<{ success: boolean; chatId: string; id: string; title?: string; updatedAt?: number }> {
    return apiClient.chatPost('/chat/completed', body)
  },

  create(body: SaveChatRequest): Promise<NewChatResponse> {
    return apiClient.post('/chats/new', body)
  },

  async update(chatId: string, body: SaveChatRequest): Promise<Chat> {
    const response = await apiClient.post<unknown>(`/chats/${chatId}`, body)
    return normalizeChatPayload(response)
  },

  delete(chatId: string): Promise<void> {
    return apiClient.del(`/chats/${chatId}`)
  },

  deleteAll(): Promise<void> {
    return apiClient.del('/chats/')
  },

  pin(chatId: string): Promise<void> {
    return apiClient.post(`/chats/${chatId}/pin`)
  },

  archive(chatId: string): Promise<void> {
    return apiClient.post(`/chats/${chatId}/archive`)
  },

  archiveAll(): Promise<void> {
    return apiClient.post('/chats/archive/all')
  },

  unarchiveAll(): Promise<void> {
    return apiClient.post('/chats/unarchive/all')
  },

  clone(chatId: string): Promise<NewChatResponse> {
    return apiClient.post(`/chats/${chatId}/clone`)
  },

  share(chatId: string): Promise<{ share_id: string }> {
    return apiClient.post(`/chats/${chatId}/share`)
  },

  unshare(chatId: string): Promise<void> {
    return apiClient.del(`/chats/${chatId}/share`)
  },

  moveToFolder(chatId: string, folderId: string | null): Promise<void> {
    return apiClient.post(`/chats/${chatId}/folder`, { folder_id: folderId })
  },

  getTags(chatId: string): Promise<ChatTag[]> {
    return apiClient.get(`/chats/${chatId}/tags`)
  },

  addTag(chatId: string, tagName: string): Promise<void> {
    return apiClient.post(`/chats/${chatId}/tags`, { name: tagName })
  },

  deleteTag(chatId: string, _tagName: string): Promise<void> {
    return apiClient.del(`/chats/${chatId}/tags`)
  },

  deleteAllTags(chatId: string): Promise<void> {
    return apiClient.del(`/chats/${chatId}/tags/all`)
  },

  sendMessage(body: ChatCompletionRequest, signal?: AbortSignal): Promise<Response> {
    return fetchChatCompletion(body as unknown as Record<string, unknown>, signal)
  },

  resumeStream(streamId: string, afterSeq: number, signal?: AbortSignal): Promise<Response> {
    return fetchChatStreamResume(streamId, afterSeq, signal)
  },
}

export type { ChatFolder }
