# API 客户端设计

> 所有 API 函数放在 `src/api/` 下，每个文件对应一个业务域。
> 基础封装在 `src/api/client.ts`，其他文件通过它发送请求。

---

## 文件：`src/api/client.ts` — 通用请求封装

```ts
import { useAuthStore } from '@/stores/auth'
import { useRouter } from 'vue-router'
import type { ApiError } from '@/types'

// 开发环境代理配置：Vite 将 /api 请求代理到 http://localhost:8080
// 所以代码中直接使用相对路径即可，无需写 http://localhost:8080

class ApiClient {
  private baseUrl: string
  private chatBaseUrl: string
  private openaiBaseUrl: string

  constructor() {
    this.baseUrl = '/api/v1'
    this.chatBaseUrl = '/api'
    this.openaiBaseUrl = '/openai'
  }

  private getToken(): string | null {
    return localStorage.getItem('token')
  }

  private async request<T>(
    url: string,
    options: RequestInit = {},
    timeout = 30000
  ): Promise<T> {
    const token = this.getToken()
    const headers: Record<string, string> = {
      ...(options.headers as Record<string, string> || {}),
      ...(token ? { Authorization: `Bearer ${token}` } : {}),
    }

    // 如果 body 不是 FormData，默认设置 Content-Type
    if (options.body && !(options.body instanceof FormData) && !headers['Content-Type']) {
      headers['Content-Type'] = 'application/json'
    }

    const controller = new AbortController()
    const timeoutId = setTimeout(() => controller.abort(), timeout)

    try {
      const response = await fetch(url, {
        ...options,
        headers,
        signal: controller.signal,
        credentials: 'include',
      })

      if (response.status === 401) {
        localStorage.removeItem('token')
        window.location.href = '/auth/signin'
        throw new Error('Unauthorized')
      }

      if (!response.ok) {
        const error: ApiError = await response.json().catch(() => ({
          detail: response.statusText,
        }))
        throw error
      }

      // 204 No Content
      if (response.status === 204) {
        return undefined as T
      }

      return response.json()
    } catch (err) {
      if (err instanceof DOMException && err.name === 'AbortError') {
        throw new Error('Request timeout')
      }
      throw err
    } finally {
      clearTimeout(timeoutId)
    }
  }

  // GET 请求
  async get<T>(path: string, params?: Record<string, string | number | boolean>): Promise<T> {
    let url = path.startsWith('http') ? path : `${this.baseUrl}${path}`
    if (params) {
      const searchParams = new URLSearchParams()
      for (const [k, v] of Object.entries(params)) {
        if (v !== undefined && v !== null) {
          searchParams.set(k, String(v))
        }
      }
      const qs = searchParams.toString()
      if (qs) url += `?${qs}`
    }
    return this.request<T>(url)
  }

  // POST 请求
  async post<T>(path: string, body?: unknown): Promise<T> {
    let url = path.startsWith('http') ? path : `${this.baseUrl}${path}`
    const init: RequestInit = {
      method: 'POST',
      body: body ? JSON.stringify(body) : undefined,
    }
    return this.request<T>(url, init)
  }

  // DELETE 请求
  async del<T>(path: string): Promise<T> {
    const url = path.startsWith('http') ? path : `${this.baseUrl}${path}`
    return this.request<T>(url, { method: 'DELETE' })
  }

  // FormData 上传
  async upload<T>(path: string, formData: FormData): Promise<T> {
    const url = path.startsWith('http') ? path : `${this.baseUrl}${path}`
    return this.request<T>(url, {
      method: 'POST',
      body: formData,
    })
  }

  // Chat 补全请求（非 /api/v1 前缀）
  async chatPost<T>(path: string, body: unknown): Promise<T> {
    const url = `${this.chatBaseUrl}${path}`
    return this.request<T>(url, {
      method: 'POST',
      body: JSON.stringify(body),
    })
  }

  // OpenAI 配置请求
  async openaiGet<T>(path: string): Promise<T> {
    const url = `${this.openaiBaseUrl}${path}`
    return this.request<T>(url)
  }

  async openaiPost<T>(path: string, body: unknown): Promise<T> {
    const url = `${this.openaiBaseUrl}${path}`
    return this.request<T>(url, {
      method: 'POST',
      body: JSON.stringify(body),
    })
  }
}

export const apiClient = new ApiClient()

// 通用的 fetchWithSSE：用于流式聊天补全
// 返回 Response，调用方自行读取 text/event-stream
export async function fetchChatCompletion(
  body: Record<string, unknown>,
  signal?: AbortSignal
): Promise<Response> {
  const token = localStorage.getItem('token')
  const response = await fetch('/api/chat/completions', {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
      'Authorization': `Bearer ${token}`,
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

// 获取文件下载 URL
export function getFileContentUrl(fileId: string): string {
  return `/api/v1/files/${fileId}/content`
}

// 获取头像 URL
export function getUserAvatarUrl(userId: string): string {
  return `/api/v1/users/${userId}/profile/image`
}

export function getModelAvatarUrl(modelId: string): string {
  return `/api/v1/models/model/profile/image?id=${modelId}`
}
```

---

## 文件：`src/api/auth.ts` — 认证 API

```ts
import { apiClient } from './client'
import type { SignInRequest, SignUpRequest, SignInResponse, SessionUser, UpdateProfileRequest, UpdatePasswordRequest, UpdateTimezoneRequest, ApiKeyResponse } from '@/types'

export const authApi = {
  signIn(body: SignInRequest): Promise<SignInResponse> {
    return apiClient.post('/auths/signin', body)
  },

  signUp(body: SignUpRequest): Promise<SessionUser> {
    return apiClient.post('/auths/signup', body)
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

  // API Key
  getApiKey(): Promise<ApiKeyResponse> {
    return apiClient.get('/auths/api_key')
  },

  createApiKey(): Promise<ApiKeyResponse> {
    return apiClient.post('/auths/api_key')
  },

  deleteApiKey(): Promise<void> {
    return apiClient.del('/auths/api_key')
  },

  // 管理员
  getAdminConfig(): Promise<unknown> {
    return apiClient.get('/auths/admin/config')
  },

  updateAdminConfig(body: unknown): Promise<unknown> {
    return apiClient.post('/auths/admin/config', body)
  },
}
```

---

## 文件：`src/api/chats.ts` — 聊天会话 API

```ts
import { apiClient, fetchChatCompletion } from './client'
import type {
  Chat,
  ChatCompletionRequest,
  ChatContextStatus,
  ChatFolder,
  ChatMessagesPageResponse,
  ChatListItem,
  ChatTag,
  NewChatResponse,
  SaveChatRequest,
} from '@/types'

export const chatApi = {
  // 列表
  list(params?: Record<string, string | number | boolean>): Promise<ChatListItem[]> {
    return apiClient.get('/chats/', params)
  },

  listArchived(page = 1): Promise<ChatListItem[]> {
    return apiClient.get('/chats/archived', { page })
  },

  listShared(page = 1): Promise<ChatListItem[]> {
    return apiClient.get('/chats/shared', { page })
  },

  listByFolder(folderId: string): Promise<ChatListItem[]> {
    return apiClient.get(`/chats/folder/${folderId}`)
  },

  search(text: string, page = 1): Promise<ChatListItem[]> {
    return apiClient.get('/chats/search', { text, page })
  },

  // 单个会话
  get(chatId: string): Promise<Chat> {
    return apiClient.get(`/chats/${chatId}`)
  },

  getMessages(chatId: string, before?: number | null, limit = 30): Promise<ChatMessagesPageResponse> {
    return apiClient.get(`/chats/${chatId}/messages`, {
      ...(before ? { before } : {}),
      limit,
    })
  },

  getContextStatus(body: {
    chat_id: string
    model: string
    params?: Record<string, unknown>
    messages?: Array<{ role: string; content: string }>
    id?: string
    parent_id?: string | null
    user_message?: {
      id: string
      role: 'user'
      content: string
      parentId: string | null
      childrenIds: string[]
    }
  }): Promise<ChatContextStatus> {
    return apiClient.chatPost('/chat/context/status', body)
  },

  completed(body: {
    model: string
    chat_id: string
    id: string
    messages?: Array<Record<string, unknown>>
  }): Promise<{ success: boolean; chatId: string; id: string; title?: string; updatedAt?: number }> {
    return apiClient.chatPost('/chat/completed', body)
  },

  create(body: SaveChatRequest): Promise<NewChatResponse> {
    return apiClient.post('/chats/new', body)
  },

  update(chatId: string, body: SaveChatRequest): Promise<Chat> {
    return apiClient.post(`/chats/${chatId}`, body)
  },

  delete(chatId: string): Promise<void> {
    return apiClient.del(`/chats/${chatId}`)
  },

  deleteAll(): Promise<void> {
    return apiClient.del('/chats/')
  },

  // 置顶
  pin(chatId: string): Promise<void> {
    return apiClient.post(`/chats/${chatId}/pin`)
  },

  // 归档
  archive(chatId: string): Promise<void> {
    return apiClient.post(`/chats/${chatId}/archive`)
  },

  archiveAll(): Promise<void> {
    return apiClient.post('/chats/archive/all')
  },

  unarchiveAll(): Promise<void> {
    return apiClient.post('/chats/unarchive/all')
  },

  // 克隆
  clone(chatId: string): Promise<NewChatResponse> {
    return apiClient.post(`/chats/${chatId}/clone`)
  },

  // 分享
  share(chatId: string): Promise<{ share_id: string }> {
    return apiClient.post(`/chats/${chatId}/share`)
  },

  unshare(chatId: string): Promise<void> {
    return apiClient.del(`/chats/${chatId}/share`)
  },

  // 文件夹
  moveToFolder(chatId: string, folderId: string | null): Promise<void> {
    return apiClient.post(`/chats/${chatId}/folder`, { folder_id: folderId })
  },

  // 标签
  getTags(chatId: string): Promise<ChatTag[]> {
    return apiClient.get(`/chats/${chatId}/tags`)
  },

  addTag(chatId: string, tagName: string): Promise<void> {
    return apiClient.post(`/chats/${chatId}/tags`, { name: tagName })
  },

  deleteTag(chatId: string, tagName: string): Promise<void> {
    return apiClient.del(`/chats/${chatId}/tags`)
  },

  deleteAllTags(chatId: string): Promise<void> {
    return apiClient.del(`/chats/${chatId}/tags/all`)
  },

  // 聊天补全（流式）
  sendMessage(body: ChatCompletionRequest, signal?: AbortSignal): Promise<Response> {
    return fetchChatCompletion(body as unknown as Record<string, unknown>, signal)
  },
}
```

---

## 文件：`src/api/models.ts` — 模型 API

```ts
import { apiClient } from './client'
import type { Model, ModelsResponse, CreateModelRequest } from '@/types'

export const modelApi = {
  // 前台模型列表
  getModels(): Promise<ModelsResponse> {
    return fetch('/api/models').then(r => r.json())
  },

  getBaseModels(): Promise<ModelsResponse> {
    return fetch('/api/models/base').then(r => r.json())
  },

  // 后台模型管理
  list(): Promise<Model[]> {
    return apiClient.get('/models/list')
  },

  getById(id: string): Promise<Model> {
    return apiClient.get('/models/model', { id })
  },

  create(body: CreateModelRequest): Promise<Model> {
    return apiClient.post('/models/create', body)
  },

  update(body: Partial<Model> & { id: string }): Promise<Model> {
    return apiClient.post('/models/model/update', body)
  },

  toggle(id: string): Promise<void> {
    return apiClient.post('/models/model/toggle', { id })
  },

  delete(id: string): Promise<void> {
    return apiClient.post('/models/model/delete', { id })
  },

  deleteAll(): Promise<void> {
    return apiClient.del('/models/delete/all')
  },

  getTags(): Promise<string[]> {
    return apiClient.get('/models/tags')
  },
}
```

---

## 文件：`src/api/users.ts` — 用户 API

```ts
import { apiClient } from './client'
import type { User, UserSettings, PaginatedResponse } from '@/types'

export const userApi = {
  // 用户设置
  getSettings(): Promise<UserSettings> {
    return apiClient.get('/users/user/settings')
  },

  updateSettings(settings: UserSettings): Promise<void> {
    return apiClient.post('/users/user/settings/update', settings)
  },

  // 用户信息
  getUserInfo(): Promise<User> {
    return apiClient.get('/users/user/info')
  },

  updateUserInfo(body: Partial<User>): Promise<void> {
    return apiClient.post('/users/user/info/update', body)
  },

  // 用户列表（管理）
  createByAdmin(body: AdminUserCreatePayload): Promise<AdminUserDetail> {
    return apiClient.post('/users/create', body)
  },

  list(params?: Record<string, unknown>): Promise<PaginatedResponse<AdminUserListItem> | AdminUserListItem[]> {
    return apiClient.get('/users/', params as Record<string, string | boolean | number>)
  },

  getById(userId: string): Promise<AdminUserDetail> {
    return apiClient.get(`/users/${userId}/info`)
  },

  updateById(userId: string, body: AdminUserUpdatePayload): Promise<void> {
    return apiClient.post(`/users/${userId}/update`, body)
  },

  delete(userId: string): Promise<void> {
    return apiClient.del(`/users/${userId}`)
  },

  updateRole(body: { id: string, role: string }): Promise<void> {
    return apiClient.post('/users/update/role', body)
  },
}
```

---

## 文件：`src/api/files.ts` — 文件 API

```ts
import { apiClient } from './client'
import type { FileRecord, FileProcessStatus, UpdateFileContentRequest } from '@/types'

export const fileApi = {
  upload(file: File, metadata?: Record<string, unknown>): Promise<FileRecord> {
    const formData = new FormData()
    formData.append('file', file)
    if (metadata) {
      formData.append('metadata', JSON.stringify(metadata))
    }
    return apiClient.upload('/files/?process=true', formData)
  },

  list(): Promise<FileRecord[]> {
    return apiClient.get('/files/')
  },

  getById(fileId: string): Promise<FileRecord> {
    return apiClient.get(`/files/${fileId}`)
  },

  updateContent(fileId: string, body: UpdateFileContentRequest): Promise<void> {
    return apiClient.post(`/files/${fileId}/data/content/update`, body)
  },

  delete(fileId: string): Promise<void> {
    return apiClient.del(`/files/${fileId}`)
  },

  deleteAll(): Promise<void> {
    return apiClient.del('/files/all')
  },

  // 文件处理状态（SSE 流）
  getProcessStatusStream(fileId: string): Promise<Response> {
    const token = localStorage.getItem('token')
    return fetch(`/api/v1/files/${fileId}/process/status?stream=true`, {
      headers: { Authorization: `Bearer ${token}` },
      credentials: 'include',
    })
  },
}
```

---

## 文件：`src/api/system.ts` — 系统配置 API

```ts
import { apiClient } from './client'
import type { BackendConfig, VersionResponse, CommunitySharingResponse } from '@/types'

export const systemApi = {
  getConfig(): Promise<BackendConfig> {
    return fetch('/api/config').then(r => r.json())
  },

  getVersion(): Promise<VersionResponse> {
    return fetch('/api/version').then(r => r.json())
  },

  getChangelog(): Promise<unknown> {
    return fetch('/api/changelog').then(r => r.json())
  },

  getCommunitySharing(): Promise<CommunitySharingResponse> {
    return fetch('/api/community_sharing').then(r => r.json())
  },
}
```

---

## 文件：`src/api/tasks.ts` — 任务 API

```ts
import { apiClient } from './client'

export const taskApi = {
  // 标题生成
  generateTitle(body: { chat_id: string, content: string }): Promise<{ title: string }> {
    return apiClient.post('/tasks/title/completions', body)
  },

  // 跟进问题生成
  generateFollowUps(body: { chat_id: string }): Promise<unknown> {
    return apiClient.post('/tasks/follow_ups/completions', body)
  },

  // 标签生成
  generateTags(body: { chat_id: string }): Promise<unknown> {
    return apiClient.post('/tasks/tags/completions', body)
  },

  // 停止生成
  stopGeneration(taskId: string): Promise<void> {
    return apiClient.post(`/tasks/stop/${taskId}`)
  },
}
```

---

## Vite 代理配置

在 `vite.config.ts` 中配置开发代理，避免 CORS 问题：

```ts
// vite.config.ts
import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'
import { resolve } from 'path'

export default defineConfig({
  plugins: [vue()],
  resolve: {
    alias: {
      '@': resolve(__dirname, 'src'),
    },
  },
  server: {
    port: 5173,
    proxy: {
      '/api': {
        target: 'http://localhost:8080',
        changeOrigin: true,
      },
      '/openai': {
        target: 'http://localhost:8080',
        changeOrigin: true,
      },
      '/static': {
        target: 'http://localhost:8080',
        changeOrigin: true,
      },
      '/manifest.json': {
        target: 'http://localhost:8080',
        changeOrigin: true,
      },
    },
  },
})
```
