<script setup lang="ts">
import ChatNavbar from '@/components/chat/ChatNavbar.vue'
import ChatPlaceholder from '@/components/chat/ChatPlaceholder.vue'
import MessageInput from '@/components/chat/MessageInput.vue'
import MessageList from '@/components/chat/MessageList.vue'
import { useChat } from '@/composables/useChat'
import { useAuthGateStore } from '@/stores/authGate'
import { useAuthStore } from '@/stores/auth'
import { peekPendingInitialMessage, takePendingInitialMessage } from '@/utils/pendingInitialMessage'
import { onBeforeUnmount, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { toast } from 'vue-sonner'

const props = defineProps<{
  chatId: string
}>()

const authStore = useAuthStore()
const authGate = useAuthGateStore()
const { t } = useI18n()

const {
  flatMessages,
  currentChat,
  selectedModel,
  isLoading,
  isGenerating,
  isUploadingFiles,
  isLoadingMoreMessages,
  hasMoreMessages,
  loadError,
  streamError,
  contextStatus,
  compressionState,
  isRetrievingKnowledge,
  isContextStatusLoading,
  selectedKnowledgeIds,
  webSearchEnabled,
  loadChat,
  loadMoreMessages,
  sendMessage,
  stopGeneration,
  switchBranch,
  deleteMessage,
  editMessage,
  regenerateMessage,
  uploadFiles,
  removeFile,
  updateKnowledgeIds,
  saveChatSnapshot,
} = useChat()

const consumedInitialMessages = new Set<string>()
const isBootstrappingInitialMessage = ref(Boolean(peekPendingInitialMessage(props.chatId)?.trim()))

function syncBootstrappingState(chatId: string) {
  isBootstrappingInitialMessage.value = Boolean(peekPendingInitialMessage(chatId)?.trim())
}

async function handleLoad(chatId: string) {
  try {
    syncBootstrappingState(chatId)

    if (!authStore.isAuthenticated) {
      const signedIn = await authGate.requestSignIn({
        title: t('auth.modal.title'),
        description: t('auth.modal.description'),
      })
      if (!signedIn) {
        isBootstrappingInitialMessage.value = false
        return
      }
    }

    await loadChat(chatId)

    if (!consumedInitialMessages.has(chatId)) {
      const pendingInitialMessage = takePendingInitialMessage(chatId)
      if (pendingInitialMessage?.trim()) {
        consumedInitialMessages.add(chatId)
        const sendPromise = sendMessage(pendingInitialMessage)
        isBootstrappingInitialMessage.value = false
        void sendPromise.catch(() => {
          toast.error('消息发送失败')
        })
        return
      }
    }

    isBootstrappingInitialMessage.value = false
  } catch {
    isBootstrappingInitialMessage.value = false
    // rendered by loadError
  }
}

async function handleSend(content: string, promptCommand?: string) {
  try {
    if (!authStore.isAuthenticated) {
      const signedIn = await authGate.requestSignIn({
        title: t('auth.modal.title'),
        description: t('auth.modal.description'),
      })
      if (!signedIn) {
        return
      }
    }

    await sendMessage(content, promptCommand)
  } catch {
    toast.error('消息发送失败')
  }
}

async function handleUpload(files: File[]) {
  try {
    if (!authStore.isAuthenticated) {
      const signedIn = await authGate.requestSignIn({
        title: t('auth.modal.title'),
        description: t('auth.modal.description'),
      })
      if (!signedIn) {
        return
      }
    }

    const count = await uploadFiles(files)
    toast.success(`已添加 ${count} 个附件`)
  } catch {
    toast.error('文件上传失败')
  }
}

function handleUploadError(message: string) {
  toast.error(message)
}

async function handleRemoveFile(fileId: string) {
  try {
    await removeFile(fileId)
    toast.success('附件已移除')
  } catch {
    toast.error('移除附件失败')
  }
}

watch(
  () => props.chatId,
  (chatId) => {
    syncBootstrappingState(chatId)
    void handleLoad(chatId)
  },
  { immediate: true }
)

onBeforeUnmount(() => {
  void stopGeneration()
  void saveChatSnapshot()
})
</script>

<template>
  <div class="flex h-full min-h-[calc(100vh-56px)] flex-col bg-white dark:bg-gray-900">
    <ChatPlaceholder
      v-if="isLoading || isBootstrappingInitialMessage"
      variant="loading"
      title="正在加载会话"
      :description="isBootstrappingInitialMessage ? '正在创建会话并注入首条消息。' : '正在恢复消息历史和当前分支。'"
    />

    <ChatPlaceholder
      v-else-if="loadError"
      variant="error"
      title="会话加载失败"
      :description="loadError"
    />

    <div v-else class="relative flex min-h-0 flex-1 flex-col">
      <ChatNavbar
        v-model:model="selectedModel"
        v-model:knowledge-ids="selectedKnowledgeIds"
        :chat-id="currentChat?.id ?? chatId"
        @update:knowledge-ids="updateKnowledgeIds"
      />

      <div class="pointer-events-none absolute inset-x-0 top-0 h-24 bg-gradient-to-b from-white/90 via-white/55 via-40% to-transparent dark:from-gray-900/90 dark:via-gray-900/55 dark:to-transparent"></div>

      <MessageList
        :messages="flatMessages"
        :is-generating="isGenerating"
        :is-retrieving-knowledge="isRetrievingKnowledge"
        :history="currentChat?.history"
        :has-more-messages="hasMoreMessages"
        :is-loading-more-messages="isLoadingMoreMessages"
        @load-more="loadMoreMessages"
        @regenerate="regenerateMessage"
        @edit="editMessage"
        @delete="deleteMessage"
        @branch="switchBranch"
      />

      <div v-if="streamError" class="border-t border-red-200 bg-red-50 px-6 py-3 text-sm text-red-600 dark:border-red-900/60 dark:bg-red-950/30 dark:text-red-300">
        {{ streamError }}
      </div>

      <MessageInput
        v-model:model="selectedModel"
        v-model:webSearchEnabled="webSearchEnabled"
        :is-generating="isGenerating"
        :attachment-count="currentChat?.files.length ?? 0"
        :files="currentChat?.files ?? []"
        :is-uploading-files="isUploadingFiles"
        :context-messages="flatMessages"
        :system-prompt="currentChat?.system ?? ''"
        :backend-context-status="contextStatus"
        :compression-state="compressionState"
        :is-context-status-loading="isContextStatusLoading"
        @send="handleSend"
        @stop="stopGeneration"
        @upload="handleUpload"
        @upload-error="handleUploadError"
        @remove-file="handleRemoveFile"
      />
    </div>
  </div>
</template>
