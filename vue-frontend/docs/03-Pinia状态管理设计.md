# Pinia 状态管理设计

> 以下每个 Store 文件都放在 `src/stores/` 下，使用 Pinia 的 Composition API 风格（`defineStore` + `setup` 函数）。

---

## 1. `src/stores/auth.ts` — 认证状态

```ts
import { defineStore } from 'pinia'
import { ref, computed } from 'vue'
import type { SessionUser } from '@/types'

export const useAuthStore = defineStore('auth', () => {
  // ---- state ----
  const user = ref<SessionUser | null>(null)
  const token = ref<string | null>(null)
  const isAuthenticated = computed(() => !!token.value && !!user.value)
  const isAdmin = computed(() => user.value?.role === 'admin')

  // ---- actions ----
  function setAuth(newToken: string, newUser: SessionUser) {
    token.value = newToken
    user.value = newUser
    localStorage.setItem('token', newToken)
  }

  function clearAuth() {
    token.value = null
    user.value = null
    localStorage.removeItem('token')
  }

  function restoreAuth() {
    const saved = localStorage.getItem('token')
    if (saved) {
      token.value = saved
    }
  }

  function updateProfile(updates: Partial<SessionUser>) {
    if (user.value) {
      Object.assign(user.value, updates)
    }
  }

  return {
    user,
    token,
    isAuthenticated,
    isAdmin,
    setAuth,
    clearAuth,
    restoreAuth,
    updateProfile,
  }
})
```

---

## 2. `src/stores/chat.ts` — 聊天状态

```ts
import { defineStore } from 'pinia'
import { ref, computed } from 'vue'
import type { Chat, ChatListItem, ChatFolder, ChatHistory, MessageNode, FlatMessage, ChatTag } from '@/types'

export const useChatStore = defineStore('chat', () => {
  // ---- state ----
  const chatList = ref<ChatListItem[]>([])
  const currentChat = ref<Chat | null>(null)
  const folderList = ref<ChatFolder[]>([])
  const isLoadingList = ref(false)
  const isLoadingChat = ref(false)
  const isLoadingMoreChats = ref(false)
  const hasMoreChats = ref(true)
  const currentPage = ref(1)

  // 正在流式生成的消息 ID 集合
  const streamingMessageIds = ref<Set<string>>(new Set())

  // ---- computed ----
  const pinnedChats = computed(() => chatList.value.filter(c => c.pinned))
  const unpinnedChats = computed(() => chatList.value.filter(c => !c.pinned))
  const archivedChats = computed(() => chatList.value.filter(c => c.archived))

  const chatsByFolder = computed(() => {
    const map = new Map<string | null, ChatListItem[]>()
    for (const chat of chatList.value) {
      const key = chat.folder_id ?? null
      if (!map.has(key)) map.set(key, [])
      map.get(key)!.push(chat)
    }
    return map
  })

  // ---- actions ----
  function setChatList(list: ChatListItem[]) {
    chatList.value = list
  }

  function appendChatList(list: ChatListItem[]) {
    const ids = new Set(chatList.value.map(c => c.id))
    for (const chat of list) {
      if (!ids.has(chat.id)) {
        chatList.value.push(chat)
      }
    }
  }

  function prependChatList(list: ChatListItem[]) {
    const ids = new Set(chatList.value.map(c => c.id))
    for (const chat of list.reverse()) {
      if (!ids.has(chat.id)) {
        chatList.value.unshift(chat)
      }
    }
  }

  function setCurrentChat(chat: Chat | null) {
    currentChat.value = chat
  }

  function addMessageToCurrentChat(message: MessageNode) {
    if (!currentChat.value) return
    currentChat.value.history.messages[message.id] = message
  }

  function updateMessageInCurrentChat(messageId: string, updates: Partial<MessageNode>) {
    if (!currentChat.value) return
    const msg = currentChat.value.history.messages[messageId]
    if (msg) {
      Object.assign(msg, updates)
    }
  }

  function appendMessageContent(messageId: string, contentChunk: string) {
    if (!currentChat.value) return
    const msg = currentChat.value.history.messages[messageId]
    if (msg) {
      msg.content += contentChunk
    }
  }

  function setStreaming(messageId: string, active: boolean) {
    if (active) {
      streamingMessageIds.value.add(messageId)
    } else {
      streamingMessageIds.value.delete(messageId)
    }
  }

  function isStreaming(messageId: string): boolean {
    return streamingMessageIds.value.has(messageId)
  }

  function updateChatInList(chatId: string, updates: Partial<ChatListItem>) {
    const idx = chatList.value.findIndex(c => c.id === chatId)
    if (idx !== -1) {
      Object.assign(chatList.value[idx], updates)
    }
  }

  function removeChatFromList(chatId: string) {
    chatList.value = chatList.value.filter(c => c.id !== chatId)
  }

  function setFolders(folders: ChatFolder[]) {
    folderList.value = folders
  }

  function resetChatState() {
    currentChat.value = null
    chatList.value = []
    streamingMessageIds.value.clear()
    currentPage.value = 1
    hasMoreChats.value = true
  }

  return {
    chatList,
    currentChat,
    folderList,
    isLoadingList,
    isLoadingChat,
    isLoadingMoreChats,
    hasMoreChats,
    currentPage,
    streamingMessageIds,
    pinnedChats,
    unpinnedChats,
    archivedChats,
    chatsByFolder,
    setChatList,
    appendChatList,
    prependChatList,
    setCurrentChat,
    addMessageToCurrentChat,
    updateMessageInCurrentChat,
    appendMessageContent,
    setStreaming,
    isStreaming,
    updateChatInList,
    removeChatFromList,
    setFolders,
    resetChatState,
  }
})
```

---

## 3. `src/stores/model.ts` — 模型状态

```ts
import { defineStore } from 'pinia'
import { ref, computed } from 'vue'
import type { Model } from '@/types'

export const useModelStore = defineStore('model', () => {
  // ---- state ----
  const models = ref<Model[]>([])
  const baseModels = ref<Model[]>([])
  const isLoading = ref(false)

  // ---- computed ----
  const activeModels = computed(() => models.value.filter(m => m.is_active !== false))
  const modelsByProvider = computed(() => {
    const map = new Map<string, Model[]>()
    for (const m of activeModels.value) {
      const key = m.owned_by ?? 'other'
      if (!map.has(key)) map.set(key, [])
      map.get(key)!.push(m)
    }
    return map
  })
  const defaultModel = computed(() => activeModels.value[0] ?? null)

  // ---- actions ----
  function setModels(list: Model[]) {
    models.value = list
  }

  function setBaseModels(list: Model[]) {
    baseModels.value = list
  }

  function getModelById(id: string): Model | undefined {
    return models.value.find(m => m.id === id)
  }

  function addModel(model: Model) {
    models.value.push(model)
  }

  function updateModel(id: string, updates: Partial<Model>) {
    const idx = models.value.findIndex(m => m.id === id)
    if (idx !== -1) {
      Object.assign(models.value[idx], updates)
    }
  }

  function removeModel(id: string) {
    models.value = models.value.filter(m => m.id !== id)
  }

  return {
    models,
    baseModels,
    isLoading,
    activeModels,
    modelsByProvider,
    defaultModel,
    setModels,
    setBaseModels,
    getModelById,
    addModel,
    updateModel,
    removeModel,
  }
})
```

---

## 4. `src/stores/ui.ts` — UI 全局状态

```ts
import { defineStore } from 'pinia'
import { ref, watch, computed } from 'vue'

export type Theme = 'system' | 'dark' | 'light' | 'oled-dark'

export const useUiStore = defineStore('ui', () => {
  // ---- state ----
  const sidebarOpen = ref(true)
  const sidebarCollapsed = ref(false)
  const theme = ref<Theme>((localStorage.getItem('theme') as Theme) || 'system')
  const locale = ref(localStorage.getItem('locale') || 'zh-CN')
  const globalToast = ref<{ message: string, type: 'success' | 'error' | 'info' } | null>(null)

  // ---- computed ----
  const isSidebarVisible = computed(() => sidebarOpen.value)
  const isDarkMode = computed(() => {
    if (theme.value === 'system') {
      return window.matchMedia('(prefers-color-scheme: dark)').matches
    }
    return theme.value === 'dark' || theme.value === 'oled-dark'
  })

  // ---- actions ----
  function toggleSidebar() {
    sidebarOpen.value = !sidebarOpen.value
  }

  function setTheme(t: Theme) {
    theme.value = t
    localStorage.setItem('theme', t)
    applyTheme(t)
  }

  function setLocale(loc: string) {
    locale.value = loc
    localStorage.setItem('locale', loc)
  }

  function applyTheme(t: Theme) {
    const root = document.documentElement
    root.classList.remove('dark', 'light', 'oled-dark')
    if (t === 'system') {
      const prefersDark = window.matchMedia('(prefers-color-scheme: dark)').matches
      root.classList.add(prefersDark ? 'dark' : 'light')
    } else if (t === 'oled-dark') {
      root.classList.add('dark')
      root.style.setProperty('--color-gray-800', '#101010')
      root.style.setProperty('--color-gray-900', '#000000')
    } else {
      root.classList.add(t)
    }
  }

  function showToast(message: string, type: 'success' | 'error' | 'info' = 'info') {
    globalToast.value = { message, type }
    setTimeout(() => { globalToast.value = null }, 3000)
  }

  // 监听系统主题变化
  function watchSystemTheme() {
    window.matchMedia('(prefers-color-scheme: dark)').addEventListener('change', () => {
      if (theme.value === 'system') applyTheme('system')
    })
  }

  return {
    sidebarOpen,
    sidebarCollapsed,
    theme,
    locale,
    globalToast,
    isSidebarVisible,
    isDarkMode,
    toggleSidebar,
    setTheme,
    setLocale,
    applyTheme,
    showToast,
    watchSystemTheme,
  }
})
```

---

## 5. `src/stores/socket.ts` — WebSocket 状态

> 第一批实现可为空壳，保留接口供后续扩展。

```ts
import { defineStore } from 'pinia'
import { ref } from 'vue'
import { io, Socket } from 'socket.io-client'

export const useSocketStore = defineStore('socket', () => {
  const socket = ref<Socket | null>(null)
  const isConnected = ref(false)
  const sessionId = ref('')

  function connect(token: string) {
    // 第一批不实现，仅保留结构
    // 后续：socket.value = io(SOCKET_URL, { auth: { token } })
  }

  function disconnect() {
    socket.value?.disconnect()
    socket.value = null
    isConnected.value = false
  }

  return {
    socket,
    isConnected,
    sessionId,
    connect,
    disconnect,
  }
})
```
