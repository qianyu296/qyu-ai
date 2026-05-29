import type { PaginatedResponse, User, UserSettings } from '@/types'
import { apiClient } from './client'

export const userApi = {
  getSettings(): Promise<UserSettings> {
    return apiClient.get('/users/user/settings')
  },

  updateSettings(settings: UserSettings): Promise<void> {
    return apiClient.post('/users/user/settings/update', settings)
  },

  getUserInfo(): Promise<User> {
    return apiClient.get('/users/user/info')
  },

  updateUserInfo(body: Partial<User>): Promise<void> {
    return apiClient.post('/users/user/info/update', body)
  },

  list(params?: Record<string, unknown>): Promise<PaginatedResponse<User>> {
    return apiClient.get('/users/', params as Record<string, string | boolean | number>)
  },

  getById(userId: string): Promise<User> {
    return apiClient.get(`/users/${userId}/info`)
  },

  updateById(userId: string, body: Partial<User>): Promise<void> {
    return apiClient.post(`/users/${userId}/update`, body)
  },

  delete(userId: string): Promise<void> {
    return apiClient.del(`/users/${userId}`)
  },

  updateRole(body: { id: string; role: string }): Promise<void> {
    return apiClient.post('/users/update/role', body)
  },
}
