<script setup lang="ts">
import { getFileContentUrl } from '@/api/client'
import type { ChatCompressionEvent, ChatContextStatus, ChatFile, FlatMessage, Model } from '@/types'
import { applyPromptCommandSelection, getPromptCommandQuery, normalizePromptCommand, resolvePromptCommand } from '@/utils/promptCommands'
import { computed, nextTick, onMounted, ref, watch } from 'vue'
import FileUpload from '@/components/common/FileUpload.vue'
import { usePromptLibrary } from '@/composables/usePromptLibrary'
import { useBrandingStore } from '@/stores/branding'
import ModelSelector from './ModelSelector.vue'

const model = defineModel<Model | null>('model', {
  default: null,
})

const webSearchEnabled = defineModel<boolean>('webSearchEnabled', {
  default: false,
})

const props = defineProps<{
  isGenerating: boolean
  attachmentCount?: number
  files?: ChatFile[]
  isUploadingFiles?: boolean
  contextMessages?: FlatMessage[]
  systemPrompt?: string
  backendContextStatus?: ChatContextStatus | null
  compressionState?: ChatCompressionEvent | null
  isContextStatusLoading?: boolean
}>()

const emit = defineEmits<{
  send: [content: string, promptCommand?: string]
  stop: []
  upload: [files: File[]]
  uploadError: [message: string]
  removeFile: [fileId: string]
}>()

const { activePrompts, isLoading: isPromptLoading, loadPrompts } = usePromptLibrary()
const brandingStore = useBrandingStore()

const textareaRef = ref<HTMLTextAreaElement | null>(null)
const inputText = ref('')
const highlightedPromptIndex = ref(0)
const selectedPromptCommand = ref('')
const isAttachmentListExpanded = ref(false)
const previewImage = ref<ChatFile | null>(null)
const previewSourceIndex = ref(0)
const previewLoadFailed = ref(false)
const messagePlaceholder = computed(() => `Message ${brandingStore.appName}, or type / for Prompts`)

function estimateTextTokens(text: string) {
  if (!text) {
    return 0
  }

  const cjkChars = text.match(/[\u3400-\u9fff\uf900-\ufaff]/g)?.length ?? 0
  const nonCjkText = text.replace(/[\u3400-\u9fff\uf900-\ufaff]/g, '')
  const asciiTokens = Math.ceil(nonCjkText.length / 4)
  return Math.max(1, cjkChars + asciiTokens)
}

function estimateMessageTokens(role: string, content: string) {
  return estimateTextTokens(role) + estimateTextTokens(content) + 8
}

function numericValue(value: unknown) {
  if (typeof value === 'number' && Number.isFinite(value)) {
    return value
  }

  if (typeof value === 'string' && value.trim()) {
    const parsed = Number(value)
    return Number.isFinite(parsed) ? parsed : null
  }

  return null
}

function resolveModelContextWindow(selectedModel: Model | null) {
  const candidates = [
    selectedModel?.params?.context_window,
    selectedModel?.params?.max_context_tokens,
    selectedModel?.params?.num_ctx,
    selectedModel?.params?.contextLength,
    selectedModel?.params?.context_length,
    selectedModel?.meta?.context_window,
    selectedModel?.meta?.context_length,
    selectedModel?.info?.meta?.context_window,
    selectedModel?.info?.meta?.context_length,
  ]

  for (const candidate of candidates) {
    const value = numericValue(candidate)
    if (value && value > 0) {
      return Math.round(value)
    }
  }

  return 128000
}

function formatTokenCount(value: number) {
  if (value >= 1000) {
    const formatted = value >= 100000
      ? Math.round(value / 1000)
      : Number((value / 1000).toFixed(1))
    return `${formatted}k`
  }

  return String(value)
}

const hasBackendContextStatus = computed(() => Boolean(props.backendContextStatus))

const contextTokenStats = computed(() => {
  if (props.backendContextStatus) {
    const usedTokens = props.backendContextStatus.used_tokens
    const totalTokens = props.backendContextStatus.budget_tokens
    const usedPercent = Math.min(100, Math.max(0, props.backendContextStatus.used_percent))
    return {
      usedTokens,
      totalTokens,
      usedPercent,
      remainingPercent: Math.max(0, 100 - usedPercent),
      source: 'backend' as const,
      compressed: props.backendContextStatus.compressed,
      droppedMessages: props.backendContextStatus.dropped_messages,
      hasSummary: props.backendContextStatus.has_summary,
    }
  }

  if (!props.contextMessages?.length && !props.systemPrompt?.trim() && !inputText.value.trim()) {
    return {
      usedTokens: 0,
      totalTokens: resolveModelContextWindow(model.value),
      usedPercent: 0,
      remainingPercent: 100,
      source: 'empty' as const,
      compressed: false,
      droppedMessages: 0,
      hasSummary: false,
    }
  }

  let usedTokens = 0

  if (props.systemPrompt?.trim()) {
    usedTokens += estimateMessageTokens('system', props.systemPrompt)
  }

  for (const message of props.contextMessages ?? []) {
    if (message.role === 'tool') {
      continue
    }
    usedTokens += estimateMessageTokens(message.role, message.content)
  }

  if (inputText.value.trim()) {
    usedTokens += estimateMessageTokens('user', inputText.value.trim())
  }

  const totalTokens = resolveModelContextWindow(model.value)
  const usedPercent = Math.min(100, Math.round((usedTokens / totalTokens) * 100))
  const remainingPercent = Math.max(0, 100 - usedPercent)

  return {
    usedTokens,
    totalTokens,
    usedPercent,
    remainingPercent,
    source: 'estimate' as const,
    compressed: false,
    droppedMessages: 0,
    hasSummary: false,
  }
})

const tokenGaugeStyle = computed(() => ({
  background: `conic-gradient(${contextTokenStats.value.usedPercent >= 90 ? '#ef4444' : contextTokenStats.value.usedPercent >= 75 ? '#f59e0b' : '#111827'} ${contextTokenStats.value.usedPercent * 3.6}deg, #e5e7eb 0deg)`,
}))

const tokenGaugeTextClass = computed(() => {
  if (contextTokenStats.value.usedPercent >= 90) {
    return 'text-red-600 dark:text-red-300'
  }
  if (contextTokenStats.value.usedPercent >= 75) {
    return 'text-amber-600 dark:text-amber-300'
  }
  return 'text-gray-700 dark:text-gray-200'
})

const promptQuery = computed(() => getPromptCommandQuery(inputText.value))
const visiblePromptCommands = computed(() => {
  const query = promptQuery.value
  if (query === null) {
    return []
  }

  return activePrompts.value
    .filter((prompt) => normalizePromptCommand(prompt.command).includes(query))
    .slice(0, 12)
})

const isPromptPaletteVisible = computed(() => promptQuery.value !== null && visiblePromptCommands.value.length > 0)
const promptCommandMatch = computed(() => {
  if (!selectedPromptCommand.value) {
    return null
  }

  const prompt = activePrompts.value.find((item) => normalizePromptCommand(item.command) === selectedPromptCommand.value)
  if (!prompt) {
    return null
  }

  return resolvePromptCommand(inputText.value, [prompt])
})

const attachedFiles = computed(() => props.files ?? [])
const hasAttachments = computed(() => attachedFiles.value.length > 0)
const hasMultipleAttachments = computed(() => attachedFiles.value.length > 1)
const attachmentSummary = computed(() => {
  if (props.isUploadingFiles) {
    return '正在上传文件...'
  }
  if (attachedFiles.value.length === 1) {
    return `已上传文件：${attachedFiles.value[0]?.filename ?? '未命名文件'}`
  }
  if (attachedFiles.value.length > 1) {
    return `已上传 ${attachedFiles.value.length} 个文件`
  }
  return ''
})
const visibleAttachmentFiles = computed(() => {
  if (!hasMultipleAttachments.value || isAttachmentListExpanded.value) {
    return attachedFiles.value
  }
  return []
})

function isImageFile(file: ChatFile) {
  return file.content_type?.toLowerCase().startsWith('image/')
}

function filePreviewUrl(file: ChatFile) {
  return getFileContentUrl(file.id)
}

const previewSources = computed(() => {
  if (!previewImage.value) {
    return []
  }

  const localUrl = filePreviewUrl(previewImage.value)
  const sources = [localUrl]
  if (previewImage.value.url && previewImage.value.url !== localUrl) {
    sources.push(previewImage.value.url)
  }
  return sources
})

const previewImageSrc = computed(() => previewSources.value[previewSourceIndex.value] ?? '')

function openImagePreview(file: ChatFile) {
  previewImage.value = file
  previewSourceIndex.value = 0
  previewLoadFailed.value = false
}

function closeImagePreview() {
  previewImage.value = null
  previewSourceIndex.value = 0
  previewLoadFailed.value = false
}

function handlePreviewImageError() {
  if (previewSourceIndex.value < previewSources.value.length - 1) {
    previewSourceIndex.value += 1
    return
  }
  previewLoadFailed.value = true
}

function toggleAttachmentList() {
  if (!hasMultipleAttachments.value) {
    return
  }
  isAttachmentListExpanded.value = !isAttachmentListExpanded.value
}
const matchedCommandSegment = computed(() => {
  if (!promptCommandMatch.value) {
    return ''
  }

  return `/${promptCommandMatch.value.command}`
})
const matchedPromptRemainder = computed(() => {
  const normalized = inputText.value.replace(/^\s+/, '')
  if (!matchedCommandSegment.value || !normalized.toLowerCase().startsWith(matchedCommandSegment.value.toLowerCase())) {
    return ''
  }

  return normalized.slice(matchedCommandSegment.value.length)
})

function resizeTextarea() {
  const element = textareaRef.value
  if (!element) {
    return
  }

  element.style.height = 'auto'
  const maxHeight = 24 * 6 + 16
  element.style.height = `${Math.min(element.scrollHeight, maxHeight)}px`
}

function focusTextarea() {
  nextTick(() => textareaRef.value?.focus())
}

function clearInput() {
  inputText.value = ''
  highlightedPromptIndex.value = 0
  selectedPromptCommand.value = ''
  nextTick(() => {
    resizeTextarea()
    focusTextarea()
  })
}

function handleSend() {
  const content = inputText.value.trim()
  if (!content || props.isGenerating || !model.value) {
    return
  }

  emit('send', content, promptCommandMatch.value?.command)
  clearInput()
}

function applyPromptSelection(index: number) {
  const prompt = visiblePromptCommands.value[index]
  if (!prompt) {
    return
  }

  const command = normalizePromptCommand(prompt.command)
  inputText.value = applyPromptCommandSelection(prompt)
  selectedPromptCommand.value = command
  highlightedPromptIndex.value = 0
  nextTick(() => {
    resizeTextarea()
    focusTextarea()
  })
}

function promptPreview(content: string) {
  return content.replace(/\s+/g, ' ').trim()
}

function handleKeydown(event: KeyboardEvent) {
  if (isPromptPaletteVisible.value) {
    if (event.key === 'ArrowDown') {
      event.preventDefault()
      highlightedPromptIndex.value = (highlightedPromptIndex.value + 1) % visiblePromptCommands.value.length
      return
    }

    if (event.key === 'ArrowUp') {
      event.preventDefault()
      highlightedPromptIndex.value = (highlightedPromptIndex.value - 1 + visiblePromptCommands.value.length) % visiblePromptCommands.value.length
      return
    }

    if (event.key === 'Tab') {
      event.preventDefault()
      applyPromptSelection(highlightedPromptIndex.value)
      return
    }

    if (event.key === 'Enter' && !event.shiftKey) {
      event.preventDefault()
      applyPromptSelection(highlightedPromptIndex.value)
      return
    }

    if (event.key === 'Escape') {
      event.preventDefault()
      highlightedPromptIndex.value = 0
      return
    }
  }

  if (event.key !== 'Enter' || event.shiftKey) {
    return
  }

  event.preventDefault()
  handleSend()
}

watch(inputText, () => {
  if (selectedPromptCommand.value) {
    const normalizedInput = inputText.value.replace(/^\s+/, '').toLowerCase()
    const selectedPrefix = `/${selectedPromptCommand.value}`
    const isStillSelectedCommand = normalizedInput === selectedPrefix || normalizedInput.startsWith(`${selectedPrefix} `)
    if (!isStillSelectedCommand) {
      selectedPromptCommand.value = ''
    }
  }

  resizeTextarea()
})

watch(visiblePromptCommands, (nextPrompts) => {
  if (!nextPrompts.length) {
    highlightedPromptIndex.value = 0
    return
  }

  highlightedPromptIndex.value = Math.min(highlightedPromptIndex.value, nextPrompts.length - 1)
})

watch(() => attachedFiles.value.length, (length) => {
  if (length <= 1) {
    isAttachmentListExpanded.value = false
  }
})

watch(promptQuery, (query) => {
  if (query !== null) {
    void loadPrompts()
    return
  }

  highlightedPromptIndex.value = 0
})

onMounted(() => {
  void loadPrompts()
  resizeTextarea()
})
</script>

<template>
  <div class="bg-white/90 px-3 pb-4 pt-2 backdrop-blur dark:bg-gray-950/90 sm:px-5">
    <div class="mx-auto w-full max-w-[56rem] 2xl:max-w-[60rem]">
      <div class="rounded-[2rem] border border-gray-200 bg-white px-2 py-2 shadow-[0_12px_40px_rgba(15,23,42,0.08)] dark:border-gray-800 dark:bg-gray-950">
        <div
          v-if="isUploadingFiles || hasAttachments"
          class="relative px-2 pb-1 pt-0.5"
        >
          <div class="rounded-2xl border border-gray-200 bg-gray-50/80 dark:border-gray-800 dark:bg-gray-900/70">
            <div
              role="button"
              tabindex="0"
              class="flex h-9 w-full items-center justify-between gap-3 px-2.5 text-left"
              :class="hasMultipleAttachments ? 'cursor-pointer hover:bg-white/70 dark:hover:bg-gray-950/40' : 'cursor-default'"
              @click="toggleAttachmentList"
              @keydown.enter.prevent="toggleAttachmentList"
              @keydown.space.prevent="toggleAttachmentList"
            >
              <span class="flex min-w-0 items-center gap-2">
                <span class="grid h-6 w-6 shrink-0 place-items-center rounded-lg bg-white text-gray-600 ring-1 ring-gray-200 dark:bg-gray-950 dark:text-gray-300 dark:ring-gray-800">
                  <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" class="h-4 w-4">
                    <path stroke-linecap="round" stroke-linejoin="round" d="M7 3.75h6.25L17 7.5v12.75H7V3.75Z" />
                    <path stroke-linecap="round" stroke-linejoin="round" d="M13 3.75V8h4" />
                  </svg>
                </span>
                <span class="truncate text-xs font-medium text-gray-700 dark:text-gray-200">{{ attachmentSummary }}</span>
              </span>
              <span class="inline-flex shrink-0 items-center gap-1">
                <button
                  v-if="!hasMultipleAttachments && attachedFiles[0] && isImageFile(attachedFiles[0])"
                  type="button"
                  class="rounded-full px-2 py-0.5 text-xs font-medium text-blue-600 transition hover:bg-blue-50 dark:text-blue-300 dark:hover:bg-blue-950/45"
                  @click.stop="openImagePreview(attachedFiles[0])"
                >
                  预览
                </button>
                <button
                  v-if="!hasMultipleAttachments && attachedFiles[0]"
                  type="button"
                  class="grid h-6 w-6 place-items-center rounded-full text-gray-400 transition hover:bg-red-50 hover:text-red-600 dark:hover:bg-red-950/45 dark:hover:text-red-300"
                  :disabled="isUploadingFiles"
                  aria-label="Remove attachment"
                  @click.stop="emit('removeFile', attachedFiles[0].id)"
                >
                  <svg viewBox="0 0 20 20" fill="currentColor" class="h-4 w-4">
                    <path fill-rule="evenodd" d="M5.22 5.22a.75.75 0 0 1 1.06 0L10 8.94l3.72-3.72a.75.75 0 1 1 1.06 1.06L11.06 10l3.72 3.72a.75.75 0 1 1-1.06 1.06L10 11.06l-3.72 3.72a.75.75 0 1 1-1.06-1.06L8.94 10 5.22 6.28a.75.75 0 0 1 0-1.06Z" clip-rule="evenodd" />
                  </svg>
                </button>
                <span
                  v-if="hasMultipleAttachments"
                  class="inline-flex items-center gap-1 text-xs text-gray-500 dark:text-gray-400"
                >
                  {{ isAttachmentListExpanded ? '收起' : '展开' }}
                  <svg
                    viewBox="0 0 20 20"
                    fill="currentColor"
                    class="h-4 w-4 transition"
                    :class="isAttachmentListExpanded ? 'rotate-180' : ''"
                  >
                    <path fill-rule="evenodd" d="M5.23 7.21a.75.75 0 0 1 1.06.02L10 11.168l3.71-3.938a.75.75 0 1 1 1.08 1.04l-4.25 4.5a.75.75 0 0 1-1.08 0l-4.25-4.5a.75.75 0 0 1 .02-1.06Z" clip-rule="evenodd" />
                  </svg>
                </span>
              </span>
            </div>

            <div
              v-if="hasMultipleAttachments && visibleAttachmentFiles.length"
              class="absolute inset-x-2 bottom-full z-30 mb-2 max-h-52 overflow-y-auto rounded-2xl border border-gray-200 bg-white p-2 shadow-[0_18px_48px_rgba(15,23,42,0.16)] dark:border-gray-800 dark:bg-gray-950"
            >
              <div class="grid gap-1">
                <div
                  v-for="file in visibleAttachmentFiles"
                  :key="file.id"
                  class="flex h-9 items-center gap-2 rounded-xl px-2 transition hover:bg-gray-50 dark:hover:bg-gray-900"
                  :title="file.filename"
                >
                  <span
                    class="grid h-6 w-6 shrink-0 place-items-center rounded-lg"
                    :class="isImageFile(file) ? 'bg-blue-50 text-blue-600 dark:bg-blue-950/40 dark:text-blue-300' : 'bg-gray-100 text-gray-500 dark:bg-gray-800 dark:text-gray-300'"
                  >
                    <svg v-if="isImageFile(file)" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" class="h-4 w-4">
                      <path stroke-linecap="round" stroke-linejoin="round" d="M4.75 6.75A2 2 0 0 1 6.75 4.75h10.5a2 2 0 0 1 2 2v10.5a2 2 0 0 1-2 2H6.75a2 2 0 0 1-2-2V6.75Z" />
                      <path stroke-linecap="round" stroke-linejoin="round" d="m5.25 16 4.25-4.25 3.25 3.25 1.5-1.5L19 18.25" />
                      <path stroke-linecap="round" stroke-linejoin="round" d="M15.5 8.75h.01" />
                    </svg>
                    <svg v-else viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" class="h-4 w-4">
                      <path stroke-linecap="round" stroke-linejoin="round" d="M7 3.75h6.25L17 7.5v12.75H7V3.75Z" />
                      <path stroke-linecap="round" stroke-linejoin="round" d="M13 3.75V8h4" />
                    </svg>
                  </span>
                  <span class="min-w-0 flex-1 truncate text-xs font-medium text-gray-700 dark:text-gray-200">{{ file.filename }}</span>
                  <button
                    v-if="isImageFile(file)"
                    type="button"
                    class="shrink-0 rounded-full px-2 py-0.5 text-xs font-medium text-blue-600 transition hover:bg-blue-50 dark:text-blue-300 dark:hover:bg-blue-950/45"
                    @click="openImagePreview(file)"
                  >
                    预览
                  </button>
                  <button
                    type="button"
                    class="grid h-6 w-6 shrink-0 place-items-center rounded-full text-gray-400 transition hover:bg-red-50 hover:text-red-600 dark:hover:bg-red-950/45 dark:hover:text-red-300"
                    :disabled="isUploadingFiles"
                    aria-label="Remove attachment"
                    @click="emit('removeFile', file.id)"
                  >
                    <svg viewBox="0 0 20 20" fill="currentColor" class="h-4 w-4">
                      <path fill-rule="evenodd" d="M5.22 5.22a.75.75 0 0 1 1.06 0L10 8.94l3.72-3.72a.75.75 0 1 1 1.06 1.06L11.06 10l3.72 3.72a.75.75 0 1 1-1.06 1.06L10 11.06l-3.72 3.72a.75.75 0 1 1-1.06-1.06L8.94 10 5.22 6.28a.75.75 0 0 1 0-1.06Z" clip-rule="evenodd" />
                    </svg>
                  </button>
                </div>
              </div>
            </div>
          </div>
        </div>

        <div
          v-if="props.compressionState?.status === 'compressing'"
          class="mx-3 mb-2 rounded-2xl border border-amber-200 bg-amber-50 px-4 py-3 text-sm text-amber-800 dark:border-amber-900/70 dark:bg-amber-950/35 dark:text-amber-200"
        >
          <div class="flex items-start gap-2">
            <svg viewBox="0 0 20 20" fill="currentColor" class="mt-0.5 h-4 w-4 shrink-0 animate-pulse">
              <path d="M10 2a1 1 0 0 1 1 1v1.071a6.002 6.002 0 0 1 4.243 10.243.75.75 0 1 1-1.06-1.06A4.5 4.5 0 1 0 5.5 10a.75.75 0 0 1-1.5 0A6 6 0 0 1 9 4.071V3a1 1 0 0 1 1-1Z" />
            </svg>
            <div>
              <div class="font-medium">Compressing context</div>
              <div class="mt-0.5 text-xs text-amber-700/80 dark:text-amber-200/75">
                Older messages are being summarized. Estimated dropped messages: {{ props.compressionState.dropped_messages }}.
              </div>
            </div>
          </div>
        </div>

        <div
          v-if="contextTokenStats.compressed"
          class="mx-3 mb-2 rounded-2xl border border-blue-200 bg-blue-50 px-4 py-3 text-sm text-blue-800 dark:border-blue-900/70 dark:bg-blue-950/35 dark:text-blue-200"
        >
          <div class="flex items-start gap-2">
            <svg viewBox="0 0 20 20" fill="currentColor" class="mt-0.5 h-4 w-4 shrink-0">
              <path d="M10 2.25a.75.75 0 0 1 .688.452l1.57 3.62 3.936.37a.75.75 0 0 1 .416 1.304l-2.966 2.606.864 3.858a.75.75 0 0 1-1.105.802L10 13.24l-3.403 2.022a.75.75 0 0 1-1.105-.802l.864-3.858L3.39 7.996a.75.75 0 0 1 .416-1.304l3.936-.37 1.57-3.62A.75.75 0 0 1 10 2.25Z" />
            </svg>
            <div>
              <div class="font-medium">Context compressed</div>
              <div class="mt-0.5 text-xs text-blue-700/80 dark:text-blue-200/75">
                The backend compacted older history. Window usage is {{ contextTokenStats.usedPercent }}% after compression.
              </div>
            </div>
          </div>
        </div>

        <div class="relative px-2 pt-1">
          <div
            v-if="isPromptPaletteVisible"
            class="absolute inset-x-0 bottom-full z-20 mb-3 overflow-hidden rounded-[1.7rem] border border-gray-200 bg-white shadow-[0_18px_50px_rgba(15,23,42,0.14)] dark:border-gray-800 dark:bg-gray-950"
          >
            <div class="flex items-center justify-between px-5 pb-2 pt-4 text-[13px] font-medium text-gray-500 dark:text-gray-400">
              <span>Prompt commands</span>
              <span class="text-xs text-gray-400 dark:text-gray-500">{{ isPromptLoading ? 'Loading...' : `${visiblePromptCommands.length}` }}</span>
            </div>
            <div class="max-h-[19rem] overflow-y-auto px-3 pb-3">
              <button
                v-for="(prompt, index) in visiblePromptCommands"
                :key="prompt.id"
                type="button"
                class="grid min-h-11 w-full cursor-pointer grid-cols-[1.4rem_minmax(0,1fr)_auto] items-center gap-3 rounded-xl px-3 py-2 text-left transition"
                :class="index === highlightedPromptIndex
                  ? 'bg-gray-100 text-gray-950 dark:bg-gray-900 dark:text-gray-50'
                  : 'text-gray-600 hover:bg-gray-50 hover:text-gray-950 dark:text-gray-300 dark:hover:bg-gray-900/70 dark:hover:text-white'"
                @mousedown.prevent="applyPromptSelection(index)"
              >
                <span class="flex h-6 w-6 items-center justify-center rounded-md text-gray-500 dark:text-gray-400">
                  <svg viewBox="0 0 20 20" fill="none" stroke="currentColor" stroke-width="1.7" class="h-4 w-4">
                    <path stroke-linecap="round" stroke-linejoin="round" d="M4 6h12M4 10h8M4 14h5" />
                  </svg>
                </span>
                <div class="min-w-0 overflow-hidden">
                  <div class="flex min-w-0 items-baseline gap-2">
                    <span class="shrink-0 text-[15px] font-medium text-gray-800 dark:text-gray-100">/{{ normalizePromptCommand(prompt.command) }}</span>
                    <span class="truncate text-[15px] text-gray-500 dark:text-gray-400">{{ prompt.name }}</span>
                    <span class="truncate text-[15px] text-gray-400 dark:text-gray-500">{{ promptPreview(prompt.content) }}</span>
                  </div>
                </div>
                <span class="shrink-0 text-xs text-gray-400 dark:text-gray-500">Prompt</span>
              </button>
            </div>
          </div>

          <div
            v-if="promptCommandMatch"
            class="pointer-events-none absolute inset-x-5 top-3 z-10 overflow-hidden whitespace-pre-wrap break-words text-[15px] leading-7"
          >
            <span class="font-medium text-blue-600 dark:text-blue-300">{{ matchedCommandSegment }}</span>
            <span v-if="matchedPromptRemainder" class="text-gray-900 dark:text-gray-100">{{ matchedPromptRemainder }}</span>
          </div>

          <textarea
            ref="textareaRef"
            v-model="inputText"
            rows="1"
            class="max-h-40 min-h-14 w-full resize-none border-0 bg-transparent px-3 py-2 text-[15px] leading-7 outline-none placeholder:text-gray-500 dark:text-gray-100 dark:placeholder:text-gray-400"
            :class="promptCommandMatch
              ? 'relative z-20 text-transparent caret-gray-900 selection:bg-blue-200 dark:caret-gray-100 dark:selection:bg-blue-900/60'
              : ''"
            :placeholder="messagePlaceholder"
            @keydown="handleKeydown"
          ></textarea>
        </div>

        <div
          v-if="inputText.trim().startsWith('/') && !isPromptPaletteVisible && !promptCommandMatch"
          class="mx-3 mb-1 mt-2 rounded-2xl border border-dashed border-blue-200 bg-blue-50/70 px-4 py-3 text-xs text-blue-700 dark:border-blue-900/60 dark:bg-blue-950/20 dark:text-blue-200/80"
        >
          <span v-if="isPromptLoading">Loading saved prompts...</span>
          <span v-else>Unknown prompt command. Open Workspace / Prompts to create or enable one.</span>
        </div>

        <div class="flex items-end justify-between gap-3 px-2 pb-1 pt-2">
          <div class="flex min-w-0 flex-1 items-center gap-2">
            <FileUpload
              compact
              multiple
              :disabled="isGenerating || isUploadingFiles"
              @upload="emit('upload', $event)"
              @error="emit('uploadError', $event)"
            />
            <div class="h-4 w-px bg-gray-200 dark:bg-gray-800"></div>
            <button
              type="button"
              class="inline-flex h-9 shrink-0 cursor-pointer items-center gap-1.5 rounded-full border px-2.5 text-xs font-medium transition disabled:cursor-not-allowed disabled:opacity-60"
              :class="webSearchEnabled
                ? 'border-blue-200 bg-blue-50 text-blue-700 shadow-sm hover:border-blue-300 dark:border-blue-900/70 dark:bg-blue-950/45 dark:text-blue-200 dark:hover:border-blue-800'
                : 'border-gray-200 bg-white text-gray-500 hover:border-gray-300 hover:text-gray-800 dark:border-gray-800 dark:bg-gray-950 dark:text-gray-400 dark:hover:border-gray-700 dark:hover:text-gray-100'"
              :aria-pressed="webSearchEnabled"
              :aria-label="webSearchEnabled ? 'Disable web search' : 'Enable web search'"
              :title="webSearchEnabled ? '联网搜索已开启' : '开启后本轮可使用联网搜索'"
              :disabled="isGenerating"
              @click="webSearchEnabled = !webSearchEnabled"
            >
              <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" class="h-4 w-4">
                <path stroke-linecap="round" stroke-linejoin="round" d="M12 3.75a8.25 8.25 0 1 0 0 16.5 8.25 8.25 0 0 0 0-16.5Z" />
                <path stroke-linecap="round" stroke-linejoin="round" d="M3.75 12h16.5M12 3.75c2.1 2.24 3.15 4.99 3.15 8.25S14.1 18.01 12 20.25C9.9 18.01 8.85 15.26 8.85 12S9.9 5.99 12 3.75Z" />
              </svg>
              <span class="hidden sm:inline">联网搜索</span>
              <span
                class="h-1.5 w-1.5 rounded-full"
                :class="webSearchEnabled ? 'bg-blue-600 dark:bg-blue-300' : 'bg-gray-300 dark:bg-gray-700'"
              ></span>
            </button>
            <div class="h-4 w-px bg-gray-200 dark:bg-gray-800"></div>
            <div class="min-w-0">
              <ModelSelector v-model="model" compact />
            </div>
          </div>

          <div class="flex shrink-0 items-center gap-2">
            <span class="hidden text-xs text-gray-400 md:inline">Enter to send, Shift + Enter for newline</span>

            <div class="group relative">
              <button
                type="button"
                class="inline-flex h-9 items-center gap-2 rounded-full border border-gray-200 bg-white px-2.5 text-xs font-medium shadow-sm transition hover:border-gray-300 dark:border-gray-800 dark:bg-gray-950 dark:hover:border-gray-700"
                :class="tokenGaugeTextClass"
                aria-label="View token usage"
              >
                <span class="grid h-4 w-4 place-items-center rounded-full" :style="tokenGaugeStyle">
                  <span class="h-2.5 w-2.5 rounded-full bg-white dark:bg-gray-950"></span>
                </span>
                <span>{{ hasBackendContextStatus ? `${contextTokenStats.usedPercent}%` : props.isContextStatusLoading ? '...' : '--' }}</span>
              </button>

              <div
                class="pointer-events-none absolute bottom-full right-0 z-20 mb-3 hidden w-64 rounded-2xl border border-gray-200 bg-white px-4 py-3 text-sm text-gray-800 shadow-xl shadow-gray-900/10 group-hover:block dark:border-gray-800 dark:bg-gray-950 dark:text-gray-100"
              >
                <div class="mb-2 text-sm font-medium text-gray-500 dark:text-gray-400">Context window</div>
                <div v-if="hasBackendContextStatus" class="text-lg font-medium">
                  {{ contextTokenStats.usedPercent }}% used, {{ contextTokenStats.remainingPercent }}% left
                </div>
                <div v-else-if="props.isContextStatusLoading" class="text-lg font-medium">
                  Syncing backend context status...
                </div>
                <div v-else class="text-lg font-medium">
                  Backend context status unavailable
                </div>
                <div v-if="!hasBackendContextStatus && !props.isContextStatusLoading && contextTokenStats.source === 'estimate'" class="mt-1 text-base">
                  Frontend estimate: {{ formatTokenCount(contextTokenStats.usedTokens) }} / {{ formatTokenCount(contextTokenStats.totalTokens) }}
                </div>
                <div v-if="hasBackendContextStatus" class="mt-1 text-base">
                  {{ formatTokenCount(contextTokenStats.usedTokens) }} of {{ formatTokenCount(contextTokenStats.totalTokens) }} tokens
                </div>
                <div class="mt-2 text-xs text-gray-400 dark:text-gray-500">
                  <template v-if="contextTokenStats.source === 'backend'">
                    Backend reported the actual context budget.
                  </template>
                  <template v-else-if="props.isContextStatusLoading">
                    Waiting for the backend status payload.
                  </template>
                  <template v-else-if="contextTokenStats.source === 'empty'">
                    No message content has been added to this turn yet.
                  </template>
                  <template v-else>
                    The current value is a frontend estimate based on visible branch messages and the draft input.
                  </template>
                </div>
              </div>
            </div>

            <button
              v-if="isGenerating"
              type="button"
              class="inline-flex h-10 w-10 items-center justify-center rounded-full bg-gray-900 text-white hover:bg-gray-800 dark:bg-white dark:text-gray-900 dark:hover:bg-gray-100"
              @click="emit('stop')"
            >
              <svg viewBox="0 0 24 24" fill="currentColor" class="h-5 w-5">
                <path fill-rule="evenodd" clip-rule="evenodd" d="M2.25 12c0-5.385 4.365-9.75 9.75-9.75s9.75 4.365 9.75 9.75-4.365 9.75-9.75 9.75S2.25 17.385 2.25 12Zm6-2.438c0-.724.588-1.312 1.313-1.312h4.874c.725 0 1.313.588 1.313 1.313v4.874c0 .725-.588 1.313-1.313 1.313H9.564a1.312 1.312 0 0 1-1.313-1.313V9.564Z" />
              </svg>
            </button>

            <button
              v-else
              type="button"
              class="inline-flex h-10 w-10 items-center justify-center rounded-full transition disabled:cursor-not-allowed disabled:bg-gray-200 disabled:text-white dark:disabled:bg-gray-700"
              :class="!inputText.trim() || !model
                ? 'bg-gray-200 text-white dark:bg-gray-700'
                : 'bg-gray-900 text-white hover:bg-gray-800 dark:bg-white dark:text-gray-900 dark:hover:bg-gray-100'"
              :disabled="!inputText.trim() || !model"
              @click="handleSend"
            >
              <svg viewBox="0 0 16 16" fill="currentColor" class="h-5 w-5">
                <path fill-rule="evenodd" clip-rule="evenodd" d="M8 14a.75.75 0 0 1-.75-.75V4.56L4.03 7.78a.75.75 0 0 1-1.06-1.06l4.5-4.5a.75.75 0 0 1 1.06 0l4.5 4.5a.75.75 0 0 1-1.06 1.06L8.75 4.56v8.69A.75.75 0 0 1 8 14Z" />
              </svg>
            </button>
          </div>
        </div>
      </div>

      <div class="px-2 pt-2 text-center text-[11px] text-gray-400 dark:text-gray-500 md:hidden">
        Enter to send, Shift + Enter for newline
      </div>
    </div>
  </div>

  <Teleport to="body">
    <div
      v-if="previewImage"
      class="fixed inset-0 z-50 grid place-items-center bg-gray-950/70 px-4 py-6 backdrop-blur-sm"
      @click.self="closeImagePreview"
    >
      <div class="max-h-[88vh] w-full max-w-4xl overflow-hidden rounded-[1.7rem] border border-white/10 bg-white shadow-2xl dark:bg-gray-950">
        <div class="flex items-center justify-between gap-3 border-b border-gray-200 px-4 py-3 dark:border-gray-800">
          <div class="min-w-0">
            <div class="truncate text-sm font-medium text-gray-900 dark:text-gray-100">{{ previewImage.filename }}</div>
            <div class="text-xs text-gray-500 dark:text-gray-400">图片预览</div>
          </div>
          <button
            type="button"
            class="grid h-9 w-9 shrink-0 place-items-center rounded-full text-gray-500 transition hover:bg-gray-100 hover:text-gray-900 dark:text-gray-300 dark:hover:bg-gray-900 dark:hover:text-white"
            aria-label="Close preview"
            @click="closeImagePreview"
          >
            <svg viewBox="0 0 20 20" fill="currentColor" class="h-5 w-5">
              <path fill-rule="evenodd" d="M5.22 5.22a.75.75 0 0 1 1.06 0L10 8.94l3.72-3.72a.75.75 0 1 1 1.06 1.06L11.06 10l3.72 3.72a.75.75 0 1 1-1.06 1.06L10 11.06l-3.72 3.72a.75.75 0 1 1-1.06-1.06L8.94 10 5.22 6.28a.75.75 0 0 1 0-1.06Z" clip-rule="evenodd" />
            </svg>
          </button>
        </div>
        <div class="grid max-h-[76vh] place-items-center overflow-auto bg-gray-100 p-3 dark:bg-gray-900">
          <img
            v-if="previewImageSrc && !previewLoadFailed"
            :src="previewImageSrc"
            :alt="previewImage.filename"
            class="max-h-[72vh] max-w-full rounded-xl object-contain shadow-lg"
            @error="handlePreviewImageError"
          />
          <div
            v-else
            class="flex min-h-60 w-full max-w-md flex-col items-center justify-center rounded-2xl border border-dashed border-gray-300 bg-white px-6 py-8 text-center dark:border-gray-700 dark:bg-gray-950"
          >
            <div class="grid h-12 w-12 place-items-center rounded-2xl bg-gray-100 text-gray-500 dark:bg-gray-900 dark:text-gray-300">
              <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" class="h-6 w-6">
                <path stroke-linecap="round" stroke-linejoin="round" d="M4.75 6.75A2 2 0 0 1 6.75 4.75h10.5a2 2 0 0 1 2 2v10.5a2 2 0 0 1-2 2H6.75a2 2 0 0 1-2-2V6.75Z" />
                <path stroke-linecap="round" stroke-linejoin="round" d="m5.25 16 4.25-4.25 3.25 3.25 1.5-1.5L19 18.25" />
              </svg>
            </div>
            <div class="mt-4 text-sm font-medium text-gray-900 dark:text-gray-100">Preview unavailable</div>
            <div class="mt-1 text-xs leading-5 text-gray-500 dark:text-gray-400">
              The file uploaded successfully, but the browser could not render the image preview.
            </div>
            <a
              v-if="previewImageSrc"
              :href="previewImageSrc"
              target="_blank"
              rel="noreferrer"
              class="mt-4 rounded-full bg-gray-900 px-4 py-2 text-xs font-medium text-white transition hover:bg-gray-800 dark:bg-white dark:text-gray-900 dark:hover:bg-gray-100"
            >
              Open image
            </a>
          </div>
        </div>
      </div>
    </div>
  </Teleport>
</template>
