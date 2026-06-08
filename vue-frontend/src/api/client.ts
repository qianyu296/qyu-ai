import type { ApiError } from '@/types'

class ApiClient {
  private baseUrl: string
  private chatBaseUrl: string
  private openaiBaseUrl: string

  constructor() {
    this.baseUrl = '/api/v1'
    this.chatBaseUrl = '/api'
    this.openaiBaseUrl = '/openai'
  }

  private getToken() {
    return localStorage.getItem('token')
  }

  private async request<T>(url: string, options: RequestInit = {}, timeout = 30000): Promise<T> {
    const token = this.getToken()
    const headers: Record<string, string> = {
      ...((options.headers as Record<string, string>) || {}),
      ...(token ? { Authorization: `Bearer ${token}` } : {}),
    }

    if (options.body && !(options.body instanceof FormData) && !headers['Content-Type']) {
      headers['Content-Type'] = 'application/json'
    }

    const controller = new AbortController()
    const timeoutId = window.setTimeout(() => controller.abort(), timeout)

    try {
      const response = await fetch(url, {
        ...options,
        headers,
        signal: controller.signal,
        credentials: 'include',
      })

      if (response.status === 401) {
        localStorage.removeItem('token')
        throw new Error('Unauthorized')
      }

      if (!response.ok) {
        const error: ApiError = await response.json().catch(() => ({
          detail: response.statusText,
        }))
        throw error
      }

      if (response.status === 204) {
        return undefined as T
      }

      return response.json() as Promise<T>
    } catch (error) {
      if (error instanceof DOMException && error.name === 'AbortError') {
        throw new Error('Request timeout')
      }
      throw error
    } finally {
      window.clearTimeout(timeoutId)
    }
  }

  async get<T>(path: string, params?: Record<string, string | number | boolean>) {
    let url = path.startsWith('http') ? path : `${this.baseUrl}${path}`

    if (params) {
      const searchParams = new URLSearchParams()
      for (const [key, value] of Object.entries(params)) {
        if (value !== undefined && value !== null) {
          searchParams.set(key, String(value))
        }
      }
      const queryString = searchParams.toString()
      if (queryString) {
        url += `?${queryString}`
      }
    }

    return this.request<T>(url)
  }

  async post<T>(path: string, body?: unknown) {
    const url = path.startsWith('http') ? path : `${this.baseUrl}${path}`
    return this.request<T>(url, {
      method: 'POST',
      body: body ? JSON.stringify(body) : undefined,
    })
  }

  async put<T>(path: string, body?: unknown) {
    const url = path.startsWith('http') ? path : `${this.baseUrl}${path}`
    return this.request<T>(url, {
      method: 'PUT',
      body: body ? JSON.stringify(body) : undefined,
    })
  }

  async del<T>(path: string) {
    const url = path.startsWith('http') ? path : `${this.baseUrl}${path}`
    return this.request<T>(url, { method: 'DELETE' })
  }

  async upload<T>(path: string, formData: FormData) {
    const url = path.startsWith('http') ? path : `${this.baseUrl}${path}`
    return this.request<T>(url, {
      method: 'POST',
      body: formData,
    })
  }

  async chatPost<T>(path: string, body: unknown) {
    return this.request<T>(`${this.chatBaseUrl}${path}`, {
      method: 'POST',
      body: JSON.stringify(body),
    })
  }

  async openaiGet<T>(path: string) {
    return this.request<T>(`${this.openaiBaseUrl}${path}`)
  }

  async openaiPost<T>(path: string, body: unknown) {
    return this.request<T>(`${this.openaiBaseUrl}${path}`, {
      method: 'POST',
      body: JSON.stringify(body),
    })
  }
}

export const apiClient = new ApiClient()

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
