import type { Socket } from 'socket.io-client'
import { defineStore } from 'pinia'
import { ref } from 'vue'

export const useSocketStore = defineStore('socket', () => {
  const socket = ref<Socket | null>(null)
  const isConnected = ref(false)
  const sessionId = ref('')

  function connect(_token: string) {
    // 第一批不实现，仅保留结构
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

