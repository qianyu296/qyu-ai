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

