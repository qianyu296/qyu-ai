<script setup lang="ts">
import { getFileContentUrl } from '@/api/client'
import ImageCanvasViewer from '@/components/common/ImageCanvasViewer.vue'
import MarkdownRenderer from '@/components/common/MarkdownRenderer.vue'
import UserAvatar from '@/components/common/UserAvatar.vue'
import { useAuthStore } from '@/stores/auth'
import { useBrandingStore } from '@/stores/branding'
import { useModelStore } from '@/stores/model'
import type { ChatFile, FlatMessage, KnowledgeContextEvent, KnowledgeContextSource, McpImageGenerationEvent } from '@/types'
import { computed, nextTick, ref } from 'vue'
import { toast } from 'vue-sonner'

const props = defineProps<{
  message: FlatMessage
  branchIndex?: number
  branchCount?: number
  showKnowledgeRetrieval?: boolean
}>()

const emit = defineEmits<{
  regenerate: []
  edit: [content: string]
  delete: []
  previousBranch: []
  nextBranch: []
}>()

const authStore = useAuthStore()
const brandingStore = useBrandingStore()
const modelStore = useModelStore()
const sourcesOpen = ref(false)
const canvasImage = ref<{ src: string, alt?: string } | null>(null)
const isEditing = ref(false)
const editDraft = ref('')
const editTextarea = ref<HTMLTextAreaElement | null>(null)
const failedAttachmentImageIds = ref<Set<string>>(new Set())

interface ImageRefCandidate {
  url: string
  score: number
}

type McpGenerationMediaType = 'image' | 'audio' | 'video' | 'content'
type McpRenderableMediaType = 'image' | 'audio' | 'video'

const assistantAvatar = computed(() => {
  const modelProfileImageUrl = props.message.modelItem?.meta?.profile_image_url
  if (modelProfileImageUrl) {
    return modelProfileImageUrl
  }

  if (props.message.model) {
    return modelStore.getModelById(props.message.model)?.meta?.profile_image_url ?? brandingStore.defaultModelAvatarDisplayUrl
  }

  return brandingStore.defaultModelAvatarDisplayUrl
})

const assistantName = computed(() => {
  return props.message.modelName ?? props.message.modelItem?.name ?? 'AI'
})

const userName = computed(() => {
  return authStore.user?.name ?? 'You'
})

const userAvatar = computed(() => {
  return authStore.user?.profile_image_url ?? null
})

const editBoxStyle = computed(() => {
  return {
    width: 'min(32rem, calc(100vw - 4.5rem))',
    maxWidth: '100%',
  }
})

const hasBranchControls = computed(() => {
  return (props.branchCount ?? 0) > 1
})

const knowledgeContext = computed(() => {
  const value = props.message.info?.knowledge_context
  if (!value || typeof value !== 'object') {
    return null
  }
  return value as KnowledgeContextEvent
})

const knowledgeSources = computed(() => {
  return knowledgeContext.value?.status === 'hit' ? knowledgeContext.value.items ?? [] : []
})

const hasKnowledgeSources = computed(() => knowledgeSources.value.length > 0)
const mcpImageGeneration = computed(() => {
  const value = props.message.info?.mcp_image_generation
  if (!value || typeof value !== 'object') {
    return null
  }
  return value as McpImageGenerationEvent
})
const mcpToolCall = computed(() => {
  const value = props.message.info?.mcp_tool_call
  if (!value || typeof value !== 'object') {
    return null
  }
  return value as { status?: string; message?: string; toolName?: string; result?: unknown; completed?: boolean; failed?: boolean; error_message?: string }
})
const mcpGenerationMediaType = computed<McpGenerationMediaType>(() => {
  const state = mcpImageGeneration.value
  const mediaType = String(state?.media_type || state?.mediaType || state?.category || 'image').toLowerCase()
  return ['image', 'audio', 'video'].includes(mediaType) ? mediaType as McpGenerationMediaType : 'content'
})
const mcpGenerationLabel = computed(() => {
  const labels: Record<McpGenerationMediaType, string> = {
    image: '图片',
    audio: '音频',
    video: '视频',
    content: '内容',
  }
  return labels[mcpGenerationMediaType.value]
})
const allMcpImageRefs = computed(() => {
  if (mcpGenerationMediaType.value !== 'image') {
    return []
  }
  const candidates: ImageRefCandidate[] = []
  collectImageRefs(mcpImageGeneration.value?.result, candidates)
  return candidates
    .sort((left, right) => left.score - right.score)
    .map((candidate) => candidate.url)
    .filter((url, index, urls) => urls.indexOf(url) === index)
})
const mcpImageRefs = computed(() => {
  return allMcpImageRefs.value
})
const allMcpMediaRefs = computed(() => {
  const mediaType = mcpGenerationMediaType.value
  if (mediaType === 'image') {
    return allMcpImageRefs.value
  }
  if (mediaType !== 'audio' && mediaType !== 'video') {
    return []
  }

  const candidates: ImageRefCandidate[] = []
  collectMediaRefs(mcpImageGeneration.value?.result, mediaType, candidates)
  return candidates
    .sort((left, right) => left.score - right.score)
    .map((candidate) => candidate.url)
    .filter((url, index, urls) => urls.indexOf(url) === index)
})
const mcpMediaRefs = computed(() => {
  return allMcpMediaRefs.value.slice(0, 1)
})
const displayContent = computed(() => {
  return removeDuplicateMcpImages(props.message.content, allMcpImageRefs.value)
})
const showMcpImageCard = computed(() => {
  return props.message.role === 'assistant' && mcpImageGeneration.value !== null
})
const showMcpToolCard = computed(() => {
  return props.message.role === 'assistant' && mcpToolCall.value !== null && !showMcpImageCard.value
})
const isMcpToolRunning = computed(() => {
  return mcpToolCall.value?.status === 'running'
})
const isMcpImageGenerating = computed(() => {
  return mcpImageGeneration.value?.status === 'generating'
})
const isMcpImagePending = computed(() => {
  return mcpImageGeneration.value?.status === 'pending' || mcpImageGeneration.value?.taskPending === true
})
const isMcpImageFailed = computed(() => {
  const state = mcpImageGeneration.value
  return state?.failed === true
    || state?.status === 'error'
    || state?.status === 'timeout'
    || state?.status === 'unavailable'
    || state?.timed_out === true
    || state?.timedOut === true
})
const hasMcpImageResult = computed(() => mcpImageRefs.value.length > 0)
const hasMultipleMcpImageResults = computed(() => mcpImageRefs.value.length > 1)
const hasMcpMediaResult = computed(() => mcpMediaRefs.value.length > 0)
const mcpGenerationTaskIds = computed(() => {
  const state = mcpImageGeneration.value
  const explicitIds = normalizeTaskIds(state?.task_ids ?? state?.taskIds)
  if (explicitIds.length) {
    return explicitIds
  }
  const fallbackIds: string[] = []
  collectTaskIds(state?.result, fallbackIds)
  return fallbackIds
})
const mcpImageStageText = computed(() => {
  if (isMcpImageFailed.value) {
    return mcpImageGeneration.value?.error_message || mcpImageGeneration.value?.message || `${mcpGenerationLabel.value}处理失败，请重新发送`
  }
  if (mcpImageGeneration.value?.status === 'done' || mcpImageGeneration.value?.completed === true) {
    return mcpImageGeneration.value?.message || `${mcpGenerationLabel.value}生成完成`
  }
  const promptGroups: Record<string, string[]> = {
    image: [
      '图片正在生成中...',
      '正在生成图片的路上...',
      '正在铺开画面细节...',
      '正在整理视觉层次...',
      '正在等待图像结果...',
      '马上就能看到图片了...',
    ],
    audio: [
      '音频正在生成中...',
      '正在合成声音细节...',
      '正在整理音频片段...',
      '正在等待音频结果...',
      '马上就能听到音频了...',
    ],
    video: [
      '视频正在生成中...',
      '正在生成视频画面...',
      '正在整理镜头节奏...',
      '正在等待视频结果...',
      '马上就能看到视频了...',
    ],
    content: [
      '内容正在生成中...',
      '正在处理生成任务...',
      '正在等待生成结果...',
    ],
  }
  const prompts = promptGroups[mcpGenerationMediaType.value] ?? promptGroups.content
  const pollCount = mcpImageGeneration.value?.pollCount ?? mcpImageGeneration.value?.poll_count ?? 0
  return prompts[Math.abs(Number(pollCount) || 0) % prompts.length]
})
const showThinkingIndicator = computed(() => {
  return props.message.role === 'assistant'
    && !props.message.done
    && !props.message.error
    && !props.message.content.trim()
    && !props.showKnowledgeRetrieval
    && !showMcpImageCard.value
    && !showMcpToolCard.value
})

function formatChunkRange(source: KnowledgeContextSource) {
  const start = source.chunk_start
  const end = source.chunk_end
  if (start == null) {
    return 'chunk -'
  }
  return end != null && end !== start ? `chunk ${start}-${end}` : `chunk ${start}`
}

function formatScore(score: number | null) {
  if (typeof score !== 'number' || !Number.isFinite(score)) {
    return '-'
  }
  return score.toFixed(3)
}

function isImageFile(file: ChatFile) {
  const contentType = file.content_type?.toLowerCase() ?? ''
  if (contentType.startsWith('image/')) {
    return true
  }
  return /\.(png|jpe?g|gif|webp|bmp|svg|avif)([?#].*)?$/i.test(file.filename)
}

function getAttachmentImageUrl(file: ChatFile) {
  return file.url || getFileContentUrl(file.id)
}

function isAttachmentImageVisible(file: ChatFile) {
  return isImageFile(file) && !failedAttachmentImageIds.value.has(file.id)
}

function handleAttachmentImageError(file: ChatFile) {
  failedAttachmentImageIds.value = new Set([...failedAttachmentImageIds.value, file.id])
}

function openAttachmentImage(file: ChatFile) {
  openImageCanvas(getAttachmentImageUrl(file), file.filename)
}

function collectImageRefs(value: unknown, refs: ImageRefCandidate[], path: string[] = []) {
  if (!value || refs.length >= 8) {
    return
  }

  if (typeof value === 'string') {
    const trimmed = value.trim()
    if (trimmed.startsWith('http://') || trimmed.startsWith('https://') || trimmed.startsWith('data:image/')) {
      refs.push({ url: trimmed, score: scoreImageRef(trimmed, path) })
    }
    return
  }

  if (Array.isArray(value)) {
    for (const [index, item] of value.entries()) {
      collectImageRefs(item, refs, [...path, String(index)])
    }
    return
  }

  if (typeof value !== 'object') {
    return
  }

  const record = value as Record<string, unknown>
  if (record.type === 'image' && typeof record.data === 'string') {
    const mimeType = typeof record.mimeType === 'string' ? record.mimeType : 'image/png'
    const imageRef = record.data.startsWith('data:image/') ? record.data : `data:${mimeType};base64,${record.data}`
    refs.push({ url: imageRef, score: scoreImageRef(imageRef, path) })
    return
  }

  for (const [key, item] of Object.entries(record)) {
    collectImageRefs(item, refs, [...path, key])
  }
}

function scoreImageRef(url: string, path: string[]) {
  const text = `${path.join(' ')} ${url}`.toLowerCase()
  let score = 10
  if (text.includes('thumbnail') || text.includes('thumb') || text.includes('preview') || text.includes('small') || text.includes('mini')) {
    score += 20
  }
  if (text.includes('original') || text.includes('full') || text.includes('large') || text.includes('image_url') || text.includes('url')) {
    score -= 5
  }
  if (url.startsWith('data:image/')) {
    score -= 2
  }
  return score
}

function collectMediaRefs(value: unknown, mediaType: McpRenderableMediaType, refs: ImageRefCandidate[], path: string[] = []) {
  if (!value || refs.length >= 8) {
    return
  }

  if (typeof value === 'string') {
    const trimmed = value.trim()
    if (isMediaRef(trimmed, mediaType)) {
      refs.push({ url: trimmed, score: scoreMediaRef(trimmed, mediaType, path) })
    }
    return
  }

  if (Array.isArray(value)) {
    for (const [index, item] of value.entries()) {
      collectMediaRefs(item, mediaType, refs, [...path, String(index)])
    }
    return
  }

  if (typeof value !== 'object') {
    return
  }

  const record = value as Record<string, unknown>
  if (record.type === mediaType && typeof record.data === 'string') {
    const defaultMimeType = mediaType === 'video' ? 'video/mp4' : mediaType === 'audio' ? 'audio/mpeg' : 'image/png'
    const mimeType = typeof record.mimeType === 'string' ? record.mimeType : defaultMimeType
    const dataRef = record.data.startsWith(`data:${mediaType}/`) ? record.data : `data:${mimeType};base64,${record.data}`
    refs.push({ url: dataRef, score: scoreMediaRef(dataRef, mediaType, path) })
    return
  }

  for (const [key, item] of Object.entries(record)) {
    collectMediaRefs(item, mediaType, refs, [...path, key])
  }
}

function isMediaRef(url: string, mediaType: McpRenderableMediaType) {
  if (mediaType === 'image') {
    return url.startsWith('http://') || url.startsWith('https://') || url.startsWith('data:image/')
  }
  if (url.startsWith(`data:${mediaType}/`)) {
    return true
  }
  if (!url.startsWith('http://') && !url.startsWith('https://')) {
    return false
  }
  const cleanUrl = url.split(/[?#]/, 1)[0].toLowerCase()
  const extensions = mediaType === 'video'
    ? ['.mp4', '.webm', '.mov', '.m4v', '.avi', '.mkv']
    : ['.mp3', '.wav', '.m4a', '.aac', '.ogg', '.flac']
  return extensions.some((extension) => cleanUrl.endsWith(extension))
}

function scoreMediaRef(url: string, mediaType: McpRenderableMediaType, path: string[]) {
  const text = `${path.join(' ')} ${url}`.toLowerCase()
  let score = 10
  if (text.includes('thumbnail') || text.includes('thumb') || text.includes('preview') || text.includes('cover')) {
    score += mediaType === 'image' ? 20 : 8
  }
  if (text.includes(`${mediaType}_url`) || text.includes(`${mediaType}url`) || text.includes('output') || text.includes('result') || text.includes('url')) {
    score -= 6
  }
  if (url.startsWith(`data:${mediaType}/`)) {
    score -= 2
  }
  return score
}

function normalizeTaskIds(value: unknown) {
  if (!Array.isArray(value)) {
    return []
  }
  return value
    .map((item) => String(item ?? '').trim())
    .filter((item, index, items) => item.length > 0 && items.indexOf(item) === index)
    .slice(0, 4)
}

function collectTaskIds(value: unknown, ids: string[]) {
  if (!value || ids.length >= 4) {
    return
  }
  if (Array.isArray(value)) {
    for (const item of value) {
      collectTaskIds(item, ids)
    }
    return
  }
  if (typeof value !== 'object') {
    return
  }

  const record = value as Record<string, unknown>
  for (const key of ['task_id', 'taskId', 'job_id', 'jobId', 'id']) {
    const taskId = record[key]
    if ((typeof taskId === 'string' || typeof taskId === 'number') && !ids.includes(String(taskId))) {
      ids.push(String(taskId))
    }
  }
  for (const item of Object.values(record)) {
    collectTaskIds(item, ids)
  }
}

function removeDuplicateMcpImages(content: string, imageRefs: string[]) {
  if (!imageRefs.length || !content.trim()) {
    return content
  }

  const refs = new Set(imageRefs)
  return content
    .replace(/!\[[^\]]*]\(([^)\s]+)(?:\s+"[^"]*")?\)/g, (fullMatch, imageRef: string) => {
      return refs.has(imageRef.trim()) ? '' : fullMatch
    })
    .replace(/\n{3,}/g, '\n\n')
    .trim()
}

function normalizeTimestamp(timestamp: number) {
  return timestamp > 1_000_000_000_000 ? timestamp : timestamp * 1000
}

const timestampText = computed(() => {
  if (!props.message.timestamp) {
    return ''
  }

  return new Date(normalizeTimestamp(props.message.timestamp)).toLocaleString()
})

async function handleCopy() {
  try {
    await navigator.clipboard.writeText(props.message.content)
    toast.success('已复制消息')
  } catch {
    toast.error('复制失败')
  }
}

function resizeEditTextarea() {
  const textarea = editTextarea.value
  if (!textarea) {
    return
  }

  textarea.style.height = 'auto'
  textarea.style.height = `${Math.min(Math.max(textarea.scrollHeight, 54), 240)}px`
}

function beginInlineEdit() {
  editDraft.value = props.message.content
  isEditing.value = true
  nextTick(() => {
    editTextarea.value?.focus()
    editTextarea.value?.setSelectionRange(editDraft.value.length, editDraft.value.length)
    resizeEditTextarea()
  })
}

function cancelInlineEdit() {
  isEditing.value = false
  editDraft.value = ''
}

function submitInlineEdit() {
  const nextContent = editDraft.value.trim()
  if (!nextContent) {
    toast.error('消息内容不能为空')
    return
  }

  isEditing.value = false
  emit('edit', nextContent)
}

function handleEditKeydown(event: KeyboardEvent) {
  if (event.key === 'Escape') {
    event.preventDefault()
    cancelInlineEdit()
    return
  }

  if (event.key === 'Enter' && (event.metaKey || event.ctrlKey)) {
    event.preventDefault()
    submitInlineEdit()
  }
}

function openImageCanvas(src: string, alt?: string) {
  canvasImage.value = { src, alt }
}

function closeImageCanvas() {
  canvasImage.value = null
}
</script>

<template>
  <div v-if="message.role === 'user'" class="group flex w-full justify-end pl-10 sm:pl-16 lg:pl-20">
    <div class="max-w-[88%] sm:max-w-[78%] lg:max-w-[74%]">
      <div class="mb-1 flex justify-end pr-2 text-[11px] text-gray-400 opacity-0 transition group-hover:opacity-100">
        {{ timestampText }}
      </div>

      <div class="flex justify-end">
        <div
          class="text-[15px] leading-7 text-gray-900 dark:text-gray-100"
          :class="isEditing
            ? 'rounded-[1.3rem] border border-gray-200 bg-white px-3.5 pb-3 pt-3 shadow-[0_10px_24px_rgba(15,23,42,0.08)] ring-1 ring-gray-200/70 dark:border-gray-700 dark:bg-gray-900 dark:ring-gray-700/80'
            : 'rounded-[1.6rem] bg-[#f4f4f4] px-4 py-2.5 shadow-sm ring-1 ring-gray-200/70 dark:bg-gray-800/90 dark:ring-gray-700/80'"
          :style="isEditing ? editBoxStyle : undefined"
        >
          <div
            v-if="message.files?.length"
            class="mb-2 flex flex-wrap justify-end gap-2 text-xs text-gray-500 dark:text-gray-400"
          >
            <button
              v-for="file in message.files.filter(isAttachmentImageVisible)"
              :key="`image-${file.id}`"
              type="button"
              class="attachment-thumb attachment-thumb--user"
              :title="file.filename"
              @click="openAttachmentImage(file)"
            >
              <img
                :src="getAttachmentImageUrl(file)"
                :alt="file.filename"
                class="attachment-thumb__image"
                loading="lazy"
                @error="handleAttachmentImageError(file)"
              />
            </button>
            <span
              v-for="file in message.files.filter((item) => !isAttachmentImageVisible(item))"
              :key="`file-${file.id}`"
              class="rounded-full bg-white px-3 py-1 ring-1 ring-gray-200 dark:bg-gray-900 dark:ring-gray-700"
            >
              {{ file.filename }}
            </span>
          </div>
          <div v-if="isEditing" class="space-y-2.5">
            <textarea
              ref="editTextarea"
              v-model="editDraft"
              class="block min-h-[5.5rem] w-full resize-none rounded-[1rem] border-0 bg-gray-50 px-3 py-2.5 text-[15px] leading-7 text-gray-900 outline-none ring-1 ring-inset ring-gray-200 transition focus:bg-white focus:ring-2 focus:ring-gray-900/10 dark:bg-gray-950/80 dark:text-gray-100 dark:ring-gray-700 dark:focus:bg-gray-950 dark:focus:ring-white/10"
              placeholder="修改这条消息..."
              @input="resizeEditTextarea"
              @keydown="handleEditKeydown"
            ></textarea>
            <div class="flex flex-wrap items-center justify-between gap-2 border-t border-gray-100 pt-2 dark:border-gray-800">
              <div class="flex flex-wrap items-center gap-1.5 text-[11px] text-gray-500 dark:text-gray-400">
                <span class="inline-flex items-center rounded-full bg-gray-100 px-2 py-1 font-medium text-gray-600 dark:bg-gray-800 dark:text-gray-300">
                  Esc 取消
                </span>
                <span class="inline-flex items-center rounded-full bg-gray-100 px-2 py-1 font-medium text-gray-600 dark:bg-gray-800 dark:text-gray-300">
                  Ctrl/Cmd + Enter 保存
                </span>
              </div>
              <div class="ml-auto flex items-center gap-2">
                <button
                  type="button"
                  class="inline-flex h-9 items-center justify-center whitespace-nowrap rounded-full bg-white px-4 text-[13px] font-medium text-gray-700 shadow-sm ring-1 ring-gray-200 transition hover:bg-gray-50 hover:text-gray-900 dark:bg-gray-900 dark:text-gray-200 dark:ring-gray-700 dark:hover:bg-gray-800 dark:hover:text-gray-100"
                  @click="cancelInlineEdit"
                >
                  取消
                </button>
                <button
                  type="button"
                  class="inline-flex h-9 items-center justify-center whitespace-nowrap rounded-full bg-gray-950 px-4 text-[13px] font-semibold text-white shadow-sm transition hover:bg-gray-800 disabled:cursor-not-allowed disabled:opacity-50 dark:bg-white dark:text-gray-950 dark:hover:bg-gray-200"
                  :disabled="!editDraft.trim()"
                  @click="submitInlineEdit"
                >
                  保存
                </button>
              </div>
            </div>
          </div>
          <template v-else>
            {{ message.content }}
          </template>
        </div>
      </div>

      <div
        v-if="!isEditing"
        class="mt-1.5 flex items-center justify-end gap-0.5 pr-1 text-gray-500 opacity-0 transition group-hover:opacity-100 dark:text-gray-400"
      >
        <button
          type="button"
          class="rounded-lg p-1.5 hover:bg-gray-100 hover:text-gray-900 dark:hover:bg-gray-800 dark:hover:text-gray-100"
          title="复制"
          @click="handleCopy"
        >
          <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" class="h-4 w-4">
            <path stroke-linecap="round" stroke-linejoin="round" d="M15.75 17.25h3A2.25 2.25 0 0 0 21 15V5.25A2.25 2.25 0 0 0 18.75 3h-9A2.25 2.25 0 0 0 7.5 5.25v3" />
            <path stroke-linecap="round" stroke-linejoin="round" d="M5.25 7.5h9A2.25 2.25 0 0 1 16.5 9.75v9A2.25 2.25 0 0 1 14.25 21h-9A2.25 2.25 0 0 1 3 18.75v-9A2.25 2.25 0 0 1 5.25 7.5Z" />
          </svg>
        </button>
        <button
          type="button"
          class="rounded-lg p-1.5 hover:bg-gray-100 hover:text-gray-900 dark:hover:bg-gray-800 dark:hover:text-gray-100"
          title="编辑"
          @click="beginInlineEdit"
        >
          <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" class="h-4 w-4">
            <path stroke-linecap="round" stroke-linejoin="round" d="M16.862 4.487 18.55 2.8a1.875 1.875 0 1 1 2.652 2.652L6.832 19.82a4.5 4.5 0 0 1-1.897 1.13l-2.685.8.8-2.685a4.5 4.5 0 0 1 1.13-1.897L16.862 4.487Z" />
          </svg>
        </button>
        <button
          type="button"
          class="rounded-lg p-1.5 hover:bg-gray-100 hover:text-gray-900 dark:hover:bg-gray-800 dark:hover:text-gray-100"
          title="删除"
          @click="emit('delete')"
        >
          <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" class="h-4 w-4">
            <path stroke-linecap="round" stroke-linejoin="round" d="m14.74 9-.346 9m-4.788 0L9.26 9m9.968-3.21c.342.052.682.107 1.022.166M19.228 5.79 18.16 19.673a2.25 2.25 0 0 1-2.244 2.077H8.084A2.25 2.25 0 0 1 5.84 19.673L4.772 5.79m14.456 0a48.108 48.108 0 0 0-3.478-.397m-12 .562c.34-.059.68-.114 1.022-.165m0 0a48.11 48.11 0 0 1 3.478-.397m7.5 0v-.916c0-1.18-.91-2.164-2.09-2.201a51.964 51.964 0 0 0-3.32 0c-1.18.037-2.09 1.022-2.09 2.201v.916m7.5 0a48.667 48.667 0 0 0-7.5 0" />
          </svg>
        </button>
        <div v-if="hasBranchControls" class="ml-1 flex items-center gap-0.5">
          <button
            type="button"
            class="rounded-md p-1 hover:bg-gray-100 hover:text-gray-900 dark:hover:bg-gray-800 dark:hover:text-gray-100"
            title="上一分支"
            @click="emit('previousBranch')"
          >
            <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.4" class="h-3.5 w-3.5">
              <path stroke-linecap="round" stroke-linejoin="round" d="M15.75 19.5 8.25 12l7.5-7.5" />
            </svg>
          </button>
          <span class="min-w-10 text-center text-[11px] font-medium">
            {{ branchIndex }}/{{ branchCount }}
          </span>
          <button
            type="button"
            class="rounded-md p-1 hover:bg-gray-100 hover:text-gray-900 dark:hover:bg-gray-800 dark:hover:text-gray-100"
            title="下一分支"
            @click="emit('nextBranch')"
          >
            <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.4" class="h-3.5 w-3.5">
              <path stroke-linecap="round" stroke-linejoin="round" d="m8.25 4.5 7.5 7.5-7.5 7.5" />
            </svg>
          </button>
        </div>
      </div>
    </div>
  </div>

  <div v-else-if="message.role === 'assistant'" class="group flex w-full items-start gap-3 pr-10 sm:pr-16 lg:pr-20">
    <div class="hidden pt-0.5 sm:block">
      <UserAvatar :src="assistantAvatar" :name="assistantName" size="sm" />
    </div>

    <div class="min-w-0 flex-1 max-w-[min(100%,78ch)]">
      <div class="mb-1 flex items-center gap-2 text-xs text-gray-500 dark:text-gray-400">
        <span class="font-medium text-gray-900 dark:text-gray-100">{{ assistantName }}</span>
        <span v-if="timestampText" class="opacity-0 transition group-hover:opacity-100">{{ timestampText }}</span>
      </div>

      <div
        v-if="message.files?.length"
        class="mb-2 flex flex-wrap gap-2 text-xs text-gray-500 dark:text-gray-400"
      >
        <button
          v-for="file in message.files.filter(isAttachmentImageVisible)"
          :key="`image-${file.id}`"
          type="button"
          class="attachment-thumb"
          :title="file.filename"
          @click="openAttachmentImage(file)"
        >
          <img
            :src="getAttachmentImageUrl(file)"
            :alt="file.filename"
            class="attachment-thumb__image"
            loading="lazy"
            @error="handleAttachmentImageError(file)"
          />
        </button>
        <span
          v-for="file in message.files.filter((item) => !isAttachmentImageVisible(item))"
          :key="`file-${file.id}`"
          class="rounded-full bg-gray-100 px-3 py-1 ring-1 ring-gray-200 dark:bg-gray-800 dark:ring-gray-700"
        >
          {{ file.filename }}
        </span>
      </div>

      <div class="px-0.5 py-1 text-[15px] leading-7 text-gray-900 dark:text-gray-100">
        <div
          v-if="showKnowledgeRetrieval"
          class="mb-2 inline-flex items-center gap-2 rounded-full bg-[#f5f7fa] px-3 py-1.5 text-[13px] leading-5 text-gray-500 ring-1 ring-gray-200/80"
        >
          <span class="relative flex h-4 w-4 items-center justify-center">
            <svg viewBox="0 0 20 20" fill="none" class="h-4 w-4 text-gray-400">
              <path
                d="M4.75 5.75h10.5M4.75 10h7.5M4.75 14.25h5"
                stroke="currentColor"
                stroke-width="1.6"
                stroke-linecap="round"
              />
            </svg>
            <span class="absolute -right-0.5 -top-0.5 h-1.5 w-1.5 animate-pulse rounded-full bg-sky-500"></span>
          </span>
          <span>正在检索知识库</span>
        </div>

        <div
          v-if="showMcpImageCard"
          role="status"
          aria-live="polite"
          class="mcp-image-card mb-3 text-sm text-gray-800 dark:text-gray-100"
          :class="{
            'mcp-image-card--active': isMcpImageGenerating || isMcpImagePending,
            'mcp-image-card--error': isMcpImageFailed,
            'mcp-image-card--result': hasMcpMediaResult,
            'mcp-image-card--multi-result': hasMultipleMcpImageResults,
            'max-w-[26rem] overflow-hidden rounded-lg border border-gray-200 bg-white shadow-sm shadow-gray-950/5 dark:border-gray-800 dark:bg-gray-950/70': !hasMcpMediaResult,
          }"
        >
          <button
            v-if="hasMcpImageResult && !hasMultipleMcpImageResults"
            type="button"
            class="group/image mcp-image-stage mcp-image-stage--result block overflow-hidden text-left focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-blue-500/40"
            @click="openImageCanvas(mcpImageRefs[0], 'MCP 生成图片')"
          >
            <img :src="mcpImageRefs[0]" alt="MCP 生成图片" class="mcp-image-output" loading="lazy" />
            <span class="mcp-image-open-hint">
              打开画布
            </span>
          </button>

          <div
            v-else-if="hasMultipleMcpImageResults"
            class="mcp-image-grid"
          >
            <button
              v-for="(imageRef, imageIndex) in mcpImageRefs"
              :key="imageRef"
              type="button"
              class="group/image mcp-image-tile"
              @click="openImageCanvas(imageRef, `MCP 生成图片 ${imageIndex + 1}`)"
            >
              <img :src="imageRef" :alt="`MCP 生成图片 ${imageIndex + 1}`" class="mcp-image-tile-output" loading="lazy" />
              <span class="mcp-image-index">
                {{ imageIndex + 1 }}/{{ mcpImageRefs.length }}
              </span>
              <span class="mcp-image-open-hint">
                打开画布
              </span>
            </button>
          </div>

          <video
            v-else-if="mcpGenerationMediaType === 'video' && hasMcpMediaResult"
            :src="mcpMediaRefs[0]"
            class="mcp-media-output mcp-media-output--video"
            controls
            playsinline
            preload="metadata"
          ></video>

          <div
            v-else-if="mcpGenerationMediaType === 'audio' && hasMcpMediaResult"
            class="mcp-audio-shell"
          >
            <audio
              :src="mcpMediaRefs[0]"
              class="mcp-media-output mcp-media-output--audio"
              controls
              preload="metadata"
            ></audio>
          </div>

          <div
            v-else
            class="mcp-image-stage"
          >
            <div class="mcp-image-dots"></div>
            <div class="mcp-image-focus"></div>
            <div class="mcp-image-scan"></div>
            <Transition name="mcp-image-text" mode="out-in">
              <div
                :key="mcpImageStageText"
                class="mcp-image-stage-label"
              >
                {{ mcpImageStageText }}
              </div>
            </Transition>
            <div
              v-if="mcpGenerationTaskIds.length"
              class="mcp-image-task-ids"
            >
              任务ID: {{ mcpGenerationTaskIds.join(', ') }}
            </div>
          </div>
        </div>

        <div
          v-if="showMcpToolCard"
          class="mb-3 overflow-hidden rounded-xl ring-1 ring-gray-200 dark:ring-gray-700"
        >
          <div
            class="flex items-center gap-3 px-4 py-3"
            :class="isMcpToolRunning ? 'bg-blue-50 text-blue-600 dark:bg-blue-950/40 dark:text-blue-300' : mcpToolCall?.failed ? 'bg-red-50 text-red-600 dark:bg-red-950/40 dark:text-red-300' : 'bg-emerald-50 text-emerald-600 dark:bg-emerald-950/40 dark:text-emerald-300'"
          >
            <span v-if="isMcpToolRunning" class="relative flex h-5 w-5 items-center justify-center">
              <span class="absolute h-5 w-5 rounded-full border-2 border-current opacity-20"></span>
              <span class="absolute h-5 w-5 animate-spin rounded-full border-2 border-transparent border-t-current"></span>
            </span>
            <svg v-else-if="mcpToolCall?.failed" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" class="h-5 w-5">
              <path stroke-linecap="round" stroke-linejoin="round" d="M12 9v4m0 4h.01M10.29 3.86 1.82 18a2 2 0 0 0 1.71 3h16.94a2 2 0 0 0 1.71-3L13.71 3.86a2 2 0 0 0-3.42 0Z" />
            </svg>
            <svg v-else viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" class="h-5 w-5">
              <path stroke-linecap="round" stroke-linejoin="round" d="M20 6 9 17l-5-5" />
            </svg>

            <div class="min-w-0 flex-1">
              <p class="font-medium leading-6">
                {{ isMcpToolRunning ? '正在调用 MCP 工具' : mcpToolCall?.failed ? '工具调用失败' : '工具调用完成' }}
              </p>
              <p class="mt-0.5 line-clamp-2 text-xs leading-5 text-gray-500 dark:text-gray-400">
                {{ mcpToolCall?.message || mcpToolCall?.toolName || 'MCP 工具调用中' }}
              </p>
            </div>
          </div>
        </div>

        <div
          v-if="showThinkingIndicator"
          role="status"
          aria-live="polite"
          class="mb-2 inline-flex items-center gap-2 rounded-full border border-blue-100 bg-blue-50/70 px-3 py-1.5 text-[13px] font-medium leading-5 text-blue-700 shadow-sm shadow-blue-500/5 dark:border-blue-900/50 dark:bg-blue-950/30 dark:text-blue-200"
        >
          <span class="relative flex h-4 w-4 items-center justify-center">
            <span class="absolute h-4 w-4 rounded-full border-2 border-blue-200 dark:border-blue-900"></span>
            <span class="absolute h-4 w-4 animate-spin rounded-full border-2 border-transparent border-t-blue-600 dark:border-t-blue-300"></span>
            <span class="h-1.5 w-1.5 rounded-full bg-blue-600 dark:bg-blue-300"></span>
          </span>
          <span>思考中</span>
        </div>

        <div class="assistant-markdown-shell max-w-full overflow-hidden">
          <MarkdownRenderer :content="displayContent" :streaming="!message.done" @open-image="({ src, alt }) => openImageCanvas(src, alt)" />
        </div>
        <div
          v-if="hasKnowledgeSources"
          class="mt-4 overflow-hidden rounded-2xl border border-gray-200 bg-gray-50/80 text-sm text-gray-700 dark:border-gray-800 dark:bg-gray-900/70 dark:text-gray-200"
        >
          <button
            type="button"
            class="flex w-full items-center justify-between gap-3 px-4 py-3 text-left"
            @click="sourcesOpen = !sourcesOpen"
          >
            <span class="flex min-w-0 items-center gap-2">
              <span class="flex h-6 w-6 shrink-0 items-center justify-center rounded-full bg-emerald-100 text-xs font-semibold text-emerald-700 dark:bg-emerald-950/50 dark:text-emerald-300">
                {{ knowledgeSources.length }}
              </span>
              <span class="truncate font-medium">引用来源</span>
            </span>
            <svg
              viewBox="0 0 20 20"
              fill="none"
              stroke="currentColor"
              stroke-width="2"
              class="h-4 w-4 shrink-0 text-gray-400 transition"
              :class="sourcesOpen ? 'rotate-180' : ''"
            >
              <path d="m5 7.5 5 5 5-5" stroke-linecap="round" stroke-linejoin="round" />
            </svg>
          </button>

          <div v-if="sourcesOpen" class="space-y-2 border-t border-gray-200 px-4 py-3 dark:border-gray-800">
            <div
              v-for="source in knowledgeSources"
              :key="source.source_id"
              class="rounded-xl bg-white p-3 ring-1 ring-gray-200/80 dark:bg-gray-950/70 dark:ring-gray-800"
            >
              <div class="flex flex-wrap items-center gap-2 text-xs text-gray-500 dark:text-gray-400">
                <span class="rounded-full bg-emerald-50 px-2 py-0.5 font-medium text-emerald-700 dark:bg-emerald-950/50 dark:text-emerald-300">
                  {{ source.source_id }}
                </span>
                <span class="font-medium text-gray-800 dark:text-gray-200">
                  {{ source.filename || source.file_id || '未知文件' }}
                </span>
                <span>{{ formatChunkRange(source) }}</span>
                <span>score {{ formatScore(source.score) }}</span>
              </div>
              <p class="mt-2 line-clamp-3 text-xs leading-5 text-gray-600 dark:text-gray-300">
                {{ source.content_preview }}
              </p>
            </div>
          </div>
        </div>
        <span
          v-if="!message.done && message.content.trim()"
          class="ml-1 inline-block h-4 w-2 animate-pulse rounded-sm bg-gray-400 align-middle"
        ></span>
        <p v-if="message.error" class="mt-3 text-xs text-red-500">
          {{ message.error }}
        </p>
      </div>

      <div
        v-if="message.done || hasBranchControls"
        class="mt-1.5 flex flex-wrap items-center gap-0.5 pl-1 text-gray-500 opacity-0 transition group-hover:opacity-100 dark:text-gray-400"
      >
        <button
          v-if="message.done"
          type="button"
          class="rounded-lg p-1.5 hover:bg-gray-100 hover:text-gray-900 dark:hover:bg-gray-800 dark:hover:text-gray-100"
          title="复制"
          @click="handleCopy"
        >
          <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" class="h-4 w-4">
            <path stroke-linecap="round" stroke-linejoin="round" d="M15.75 17.25h3A2.25 2.25 0 0 0 21 15V5.25A2.25 2.25 0 0 0 18.75 3h-9A2.25 2.25 0 0 0 7.5 5.25v3" />
            <path stroke-linecap="round" stroke-linejoin="round" d="M5.25 7.5h9A2.25 2.25 0 0 1 16.5 9.75v9A2.25 2.25 0 0 1 14.25 21h-9A2.25 2.25 0 0 1 3 18.75v-9A2.25 2.25 0 0 1 5.25 7.5Z" />
          </svg>
        </button>
        <button
          v-if="message.done"
          type="button"
          class="rounded-lg p-1.5 hover:bg-gray-100 hover:text-gray-900 dark:hover:bg-gray-800 dark:hover:text-gray-100"
          title="重新生成"
          @click="emit('regenerate')"
        >
          <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" class="h-4 w-4">
            <path stroke-linecap="round" stroke-linejoin="round" d="M16.023 9.348h4.992M2.985 19.644v-4.992h4.992m-4.992 0 3.181 3.183a8.25 8.25 0 0 0 13.803-3.7M4.031 9.865a8.25 8.25 0 0 1 13.803-3.7l3.181 3.182m0-4.991v4.99" />
          </svg>
        </button>
        <div v-if="hasBranchControls" class="ml-1 flex items-center gap-0.5">
          <button
            type="button"
            class="rounded-md p-1 hover:bg-gray-100 hover:text-gray-900 dark:hover:bg-gray-800 dark:hover:text-gray-100"
            title="上一分支"
            @click="emit('previousBranch')"
          >
            <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.4" class="h-3.5 w-3.5">
              <path stroke-linecap="round" stroke-linejoin="round" d="M15.75 19.5 8.25 12l7.5-7.5" />
            </svg>
          </button>
          <span class="min-w-10 text-center text-[11px] font-medium">
            {{ branchIndex }}/{{ branchCount }}
          </span>
          <button
            type="button"
            class="rounded-md p-1 hover:bg-gray-100 hover:text-gray-900 dark:hover:bg-gray-800 dark:hover:text-gray-100"
            title="下一分支"
            @click="emit('nextBranch')"
          >
            <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.4" class="h-3.5 w-3.5">
              <path stroke-linecap="round" stroke-linejoin="round" d="m8.25 4.5 7.5 7.5-7.5 7.5" />
            </svg>
          </button>
        </div>
      </div>
    </div>
  </div>

  <div v-else class="group flex w-full items-start gap-3">
    <UserAvatar :src="userAvatar" :name="userName" size="sm" />
    <div class="min-w-0 flex-1">
      <div class="mb-1 flex items-center gap-2 text-xs text-gray-500 dark:text-gray-400">
        <span class="font-medium text-gray-900 dark:text-gray-100">{{ userName }}</span>
        <span v-if="timestampText" class="opacity-0 transition group-hover:opacity-100">{{ timestampText }}</span>
      </div>
      <div class="py-2 text-sm italic text-gray-500 dark:text-gray-400">
        {{ message.content }}
      </div>
    </div>
  </div>

  <ImageCanvasViewer
    :open="canvasImage !== null"
    :src="canvasImage?.src ?? ''"
    :alt="canvasImage?.alt"
    @close="closeImageCanvas"
  />
</template>

<style scoped>
.attachment-thumb {
  display: block;
  width: 4.5rem;
  height: 4.5rem;
  overflow: hidden;
  border-radius: 0.75rem;
  background: rgb(243 244 246);
  box-shadow: 0 1px 2px rgba(15, 23, 42, 0.08);
  outline: 1px solid rgba(209, 213, 219, 0.9);
  outline-offset: -1px;
  transition: transform 160ms ease, box-shadow 160ms ease, outline-color 160ms ease;
}

.attachment-thumb:hover {
  box-shadow: 0 8px 22px rgba(15, 23, 42, 0.14);
  outline-color: rgba(156, 163, 175, 0.95);
  transform: translateY(-1px);
}

.attachment-thumb:focus-visible {
  outline: 2px solid rgb(59 130 246);
  outline-offset: 2px;
}

.attachment-thumb--user {
  background: rgb(255 255 255);
}

.attachment-thumb__image {
  display: block;
  width: 100%;
  height: 100%;
  object-fit: cover;
}

:global(.dark) .attachment-thumb {
  background: rgb(31 41 55);
  outline-color: rgba(75, 85, 99, 0.95);
}

:global(.dark) .attachment-thumb--user {
  background: rgb(17 24 39);
}

.mcp-image-card {
  isolation: isolate;
}

.mcp-image-card--result {
  display: inline-block;
  max-width: min(22rem, 72vw);
  vertical-align: top;
}

.mcp-image-card--multi-result {
  max-width: min(44rem, 74vw);
}

.mcp-image-stage {
  position: relative;
  min-height: 18rem;
  aspect-ratio: 1 / 1;
  overflow: hidden;
  --mcp-dot-idle: rgba(71, 85, 105, 0.16);
  --mcp-dot-active: rgba(71, 85, 105, 0.58);
  --mcp-dot-glow: rgba(15, 23, 42, 0.12);
  background:
    linear-gradient(180deg, rgba(255, 255, 255, 0.94), rgba(249, 250, 251, 0.96)),
    rgb(249 250 251);
}

.mcp-image-stage--result {
  display: inline-block;
  min-height: 0;
  max-width: 100%;
  aspect-ratio: auto;
  border-radius: 0.75rem;
  background: transparent;
  box-shadow: 0 1px 2px rgba(15, 23, 42, 0.08), 0 10px 30px rgba(15, 23, 42, 0.08);
}

.mcp-image-output {
  display: block;
  width: auto;
  max-width: min(22rem, 72vw);
  max-height: min(32rem, 62vh);
  object-fit: scale-down;
  transition: transform 180ms ease, opacity 180ms ease;
}

.mcp-image-stage--result:hover .mcp-image-output {
  transform: scale(1.01);
}

.mcp-image-grid {
  display: grid;
  width: min(44rem, 74vw);
  max-width: 100%;
  grid-template-columns: repeat(auto-fit, minmax(min(13rem, 100%), 1fr));
  gap: 0.75rem;
}

.mcp-image-tile {
  position: relative;
  display: block;
  min-height: 0;
  aspect-ratio: 1 / 1;
  overflow: hidden;
  border-radius: 0.75rem;
  background:
    linear-gradient(180deg, rgba(255, 255, 255, 0.88), rgba(248, 250, 252, 0.96)),
    rgb(248 250 252);
  box-shadow: 0 1px 2px rgba(15, 23, 42, 0.08), 0 10px 30px rgba(15, 23, 42, 0.08);
  transition: transform 180ms ease, box-shadow 180ms ease;
}

.mcp-image-tile:hover {
  box-shadow: 0 10px 26px rgba(15, 23, 42, 0.13);
  transform: translateY(-1px);
}

.mcp-image-tile:focus-visible {
  outline: 2px solid rgb(59 130 246);
  outline-offset: 2px;
}

.mcp-image-tile-output {
  display: block;
  width: 100%;
  height: 100%;
  object-fit: contain;
  transition: transform 180ms ease, opacity 180ms ease;
}

.mcp-image-tile:hover .mcp-image-tile-output {
  transform: scale(1.01);
}

.mcp-image-index {
  position: absolute;
  left: 0.75rem;
  top: 0.75rem;
  border-radius: 9999px;
  background: rgba(255, 255, 255, 0.9);
  padding: 0.25rem 0.625rem;
  font-size: 11px;
  font-weight: 600;
  line-height: 1rem;
  color: rgb(55 65 81);
  box-shadow: 0 8px 24px rgba(15, 23, 42, 0.1);
  backdrop-filter: blur(10px);
}

.mcp-media-output {
  display: block;
  width: min(34rem, 74vw);
  max-width: 100%;
  border-radius: 0.75rem;
  background: rgb(15 23 42);
  box-shadow: 0 1px 2px rgba(15, 23, 42, 0.08), 0 10px 30px rgba(15, 23, 42, 0.08);
}

.mcp-media-output--video {
  max-height: min(28rem, 62vh);
}

.mcp-audio-shell {
  width: min(28rem, 74vw);
  border-radius: 0.75rem;
  background: rgb(255 255 255);
  padding: 0.75rem;
  box-shadow: 0 1px 2px rgba(15, 23, 42, 0.08), 0 10px 30px rgba(15, 23, 42, 0.08);
}

.mcp-media-output--audio {
  width: 100%;
  background: transparent;
  box-shadow: none;
}

.mcp-image-open-hint {
  position: absolute;
  right: 0.75rem;
  bottom: 0.75rem;
  border-radius: 9999px;
  background: rgba(255, 255, 255, 0.9);
  padding: 0.25rem 0.625rem;
  font-size: 11px;
  font-weight: 500;
  line-height: 1rem;
  color: rgb(55 65 81);
  opacity: 0;
  box-shadow: 0 8px 24px rgba(15, 23, 42, 0.1);
  backdrop-filter: blur(10px);
  transition: opacity 160ms ease, transform 160ms ease;
  transform: translateY(0.25rem);
}

.mcp-image-stage--result:hover .mcp-image-open-hint,
.mcp-image-stage--result:focus-visible .mcp-image-open-hint,
.mcp-image-tile:hover .mcp-image-open-hint,
.mcp-image-tile:focus-visible .mcp-image-open-hint {
  opacity: 1;
  transform: translateY(0);
}

.mcp-image-task-ids {
  position: absolute;
  left: 50%;
  right: auto;
  bottom: 1rem;
  max-width: calc(100% - 2rem);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  border-radius: 9999px;
  background: rgba(255, 255, 255, 0.78);
  padding: 0.25rem 0.625rem;
  font-family: ui-monospace, SFMono-Regular, Menlo, Monaco, Consolas, 'Liberation Mono', 'Courier New', monospace;
  font-size: 11px;
  font-weight: 500;
  line-height: 1rem;
  color: rgb(100 116 139);
  box-shadow: 0 8px 24px rgba(15, 23, 42, 0.06);
  backdrop-filter: blur(10px);
  transform: translateX(-50%);
}

.mcp-image-dots {
  position: absolute;
  inset: 0;
  background-image: radial-gradient(circle, var(--mcp-dot-idle) 0 1.25px, transparent 1.35px);
  background-position: center;
  background-size: 18px 18px;
  mask-image: radial-gradient(circle at center, black 0 46%, rgba(0, 0, 0, 0.5) 58%, transparent 76%);
}

.mcp-image-dots::before,
.mcp-image-dots::after {
  position: absolute;
  inset: 0;
  content: '';
  background-image: radial-gradient(circle, var(--mcp-dot-active) 0 1.25px, transparent 1.35px);
  background-position: center;
  background-size: 18px 18px;
  opacity: 0;
  mask-image: linear-gradient(90deg, transparent 0%, black 42%, black 58%, transparent 100%);
  mask-repeat: no-repeat;
  mask-size: 42% 100%;
  will-change: opacity, mask-position;
}

.mcp-image-dots::before {
  animation: mcp-image-dot-sweep-ltr 6.8s ease-in-out infinite;
}

.mcp-image-dots::after {
  animation: mcp-image-dot-sweep-rtl 8.2s ease-in-out 1.6s infinite;
}

.mcp-image-focus {
  position: absolute;
  inset: 0;
  background-image: radial-gradient(circle, var(--mcp-dot-active) 0 1.25px, transparent 1.35px);
  background-position: center;
  background-size: 18px 18px;
  opacity: 0;
  mask-image: linear-gradient(135deg, transparent 0%, black 43%, black 57%, transparent 100%);
  mask-repeat: no-repeat;
  mask-size: 50% 145%;
  will-change: opacity, mask-position;
  animation: mcp-image-dot-sweep-diagonal 9.4s ease-in-out 0.9s infinite;
}

.mcp-image-scan {
  position: absolute;
  inset: 0;
  background:
    radial-gradient(circle at 32% 45%, var(--mcp-dot-glow) 0, transparent 26%),
    radial-gradient(circle at 68% 52%, rgba(255, 255, 255, 0.46) 0, transparent 28%);
  opacity: 0;
  animation: mcp-image-field-fade 8s ease-in-out infinite;
}

.mcp-image-scan::before {
  position: absolute;
  inset: 0;
  content: '';
  background-image: radial-gradient(circle, var(--mcp-dot-active) 0 1.25px, transparent 1.35px);
  background-position: center;
  background-size: 18px 18px;
  opacity: 0;
  mask-image: linear-gradient(45deg, transparent 0%, black 44%, black 56%, transparent 100%);
  mask-repeat: no-repeat;
  mask-size: 46% 145%;
  will-change: opacity, mask-position;
  animation: mcp-image-dot-sweep-diagonal-reverse 10.2s ease-in-out 2.8s infinite;
}

.mcp-image-stage-label {
  position: absolute;
  left: 50%;
  top: 1rem;
  min-width: 8.5rem;
  border-radius: 9999px;
  background: rgba(255, 255, 255, 0.78);
  padding: 0.25rem 0.625rem;
  font-size: 12px;
  font-weight: 500;
  line-height: 1rem;
  text-align: center;
  color: rgb(100 116 139);
  box-shadow: 0 8px 24px rgba(15, 23, 42, 0.06);
  backdrop-filter: blur(10px);
  transform: translateX(-50%);
}

.mcp-image-text-enter-active,
.mcp-image-text-leave-active {
  transition: opacity 360ms ease, transform 360ms ease;
}

.mcp-image-text-enter-from,
.mcp-image-text-leave-to {
  opacity: 0;
  transform: translate(-50%, 0.375rem);
}

.mcp-image-text-enter-to,
.mcp-image-text-leave-from {
  opacity: 1;
  transform: translate(-50%, 0);
}

.mcp-image-card--error .mcp-image-dots {
  background-image: radial-gradient(circle, rgba(185, 28, 28, 0.32) 0 1.25px, transparent 1.35px);
  animation: none;
}

.mcp-image-card--error .mcp-image-dots::before,
.mcp-image-card--error .mcp-image-dots::after,
.mcp-image-card--error .mcp-image-focus,
.mcp-image-card--error .mcp-image-scan {
  display: none;
}

:global(.dark) .mcp-image-stage {
  --mcp-dot-idle: rgba(203, 213, 225, 0.13);
  --mcp-dot-active: rgba(203, 213, 225, 0.54);
  --mcp-dot-glow: rgba(226, 232, 240, 0.1);
  background:
    linear-gradient(180deg, rgba(17, 24, 39, 0.92), rgba(3, 7, 18, 0.95)),
    rgb(3 7 18);
}

:global(.dark) .mcp-image-stage--result {
  background: transparent;
  box-shadow: 0 1px 2px rgba(0, 0, 0, 0.38), 0 14px 34px rgba(0, 0, 0, 0.26);
}

:global(.dark) .mcp-image-tile {
  background:
    linear-gradient(180deg, rgba(15, 23, 42, 0.94), rgba(3, 7, 18, 0.96)),
    rgb(3 7 18);
  box-shadow: 0 1px 2px rgba(0, 0, 0, 0.38), 0 14px 34px rgba(0, 0, 0, 0.26);
}

:global(.dark) .mcp-image-index {
  background: rgba(15, 23, 42, 0.78);
  color: rgb(203 213 225);
}

:global(.dark) .mcp-audio-shell {
  background: rgb(15 23 42);
  box-shadow: 0 1px 2px rgba(0, 0, 0, 0.38), 0 14px 34px rgba(0, 0, 0, 0.26);
}

:global(.dark) .mcp-image-dots {
  background-image: radial-gradient(circle, var(--mcp-dot-idle) 0 1.25px, transparent 1.35px);
}

:global(.dark) .mcp-image-stage-label,
:global(.dark) .mcp-image-open-hint {
  background: rgba(15, 23, 42, 0.78);
  color: rgb(203 213 225);
}

@keyframes mcp-image-dot-sweep-ltr {
  0% {
    mask-position: -48% 50%;
    opacity: 0;
  }
  16%, 54% {
    opacity: 0.92;
  }
  72%, 100% {
    mask-position: 148% 50%;
    opacity: 0;
  }
}

@keyframes mcp-image-dot-sweep-rtl {
  0% {
    mask-position: 148% 50%;
    opacity: 0;
  }
  18%, 58% {
    opacity: 0.78;
  }
  76%, 100% {
    mask-position: -48% 50%;
    opacity: 0;
  }
}

@keyframes mcp-image-dot-sweep-diagonal {
  0% {
    mask-position: -58% -34%;
    opacity: 0;
  }
  20%, 60% {
    opacity: 0.74;
  }
  80%, 100% {
    mask-position: 158% 134%;
    opacity: 0;
  }
}

@keyframes mcp-image-dot-sweep-diagonal-reverse {
  0% {
    mask-position: 158% -34%;
    opacity: 0;
  }
  18%, 56% {
    opacity: 0.62;
  }
  78%, 100% {
    mask-position: -58% 134%;
    opacity: 0;
  }
}

@keyframes mcp-image-field-fade {
  0%, 100% {
    opacity: 0;
  }
  34% {
    opacity: 0.64;
  }
  58% {
    opacity: 0.28;
  }
}

@media (max-width: 640px) {
  .mcp-image-stage:not(.mcp-image-stage--result) {
    min-height: min(20rem, calc(100vw - 5.5rem));
  }

  .mcp-image-card--result,
  .mcp-image-output,
  .mcp-media-output,
  .mcp-audio-shell {
    max-width: min(18rem, calc(100vw - 5.5rem));
    width: min(18rem, calc(100vw - 5.5rem));
  }

  .mcp-image-grid {
    width: min(18rem, calc(100vw - 5.5rem));
    grid-template-columns: 1fr;
  }
}

@media (prefers-reduced-motion: reduce) {
  .mcp-image-dots::before,
  .mcp-image-dots::after,
  .mcp-image-focus,
  .mcp-image-scan,
  .mcp-image-scan::before,
  .mcp-image-text-enter-active,
  .mcp-image-text-leave-active,
  .mcp-image-output,
  .mcp-image-tile,
  .mcp-image-tile-output,
  .mcp-media-output,
  .mcp-image-open-hint {
    animation: none;
    transition: none;
  }
}
</style>
