export interface User {
  id: string
  name: string
  email: string
  role: 'admin' | 'user' | 'pending'
  profile_image_url: string | null
  timezone?: string | null
  location?: string | null
  bio?: string | null
  gender?: string | null
  date_of_birth?: string | null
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
  role: 'admin' | 'user' | 'pending'
  profile_image_url: string | null
}

export interface UserGroup {
  id: string
  name: string
  description: string
  permissions: Record<string, boolean>
}

export interface AdminUserListItem {
  id: string
  name: string
  email: string
  role: 'admin' | 'user' | 'pending'
  status: 'active' | 'disabled'
  last_login_at: number | null
  created_at: number
  updated_at: number
}

export interface AdminUserDetail extends AdminUserListItem {
  timezone: string | null
  profile_image_url: string | null
  permissions: Record<string, unknown>
}

export interface AdminUserCreatePayload {
  name: string
  email: string
  password: string
  role?: 'admin' | 'user' | 'pending'
  status?: 'active' | 'disabled'
  timezone?: string | null
  profile_image_url?: string | null
  permissions?: Record<string, unknown>
}

export interface AdminUserUpdatePayload {
  name?: string
  email?: string
  password?: string
  role?: 'admin' | 'user' | 'pending'
  status?: 'active' | 'disabled'
  timezone?: string | null
  profile_image_url?: string | null
  permissions?: Record<string, unknown>
}
