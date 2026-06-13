import type { ApiError } from '@/types'
import axios, { AxiosHeaders, type AxiosInstance, type AxiosRequestConfig } from 'axios'

class ApiClient {
  private api: AxiosInstance
  private chatApi: AxiosInstance
  private openaiApi: AxiosInstance
  private rootApi: AxiosInstance

  constructor() {
    this.api = this.createInstance('/api/v1')
    this.chatApi = this.createInstance('/api')
    this.openaiApi = this.createInstance('/openai')
    this.rootApi = this.createInstance('')
  }

  private getToken() {
    return localStorage.getItem('token')
  }

  private createInstance(baseURL: string) {
    const instance = axios.create({
      baseURL,
      timeout: 30000,
      withCredentials: true,
    })

    instance.interceptors.request.use((config) => {
      const token = this.getToken()
      if (token) {
        const headers = AxiosHeaders.from(config.headers)
        headers.set('Authorization', `Bearer ${token}`)
        config.headers = headers
      }
      return config
    })

    return instance
  }

  private handleError(error: unknown): never {
    if (axios.isAxiosError<ApiError>(error)) {
      if (error.response?.status === 401) {
        localStorage.removeItem('token')
        throw new Error('Unauthorized')
      }

      if (error.code === 'ECONNABORTED' || error.message.toLowerCase().includes('timeout')) {
        throw new Error('Request timeout')
      }

      if (error.response?.data) {
        throw error.response.data
      }

      if (error.response?.statusText) {
        throw { detail: error.response.statusText } satisfies ApiError
      }
    }

    throw error
  }

  private async requestWith<T>(
    client: AxiosInstance,
    path: string,
    config: AxiosRequestConfig = {},
    timeout?: number
  ): Promise<T> {
    try {
      const response = await client.request<T>({
        url: path,
        ...config,
        timeout: timeout ?? config.timeout,
      })

      if (response.status === 204) {
        return undefined as T
      }

      return response.data
    } catch (error) {
      return this.handleError(error)
    }
  }

  async get<T>(path: string, params?: Record<string, string | number | boolean>) {
    return this.requestWith<T>(this.api, path, { method: 'GET', params })
  }

  async post<T>(path: string, body?: unknown, timeout?: number) {
    return this.requestWith<T>(this.api, path, {
      method: 'POST',
      data: body,
    }, timeout)
  }

  async put<T>(path: string, body?: unknown, timeout?: number) {
    return this.requestWith<T>(this.api, path, {
      method: 'PUT',
      data: body,
    }, timeout)
  }

  async del<T>(path: string) {
    return this.requestWith<T>(this.api, path, { method: 'DELETE' })
  }

  async upload<T>(path: string, formData: FormData, timeout?: number) {
    return this.requestWith<T>(this.api, path, {
      method: 'POST',
      data: formData,
    }, timeout)
  }

  async chatPost<T>(path: string, body: unknown) {
    return this.requestWith<T>(this.chatApi, path, {
      method: 'POST',
      data: body,
    })
  }

  async openaiGet<T>(path: string) {
    return this.requestWith<T>(this.openaiApi, path, { method: 'GET' })
  }

  async openaiPost<T>(path: string, body: unknown) {
    return this.requestWith<T>(this.openaiApi, path, {
      method: 'POST',
      data: body,
    })
  }

  async request<T>(path: string, config: AxiosRequestConfig = {}, timeout?: number) {
    return this.requestWith<T>(this.rootApi, path, config, timeout)
  }
}

export const apiClient = new ApiClient()

// Streaming endpoints keep fetch because browser Axios does not expose ReadableStream consistently.
export async function fetchChatCompletion(body: Record<string, unknown>, signal?: AbortSignal) {
  const token = localStorage.getItem('token')
  const response = await fetch('/api/chat/completions', {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
      Authorization: `Bearer ${token}`,
    },
    body: JSON.stringify(body),
    credentials: 'include',
    signal,
  })

  if (response.status === 401) {
    localStorage.removeItem('token')
    throw new Error('Unauthorized')
  }

  if (!response.ok) {
    const error = await response.json().catch(() => ({ detail: response.statusText }))
    throw error
  }

  return response
}

export async function fetchFileProcessStatusStream(fileId: string, signal?: AbortSignal) {
  const token = localStorage.getItem('token')
  const response = await fetch(`/api/v1/files/${fileId}/process/status?stream=true`, {
    headers: {
      Authorization: `Bearer ${token}`,
    },
    credentials: 'include',
    signal,
  })

  if (response.status === 401) {
    localStorage.removeItem('token')
    throw new Error('Unauthorized')
  }

  if (!response.ok) {
    const error = await response.json().catch(() => ({ detail: response.statusText }))
    throw error
  }

  return response
}

export async function fetchChatStreamResume(streamId: string, afterSeq: number, signal?: AbortSignal) {
  const token = localStorage.getItem('token')
  const response = await fetch(`/api/chat/streams/${encodeURIComponent(streamId)}?afterSeq=${encodeURIComponent(String(afterSeq))}`, {
    method: 'GET',
    headers: {
      Authorization: `Bearer ${token}`,
    },
    credentials: 'include',
    signal,
  })

  if (response.status === 401) {
    localStorage.removeItem('token')
    throw new Error('Unauthorized')
  }

  if (!response.ok) {
    const error = await response.json().catch(() => ({ detail: response.statusText }))
    throw error
  }

  return response
}

export function getFileContentUrl(fileId: string) {
  return `/api/v1/files/${fileId}/content`
}

export function getUserAvatarUrl(userId: string) {
  return `/api/v1/users/${userId}/profile/image`
}

function hashText(value: string) {
  let hash = 0
  for (let index = 0; index < value.length; index += 1) {
    hash = (hash * 31 + value.charCodeAt(index)) >>> 0
  }
  return hash
}

function encodeSvg(svg: string) {
  return `data:image/svg+xml;utf8,${encodeURIComponent(svg)}`
}

export function getModelAvatarUrl(modelId: string) {
  const normalized = modelId.trim() || 'QYU.AI'
  const initials = normalized
    .split(/[\s:/._-]+/)
    .filter(Boolean)
    .slice(0, 2)
    .map((part) => part.charAt(0).toUpperCase())
    .join('') || 'Q'
  const hue = hashText(normalized) % 360
  const accentHue = (hue + 42) % 360
  const svg = `
    <svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 96 96" role="img" aria-label="${normalized}">
      <defs>
        <linearGradient id="g" x1="14" y1="10" x2="84" y2="88" gradientUnits="userSpaceOnUse">
          <stop offset="0" stop-color="hsl(${hue} 82% 34%)"/>
          <stop offset=".52" stop-color="hsl(${accentHue} 86% 46%)"/>
          <stop offset="1" stop-color="hsl(${(hue + 128) % 360} 90% 58%)"/>
        </linearGradient>
      </defs>
      <rect width="96" height="96" rx="24" fill="url(#g)"/>
      <circle cx="44" cy="42" r="18" fill="none" stroke="white" stroke-width="9" opacity=".96"/>
      <path d="M57 56l15 15" stroke="white" stroke-width="9" stroke-linecap="round"/>
      <text x="48" y="83" text-anchor="middle" font-family="Inter, ui-sans-serif, system-ui, sans-serif" font-size="18" font-weight="800" fill="white" opacity=".92">${initials}</text>
    </svg>
  `
  return encodeSvg(svg)
}
