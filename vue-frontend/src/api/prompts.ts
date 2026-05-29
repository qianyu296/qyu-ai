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

export const promptApi = {
  async list(): Promise<Prompt[]> {
    const response = await apiClient.get<unknown>('/prompts/list')
    return normalizePromptListPayload(response)
  },

  getByCommand(command: string): Promise<Prompt> {
    const normalized = command.trim().replace(/^\/+/, '')
    return apiClient.get(`/prompts/command/${encodeURIComponent(normalized)}`)
  },
}
