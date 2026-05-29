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

function getAuthHeaders() {
  const token = localStorage.getItem('token')
  return token ? { Authorization: `Bearer ${token}` } : {}
}

async function fetchSystemEndpoint<T>(path: string, options: RequestInit = {}): Promise<T> {
  const headers = {
    ...getAuthHeaders(),
    ...((options.headers as Record<string, string> | undefined) ?? {}),
  }

  const response = await fetch(path, {
    ...options,
    headers,
    credentials: 'include',
  })

  if (response.status === 401) {
    localStorage.removeItem('token')
    throw new Error('Unauthorized')
  }

  if (!response.ok) {
    const error = await response.json().catch(() => ({ detail: response.statusText }))
    throw error
  }

  return response.json() as Promise<T>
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
    return fetchSystemEndpoint('/api/config')
  },

  getVersion(): Promise<VersionResponse> {
    return fetchSystemEndpoint('/api/version')
  },

  getChangelog(): Promise<unknown> {
    return fetchSystemEndpoint('/api/changelog')
  },

  getCommunitySharing(): Promise<CommunitySharingResponse> {
    return fetchSystemEndpoint('/api/community_sharing')
  },

  getWebhookUrl(): Promise<WebhookResponse> {
    return fetchSystemEndpoint('/api/webhook').catch((error) => {
      if (isMissingWebhookEndpoint(error)) {
        return { url: '' }
      }
      throw error
    })
  },

  updateWebhookUrl(url: string): Promise<WebhookResponse> {
    return fetchSystemEndpoint('/api/webhook', {
      method: 'POST',
      body: JSON.stringify({ url }),
      headers: {
        'Content-Type': 'application/json',
      },
    } as RequestInit).catch((error) => {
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
