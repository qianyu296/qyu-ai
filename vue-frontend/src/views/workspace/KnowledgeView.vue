<script setup lang="ts">
import { fileApi } from '@/api/files'
import { knowledgeApi } from '@/api/knowledge'
import AppSelect from '@/components/common/AppSelect.vue'
import { useDialog } from '@/composables/useDialog'
import WorkspaceTopNav from '@/components/layout/WorkspaceTopNav.vue'
import type {
  ApiError,
  FileRecord,
  KnowledgeBase,
  KnowledgeChunkItem,
  KnowledgeFile,
  RetrievalDebugQueryResponse,
} from '@/types'
import { computed, onMounted, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { toast } from 'vue-sonner'

const knowledgeBases = ref<KnowledgeBase[]>([])
const selectedKnowledgeId = ref('')
const selectedKnowledge = ref<KnowledgeBase | null>(null)
const knowledgeFiles = ref<KnowledgeFile[]>([])
const knowledgeChunks = ref<KnowledgeChunkItem[]>([])
const uploadedFiles = ref<FileRecord[]>([])
const fileCounts = ref<Record<string, number>>({})

const isLoading = ref(true)
const isLoadingDetail = ref(false)
const isLoadingChunks = ref(false)
const isRunningRetrievalDebug = ref(false)
const isSaving = ref(false)
const isUploading = ref(false)
const isReindexing = ref(false)
const retryingFileIds = ref<string[]>([])
const loadError = ref('')
const detailError = ref('')
const chunkError = ref('')
const retrievalDebugError = ref('')
const searchQuery = ref('')
const showCreateForm = ref(false)
const isDrawerOpen = ref(false)
const isDragOver = ref(false)
const selectedFileId = ref('')
const retrievalDebugQuery = ref('')
const retrievalDebugResult = ref<RetrievalDebugQueryResponse | null>(null)

const { t } = useI18n()
const { confirm } = useDialog()

const createForm = ref({
  name: '',
  description: '',
})

const detailForm = ref({
  name: '',
  description: '',
})

function getErrorMessage(error: unknown) {
  if (typeof error === 'object' && error !== null && 'detail' in error) {
    const detail = (error as ApiError).detail
    return Array.isArray(detail) ? detail.map((item) => item.msg).join('，') : detail
  }

  if (error instanceof Error) {
    return error.message
  }

  return t('common.actionFailed')
}

function normalizeKnowledgeList(payload: KnowledgeBase[] | { items: KnowledgeBase[] }) {
  return Array.isArray(payload) ? payload : payload.items ?? []
}

function normalizeKnowledgeFiles(payload: KnowledgeFile[] | { items: KnowledgeFile[] }) {
  return Array.isArray(payload) ? payload : payload.items ?? []
}

function toTimestamp(value: number) {
  return value < 1_000_000_000_000 ? value * 1000 : value
}

function formatRelativeTime(value: number) {
  const diff = Date.now() - toTimestamp(value)
  const minutes = Math.floor(diff / 60000)
  const hours = Math.floor(minutes / 60)
  const days = Math.floor(hours / 24)

  if (days > 0) {
    return t('knowledge.relative.daysAgo', { count: days })
  }

  if (hours > 0) {
    return t('knowledge.relative.hoursAgo', { count: hours })
  }

  if (minutes > 0) {
    return t('knowledge.relative.minutesAgo', { count: minutes })
  }

  return t('knowledge.relative.justNow')
}

function formatDateTime(value: number) {
  return new Date(toTimestamp(value)).toLocaleString()
}

function formatOptionalDateTime(value: number | null | undefined) {
  return typeof value === 'number' ? formatDateTime(value) : ''
}

function syncDetailForm() {
  detailForm.value = {
    name: selectedKnowledge.value?.name ?? '',
    description: selectedKnowledge.value?.description ?? '',
  }
}

function getKnowledgeCoverStyle(_item: KnowledgeBase) {
  return {
    background: [
      'radial-gradient(circle at 14% 22%, rgba(148, 163, 184, 0.10) 0%, transparent 28%)',
      'radial-gradient(circle at 86% 18%, rgba(148, 163, 184, 0.08) 0%, transparent 24%)',
      'linear-gradient(180deg, rgba(248, 250, 252, 0.98) 0%, rgba(255, 255, 255, 0.98) 100%)',
    ].join(', '),
  }
}

function getKnowledgeInitials(name: string) {
  const trimmed = name.trim()
  if (!trimmed) {
    return 'KB'
  }

  return trimmed
    .split(/\s+/)
    .slice(0, 2)
    .map((part) => part.slice(0, 1).toUpperCase())
    .join('')
}

function getKnowledgeCompletion(item: KnowledgeBase) {
  const base = 34
  const hasDescription = item.description?.trim() ? 22 : 0
  const fileBonus = Math.min(getKnowledgeFileCount(item.id) * 10, 34)
  return Math.min(base + hasDescription + fileBonus, 100)
}

function getKnowledgeFileCount(knowledgeId: string) {
  return fileCounts.value[knowledgeId] ?? 0
}

async function loadKnowledgeFileCounts(items: KnowledgeBase[]) {
  if (!items.length) {
    fileCounts.value = {}
    return
  }

  const entries = await Promise.all(
    items.map(async (item) => {
      try {
        const files = await knowledgeApi.listFiles(item.id)
        return [item.id, normalizeKnowledgeFiles(files).length] as const
      } catch {
        return [item.id, 0] as const
      }
    })
  )

  fileCounts.value = Object.fromEntries(entries)
}

const filteredKnowledgeBases = computed(() => {
  const keyword = searchQuery.value.trim().toLowerCase()
  if (!keyword) {
    return knowledgeBases.value
  }

  return knowledgeBases.value.filter((item) => {
    return [item.name, item.description, item.id].some((value) =>
      value.toLowerCase().includes(keyword)
    )
  })
})

const availableAttachableFiles = computed(() => {
  const attachedIds = new Set(knowledgeFiles.value.map((file) => file.file_id))
  return uploadedFiles.value.filter((file) => !attachedIds.has(file.id))
})

const attachableFileOptions = computed(() => [
  { label: t('knowledge.selectExistingFile'), value: '' },
  ...availableAttachableFiles.value.map((file) => ({
    label: file.filename,
    value: file.id,
  })),
])

async function loadKnowledgeBases() {
  isLoading.value = true
  loadError.value = ''

  try {
    const [knowledgeResponse, filesResponse] = await Promise.all([
      knowledgeApi.list(),
      fileApi.list().catch(() => []),
    ])

    knowledgeBases.value = normalizeKnowledgeList(knowledgeResponse)
    uploadedFiles.value = filesResponse
    await loadKnowledgeFileCounts(knowledgeBases.value)

    if (!selectedKnowledgeId.value && knowledgeBases.value.length) {
      selectedKnowledgeId.value = knowledgeBases.value[0].id
    }
  } catch (error) {
    loadError.value = getErrorMessage(error)
    knowledgeBases.value = []
    uploadedFiles.value = []
    fileCounts.value = {}
  } finally {
    isLoading.value = false
  }
}

async function loadKnowledgeDetail(id: string) {
  if (!id) {
    selectedKnowledge.value = null
    knowledgeFiles.value = []
    return
  }

  isLoadingDetail.value = true
  detailError.value = ''

  try {
    const [knowledge, files] = await Promise.all([
      knowledgeApi.getById(id),
      knowledgeApi.listFiles(id),
    ])

    selectedKnowledge.value = knowledge
    knowledgeFiles.value = normalizeKnowledgeFiles(files)
    fileCounts.value = {
      ...fileCounts.value,
      [id]: knowledgeFiles.value.length,
    }
    syncDetailForm()
  } catch (error) {
    detailError.value = getErrorMessage(error)
    selectedKnowledge.value = null
    knowledgeFiles.value = []
  } finally {
    isLoadingDetail.value = false
  }
}

async function loadKnowledgeChunks(id: string) {
  if (!id) {
    knowledgeChunks.value = []
    chunkError.value = ''
    return
  }

  isLoadingChunks.value = true
  chunkError.value = ''

  try {
    knowledgeChunks.value = await knowledgeApi.listChunks(id, {
      page: 1,
      page_size: 20,
    })
  } catch (error) {
    knowledgeChunks.value = []
    chunkError.value = getErrorMessage(error)
  } finally {
    isLoadingChunks.value = false
  }
}

async function handleRunRetrievalDebug() {
  if (!selectedKnowledge.value || !retrievalDebugQuery.value.trim()) {
    return
  }

  isRunningRetrievalDebug.value = true
  retrievalDebugError.value = ''

  try {
    retrievalDebugResult.value = await knowledgeApi.debugQuery({
      knowledgeId: selectedKnowledge.value.id,
      query: retrievalDebugQuery.value.trim(),
      k: 6,
    })
  } catch (error) {
    retrievalDebugResult.value = null
    retrievalDebugError.value = getErrorMessage(error)
  } finally {
    isRunningRetrievalDebug.value = false
  }
}

async function handleCreateKnowledge() {
  isSaving.value = true

  try {
    const created = await knowledgeApi.create({
      name: createForm.value.name.trim(),
      description: createForm.value.description.trim(),
      access_grants: [],
    })

    knowledgeBases.value.unshift(created)
    fileCounts.value = {
      [created.id]: 0,
      ...fileCounts.value,
    }
    selectedKnowledgeId.value = created.id
    createForm.value = { name: '', description: '' }
    showCreateForm.value = false
    toast.success(t('knowledge.messages.created'))
  } catch (error) {
    toast.error(getErrorMessage(error))
  } finally {
    isSaving.value = false
  }
}

async function handleSaveKnowledge() {
  if (!selectedKnowledge.value) {
    return
  }

  isSaving.value = true

  try {
    const updated = await knowledgeApi.update(selectedKnowledge.value.id, {
      name: detailForm.value.name.trim(),
      description: detailForm.value.description.trim(),
    })

    selectedKnowledge.value = updated
    syncDetailForm()

    const target = knowledgeBases.value.find((item) => item.id === updated.id)
    if (target) {
      Object.assign(target, updated)
    }

    toast.success(t('knowledge.messages.updated'))
  } catch (error) {
    toast.error(getErrorMessage(error))
  } finally {
    isSaving.value = false
  }
}

async function handleDeleteKnowledge() {
  if (!selectedKnowledge.value) {
    return
  }

  const confirmed = await confirm({
    title: t('knowledge.deleteKnowledge'),
    description: t('knowledge.confirmDelete', { name: selectedKnowledge.value.name }),
    confirmLabel: t('common.delete'),
    cancelLabel: t('common.cancel'),
    tone: 'danger',
  })
  if (!confirmed) {
    return
  }

  try {
    const deletingId = selectedKnowledge.value.id
    await knowledgeApi.delete(deletingId)
    knowledgeBases.value = knowledgeBases.value.filter((item) => item.id !== deletingId)

    const nextFileCounts = { ...fileCounts.value }
    delete nextFileCounts[deletingId]
    fileCounts.value = nextFileCounts

    selectedKnowledgeId.value = knowledgeBases.value[0]?.id ?? ''
    if (!selectedKnowledgeId.value) {
      isDrawerOpen.value = false
    }

    toast.success(t('knowledge.messages.deleted'))
  } catch (error) {
    toast.error(getErrorMessage(error))
  }
}

async function attachFile(fileId: string) {
  if (!selectedKnowledge.value || !fileId) {
    return
  }

  try {
    await knowledgeApi.addFile(selectedKnowledge.value.id, { file_id: fileId })
    await loadKnowledgeDetail(selectedKnowledge.value.id)
    selectedFileId.value = ''
    toast.success(t('knowledge.messages.fileAttached'))
  } catch (error) {
    toast.error(getErrorMessage(error))
  }
}

async function handleAttachSelectedFile() {
  await attachFile(selectedFileId.value)
}

async function handleRemoveKnowledgeFile(fileId: string) {
  if (!selectedKnowledge.value) {
    return
  }

  try {
    await knowledgeApi.removeFile(selectedKnowledge.value.id, { file_id: fileId })
    await loadKnowledgeDetail(selectedKnowledge.value.id)
    await loadKnowledgeChunks(selectedKnowledge.value.id)
    toast.success(t('knowledge.messages.fileRemoved'))
  } catch (error) {
    toast.error(getErrorMessage(error))
  }
}

async function refreshKnowledgeIndexPanels() {
  if (!selectedKnowledge.value) {
    return
  }
  await loadKnowledgeDetail(selectedKnowledge.value.id)
  await loadKnowledgeChunks(selectedKnowledge.value.id)
}

async function handleReindexKnowledge() {
  if (!selectedKnowledge.value || isReindexing.value) {
    return
  }

  isReindexing.value = true
  try {
    await knowledgeApi.reindex(selectedKnowledge.value.id)
    await refreshKnowledgeIndexPanels()
    toast.success('知识库索引已重建')
  } catch (error) {
    toast.error(getErrorMessage(error))
  } finally {
    isReindexing.value = false
  }
}

async function handleRetryKnowledgeFile(fileId: string) {
  if (!selectedKnowledge.value || retryingFileIds.value.includes(fileId)) {
    return
  }

  retryingFileIds.value = [...retryingFileIds.value, fileId]
  try {
    await knowledgeApi.updateFile(selectedKnowledge.value.id, { file_id: fileId })
    await refreshKnowledgeIndexPanels()
    toast.success('文件索引已重试')
  } catch (error) {
    toast.error(getErrorMessage(error))
  } finally {
    retryingFileIds.value = retryingFileIds.value.filter((id) => id !== fileId)
  }
}

async function handleUploadFiles(files: File[]) {
  if (!selectedKnowledge.value) {
    toast.error(t('knowledge.messages.selectKnowledgeFirst'))
    return
  }

  isUploading.value = true

  try {
    for (const file of files) {
      const uploaded = await fileApi.upload(file, { knowledge_id: selectedKnowledge.value.id })
      uploadedFiles.value.unshift(uploaded)
      await knowledgeApi.addFile(selectedKnowledge.value.id, { file_id: uploaded.id })
    }

    await loadKnowledgeDetail(selectedKnowledge.value.id)
    await loadKnowledgeChunks(selectedKnowledge.value.id)
    toast.success(t('knowledge.messages.fileUploaded'))
  } catch (error) {
    toast.error(getErrorMessage(error))
  } finally {
    isUploading.value = false
  }
}

function normalizeFiles(files: File[]) {
  const oversized = files.find((file) => file.size > 50 * 1024 * 1024)
  if (oversized) {
    toast.error(`文件「${oversized.name}」超过 50MB 限制`)
    return []
  }

  return files
}

function handleDrop(event: DragEvent) {
  isDragOver.value = false

  if (isUploading.value) {
    return
  }

  const files = normalizeFiles(Array.from(event.dataTransfer?.files ?? []))
  if (!files.length) {
    return
  }

  void handleUploadFiles(files)
}

function handleFileInputChange(event: Event) {
  const target = event.target as HTMLInputElement
  const files = normalizeFiles(Array.from(target.files ?? []))
  if (!files.length) {
    target.value = ''
    return
  }

  void handleUploadFiles(files)
  target.value = ''
}

function getFileName(item: KnowledgeFile) {
  return item.filename || uploadedFiles.value.find((file) => file.id === item.file_id)?.filename || item.file_id
}

function getFileExtension(filename: string) {
  const segments = filename.split('.')
  return segments.length > 1 ? segments.at(-1)?.toLowerCase() ?? 'file' : 'file'
}

function getFileBadgeClass(filename: string) {
  const extension = getFileExtension(filename)

  if (extension === 'md' || extension === 'markdown') {
    return 'bg-blue-50 text-blue-700 ring-1 ring-blue-100 dark:bg-blue-950/40 dark:text-blue-200 dark:ring-blue-900/50'
  }

  if (extension === 'pdf') {
    return 'bg-rose-50 text-rose-700 ring-1 ring-rose-100 dark:bg-rose-950/40 dark:text-rose-200 dark:ring-rose-900/50'
  }

  if (extension === 'doc' || extension === 'docx') {
    return 'bg-amber-50 text-amber-700 ring-1 ring-amber-100 dark:bg-amber-950/40 dark:text-amber-200 dark:ring-amber-900/50'
  }

  return 'bg-gray-100 text-gray-600 ring-1 ring-gray-200 dark:bg-gray-800 dark:text-gray-300 dark:ring-gray-700'
}

function getFileTypeLabel(filename: string) {
  const extension = getFileExtension(filename)
  return extension === 'file' ? 'FILE' : extension.toUpperCase()
}

function getFileChunkCount(file: KnowledgeFile) {
  if (typeof file.chunk_count === 'number') {
    return file.chunk_count
  }
  const value = file.process_result?.chunk_count
  if (typeof value === 'number') {
    return value
  }
  if (typeof value === 'string') {
    const parsed = Number.parseInt(value, 10)
    return Number.isFinite(parsed) ? parsed : 0
  }
  return 0
}

function getFileIndexedAt(file: KnowledgeFile) {
  if (typeof file.indexed_at === 'number') {
    return file.indexed_at
  }
  const value = file.process_result?.indexed_at
  if (typeof value === 'number') {
    return value
  }
  if (typeof value === 'string') {
    const parsed = Number.parseInt(value, 10)
    return Number.isFinite(parsed) ? parsed : null
  }
  return null
}

function getFileEmbeddingError(file: KnowledgeFile) {
  if (file.embedding_error) {
    return file.embedding_error
  }
  const value = file.process_result?.embedding_error
  return typeof value === 'string' ? value : ''
}

function getFileEffectiveStatus(file: KnowledgeFile) {
  return file.process_status || file.status || 'unknown'
}

function getFileStatusMeta(file: KnowledgeFile) {
  const status = getFileEffectiveStatus(file)
  if (status === 'indexed') {
    return {
      label: '已向量化',
      className: 'bg-emerald-50 text-emerald-700 ring-emerald-100 dark:bg-emerald-950/40 dark:text-emerald-200 dark:ring-emerald-900/50',
    }
  }
  if (status === 'processing') {
    return {
      label: '处理中',
      className: 'bg-blue-50 text-blue-700 ring-blue-100 dark:bg-blue-950/40 dark:text-blue-200 dark:ring-blue-900/50',
    }
  }
  if (status === 'embedding_failed' || status === 'failed') {
    return {
      label: '索引失败',
      className: 'bg-red-50 text-red-700 ring-red-100 dark:bg-red-950/40 dark:text-red-200 dark:ring-red-900/50',
    }
  }
  if (status === 'parsed') {
    return {
      label: '已解析',
      className: 'bg-amber-50 text-amber-700 ring-amber-100 dark:bg-amber-950/40 dark:text-amber-200 dark:ring-amber-900/50',
    }
  }
  return {
    label: status,
    className: 'bg-gray-100 text-gray-600 ring-gray-200 dark:bg-gray-800 dark:text-gray-300 dark:ring-gray-700',
  }
}

function canRetryKnowledgeFile(file: KnowledgeFile) {
  return ['embedding_failed', 'failed', 'parsed'].includes(getFileEffectiveStatus(file))
}

function isRetryingFile(fileId: string) {
  return retryingFileIds.value.includes(fileId)
}

function closeDrawer() {
  isDrawerOpen.value = false
}

function openKnowledge(item: KnowledgeBase) {
  isDrawerOpen.value = true

  if (selectedKnowledgeId.value === item.id) {
    void loadKnowledgeDetail(item.id)
    return
  }

  selectedKnowledgeId.value = item.id
}

watch(selectedKnowledgeId, (id) => {
  void loadKnowledgeDetail(id)
  void loadKnowledgeChunks(id)
  retrievalDebugResult.value = null
  retrievalDebugError.value = ''
})

watch(isDrawerOpen, (open) => {
  if (!open) {
    detailError.value = ''
  }
})

onMounted(() => {
  void loadKnowledgeBases()
})
</script>

<template>
  <div class="flex h-full w-full flex-col bg-[radial-gradient(circle_at_top,_rgba(191,219,254,0.22),_transparent_32%),linear-gradient(180deg,_#fcfcfd_0%,_#f8fafc_100%)] dark:bg-[linear-gradient(180deg,_#0b1120_0%,_#111827_100%)]">
    <WorkspaceTopNav />

    <div class="mx-auto flex w-full max-w-6xl flex-col gap-4 px-3 py-4 md:px-5">
      <div class="flex flex-col gap-3 px-1 md:flex-row md:items-center md:justify-between">
        <div class="flex items-center gap-2">
          <h1 class="text-xl font-semibold text-gray-900 dark:text-gray-100">{{ t('knowledge.title') }}</h1>
          <div class="rounded-full bg-white/80 px-2.5 py-1 text-sm font-medium text-gray-500 ring-1 ring-gray-200/70 backdrop-blur dark:bg-gray-900/80 dark:text-gray-400 dark:ring-gray-800/80">
            {{ filteredKnowledgeBases.length || knowledgeBases.length }}
          </div>
        </div>

        <button
          type="button"
          class="self-end rounded-xl bg-blue-600 px-3 py-1.5 text-sm font-medium text-white shadow-sm shadow-blue-600/20 transition hover:bg-blue-500 dark:bg-blue-500 dark:hover:bg-blue-400"
          @click="showCreateForm = !showCreateForm"
        >
          {{ showCreateForm ? t('common.collapse') : t('knowledge.newKnowledge') }}
        </button>
      </div>

      <div class="rounded-[1.75rem] border border-white/70 bg-white/80 py-2 shadow-[0_10px_30px_rgba(15,23,42,0.05)] backdrop-blur dark:border-gray-800/80 dark:bg-gray-900/75">
        <div class="flex items-center px-3.5 pb-2 pt-0.5">
          <div class="mr-3 ml-1 self-center text-gray-400">
            <svg viewBox="0 0 20 20" fill="none" class="h-3.5 w-3.5" stroke="currentColor" stroke-width="1.75">
              <circle cx="9" cy="9" r="5.5" />
              <path d="m13.5 13.5 4 4" stroke-linecap="round" />
            </svg>
          </div>
          <input
            v-model="searchQuery"
            class="w-full bg-transparent py-1 text-sm outline-none"
            :placeholder="t('knowledge.searchPlaceholder')"
          />
          <button
            v-if="searchQuery"
            type="button"
            class="rounded-full p-1 text-gray-400 transition hover:bg-gray-100 dark:hover:bg-gray-800"
            @click="searchQuery = ''"
          >
            <svg viewBox="0 0 20 20" fill="none" class="h-3 w-3" stroke="currentColor" stroke-width="2">
              <path d="M5 5l10 10M15 5 5 15" stroke-linecap="round" />
            </svg>
          </button>
        </div>
      </div>

      <section
        v-if="showCreateForm"
        class="rounded-[1.75rem] border border-white/70 bg-white/85 p-6 shadow-[0_18px_40px_rgba(15,23,42,0.08)] backdrop-blur dark:border-gray-800/80 dark:bg-gray-950/85"
      >
        <h2 class="mb-4 text-lg font-semibold text-gray-900 dark:text-gray-100">{{ t('knowledge.createTitle') }}</h2>
        <form class="grid gap-4 md:grid-cols-[1fr_1.4fr_auto]" @submit.prevent="handleCreateKnowledge">
          <input
            v-model="createForm.name"
            :placeholder="t('knowledge.namePlaceholder')"
            class="rounded-2xl border border-gray-300 bg-white px-4 py-3 text-sm outline-none focus:border-blue-500 dark:border-gray-700 dark:bg-gray-900 dark:text-gray-100"
          />
          <input
            v-model="createForm.description"
            :placeholder="t('knowledge.descriptionPlaceholder')"
            class="rounded-2xl border border-gray-300 bg-white px-4 py-3 text-sm outline-none focus:border-blue-500 dark:border-gray-700 dark:bg-gray-900 dark:text-gray-100"
          />
          <button
            type="submit"
            class="rounded-2xl bg-blue-600 px-5 py-3 text-sm font-medium text-white hover:bg-blue-500 disabled:cursor-not-allowed disabled:opacity-60"
            :disabled="isSaving || !createForm.name.trim()"
          >
            {{ isSaving ? t('knowledge.creating') : t('common.create') }}
          </button>
        </form>
      </section>

      <div
        v-if="isLoading"
        class="flex justify-center rounded-[1.75rem] border border-white/70 bg-white/80 py-10 shadow-sm backdrop-blur dark:border-gray-800/80 dark:bg-gray-900/80"
      >
        <div class="text-sm text-gray-500 dark:text-gray-400">{{ t('knowledge.loading') }}</div>
      </div>

      <div
        v-else-if="loadError"
        class="rounded-[1.75rem] bg-red-50 px-5 py-4 text-sm text-red-600 dark:bg-red-950/40 dark:text-red-300"
      >
        {{ loadError }}
      </div>

      <div
        v-else-if="!filteredKnowledgeBases.length"
        class="flex flex-col items-center justify-center rounded-[1.75rem] border border-white/70 bg-white/80 py-16 text-center shadow-sm backdrop-blur dark:border-gray-800/80 dark:bg-gray-900/80"
      >
        <div class="mb-3 text-3xl">:/</div>
        <div class="text-lg font-medium text-gray-900 dark:text-gray-100">{{ t('knowledge.emptyTitle') }}</div>
        <div class="mt-1 text-xs text-gray-500 dark:text-gray-400">
          {{ t('knowledge.emptyDescription') }}
        </div>
      </div>

      <div
        v-else
        class="rounded-[1.9rem] border border-white/70 bg-white/75 p-3 shadow-[0_18px_40px_rgba(15,23,42,0.06)] backdrop-blur dark:border-gray-800/80 dark:bg-gray-900/75"
      >
        <div class="grid gap-4 md:grid-cols-2 xl:grid-cols-3">
          <button
            v-for="item in filteredKnowledgeBases"
            :key="item.id"
            type="button"
            class="group relative overflow-hidden rounded-[1.5rem] border text-left cursor-pointer transition-all duration-200 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-blue-500/25"
            :class="selectedKnowledgeId === item.id
              ? 'border-slate-300 bg-white shadow-[0_16px_36px_rgba(15,23,42,0.08)] dark:border-gray-700 dark:bg-gray-950'
              : 'border-gray-200 bg-white shadow-[0_8px_24px_rgba(15,23,42,0.05)] hover:border-gray-300 hover:shadow-[0_14px_28px_rgba(15,23,42,0.08)] dark:border-gray-800 dark:bg-gray-950 dark:hover:border-gray-700'"
            :aria-pressed="selectedKnowledgeId === item.id"
            @click="openKnowledge(item)"
          >
            <div class="relative h-full min-h-[17rem] overflow-hidden rounded-[1.4rem]">
              <div class="absolute inset-x-0 top-0 h-24 opacity-100" :style="getKnowledgeCoverStyle(item)"></div>
              <div class="absolute inset-x-0 top-24 h-px bg-slate-200/80 dark:bg-gray-800/80"></div>
              <div class="absolute right-5 top-4 h-16 w-16 rounded-full bg-slate-200/35 blur-2xl dark:bg-white/5"></div>

              <div class="relative flex h-full flex-col p-5">
                <div class="flex items-start justify-between gap-3">
                  <div class="flex min-w-0 items-center gap-3">
                    <div class="flex h-12 w-12 shrink-0 items-center justify-center rounded-[1rem] bg-white text-sm font-semibold text-slate-700 shadow-sm ring-1 ring-gray-200/80 dark:bg-gray-900 dark:text-gray-100 dark:ring-gray-700/80">
                      {{ getKnowledgeInitials(item.name) }}
                    </div>
                    <div class="min-w-0">
                      <div class="truncate text-[16px] font-semibold tracking-[-0.01em] text-slate-950 dark:text-gray-100">
                        {{ item.name }}
                      </div>
                      <div class="mt-1 truncate text-[11px] text-slate-500 dark:text-gray-400">
                        {{ item.id }}
                      </div>
                    </div>
                  </div>

                  <div class="shrink-0 rounded-full border border-white/90 bg-white/95 px-2.5 py-1 text-[11px] font-medium text-slate-600 shadow-sm dark:border-gray-700/80 dark:bg-gray-900/95 dark:text-gray-300">
                    {{ formatRelativeTime(item.updated_at) }}
                  </div>
                </div>

                <div class="mt-7 line-clamp-3 min-h-[5.25rem] text-[14px] leading-7 text-slate-600 dark:text-gray-300">
                  {{ item.description || t('common.noDescription') }}
                </div>

                <div class="mt-auto space-y-3 pt-5">
                  <div class="grid grid-cols-2 gap-3">
                    <div class="rounded-[1.1rem] border border-slate-200/90 bg-slate-50/90 px-3.5 py-3 dark:border-gray-800 dark:bg-gray-900/80">
                      <div class="flex items-center gap-2 text-slate-500 dark:text-gray-400">
                        <svg viewBox="0 0 20 20" fill="none" stroke="currentColor" stroke-width="1.8" class="h-4 w-4">
                          <path d="M4.75 4.75h10.5a1 1 0 0 1 1 1v8.5a1 1 0 0 1-1 1H4.75a1 1 0 0 1-1-1v-8.5a1 1 0 0 1 1-1Z" stroke-linejoin="round" />
                          <path d="M7.25 4.75V3.5m5.5 1.25V3.5" stroke-linecap="round" />
                        </svg>
                        <span class="text-[11px] font-medium uppercase tracking-[0.12em]">文件</span>
                      </div>
                      <div class="mt-2 text-lg font-semibold text-slate-900 dark:text-gray-100">
                        {{ getKnowledgeFileCount(item.id) }}
                      </div>
                      <div class="mt-1 text-xs text-slate-500 dark:text-gray-400">
                        已关联资料
                      </div>
                    </div>

                    <div class="rounded-[1.1rem] border border-slate-200/90 bg-slate-50/90 px-3.5 py-3 dark:border-gray-800 dark:bg-gray-900/80">
                      <div class="flex items-center justify-between gap-2">
                        <span class="text-[11px] font-medium uppercase tracking-[0.12em] text-slate-500 dark:text-gray-400">
                          完善度
                        </span>
                        <span class="text-sm font-semibold text-slate-800 dark:text-gray-200">
                          {{ getKnowledgeCompletion(item) }}%
                        </span>
                      </div>
                      <div class="mt-2 h-2 overflow-hidden rounded-full bg-slate-200 dark:bg-gray-800">
                        <div
                          class="h-full rounded-full bg-blue-500 transition-all duration-300 dark:bg-blue-400"
                          :style="{ width: `${getKnowledgeCompletion(item)}%` }"
                        ></div>
                      </div>
                      <div class="mt-2 text-xs text-slate-500 dark:text-gray-400">
                        描述与文件覆盖
                      </div>
                    </div>
                  </div>

                  <div class="flex items-center justify-between gap-3 border-t border-slate-200/80 pt-3 text-sm dark:border-gray-800">
                    <div class="inline-flex items-center gap-2 text-slate-600 dark:text-gray-300">
                      <span
                        class="h-2 w-2 rounded-full"
                        :class="selectedKnowledgeId === item.id ? 'bg-blue-500' : 'bg-slate-300 dark:bg-gray-600'"
                      ></span>
                      <span>{{ selectedKnowledgeId === item.id ? '当前查看中' : '点击查看详情' }}</span>
                    </div>
                    <svg viewBox="0 0 20 20" fill="none" stroke="currentColor" stroke-width="1.8" class="h-4 w-4 text-slate-400 transition-transform duration-200 group-hover:translate-x-0.5 dark:text-gray-500">
                      <path d="m8 5 5 5-5 5" stroke-linecap="round" stroke-linejoin="round" />
                    </svg>
                  </div>
                </div>
              </div>
            </div>
          </button>
        </div>
      </div>
    </div>

    <Transition
      enter-active-class="transition duration-300 ease-out"
      enter-from-class="opacity-0"
      enter-to-class="opacity-100"
      leave-active-class="transition duration-200 ease-in"
      leave-from-class="opacity-100"
      leave-to-class="opacity-0"
    >
      <div
        v-if="isDrawerOpen"
        class="fixed inset-0 z-40 bg-slate-900/18 backdrop-blur-[2px]"
        @click="closeDrawer"
      ></div>
    </Transition>

    <Transition
      enter-active-class="transition duration-300 ease-out"
      enter-from-class="translate-x-full opacity-0"
      enter-to-class="translate-x-0 opacity-100"
      leave-active-class="transition duration-200 ease-in"
      leave-from-class="translate-x-0 opacity-100"
      leave-to-class="translate-x-full opacity-0"
    >
      <aside
        v-if="isDrawerOpen"
        class="fixed inset-y-0 right-0 z-50 flex w-full max-w-3xl flex-col border-l border-white/50 bg-white/82 shadow-[0_20px_60px_rgba(15,23,42,0.18)] backdrop-blur-2xl dark:border-gray-800/70 dark:bg-gray-950/82"
      >
        <div class="flex items-center justify-between border-b border-gray-200/70 px-6 py-4 dark:border-gray-800/80">
          <div>
            <div class="text-xs font-medium uppercase tracking-[0.18em] text-gray-400 dark:text-gray-500">
              Knowledge Workspace
            </div>
            <div class="mt-1 text-lg font-semibold text-gray-950 dark:text-gray-100">
              {{ selectedKnowledge?.name || t('knowledge.title') }}
            </div>
          </div>
          <button
            type="button"
            class="inline-flex h-10 w-10 items-center justify-center rounded-full text-gray-500 transition hover:bg-gray-100 hover:text-gray-900 dark:hover:bg-gray-900 dark:hover:text-gray-100"
            @click="closeDrawer"
          >
            <svg viewBox="0 0 20 20" fill="none" stroke="currentColor" stroke-width="1.8" class="h-4 w-4">
              <path d="M5 5 15 15M15 5 5 15" stroke-linecap="round" />
            </svg>
          </button>
        </div>

        <div class="flex-1 overflow-y-auto px-6 py-6">
          <div v-if="isLoadingDetail" class="py-12 text-center text-sm text-gray-500 dark:text-gray-400">
            {{ t('knowledge.loadingDetail') }}
          </div>

          <div
            v-else-if="detailError"
            class="rounded-2xl bg-red-50 px-4 py-3 text-sm text-red-600 dark:bg-red-950/40 dark:text-red-300"
          >
            {{ detailError }}
          </div>

          <div v-else-if="selectedKnowledge" class="space-y-6">
            <section class="rounded-[1.75rem] border border-white/70 bg-white/78 p-5 shadow-sm backdrop-blur dark:border-gray-800/80 dark:bg-gray-900/72">
              <div class="flex flex-wrap items-start justify-between gap-4">
                <div class="min-w-0">
                  <div class="text-sm font-semibold text-gray-950 dark:text-gray-100">
                    {{ selectedKnowledge.name }}
                  </div>
                  <p class="mt-1 truncate text-xs text-gray-500 dark:text-gray-400">{{ selectedKnowledge.id }}</p>
                </div>

                <button
                  type="button"
                  class="inline-flex h-9 w-9 items-center justify-center rounded-full text-red-500 transition hover:bg-red-50 hover:text-red-600 dark:hover:bg-red-950/30"
                  :title="t('knowledge.deleteKnowledge')"
                  @click="handleDeleteKnowledge"
                >
                  <svg viewBox="0 0 20 20" fill="none" stroke="currentColor" stroke-width="1.8" class="h-4 w-4">
                    <path d="M7.25 3.75h5.5M4.75 6.25h10.5M8.25 8.75v5M11.75 8.75v5M6 6.25l.6 9.05a1.5 1.5 0 0 0 1.5 1.4h3.8a1.5 1.5 0 0 0 1.5-1.4l.6-9.05" stroke-linecap="round" stroke-linejoin="round" />
                  </svg>
                </button>
              </div>

              <div class="mt-5 grid gap-4 md:grid-cols-2">
                <label class="block">
                  <span class="mb-2 block text-sm font-medium text-gray-700 dark:text-gray-200">{{ t('common.name') }}</span>
                  <input
                    v-model="detailForm.name"
                    class="w-full rounded-2xl border border-gray-300 bg-white px-4 py-3 text-sm outline-none focus:border-blue-500 dark:border-gray-700 dark:bg-gray-900 dark:text-gray-100"
                  />
                </label>

                <label class="block">
                  <span class="mb-2 block text-sm font-medium text-gray-700 dark:text-gray-200">{{ t('common.description') }}</span>
                  <input
                    v-model="detailForm.description"
                    class="w-full rounded-2xl border border-gray-300 bg-white px-4 py-3 text-sm outline-none focus:border-blue-500 dark:border-gray-700 dark:bg-gray-900 dark:text-gray-100"
                  />
                </label>
              </div>

              <div class="mt-4 flex justify-end">
                <button
                  type="button"
                  class="rounded-2xl bg-blue-600 px-5 py-3 text-sm font-medium text-white hover:bg-blue-500 disabled:cursor-not-allowed disabled:opacity-60"
                  :disabled="isSaving"
                  @click="handleSaveKnowledge"
                >
                  {{ isSaving ? t('common.saving') : t('knowledge.saveDetail') }}
                </button>
              </div>
            </section>

            <section class="rounded-[1.75rem] border border-white/70 bg-white/78 p-5 shadow-sm backdrop-blur dark:border-gray-800/80 dark:bg-gray-900/72">
              <div class="mb-4 flex flex-wrap items-center justify-between gap-3">
                <div>
                  <h3 class="font-medium text-gray-900 dark:text-gray-100">{{ t('knowledge.filesTitle') }}</h3>
                  <p class="mt-1 text-sm text-gray-500 dark:text-gray-400">
                    {{ t('knowledge.filesDescription') }}
                  </p>
                </div>
                <div class="flex items-center gap-2">
                  <div class="rounded-full bg-gray-100 px-3 py-1 text-xs font-medium text-gray-600 dark:bg-gray-800 dark:text-gray-300">
                    {{ knowledgeFiles.length }} 个文件
                  </div>
                  <button
                    type="button"
                    class="rounded-xl border border-gray-300 px-3 py-2 text-xs font-medium text-gray-700 transition hover:border-blue-500 hover:text-blue-600 disabled:cursor-not-allowed disabled:opacity-60 dark:border-gray-700 dark:text-gray-200 dark:hover:border-blue-400 dark:hover:text-blue-300"
                    :disabled="isReindexing || !knowledgeFiles.length"
                    @click="handleReindexKnowledge"
                  >
                    {{ isReindexing ? '重建中...' : '重建索引' }}
                  </button>
                </div>
              </div>

              <label
                class="relative block overflow-hidden rounded-[1.5rem] border-2 border-dashed p-8 text-center transition"
                :class="isDragOver
                  ? 'border-blue-400 bg-blue-50/80 dark:border-blue-500 dark:bg-blue-950/20'
                  : 'border-gray-200 bg-[linear-gradient(180deg,_rgba(248,250,252,0.95),_rgba(241,245,249,0.95))] dark:border-gray-800 dark:bg-[linear-gradient(180deg,_rgba(17,24,39,0.88),_rgba(15,23,42,0.9))]'"
                @dragover.prevent="isDragOver = true"
                @dragleave.prevent="isDragOver = false"
                @drop.prevent="handleDrop"
              >
                <input
                  type="file"
                  multiple
                  class="hidden"
                  :disabled="isUploading"
                  @change="handleFileInputChange"
                />

                <div class="pointer-events-none absolute inset-x-10 top-4 h-20 rounded-full bg-white/40 blur-2xl dark:bg-blue-500/10"></div>

                <div class="relative flex flex-col items-center">
                  <div class="mb-4 flex h-16 w-16 items-center justify-center rounded-[1.4rem] bg-white/80 text-blue-600 shadow-sm ring-1 ring-white/60 backdrop-blur dark:bg-gray-900/80 dark:text-blue-300 dark:ring-gray-800">
                    <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" class="h-8 w-8">
                      <path d="M14.5 4H7a2 2 0 0 0-2 2v12a2 2 0 0 0 2 2h10a2 2 0 0 0 2-2V8.5L14.5 4Z" stroke-linejoin="round" />
                      <path d="M14 4v4.5h4.5M12 11v6M9 14l3-3 3 3" stroke-linecap="round" stroke-linejoin="round" />
                    </svg>
                  </div>
                  <div class="text-sm font-medium text-gray-900 dark:text-gray-100">
                    {{ isUploading ? '正在上传文件...' : '拖拽文件到这里，或点击选择文件' }}
                  </div>
                  <div class="mt-2 max-w-md text-xs leading-6 text-gray-500 dark:text-gray-400">
                    支持将 Markdown、PDF、Word 等资料直接拖进来，悬浮时边框会高亮。
                  </div>
                </div>
              </label>

              <div class="mt-4 flex flex-col gap-3 md:flex-row">
                <div class="min-w-0 flex-1">
                  <AppSelect v-model="selectedFileId" :options="attachableFileOptions" />
                </div>
                <button
                  type="button"
                  class="rounded-2xl border border-gray-300 px-4 py-3 text-sm text-gray-700 hover:border-blue-500 hover:text-blue-600 disabled:cursor-not-allowed disabled:opacity-60 dark:border-gray-700 dark:text-gray-200 dark:hover:border-blue-400 dark:hover:text-blue-300"
                  :disabled="!selectedFileId"
                  @click="handleAttachSelectedFile"
                >
                  {{ t('knowledge.addFile') }}
                </button>
              </div>

              <div
                v-if="!knowledgeFiles.length"
                class="mt-5 rounded-2xl bg-gray-50 px-4 py-6 text-center text-sm text-gray-500 dark:bg-gray-900 dark:text-gray-400"
              >
                {{ t('knowledge.noFiles') }}
              </div>

              <div v-else class="mt-5 space-y-3">
                <div
                  v-for="file in knowledgeFiles"
                  :key="`${file.knowledge_id}-${file.file_id}`"
                  class="group rounded-2xl border border-gray-200 bg-white/80 px-4 py-3 transition hover:border-gray-300 hover:bg-white dark:border-gray-800 dark:bg-gray-950/70 dark:hover:border-gray-700"
                >
                  <div class="flex flex-wrap items-start justify-between gap-3">
                    <div class="flex min-w-0 items-start gap-3">
                      <span
                        class="inline-flex h-10 min-w-10 items-center justify-center rounded-xl px-2 text-[11px] font-semibold"
                        :class="getFileBadgeClass(getFileName(file))"
                      >
                        {{ getFileTypeLabel(getFileName(file)) }}
                      </span>

                      <div class="min-w-0">
                        <div class="truncate font-medium text-gray-900 dark:text-gray-100">{{ getFileName(file) }}</div>
                        <div class="mt-2 flex flex-wrap items-center gap-2 text-xs text-gray-500 dark:text-gray-400">
                          <span
                            class="inline-flex items-center rounded-full px-2 py-0.5 font-medium ring-1"
                            :class="getFileStatusMeta(file).className"
                          >
                            {{ getFileStatusMeta(file).label }}
                          </span>
                          <span>{{ getFileChunkCount(file) }} chunks</span>
                          <span v-if="getFileIndexedAt(file)">
                            最近索引 {{ formatOptionalDateTime(getFileIndexedAt(file)) }}
                          </span>
                          <span v-else>
                            加入于 {{ formatDateTime(file.created_at) }}
                          </span>
                        </div>
                      </div>
                    </div>

                    <div class="flex items-center gap-2">
                      <button
                        v-if="canRetryKnowledgeFile(file)"
                        type="button"
                        class="rounded-xl border border-gray-300 px-3 py-2 text-xs font-medium text-gray-700 transition hover:border-blue-500 hover:text-blue-600 disabled:cursor-not-allowed disabled:opacity-60 dark:border-gray-700 dark:text-gray-200 dark:hover:border-blue-400 dark:hover:text-blue-300"
                        :disabled="isRetryingFile(file.file_id)"
                        @click="handleRetryKnowledgeFile(file.file_id)"
                      >
                        {{ isRetryingFile(file.file_id) ? '重试中...' : '重试' }}
                      </button>
                      <button
                        type="button"
                        class="inline-flex h-9 w-9 items-center justify-center rounded-full text-gray-400 opacity-0 transition group-hover:opacity-100 hover:bg-red-50 hover:text-red-500 dark:hover:bg-red-950/30"
                        :title="t('common.remove')"
                        @click="handleRemoveKnowledgeFile(file.file_id)"
                      >
                        <svg viewBox="0 0 20 20" fill="none" stroke="currentColor" stroke-width="1.8" class="h-4 w-4">
                          <path d="M7.25 3.75h5.5M4.75 6.25h10.5M8.25 8.75v5M11.75 8.75v5M6 6.25l.6 9.05a1.5 1.5 0 0 0 1.5 1.4h3.8a1.5 1.5 0 0 0 1.5-1.4l.6-9.05" stroke-linecap="round" stroke-linejoin="round" />
                        </svg>
                      </button>
                    </div>
                  </div>

                  <div
                    v-if="getFileEmbeddingError(file)"
                    class="mt-3 rounded-xl bg-red-50 px-3 py-2 text-xs leading-5 text-red-700 dark:bg-red-950/30 dark:text-red-200"
                  >
                    {{ getFileEmbeddingError(file) }}
                  </div>
                </div>
              </div>
            </section>

            <section class="rounded-[1.75rem] border border-white/70 bg-white/78 p-5 shadow-sm backdrop-blur dark:border-gray-800/80 dark:bg-gray-900/72">
              <div class="mb-4 flex flex-wrap items-center justify-between gap-3">
                <div>
                  <h3 class="font-medium text-gray-900 dark:text-gray-100">分块预览</h3>
                  <p class="mt-1 text-sm text-gray-500 dark:text-gray-400">
                    查看当前知识库实际切出来的 chunk，确认切片内容和边界是否合理。
                  </p>
                </div>
                <div class="rounded-full bg-gray-100 px-3 py-1 text-xs font-medium text-gray-600 dark:bg-gray-800 dark:text-gray-300">
                  {{ knowledgeChunks.length }} 个 chunk
                </div>
              </div>

              <div class="mb-4 flex justify-end">
                <button
                  type="button"
                  class="rounded-xl border border-gray-300 px-3 py-2 text-xs font-medium text-gray-700 transition hover:border-blue-500 hover:text-blue-600 disabled:cursor-not-allowed disabled:opacity-60 dark:border-gray-700 dark:text-gray-200 dark:hover:border-blue-400 dark:hover:text-blue-300"
                  :disabled="isLoadingChunks || !selectedKnowledge"
                  @click="selectedKnowledge && loadKnowledgeChunks(selectedKnowledge.id)"
                >
                  {{ isLoadingChunks ? '刷新中...' : '刷新分块' }}
                </button>
              </div>

              <div v-if="isLoadingChunks" class="rounded-2xl bg-gray-50 px-4 py-6 text-center text-sm text-gray-500 dark:bg-gray-900 dark:text-gray-400">
                正在加载分块预览...
              </div>

              <div v-else-if="chunkError" class="rounded-2xl bg-red-50 px-4 py-3 text-sm text-red-600 dark:bg-red-950/40 dark:text-red-300">
                {{ chunkError }}
              </div>

              <div v-else-if="!knowledgeChunks.length" class="rounded-2xl bg-gray-50 px-4 py-6 text-center text-sm text-gray-500 dark:bg-gray-900 dark:text-gray-400">
                当前还没有可预览的 chunk。通常意味着文件尚未完成索引，或该知识库里还没有文本内容。
              </div>

              <div v-else class="space-y-3">
                <div
                  v-for="chunk in knowledgeChunks"
                  :key="chunk.chunkId"
                  class="rounded-2xl border border-gray-200 bg-white/80 p-4 dark:border-gray-800 dark:bg-gray-950/70"
                >
                  <div class="flex flex-wrap items-center gap-2 text-xs text-gray-500 dark:text-gray-400">
                    <span class="rounded-full bg-blue-50 px-2.5 py-1 font-medium text-blue-700 dark:bg-blue-950/40 dark:text-blue-200">
                      chunk #{{ chunk.chunkNo }}
                    </span>
                    <span>{{ chunk.filename || chunk.fileId }}</span>
                    <span>·</span>
                    <span>{{ chunk.charCount }} 字符</span>
                    <span v-if="chunk.embeddingRef">· 已向量化</span>
                  </div>
                  <div class="mt-2 text-[11px] leading-5 text-gray-400 dark:text-gray-500">
                    file_id={{ chunk.fileId }}<span v-if="chunk.embeddingRef"> · embedding_ref={{ chunk.embeddingRef }}</span>
                  </div>
                  <div class="mt-3 whitespace-pre-wrap break-words text-sm leading-7 text-gray-800 dark:text-gray-200">
                    {{ chunk.contentText }}
                  </div>
                </div>
              </div>
            </section>

            <section class="rounded-[1.75rem] border border-white/70 bg-white/78 p-5 shadow-sm backdrop-blur dark:border-gray-800/80 dark:bg-gray-900/72">
              <div class="mb-4">
                <h3 class="font-medium text-gray-900 dark:text-gray-100">检索调试</h3>
                <p class="mt-1 text-sm text-gray-500 dark:text-gray-400">
                  直接对当前知识库发起一次检索，查看命中了哪些 chunk、分数多少、来源是否正确。
                </p>
              </div>

              <div class="flex flex-col gap-3 md:flex-row">
                <input
                  v-model="retrievalDebugQuery"
                  class="min-w-0 flex-1 rounded-2xl border border-gray-300 bg-white px-4 py-3 text-sm outline-none focus:border-blue-500 dark:border-gray-700 dark:bg-gray-900 dark:text-gray-100"
                  placeholder="例如：仓库管理模块有哪些用例"
                />
                <button
                  type="button"
                  class="rounded-2xl bg-slate-900 px-5 py-3 text-sm font-medium text-white hover:bg-slate-800 disabled:cursor-not-allowed disabled:opacity-60 dark:bg-white dark:text-slate-900 dark:hover:bg-gray-100"
                  :disabled="isRunningRetrievalDebug || !retrievalDebugQuery.trim()"
                  @click="handleRunRetrievalDebug"
                >
                  {{ isRunningRetrievalDebug ? '检索中...' : '开始调试' }}
                </button>
              </div>

              <div v-if="retrievalDebugError" class="mt-4 rounded-2xl bg-red-50 px-4 py-3 text-sm text-red-600 dark:bg-red-950/40 dark:text-red-300">
                {{ retrievalDebugError }}
              </div>

              <div
                v-else-if="retrievalDebugResult && !retrievalDebugResult.items.length"
                class="mt-4 rounded-2xl bg-gray-50 px-4 py-6 text-center text-sm text-gray-500 dark:bg-gray-900 dark:text-gray-400"
              >
                没有命中结果。可以继续尝试调整提问方式，或先检查 chunk 预览内容是否完整。
              </div>

              <div v-else-if="retrievalDebugResult" class="mt-4 space-y-3">
                <div class="text-xs text-gray-500 dark:text-gray-400">
                  共命中 {{ retrievalDebugResult.resultCount }} 条结果
                </div>

                <div
                  v-for="(item, index) in retrievalDebugResult.items"
                  :key="`${index}-${item.metadata?.embedding_ref ?? 'match'}`"
                  class="rounded-2xl border border-gray-200 bg-white/80 p-4 dark:border-gray-800 dark:bg-gray-950/70"
                >
                  <div class="flex flex-wrap items-center gap-2 text-xs text-gray-500 dark:text-gray-400">
                    <span class="rounded-full bg-emerald-50 px-2.5 py-1 font-medium text-emerald-700 dark:bg-emerald-950/40 dark:text-emerald-200">
                      score {{ typeof item.score === 'number' ? item.score.toFixed(3) : '--' }}
                    </span>
                    <span>{{ String(item.metadata?.filename ?? item.metadata?.file_id ?? '-') }}</span>
                    <span>·</span>
                    <span>chunk #{{ String(item.metadata?.chunk_no ?? '-') }}</span>
                  </div>
                  <div class="mt-3 whitespace-pre-wrap break-words text-sm leading-7 text-gray-800 dark:text-gray-200">
                    {{ item.content }}
                  </div>
                  <div class="mt-3 rounded-xl bg-gray-50 px-3 py-2 text-[11px] leading-5 text-gray-500 dark:bg-gray-900 dark:text-gray-400">
                    <div>knowledge_id: {{ String(item.metadata?.knowledge_id ?? '-') }}</div>
                    <div>file_id: {{ String(item.metadata?.file_id ?? '-') }}</div>
                    <div>embedding_ref: {{ String(item.metadata?.embedding_ref ?? '-') }}</div>
                    <div>neighbor_expanded: {{ String(item.metadata?.neighbor_expanded ?? false) }}</div>
                  </div>
                </div>
              </div>
            </section>
          </div>
        </div>
      </aside>
    </Transition>
  </div>
</template>
