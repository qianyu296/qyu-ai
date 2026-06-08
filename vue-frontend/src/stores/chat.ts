import type { Chat, ChatFolder, ChatListItem, MessageNode } from '@/types'
import { defineStore } from 'pinia'
import { computed, ref } from 'vue'

export const useChatStore = defineStore('chat', () => {
  const chatList = ref<ChatListItem[]>([])
  const currentChat = ref<Chat | null>(null)
  const folderList = ref<ChatFolder[]>([])
  const isLoadingList = ref(false)
  const isLoadingChat = ref(false)
  const isLoadingMoreChats = ref(false)
  const hasMoreChats = ref(true)
  const currentPage = ref(1)
  const streamingMessageIds = ref<Set<string>>(new Set())

  const pinnedChats = computed(() => chatList.value.filter((chat) => chat.pinned))
  const unpinnedChats = computed(() => chatList.value.filter((chat) => !chat.pinned))
  const archivedChats = computed(() => chatList.value.filter((chat) => chat.archived))

  const chatsByFolder = computed(() => {
    const map = new Map<string | null, ChatListItem[]>()

    for (const chat of chatList.value) {
      const key = chat.folder_id ?? null
      if (!map.has(key)) {
        map.set(key, [])
      }
      map.get(key)?.push(chat)
    }

    return map
  })

  function setChatList(list: ChatListItem[]) {
    chatList.value = list
  }

  function appendChatList(list: ChatListItem[]) {
    const ids = new Set(chatList.value.map((chat) => chat.id))
    for (const chat of list) {
      if (!ids.has(chat.id)) {
        chatList.value.push(chat)
      }
    }
  }

  function prependChatList(list: ChatListItem[]) {
    const ids = new Set(chatList.value.map((chat) => chat.id))
    for (const chat of [...list].reverse()) {
      if (!ids.has(chat.id)) {
        chatList.value.unshift(chat)
      }
    }
  }

  function setCurrentChat(chat: Chat | null) {
    currentChat.value = chat
  }

  function addMessageToCurrentChat(message: MessageNode) {
    if (!currentChat.value) {
      return
    }

    currentChat.value.history.messages[message.id] = message
  }

  function updateMessageInCurrentChat(messageId: string, updates: Partial<MessageNode>) {
    if (!currentChat.value) {
      return
    }

    const message = currentChat.value.history.messages[messageId]
    if (message) {
      Object.assign(message, updates)
    }
  }

  function appendMessageContent(messageId: string, contentChunk: string) {
    if (!currentChat.value) {
      return
    }

    const message = currentChat.value.history.messages[messageId]
    if (message) {
      message.content += contentChunk
    }
  }

  function setStreaming(messageId: string, active: boolean) {
    if (active) {
      streamingMessageIds.value.add(messageId)
    } else {
      streamingMessageIds.value.delete(messageId)
    }
  }

  function isStreaming(messageId: string) {
    return streamingMessageIds.value.has(messageId)
  }

  function updateChatInList(chatId: string, updates: Partial<ChatListItem>) {
    const index = chatList.value.findIndex((chat) => chat.id === chatId)
    if (index !== -1) {
      Object.assign(chatList.value[index], updates)
    }
  }

  function removeChatFromList(chatId: string) {
    chatList.value = chatList.value.filter((chat) => chat.id !== chatId)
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

