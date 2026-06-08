<script setup lang="ts">
import type { ChatHistory, FlatMessage } from '@/types'
import { nextTick, onMounted, ref, watch } from 'vue'
import MessageBubble from './MessageBubble.vue'

const props = defineProps<{
  messages: FlatMessage[]
  isGenerating: boolean
  isRetrievingKnowledge?: boolean
  history?: ChatHistory | null
  hasMoreMessages?: boolean
  isLoadingMoreMessages?: boolean
}>()

const emit = defineEmits<{
  loadMore: []
  regenerate: [messageId: string]
  edit: [messageId: string, content: string]
  delete: [messageId: string]
  branch: [parentMessageId: string, childId: string]
}>()

const scrollContainer = ref<HTMLDivElement | null>(null)
const autoScrollEnabled = ref(true)
let previousScrollHeight = 0
let loadMoreRequested = false
let scrollRestorePending = false

function isNearBottom() {
  const element = scrollContainer.value
  if (!element) {
    return true
  }

  return element.scrollHeight - element.scrollTop - element.clientHeight < 96
}

function handleScroll() {
  autoScrollEnabled.value = isNearBottom()
  const element = scrollContainer.value
  if (element && element.scrollTop < 80 && props.hasMoreMessages && !props.isLoadingMoreMessages && !loadMoreRequested) {
    previousScrollHeight = element.scrollHeight
    loadMoreRequested = true
    scrollRestorePending = true
    emit('loadMore')
  }
}

function restoreScrollAfterPrepend() {
  if (!scrollRestorePending || previousScrollHeight <= 0) {
    return false
  }

  scrollRestorePending = false
  nextTick(() => {
    const element = scrollContainer.value
    if (!element) {
      previousScrollHeight = 0
      return
    }
    element.scrollTop += element.scrollHeight - previousScrollHeight
    previousScrollHeight = 0
  })
  return true
}

function scrollToBottom(force = false) {
  if (!force && !autoScrollEnabled.value) {
    return
  }

  nextTick(() => {
    const element = scrollContainer.value
    if (!element) {
      return
    }

    element.scrollTop = element.scrollHeight
  })
}

function getSiblingIds(message: FlatMessage) {
  const history = props.history
  if (!history) {
    return [message.id]
  }

  if (message.parentId) {
    return history.messages[message.parentId]?.childrenIds ?? [message.id]
  }

  return Object.values(history.messages)
    .filter((item) => item.parentId === null)
    .map((item) => item.id)
}

function getBranchMeta(message: FlatMessage) {
  const siblingIds = getSiblingIds(message)
  const currentIndex = Math.max(siblingIds.indexOf(message.id), 0)

  return {
    siblingIds,
    branchIndex: siblingIds.length > 1 ? currentIndex + 1 : undefined,
    branchCount: siblingIds.length > 1 ? siblingIds.length : undefined,
  }
}

function navigateBranch(message: FlatMessage, direction: -1 | 1) {
  const { siblingIds } = getBranchMeta(message)
  if (siblingIds.length <= 1) {
    return
  }

  const currentIndex = Math.max(siblingIds.indexOf(message.id), 0)
  const targetIndex = Math.min(Math.max(currentIndex + direction, 0), siblingIds.length - 1)
  const targetId = siblingIds[targetIndex]

  if (!targetId || targetId === message.id) {
    return
  }

  emit('branch', message.parentId ?? '__root__', targetId)
}

watch(
  () => props.messages.length,
  () => {
    if (restoreScrollAfterPrepend()) {
      return
    }
    scrollToBottom()
  }
)

watch(
  () => props.isLoadingMoreMessages,
  (isLoading) => {
    if (isLoading) {
      return
    }

    loadMoreRequested = false
    if (!scrollRestorePending) {
      return
    }

    nextTick(() => {
      scrollRestorePending = false
      previousScrollHeight = 0
    })
  }
)

watch(
  () => props.messages.at(-1)?.content,
  () => {
    if (props.isGenerating) {
      scrollToBottom()
    }
  }
)

watch(
  () => props.isGenerating,
  (isGenerating) => {
    if (isGenerating) {
      scrollToBottom()
    }
  }
)

onMounted(() => {
  scrollToBottom(true)
})
</script>

<template>
  <div
    id="messages-container"
    ref="scrollContainer"
    class="flex-1 overflow-y-auto px-4 pb-20 pt-2 sm:px-6 lg:px-8"
    @scroll="handleScroll"
  >
    <div v-if="!messages.length" class="flex min-h-full items-center justify-center">
      <div class="text-center">
        <p class="text-lg font-medium text-gray-700 dark:text-gray-200">How can I help you today?</p>
        <p class="mt-2 text-sm text-gray-500 dark:text-gray-400">选择模型后发送第一条消息。</p>
      </div>
    </div>

    <div v-else class="mx-auto flex w-full max-w-[56rem] translate-x-0 flex-col gap-8 md:translate-x-3 xl:translate-x-5 2xl:max-w-[60rem]">
      <div class="flex justify-center">
        <button
          v-if="hasMoreMessages"
          type="button"
          class="rounded-full border border-gray-200 bg-white px-4 py-2 text-xs font-medium text-gray-500 shadow-sm transition hover:border-gray-300 hover:text-gray-800 disabled:cursor-wait disabled:opacity-60 dark:border-gray-800 dark:bg-gray-950 dark:text-gray-400 dark:hover:text-gray-100"
          :disabled="isLoadingMoreMessages"
          @click="() => {
            previousScrollHeight = scrollContainer?.scrollHeight ?? 0
            loadMoreRequested = true
            scrollRestorePending = true
            emit('loadMore')
          }"
        >
          {{ isLoadingMoreMessages ? '正在加载更早消息...' : '加载更早消息' }}
        </button>
      </div>

      <div v-for="message in messages" :key="message.id">
        <MessageBubble
          :message="message"
          :branch-index="getBranchMeta(message).branchIndex"
          :branch-count="getBranchMeta(message).branchCount"
          :show-knowledge-retrieval="Boolean(
            isRetrievingKnowledge
              && message.role === 'assistant'
              && !message.done
              && !message.content.trim()
              && message.id === messages.at(-1)?.id
          )"
          @regenerate="emit('regenerate', message.id)"
          @edit="(content) => emit('edit', message.id, content)"
          @delete="emit('delete', message.id)"
          @previous-branch="navigateBranch(message, -1)"
          @next-branch="navigateBranch(message, 1)"
        />
      </div>

      <div class="pb-6"></div>
    </div>
  </div>
</template>
