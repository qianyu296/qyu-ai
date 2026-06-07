import { apiClient } from './client'

export interface OpenAiUpstreamItem {
  id: string
  name: string
  baseUrl: string
  apiKey: string
  enabled: boolean
}

export interface OpenAiConfigResponse {
  ENABLE_OPENAI_API: boolean
  OPENAI_API_BASE_URLS: string[]
  OPENAI_API_KEYS: string[]
  OPENAI_API_CONFIGS: Record<string, unknown>
  OPENAI_UPSTREAMS?: OpenAiUpstreamItem[]
  OPENAI_DEFAULT_UPSTREAM_ID?: string
}

export interface OpenAiConfigUpdateRequest {
  ENABLE_OPENAI_API: boolean
  OPENAI_API_BASE_URLS: string[]
  OPENAI_API_KEYS: string[]
  OPENAI_API_CONFIGS: Record<string, unknown>
  OPENAI_UPSTREAMS?: OpenAiUpstreamItem[]
  OPENAI_DEFAULT_UPSTREAM_ID?: string
}

export interface OpenAiModelsResponse {
  data?: unknown[]
  [key: string]: unknown
}

export const openaiApi = {
  getConfig(): Promise<OpenAiConfigResponse> {
    return apiClient.openaiGet('/config')
  },

  updateConfig(body: OpenAiConfigUpdateRequest): Promise<OpenAiConfigResponse> {
    return apiClient.openaiPost('/config/update', body)
  },

  getModels(urlIndex = 0): Promise<OpenAiModelsResponse> {
    return urlIndex === 0 ? apiClient.openaiGet('/models') : apiClient.openaiGet(`/models/${urlIndex}`)
  },

  getModelsByUpstreamId(upstreamId: string): Promise<OpenAiModelsResponse> {
    return apiClient.openaiGet(`/models/upstream/${encodeURIComponent(upstreamId)}`)
  },

  previewModelsByUpstream(upstream: OpenAiUpstreamItem): Promise<OpenAiModelsResponse> {
    return apiClient.openaiPost('/models/preview', upstream)
  },
}
