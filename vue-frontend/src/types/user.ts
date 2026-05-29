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

