import type { Prompt } from '@/types'
import { apiClient } from './client'

function normalizePromptListPayload(payload: unknown): Prompt[] {
  if (Array.isArray(payload)) {
    return payload as Prompt[]
  }

  if (payload && typeof payload === 'object') {
    if ('items' in payload && Array.isArray((payload as { items?: unknown[] }).items)) {
      return (payload as { items: Prompt[] }).items
    }

    if ('data' in payload && Array.isArray((payload as { data?: unknown[] }).data)) {
      return (payload as { data: Prompt[] }).data
    }
  }

  return []
}

export interface PromptSavePayload {
  command: string
  name: string
  content: string
  data?: Record<string, unknown>
  meta?: Record<string, unknown>
  access_grants?: string[]
  is_active?: boolean
}

export const promptApi = {
  async list(): Promise<Prompt[]> {
    const response = await apiClient.get<unknown>('/prompts/list')
    return normalizePromptListPayload(response)
  },

  getByCommand(command: string): Promise<Prompt> {
    const normalized = command.trim().replace(/^\/+/, '')
    return apiClient.get(`/prompts/command/${encodeURIComponent(normalized)}`)
  },

  create(payload: PromptSavePayload): Promise<Prompt> {
    return apiClient.post('/prompts/create', payload)
  },

  update(id: string, payload: PromptSavePayload): Promise<Prompt> {
    return apiClient.post(`/prompts/id/${id}/update`, { id, ...payload })
  },

  toggle(id: string): Promise<void> {
    return apiClient.post(`/prompts/id/${id}/toggle`)
  },

  remove(id: string): Promise<void> {
    return apiClient.del(`/prompts/id/${id}/delete`)
  },
}
