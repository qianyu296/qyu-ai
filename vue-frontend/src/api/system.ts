import type {
  AdminConfig,
  BackendConfig,
  CommunitySharingResponse,
  VersionResponse,
} from '@/types'
import { apiClient } from './client'

interface WebhookResponse {
  url: string
}

interface GroupOption {
  id: string
  name: string
  description: string
}

function isMissingWebhookEndpoint(error: unknown) {
  if (typeof error !== 'object' || error === null || !('detail' in error)) {
    return false
  }

  const detail = (error as { detail?: unknown }).detail
  if (typeof detail !== 'string') {
    return false
  }

  return detail.includes('No static resource api/webhook')
}

export const systemApi = {
  getConfig(): Promise<BackendConfig> {
    return apiClient.request('/api/config')
  },

  getVersion(): Promise<VersionResponse> {
    return apiClient.request('/api/version')
  },

  getChangelog(): Promise<unknown> {
    return apiClient.request('/api/changelog')
  },

  getCommunitySharing(): Promise<CommunitySharingResponse> {
    return apiClient.request('/api/community_sharing')
  },

  getWebhookUrl(): Promise<WebhookResponse> {
    return apiClient.request<WebhookResponse>('/api/webhook').catch((error) => {
      if (isMissingWebhookEndpoint(error)) {
        return { url: '' }
      }
      throw error
    })
  },

  updateWebhookUrl(url: string): Promise<WebhookResponse> {
    return apiClient.request<WebhookResponse>('/api/webhook', {
      method: 'POST',
      data: { url },
    }).catch((error) => {
      if (isMissingWebhookEndpoint(error)) {
        return { url }
      }
      throw error
    })
  },

  listGroups(): Promise<GroupOption[]> {
    return apiClient.get('/groups/')
  },

  getAdminConfig(): Promise<AdminConfig> {
    return apiClient.get('/auths/admin/config')
  },

  updateAdminConfig(body: AdminConfig): Promise<AdminConfig> {
    return apiClient.post('/auths/admin/config', body)
  },
}
