import type {
  ApiKeyResponse,
  SessionUser,
  SignInRequest,
  SignInResponse,
  SignUpRequest,
  UpdatePasswordRequest,
  UpdateProfileRequest,
  UpdateTimezoneRequest,
} from '@/types'
import { apiClient } from './client'

export const authApi = {
  signIn(body: SignInRequest): Promise<SignInResponse> {
    return apiClient.post('/auths/signin', body)
  },

  signUp(body: SignUpRequest): Promise<SignInResponse> {
    return apiClient.post('/auths/signup', body)
  },

  sendEmailVerificationCode(email: string): Promise<void> {
    return apiClient.post('/auths/email/verification-code', { email })
  },

  getSession(): Promise<SessionUser> {
    return apiClient.get('/auths/')
  },

  signOut(): Promise<void> {
    return apiClient.get('/auths/signout')
  },

  updateProfile(body: UpdateProfileRequest): Promise<SessionUser> {
    return apiClient.post('/auths/update/profile', body)
  },

  updatePassword(body: UpdatePasswordRequest): Promise<void> {
    return apiClient.post('/auths/update/password', body)
  },

  updateTimezone(body: UpdateTimezoneRequest): Promise<void> {
    return apiClient.post('/auths/update/timezone', body)
  },

  getApiKey(): Promise<ApiKeyResponse> {
    return apiClient.get('/auths/api_key')
  },

  createApiKey(): Promise<ApiKeyResponse> {
    return apiClient.post('/auths/api_key')
  },

  deleteApiKey(): Promise<void> {
    return apiClient.del('/auths/api_key')
  },

  getAdminConfig(): Promise<unknown> {
    return apiClient.get('/auths/admin/config')
  },

  updateAdminConfig(body: unknown): Promise<unknown> {
    return apiClient.post('/auths/admin/config', body)
  },
}
