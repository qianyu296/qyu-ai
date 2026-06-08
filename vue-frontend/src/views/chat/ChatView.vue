<script setup lang="ts">
import ChatContainer from '@/components/chat/ChatContainer.vue'

defineProps<{
  chatId: string
}>()
</script>

<template>
  <ChatContainer :chat-id="chatId" />
</template>
