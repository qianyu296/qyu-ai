export interface SignInRequest {
  email: string
  password: string
}

export interface SignUpRequest {
  name: string
  email: string
  password: string
  verification_code: string
  profile_image_url?: string
}

export interface SessionUser {
  id: string
  name: string
  email: string
  role: 'admin' | 'user' | 'pending'
  permissions: Record<string, unknown>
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
