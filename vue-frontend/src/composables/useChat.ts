import { fileApi } from '@/api/files'
import { chatApi, normalizeChatTitle } from '@/api/chats'
import { getFileContentUrl } from '@/api/client'
import type { ApiError, Chat, ChatCompletionRequest, ChatCompressionEvent, ChatContextStatus, ChatFile, ChatHistory, ChatListItem, FileRecord, FlatMessage, MessageNode, Model, StreamDelta } from '@/types'
import { useDialog } from '@/composables/useDialog'
import { useAuthStore } from '@/stores/auth'
import { useChatStore } from '@/stores/chat'
import { useMembershipStore } from '@/stores/membership'
import { useModelStore } from '@/stores/model'
import { usePromptLibrary } from '@/composables/usePromptLibrary'
import { computed, ref, watch } from 'vue'
import { resolvePromptCommand } from '@/utils/promptCommands'
import { useSSE } from './useSSE'

function getErrorMessage(error: unknown) {
  if (typeof error === 'object' && error !== null && 'detail' in error) {
    const detail = (error as ApiError).detail
    return Array.isArray(detail) ? detail.map((item) => item.msg).join('，') : detail
  }

  if (error instanceof Error) {
    return error.message
  }

  return '操作失败，请重试'
}

function parsePositiveInt(value: unknown) {
  if (typeof value === 'number' && Number.isFinite(value) && value > 0) {
    return Math.floor(value)
  }

  if (typeof value === 'string') {
    const parsed = Number.parseInt(value.trim(), 10)
    if (Number.isFinite(parsed) && parsed > 0) {
      return parsed
    }
  }

  return null
}

function resolveModelContextParams(model: Model | null | undefined) {
  const contextWindow = [
    model?.params?.context_window,
    model?.params?.max_context_tokens,
    model?.meta?.context_window,
    model?.info?.meta?.context_window,
  ]
    .map(parsePositiveInt)
    .find((value) => value !== null) ?? null

  const maxTokens = [
    model?.params?.max_tokens,
    model?.meta?.max_tokens,
    model?.info?.meta?.max_tokens,
  ]
    .map(parsePositiveInt)
    .find((value) => value !== null) ?? null

  return { contextWindow, maxTokens }
}

function resolveModelReasoningEffort(model: Model | null | undefined) {
  const value = model?.params?.reasoning_effort ?? model?.meta?.reasoning_effort ?? model?.info?.meta?.reasoning_effort
  if (typeof value !== 'string') {
    return null
  }

  const normalized = value.trim().toLowerCase()
  return ['low', 'medium', 'high', 'xhigh'].includes(normalized) ? normalized : null
}

const STREAM_RESUME_STORAGE_PREFIX = 'qyu.chat.stream.'
const STREAM_RESUME_DELAYS = [500, 1500, 3000]

interface StreamResumeState {
  streamId: string
  lastSeq: number
  chatId: string
  assistantMessageId: string
}

function streamResumeKey(chatId: string, assistantMessageId: string) {
  return `${STREAM_RESUME_STORAGE_PREFIX}${chatId}:${assistantMessageId}`
}

function saveStreamResumeState(state: StreamResumeState) {
  window.localStorage.setItem(streamResumeKey(state.chatId, state.assistantMessageId), JSON.stringify(state))
}

function loadStreamResumeState(chatId: string, assistantMessageId: string) {
  const raw = window.localStorage.getItem(streamResumeKey(chatId, assistantMessageId))
  if (!raw) {
    return null
  }

  try {
    const parsed = JSON.parse(raw) as Partial<StreamResumeState>
    if (
      parsed.chatId === chatId
      && parsed.assistantMessageId === assistantMessageId
      && typeof parsed.streamId === 'string'
      && parsed.streamId
      && typeof parsed.lastSeq === 'number'
    ) {
      return parsed as StreamResumeState
    }
  } catch {
    // ignore corrupt persisted stream state
  }

  clearStreamResumeState(chatId, assistantMessageId)
  return null
}

function pendingStreamResumeStates(chatId: string) {
  const prefix = `${STREAM_RESUME_STORAGE_PREFIX}${chatId}:`
  const states: StreamResumeState[] = []
  for (let index = 0; index < window.localStorage.length; index += 1) {
    const key = window.localStorage.key(index)
    if (!key?.startsWith(prefix)) {
      continue
    }
    const assistantMessageId = key.slice(prefix.length)
    const state = loadStreamResumeState(chatId, assistantMessageId)
    if (state) {
      states.push(state)
    }
  }
  return states
}

function clearStreamResumeState(chatId: string, assistantMessageId: string) {
  window.localStorage.removeItem(streamResumeKey(chatId, assistantMessageId))
}

function wait(ms: number) {
  return new Promise((resolve) => window.setTimeout(resolve, ms))
}

function cloneHistory(history?: ChatHistory | null): ChatHistory {
  if (!history) {
    return {
      currentId: null,
      messages: {},
    }
  }

  const messages: Record<string, MessageNode> = {}
  for (const [messageId, message] of Object.entries(history.messages ?? {})) {
    messages[messageId] = {
      ...message,
      childrenIds: [...(message.childrenIds ?? [])],
      files: message.files ? [...message.files] : [],
      info: message.info ? { ...message.info } : undefined,
      usage: message.usage ? { ...message.usage } : null,
      done: message.done ?? true,
    }
  }

  return {
    currentId: history.currentId ?? null,
    messages,
  }
}

function normalizeFlatMessages(messages: FlatMessage[] | undefined) {
  return (messages ?? []).map((message, index) => ({
    ...message,
    childrenIds: [...(message.childrenIds ?? [])],
    files: message.files ? [...message.files] : [],
    info: message.info ? { ...message.info } : undefined,
    usage: message.usage ? { ...message.usage } : null,
    done: message.done ?? true,
    depth: message.depth ?? index,
  }))
}

function normalizeChatFile(file: unknown): ChatFile | null {
  if (!file || typeof file !== 'object') {
    return null
  }
  const record = file as Record<string, unknown>
  const id = typeof record.id === 'string' ? record.id : ''
  if (!id) {
    return null
  }
  const contentType = typeof record.content_type === 'string'
    ? record.content_type
    : typeof record.contentType === 'string'
      ? record.contentType
      : 'application/octet-stream'
  return {
    id,
    filename: typeof record.filename === 'string' ? record.filename : id,
    content_type: contentType,
    size: typeof record.size === 'number' ? record.size : 0,
    url: typeof record.url === 'string' ? record.url : undefined,
    status: typeof record.status === 'string' ? record.status : undefined,
  }
}

function appendUniqueChatFile(files: ChatFile[] | undefined, file: ChatFile) {
  const next = [...(files ?? [])]
  if (!next.some((item) => item.id === file.id)) {
    next.push(file)
  }
  return next
}

function buildHistoryFromFlatMessages(messages: FlatMessage[]) {
  const normalized = normalizeFlatMessages(messages)
  const record: Record<string, MessageNode> = {}

  for (const message of normalized) {
    const { depth: _depth, ...messageNode } = message
    record[message.id] = {
      ...messageNode,
      childrenIds: [...message.childrenIds],
    }
  }

  for (const message of Object.values(record)) {
    if (!message.parentId) {
      continue
    }

    const parent = record[message.parentId]
    if (parent && !parent.childrenIds.includes(message.id)) {
      parent.childrenIds.push(message.id)
    }
  }

  return {
    currentId: normalized.at(-1)?.id ?? null,
    messages: record,
  }
}

function mergeUniqueIds(currentIds: string[] | undefined, incomingIds: string[] | undefined) {
  const ids: string[] = []
  for (const id of [...(currentIds ?? []), ...(incomingIds ?? [])]) {
    if (id && !ids.includes(id)) {
      ids.push(id)
    }
  }
  return ids
}

function upsertMessagesIntoHistory(history: ChatHistory, messages: FlatMessage[]) {
  const normalized = normalizeFlatMessages(messages)

  for (const message of normalized) {
    const { depth: _depth, modelItem: _modelItem, ...messageNode } = message
    const existing = history.messages[message.id]
    history.messages[message.id] = {
      ...existing,
      ...messageNode,
      childrenIds: mergeUniqueIds(existing?.childrenIds, message.childrenIds),
    }
  }

  for (const message of normalized) {
    if (!message.parentId) {
      continue
    }

    const parent = history.messages[message.parentId]
    if (parent && !parent.childrenIds.includes(message.id)) {
      parent.childrenIds.push(message.id)
    }
  }
}

function sortMessageIds(history: ChatHistory, ids: string[]) {
  return [...ids].sort((left, right) => {
    const leftTimestamp = history.messages[left]?.timestamp ?? 0
    const rightTimestamp = history.messages[right]?.timestamp ?? 0
    return leftTimestamp - rightTimestamp
  })
}

function getRootMessageIds(history: ChatHistory) {
  const ids = Object.keys(history.messages).filter((messageId) => !history.messages[messageId]?.parentId)
  return sortMessageIds(history, ids)
}

function getLatestChildId(history: ChatHistory, parentId: string) {
  const parent = history.messages[parentId]
  if (!parent?.childrenIds.length) {
    return null
  }

  const childIds = sortMessageIds(history, parent.childrenIds)
  return childIds.at(-1) ?? null
}

function resolveLeafId(history: ChatHistory, startId: string | null) {
  if (!startId) {
    const roots = getRootMessageIds(history)
    const lastRootId = roots.at(-1) ?? null
    if (!lastRootId) {
      return null
    }

    return resolveLeafId(history, lastRootId)
  }

  let currentId: string | null = startId
  while (currentId) {
    const nextId = getLatestChildId(history, currentId)
    if (!nextId) {
      return currentId
    }
    currentId = nextId
  }

  return null
}

function getCurrentBranchIds(history: ChatHistory) {
  const currentId = resolveLeafId(history, history.currentId)
  return getBranchIdsFromLeaf(history, currentId)
}

function getBranchIdsFromLeaf(history: ChatHistory, leafId: string | null) {
  const branchIds: string[] = []
  const visited = new Set<string>()
  let pointer = leafId

  while (pointer && !visited.has(pointer)) {
    const message = history.messages[pointer]
    if (!message) {
      break
    }

    branchIds.unshift(pointer)
    visited.add(pointer)
    pointer = message.parentId
  }

  return branchIds
}

function buildVisibleMessages(history: ChatHistory, getModelById: (id: string) => Model | undefined) {
  return getCurrentBranchIds(history).map((messageId, depth) => {
    const message = history.messages[messageId]
    const modelItem = message.model ? getModelById(message.model) ?? null : null

    return {
      ...message,
      modelItem,
      depth,
    } satisfies FlatMessage
  })
}

function buildAllMessages(history: ChatHistory, getModelById: (id: string) => Model | undefined) {
  const results: FlatMessage[] = []

  function walk(messageId: string, depth: number) {
    const message = history.messages[messageId]
    if (!message) {
      return
    }

    results.push({
      ...message,
      modelItem: message.model ? getModelById(message.model) ?? null : null,
      depth,
    })

    for (const childId of sortMessageIds(history, message.childrenIds)) {
      walk(childId, depth + 1)
    }
  }

  for (const rootId of getRootMessageIds(history)) {
    walk(rootId, 0)
  }

  return results
}

function toChatListItem(chat: Chat): ChatListItem {
  const now = Date.now()

  return {
    id: chat.id,
    title: normalizeChatTitle(chat.title),
    user_id: '',
    models: [...chat.models],
    updated_at: chat.updated_at ?? chat.timestamp ?? now,
    created_at: chat.created_at ?? chat.updated_at ?? chat.timestamp ?? now,
    archived: chat.archived ?? false,
    pinned: chat.pinned ?? false,
    share_id: chat.share_id ?? null,
    folder_id: chat.folder_id ?? null,
    tags: [...chat.tags],
  }
}

function isAbortError(error: unknown) {
  return (
    error instanceof DOMException && error.name === 'AbortError'
  ) || (error instanceof Error && /aborted/i.test(error.message))
}

function toChatFile(file: FileRecord): ChatFile {
  return {
    id: file.id,
    filename: file.filename,
    content_type: file.content_type || file.contentType || 'application/octet-stream',
    size: file.size,
    url: file.url || getFileContentUrl(file.id),
    status: file.status,
  }
}

function isMcpGenerationEvent(delta: StreamDelta) {
  return (delta.type === 'mcp_tool_start' || delta.type === 'mcp_tool_result')
    && ['image', 'audio', 'video'].includes(String(delta.media_type || delta.mediaType || delta.category || '').toLowerCase())
}

function isMcpToolEvent(delta: StreamDelta) {
  return (delta.type === 'mcp_tool_start' || delta.type === 'mcp_tool_result') && delta.category === 'tool'
}

function mcpEventMediaType(delta: StreamDelta) {
  const mediaType = String(delta.media_type || delta.mediaType || delta.category || 'image').toLowerCase()
  return ['image', 'audio', 'video'].includes(mediaType) ? mediaType : 'image'
}

function hasMediaReference(value: unknown, mediaType: string, path: string[] = []): boolean {
  if (typeof value === 'string') {
    const trimmed = value.trim()
    if (mediaType === 'image') {
      return trimmed.startsWith('http://') || trimmed.startsWith('https://') || trimmed.startsWith('data:image/')
    }
    if (trimmed.startsWith(`data:${mediaType}/`)) {
      return true
    }
    if (!trimmed.startsWith('http://') && !trimmed.startsWith('https://')) {
      return false
    }
    const keyHint = path[path.length - 1]?.toLowerCase() ?? ''
    if (mediaType === 'video') {
      return keyHint.includes('video') || /\.(mp4|webm|mov|m4v|avi|mkv)([?#].*)?$/i.test(trimmed)
    }
    if (mediaType === 'audio') {
      return keyHint.includes('audio') || keyHint.includes('voice') || /\.(mp3|wav|m4a|aac|ogg|flac)([?#].*)?$/i.test(trimmed)
    }
    return false
  }
  if (Array.isArray(value)) {
    return value.some((item, index) => hasMediaReference(item, mediaType, [...path, String(index)]))
  }
  if (value && typeof value === 'object') {
    return Object.entries(value as Record<string, unknown>).some(([key, item]) => hasMediaReference(item, mediaType, [...path, key]))
  }
  return false
}

function hasTerminalGenerationStatus(value: unknown): boolean {
  if (value === null || value === undefined || typeof value !== 'object') {
    return false
  }
  if (Array.isArray(value)) {
    return value.some((item) => hasTerminalGenerationStatus(item))
  }

  const record = value as Record<string, unknown>
  const rawStatus = record.status ?? record.task_status ?? record.taskStatus ?? record.state ?? record.task_state ?? record.taskState
  const status = typeof rawStatus === 'string' ? rawStatus.trim().toLowerCase() : ''
  if (['failed', 'failure', 'error', 'errored', 'cancelled', 'canceled', 'rejected'].includes(status)) {
    return false
  }
  if (['completed', 'complete', 'done', 'finished', 'success', 'succeeded', 'generated'].includes(status)) {
    return true
  }
  return Object.values(record).some((item) => hasTerminalGenerationStatus(item))
}

function hasPendingGenerationTask(value: unknown, mediaType = 'image'): boolean {
  if (value === null || value === undefined) {
    return false
  }
  if (typeof value === 'string') {
    return false
  }
  if (Array.isArray(value)) {
    return value.some((item) => hasPendingGenerationTask(item, mediaType))
  }
  if (typeof value !== 'object') {
    return false
  }

  const record = value as Record<string, unknown>
  const hasTaskId = ['id', 'task_id', 'taskId', 'job_id', 'jobId', 'request_id', 'requestId'].some((key) => (
    typeof record[key] === 'string' || typeof record[key] === 'number'
  ))
  const rawStatus = record.status ?? record.task_status ?? record.taskStatus ?? record.state ?? record.task_state ?? record.taskState
  const status = typeof rawStatus === 'string' ? rawStatus.trim().toLowerCase() : ''
  if (hasTaskId) {
    if (['pending', 'running', 'processing', 'queued', 'submitted', 'created', 'in_progress', 'in-progress', 'waiting'].includes(status)) {
      return true
    }
    if (['completed', 'complete', 'done', 'finished', 'success', 'succeeded', 'generated', 'failed', 'failure', 'error', 'errored', 'cancelled', 'canceled', 'rejected'].includes(status)) {
      return false
    }
    return !hasMediaReference(record, mediaType)
  }
  return Object.values(record).some((item) => hasPendingGenerationTask(item, mediaType))
}

function normalizeMcpGenerationStatus(delta: StreamDelta): McpImageGenerationEvent['status'] {
  const mediaType = mcpEventMediaType(delta)
  if (delta.type === 'mcp_tool_start') {
    return 'generating'
  }
  if (delta.failed || delta.status === 'error') {
    return 'error'
  }
  if (delta.status === 'unavailable') {
    return 'unavailable'
  }
  if (delta.status === 'pending' || hasPendingGenerationTask(delta.result, mediaType)) {
    return 'pending'
  }
  if (hasMediaReference(delta.result, mediaType) || delta.completed === true || hasTerminalGenerationStatus(delta.result)) {
    return 'done'
  }
  return 'pending'
}

export function useChat() {
  const chatStore = useChatStore()
  const authStore = useAuthStore()
  const modelStore = useModelStore()
  const membershipStore = useMembershipStore()
  const { getPromptByCommand } = usePromptLibrary()
  const { startStream, stopStream, isStreaming } = useSSE()
  const { prompt } = useDialog()

  const flatMessages = ref<FlatMessage[]>([])
  const selectedModel = ref<Model | null>(null)
  const isLoading = ref(false)
  const isGenerating = ref(false)
  const isUploadingFiles = ref(false)
  const isLoadingMoreMessages = ref(false)
  const hasMoreMessages = ref(false)
  const nextMessagesBefore = ref<number | null>(null)
  const loadError = ref('')
  const streamError = ref('')
  const contextStatus = ref<NonNullable<StreamDelta['context_status']> | null>(null)
  const compressionState = ref<ChatCompressionEvent | null>(null)
  const isContextStatusLoading = ref(false)
  const isRetrievingKnowledge = ref(false)
  const selectedKnowledgeIds = ref<string[]>([])
  const webSearchEnabled = ref(false)
  const settlingStreamIds = new Set<string>()

  const activeAssistantId = ref<string | null>(null)
  const requestController = ref<AbortController | null>(null)
  const stoppedByUser = ref(false)
  let pendingStreamContent = ''
  let streamFlushFrame: number | null = null

  const currentChat = computed(() => chatStore.currentChat)

  watch(
    () => selectedModel.value?.id,
    (modelId, previousModelId) => {
      const chat = chatStore.currentChat
      if (!modelId || modelId === previousModelId || !chat || isLoading.value) {
        return
      }
      syncChatModelParams(chat, selectedModel.value)
      if (chat.models[0] !== modelId || chat.models.length !== 1) {
        chat.models = [modelId]
        chatStore.updateChatInList(chat.id, {
          models: [...chat.models],
          updated_at: Date.now(),
        })
        void saveChatSnapshotForChat(chat)
      }
      void refreshContextStatus()
    }
  )

  watch(
    () => [
      modelStore.activeModels.map((model) => model.id).join('|'),
      membershipStore.isMeResolved,
      membershipStore.allowedModelIds.map((id) => id.trim().toLowerCase()).join('|'),
      chatStore.currentChat?.id ?? '',
    ],
    () => {
      const chat = chatStore.currentChat
      if (chat) {
        syncSelectedModel(chat)
        return
      }

      selectedModel.value = resolveDefaultUsableModel()
    },
    { immediate: true }
  )

  async function ensureModelsLoaded() {
    try {
      await modelStore.loadModels()
    } catch {
      if (!modelStore.models.length) {
        modelStore.setModels([])
      }
    } finally {
      modelStore.isLoading = false
    }
  }

  async function ensureMembershipLoaded() {
    if (!authStore.isAuthenticated || authStore.canAccessAdmin || membershipStore.isMeResolved) {
      return
    }

    await membershipStore.loadMe().catch(() => undefined)
  }

  function resolveDefaultUsableModel() {
    if (!membershipStore.isMeResolved) {
      return null
    }

    return modelStore.defaultAllowedModel(membershipStore.isModelAllowed) ?? modelStore.defaultModel
  }

  function resolveUsableModel(model: Model | null | undefined) {
    if (model && (authStore.canAccessAdmin || membershipStore.isModelAllowed(model.id))) {
      return model
    }
    return resolveDefaultUsableModel()
  }

  function syncSelectedModel(chat: Chat) {
    const preferredModelId = chat.models[0] ?? flatMessages.value.findLast((message) => !!message.model)?.model ?? null
    const preferredModel = preferredModelId ? modelStore.getModelById(preferredModelId) : null
    selectedModel.value = resolveUsableModel(preferredModel ?? selectedModel.value)
    if (selectedModel.value) {
      chat.models = [selectedModel.value.id]
    }
    syncChatModelParams(chat, selectedModel.value)
  }

  function syncChatModelParams(chat: Chat | null, model: Model | null | undefined) {
    if (!chat) {
      return
    }

    const modelParams = model?.params ?? model?.info?.params ?? {}
    const { contextWindow, maxTokens } = resolveModelContextParams(model)
    const reasoningEffort = resolveModelReasoningEffort(model)
    const params: Record<string, unknown> = {
      ...(chat.params ?? {}),
    }

    for (const key of ['upstream_id', 'upstreamId', 'model', 'base_model_id', 'baseModelId', 'endpoint']) {
      delete params[key]
    }

    for (const key of ['upstream_id', 'upstreamId', 'model', 'base_model_id', 'baseModelId', 'endpoint']) {
      if (modelParams[key] != null && modelParams[key] !== '') {
        params[key] = modelParams[key]
      }
    }

    if (model?.base_model_id && params.base_model_id == null && params.baseModelId == null) {
      params.base_model_id = model.base_model_id
    }

    if (model?.upstream_id && params.upstream_id == null && params.upstreamId == null) {
      params.upstream_id = model.upstream_id
    }

    if (contextWindow) {
      params.context_window = contextWindow
      params.max_context_tokens = contextWindow
    }

    if (maxTokens && params.max_tokens == null) {
      params.max_tokens = maxTokens
    }

    delete params.reasoning_effort
    if (reasoningEffort) {
      params.reasoning_effort = reasoningEffort
    }

    chat.params = params
  }

  function syncSelectedKnowledgeIds(chat: Chat | null) {
    selectedKnowledgeIds.value = Array.isArray(chat?.params?.knowledge_ids)
      ? (chat.params.knowledge_ids as string[]).filter((value): value is string => typeof value === 'string' && value.trim().length > 0)
      : []
  }

  function refreshVisibleMessages() {
    const chat = chatStore.currentChat
    if (!chat) {
      flatMessages.value = []
      return
    }

    flatMessages.value = buildVisibleMessages(chat.history, modelStore.getModelById)
    chat.messages = [...flatMessages.value]
  }

  function buildCurrentContextStatusPayload(chat: Chat, draftUserMessage?: MessageNode | null) {
    syncChatModelParams(chat, selectedModel.value)
    const leafId = draftUserMessage?.id
      ? draftUserMessage.id
      : resolveLeafId(chat.history, chat.history.currentId)

    return {
      chat_id: chat.id,
      model: selectedModel.value?.id ?? chat.models[0] ?? '',
      params: { ...(chat.params ?? {}) },
      messages: leafId ? buildCompletionMessages(leafId) : [],
      id: draftUserMessage ? draftUserMessage.id : undefined,
      parent_id: draftUserMessage?.parentId ?? null,
      user_message: draftUserMessage
        ? {
            id: draftUserMessage.id,
            role: 'user' as const,
            content: draftUserMessage.content,
            parentId: draftUserMessage.parentId,
            childrenIds: [...draftUserMessage.childrenIds],
          }
        : undefined,
    }
  }

  async function refreshContextStatus(draftUserMessage?: MessageNode | null) {
    const chat = chatStore.currentChat
    const modelId = selectedModel.value?.id ?? chat?.models[0]
    if (!chat || !modelId) {
      contextStatus.value = null
      return
    }

    isContextStatusLoading.value = true
    try {
      const status = await chatApi.getContextStatus(buildCurrentContextStatusPayload(chat, draftUserMessage))
      contextStatus.value = { ...status }
    } catch {
      if (!contextStatus.value) {
        contextStatus.value = null
      }
    } finally {
      isContextStatusLoading.value = false
    }
  }

  async function loadChat(chatId: string) {
    isLoading.value = true
    loadError.value = ''
    streamError.value = ''
    contextStatus.value = null
    compressionState.value = null
    isContextStatusLoading.value = false
    hasMoreMessages.value = false
    nextMessagesBefore.value = null

    try {
      const [chat] = await Promise.all([
        chatApi.get(chatId),
        ensureModelsLoaded(),
        ensureMembershipLoaded(),
      ])
      const history = Object.keys(chat.history?.messages ?? {}).length
        ? cloneHistory(chat.history)
        : buildHistoryFromFlatMessages(chat.messages)

      const normalizedChat: Chat = {
        ...chat,
        history,
        messages: normalizeFlatMessages(chat.messages),
        tags: [...(chat.tags ?? [])],
        files: [...(chat.files ?? [])],
        models: [...(chat.models ?? [])],
        params: { ...(chat.params ?? {}) },
        system: chat.system ?? '',
        title: normalizeChatTitle(chat.title),
        timestamp: chat.timestamp ?? chat.updated_at ?? Date.now(),
      }

      clearStaleMcpGenerationCards(normalizedChat)

      if (!normalizedChat.history.currentId) {
        normalizedChat.history.currentId = resolveLeafId(normalizedChat.history, null)
      }

      chatStore.setCurrentChat(normalizedChat)
      syncSelectedKnowledgeIds(normalizedChat)
      refreshVisibleMessages()
      hasMoreMessages.value = Boolean(chat.has_more_messages)
      nextMessagesBefore.value = chat.next_messages_before ?? null
      syncSelectedModel(normalizedChat)

      if (!chatStore.chatList.some((item) => item.id === normalizedChat.id)) {
        chatStore.prependChatList([toChatListItem(normalizedChat)])
      } else {
        chatStore.updateChatInList(normalizedChat.id, toChatListItem(normalizedChat))
      }
    } catch (error) {
      chatStore.setCurrentChat(null)
      syncSelectedKnowledgeIds(null)
      flatMessages.value = []
      contextStatus.value = null
      compressionState.value = null
      isContextStatusLoading.value = false
      hasMoreMessages.value = false
      nextMessagesBefore.value = null
      loadError.value = getErrorMessage(error)
      throw error
    } finally {
      isLoading.value = false
    }

    await refreshContextStatus()
    void resumePersistedStreamsForChat(chatId)
  }

  function clearStaleMcpGenerationCards(chat: Chat) {
    for (const message of Object.values(chat.history.messages)) {
      const imageState = message.info?.mcp_image_generation
      if (!imageState || typeof imageState !== 'object' || chatStore.isStreaming(message.id)) {
        continue
      }

      const status = (imageState as { status?: unknown }).status
      if (status !== 'generating' && status !== 'pending') {
        continue
      }

      const { mcp_image_generation: _removed, ...nextInfo } = message.info ?? {}
      message.info = Object.keys(nextInfo).length > 0 ? nextInfo : undefined
      if (!message.content.trim()) {
        message.error = '图像生成已中断，请重新发送请求。'
        message.done = true
      }
    }
  }

  function syncStreamMessageToCurrentChat(chatId: string, message: MessageNode) {
    const current = chatStore.currentChat
    if (!current || current.id !== chatId) {
      return
    }

    const currentMessage = current.history.messages[message.id]
    if (!currentMessage) {
      return
    }

    currentMessage.content = message.content
    currentMessage.done = message.done
    currentMessage.error = message.error
    currentMessage.usage = message.usage ? { ...message.usage } : null
    currentMessage.info = message.info ? { ...message.info } : undefined
    currentMessage.timestamp = message.timestamp
    currentMessage.model = message.model
    currentMessage.modelName = message.modelName
    currentMessage.childrenIds = [...message.childrenIds]
    currentMessage.files = message.files ? [...message.files] : []
  }

  function buildCompletionMessages(leafId: string) {
    const chat = chatStore.currentChat
    if (!chat) {
      return []
    }

    const payload: Array<{ role: string; content: string }> = []
    const branchIds = getBranchIdsFromLeaf(chat.history, leafId)

    for (const messageId of branchIds) {
      const message = chat.history.messages[messageId]
      if (!message || message.role === 'tool') {
        continue
      }

      payload.push({
        role: message.role,
        content: message.content,
      })
    }

    if (chat.system) {
      payload.unshift({
        role: 'system',
        content: chat.system,
      })
    }

    return payload
  }

  function createAssistantMessage(parentId: string) {
    const now = Date.now()
    const model = selectedModel.value

    return {
      id: crypto.randomUUID(),
      parentId,
      childrenIds: [],
      role: 'assistant',
      content: '',
      model: model?.id,
      modelName: model?.name,
      modelItem: model ?? null,
      timestamp: now,
      done: false,
      files: [],
      error: null,
      usage: null,
    } satisfies MessageNode
  }

  function attachMessage(parentId: string | null, message: MessageNode) {
    const chat = chatStore.currentChat
    if (!chat) {
      return
    }

    chat.history.messages[message.id] = message
    if (parentId) {
      const parent = chat.history.messages[parentId]
      if (parent && !parent.childrenIds.includes(message.id)) {
        parent.childrenIds.push(message.id)
      }
    }
  }

  function finalizeAssistantMessage(messageId: string, error?: string | null) {
    const chat = chatStore.currentChat
    if (!chat) {
      return
    }

    finalizeAssistantMessageInChat(chat, messageId, error)
  }

  function finalizeAssistantMessageInChat(chat: Chat, messageId: string, error?: string | null) {
    const message = chat.history.messages[messageId]
    if (!message) {
      return
    }

    message.done = true
    message.error = error ?? null
    chatStore.setStreaming(messageId, false)
    syncStreamMessageToCurrentChat(chat.id, message)
    refreshVisibleMessagesIfCurrent(chat.id)
  }

  function buildCompletedMessagesPayload(leafId: string) {
    const chat = chatStore.currentChat
    if (!chat) {
      return []
    }

    return getBranchIdsFromLeaf(chat.history, leafId)
      .map((messageId) => chat.history.messages[messageId])
      .filter((message): message is MessageNode => Boolean(message) && message.role !== 'tool')
      .map((message) => ({
        id: message.id,
        parentId: message.parentId,
        childrenIds: [...message.childrenIds],
        role: message.role,
        content: message.content,
        model: message.model,
        modelName: message.modelName,
        timestamp: message.timestamp,
        done: message.done,
        error: message.error,
        usage: message.usage ? { ...message.usage } : null,
        info: message.info ? { ...message.info } : undefined,
      }))
  }

  async function completeChatTurn(assistantMessageId: string) {
    const chat = chatStore.currentChat
    if (!chat || !selectedModel.value) {
      return
    }

    await completeChatTurnForChat(chat, selectedModel.value.id, assistantMessageId)
  }

  async function completeChatTurnForChat(chat: Chat, modelId: string, assistantMessageId: string) {
    try {
      const response = await chatApi.completed({
        model: modelId,
        chat_id: chat.id,
        id: assistantMessageId,
        messages: getBranchIdsFromLeaf(chat.history, assistantMessageId)
          .map((messageId) => chat.history.messages[messageId])
          .filter((message): message is MessageNode => Boolean(message) && message.role !== 'tool')
          .map((message) => ({
            id: message.id,
            parentId: message.parentId,
            childrenIds: [...message.childrenIds],
            role: message.role,
            content: message.content,
            model: message.model,
            modelName: message.modelName,
            timestamp: message.timestamp,
            done: message.done,
            error: message.error,
            usage: message.usage ? { ...message.usage } : null,
            info: message.info ? { ...message.info } : undefined,
          })),
      })

      const responseTitle = normalizeChatTitle(response.title, '')
      if (responseTitle && responseTitle !== chat.title) {
        chat.title = responseTitle
      }
      if (typeof response.updatedAt === 'number') {
        chat.updated_at = response.updatedAt * 1000
      }

      chatStore.updateChatInList(chat.id, {
        title: normalizeChatTitle(chat.title),
        updated_at: chat.updated_at ?? Date.now(),
        models: [...chat.models],
      })
    } catch {
      // completed 是收尾增强，不阻断主聊天流程。
    }
  }

  function refreshVisibleMessagesIfCurrent(chatId: string) {
    if (chatStore.currentChat?.id === chatId) {
      refreshVisibleMessages()
    }
  }

  function flushPendingStreamContent(message: MessageNode, chatId?: string) {
    if (!pendingStreamContent) {
      return
    }

    message.content += pendingStreamContent
    pendingStreamContent = ''
    if (chatId) {
      syncStreamMessageToCurrentChat(chatId, message)
      refreshVisibleMessagesIfCurrent(chatId)
      return
    }
    refreshVisibleMessages()
  }

  function cancelScheduledStreamFlush() {
    if (streamFlushFrame === null) {
      return
    }

    window.cancelAnimationFrame(streamFlushFrame)
    streamFlushFrame = null
  }

  function scheduleStreamFlush(message: MessageNode, chatId?: string) {
    if (streamFlushFrame !== null) {
      return
    }

    streamFlushFrame = window.requestAnimationFrame(() => {
      streamFlushFrame = null
      flushPendingStreamContent(message, chatId)
    })
  }

  function applyStreamDelta(delta: StreamDelta, assistantMessage: MessageNode, streamChatId: string) {
    if (isMcpGenerationEvent(delta)) {
      const previousInfo = assistantMessage.info ?? {}
      if (delta.clear_card) {
        const { mcp_image_generation: _removed, ...nextInfo } = previousInfo
        assistantMessage.info = Object.keys(nextInfo).length > 0 ? nextInfo : undefined
        syncStreamMessageToCurrentChat(streamChatId, assistantMessage)
        refreshVisibleMessagesIfCurrent(streamChatId)
        return
      }

      const archivedFile = normalizeChatFile(delta.archived_file)
      if (archivedFile) {
        assistantMessage.files = appendUniqueChatFile(assistantMessage.files, archivedFile)
      }

      assistantMessage.info = {
        ...previousInfo,
        mcp_image_generation: {
          status: normalizeMcpGenerationStatus(delta),
          category: delta.category,
          media_type: delta.media_type ?? delta.mediaType ?? delta.category,
          message: delta.error_message ?? delta.message,
          serverId: delta.server_id,
          serverName: delta.server_name,
          toolName: delta.tool_name,
          pollingToolName: delta.polling_tool_name,
          arguments: delta.arguments,
          result: delta.result,
          task_ids: delta.task_ids,
          taskIds: delta.taskIds,
          pollCount: delta.poll_count && delta.poll_count > 0 ? delta.poll_count : undefined,
          taskPending: delta.type === 'mcp_tool_result' && hasPendingGenerationTask(delta.result, mcpEventMediaType(delta)),
          completed: delta.completed,
          failed: delta.failed,
          timedOut: delta.timed_out,
          archivedFile: archivedFile ?? (previousInfo.mcp_image_generation as { archivedFile?: ChatFile } | undefined)?.archivedFile,
        },
      }
      syncStreamMessageToCurrentChat(streamChatId, assistantMessage)
      refreshVisibleMessagesIfCurrent(streamChatId)
      return
    }

    if (isMcpToolEvent(delta)) {
      const previousInfo = assistantMessage.info ?? {}
      assistantMessage.info = {
        ...previousInfo,
        mcp_tool_call: {
          status: delta.type === 'mcp_tool_start' ? 'running' : (delta.failed || delta.status === 'error') ? 'error' : 'done',
          message: delta.message,
          toolName: delta.tool_name,
          result: delta.result,
          completed: delta.type === 'mcp_tool_result',
          failed: delta.failed || delta.status === 'error',
          error_message: delta.error_message,
        },
      }
      syncStreamMessageToCurrentChat(streamChatId, assistantMessage)
      refreshVisibleMessagesIfCurrent(streamChatId)
      return
    }

    if (delta.context_compression) {
      compressionState.value = { ...delta.context_compression }
      return
    }

    if (delta.context_status) {
      contextStatus.value = { ...delta.context_status }
      if (delta.context_status.compressed) {
        compressionState.value = null
      }
      return
    }

    if (delta.knowledge_context) {
      assistantMessage.info = {
        ...(assistantMessage.info ?? {}),
        knowledge_context: delta.knowledge_context,
      }
      syncStreamMessageToCurrentChat(streamChatId, assistantMessage)
      isRetrievingKnowledge.value = false
      return
    }

    const chunk = delta.choices?.[0]?.delta?.content
    if (chunk) {
      isRetrievingKnowledge.value = false
      pendingStreamContent += chunk
      scheduleStreamFlush(assistantMessage, streamChatId)
    }

    if (delta.usage) {
      assistantMessage.usage = { ...delta.usage }
      syncStreamMessageToCurrentChat(streamChatId, assistantMessage)
    }
  }

  async function saveChatSnapshot() {
    const chat = chatStore.currentChat
    if (!chat) {
      return
    }

    await saveChatSnapshotForChat(chat)
  }

  async function saveChatSnapshotForChat(chat: Chat) {
    const isCurrentChat = chatStore.currentChat?.id === chat.id

    const timestamp = Date.now()
    chat.timestamp = timestamp
    chat.updated_at = timestamp
    chat.messages = isCurrentChat
      ? [...flatMessages.value]
      : buildVisibleMessages(chat.history, modelStore.getModelById)

    const payload = {
      chat: {
        id: chat.id,
        title: normalizeChatTitle(chat.title),
        models: [...chat.models],
        system: chat.system,
        params: { ...chat.params },
        history: cloneHistory(chat.history),
        messages: buildAllMessages(chat.history, modelStore.getModelById),
        messages_complete: !hasMoreMessages.value,
        tags: [...chat.tags],
        files: [...chat.files],
        timestamp,
      },
      folder_id: chat.folder_id ?? null,
    }

    try {
      const updated = await chatApi.update(chat.id, payload)
      const merged: Chat = {
        ...chat,
        ...updated,
        history: cloneHistory(updated.history ?? chat.history),
        tags: [...(updated.tags ?? chat.tags)],
        files: [...(updated.files ?? chat.files)],
        models: [...(updated.models ?? chat.models)],
        params: { ...(updated.params ?? chat.params) },
      }

      if (isCurrentChat) {
        chatStore.setCurrentChat(merged)
        syncSelectedKnowledgeIds(merged)
        refreshVisibleMessages()
      }
      chatStore.updateChatInList(merged.id, toChatListItem(merged))
    } catch {
      chatStore.updateChatInList(chat.id, {
        updated_at: timestamp,
        title: normalizeChatTitle(chat.title),
        models: [...chat.models],
      })
    }
  }

  async function loadMoreMessages() {
    const chat = chatStore.currentChat
    if (!chat || !hasMoreMessages.value || isLoadingMoreMessages.value) {
      return
    }

    isLoadingMoreMessages.value = true
    try {
      const page = await chatApi.getMessages(chat.id, nextMessagesBefore.value)
      if (chatStore.currentChat?.id !== chat.id) {
        return
      }
      const currentLeafId = resolveLeafId(chat.history, chat.history.currentId)
      upsertMessagesIntoHistory(chat.history, normalizeFlatMessages(page.items))
      chat.history.currentId = currentLeafId && chat.history.messages[currentLeafId]
        ? currentLeafId
        : resolveLeafId(chat.history, chat.history.currentId)
      refreshVisibleMessages()
      if (!flatMessages.value.length && currentLeafId) {
        flatMessages.value = buildVisibleMessages(chat.history, modelStore.getModelById)
      }
      hasMoreMessages.value = page.hasMore
      nextMessagesBefore.value = page.nextBefore
    } finally {
      isLoadingMoreMessages.value = false
    }
  }

  async function resumePersistedStreamsForChat(chatId: string) {
    if (isGenerating.value) {
      return
    }

    const chat = chatStore.currentChat
    if (!chat || chat.id !== chatId) {
      return
    }

    const pendingStates = pendingStreamResumeStates(chatId)
    for (const storedState of pendingStates) {
      if (isGenerating.value || chatStore.currentChat?.id !== chatId) {
        return
      }

      const assistantMessage = chat.history.messages[storedState.assistantMessageId]
      if (!assistantMessage || assistantMessage.role !== 'assistant' || assistantMessage.done || assistantMessage.error) {
        clearStreamResumeState(chatId, storedState.assistantMessageId)
        continue
      }

      requestController.value = new AbortController()
      isGenerating.value = true
      stoppedByUser.value = false
      streamError.value = ''
      activeAssistantId.value = assistantMessage.id
      settlingStreamIds.add(assistantMessage.id)
      chatStore.setStreaming(assistantMessage.id, true)

      let streamId = storedState.streamId
      let lastStreamSeq = -1
      let resumeAttempt = 0
      let pendingStreamError: Error | null = null

      const rememberStreamEvent = (nextStreamId: string, nextSeq: number) => {
        streamId = nextStreamId
        lastStreamSeq = Math.max(lastStreamSeq, nextSeq)
        saveStreamResumeState({
          streamId,
          lastSeq: lastStreamSeq,
          chatId,
          assistantMessageId: assistantMessage.id,
        })
      }

      try {
        cancelScheduledStreamFlush()
        pendingStreamContent = ''
        assistantMessage.content = ''
        assistantMessage.error = null
        assistantMessage.done = false
        assistantMessage.usage = null
        syncStreamMessageToCurrentChat(chatId, assistantMessage)
        refreshVisibleMessagesIfCurrent(chatId)

        let response = await chatApi.resumeStream(streamId, -1, requestController.value.signal)
        while (true) {
          pendingStreamError = null
          await startStream(response, {
            onStreamEvent(nextStreamId, nextSeq) {
              rememberStreamEvent(nextStreamId, nextSeq)
            },
            onRouteSwitch() {
              streamError.value = ''
            },
            onDelta(delta) {
              applyStreamDelta(delta, assistantMessage, chatId)
            },
            onDone() {
              cancelScheduledStreamFlush()
              flushPendingStreamContent(assistantMessage, chatId)
              finalizeAssistantMessageInChat(chat, assistantMessage.id, null)
              clearStreamResumeState(chatId, assistantMessage.id)
            },
            onError(error) {
              pendingStreamError = error
            },
          })

          if (pendingStreamError && resumeAttempt < STREAM_RESUME_DELAYS.length && !stoppedByUser.value) {
            const delay = STREAM_RESUME_DELAYS[resumeAttempt]
            resumeAttempt += 1
            await wait(delay)
            response = await chatApi.resumeStream(streamId, lastStreamSeq, requestController.value?.signal)
            continue
          }

          if (pendingStreamError) {
            cancelScheduledStreamFlush()
            flushPendingStreamContent(assistantMessage, chatId)
            const message = '连接中断，可继续生成'
            finalizeAssistantMessageInChat(chat, assistantMessage.id, message)
            if (chatStore.currentChat?.id === chatId) {
              streamError.value = message
            }
          }
          break
        }
      } catch (error) {
        if (!isAbortError(error) || !stoppedByUser.value) {
          const message = getErrorMessage(error)
          cancelScheduledStreamFlush()
          flushPendingStreamContent(assistantMessage, chatId)
          finalizeAssistantMessageInChat(chat, assistantMessage.id, message)
          if (chatStore.currentChat?.id === chatId) {
            streamError.value = message
          }
        }
      } finally {
        cancelScheduledStreamFlush()
        flushPendingStreamContent(assistantMessage, chatId)
        if (chatStore.currentChat?.id === chatId) {
          isRetrievingKnowledge.value = false
        }

        const isActiveStream = activeAssistantId.value === assistantMessage.id
        const assistantStillExists = Boolean(chat.history.messages[assistantMessage.id])

        if (isActiveStream) {
          activeAssistantId.value = null
          requestController.value = null
          isGenerating.value = false
        }

        chatStore.setStreaming(assistantMessage.id, false)
        await saveChatSnapshotForChat(chat)
        const modelId = assistantMessage.model ?? selectedModel.value?.id ?? chat.models[0] ?? ''
        if (assistantStillExists && modelId && !chat.history.messages[assistantMessage.id]?.error) {
          await completeChatTurnForChat(chat, modelId, assistantMessage.id)
        }
        if (chatStore.currentChat?.id === chatId) {
          await refreshContextStatus()
        }
        settlingStreamIds.delete(assistantMessage.id)
      }
    }
  }

  async function streamAssistantReply(userMessageId: string, assistantMessageId: string) {
    const chat = chatStore.currentChat
    if (!chat || !selectedModel.value) {
      return
    }
    const streamChatId = chat.id
    const streamModelId = selectedModel.value.id

    syncChatModelParams(chat, selectedModel.value)

    const userMessage = chat.history.messages[userMessageId]
    const assistantMessage = chat.history.messages[assistantMessageId]
    if (!userMessage || !assistantMessage) {
      return
    }
    const requestFiles = [...(userMessage.files ?? [])]

    const request: ChatCompletionRequest = {
      stream: true,
      model: selectedModel.value.id,
      messages: buildCompletionMessages(userMessageId),
      chat_id: chat.id,
      id: assistantMessageId,
      parent_id: userMessageId,
      user_message: {
        id: userMessage.id,
        role: 'user',
        content: userMessage.content,
        parentId: userMessage.parentId,
        childrenIds: [...userMessage.childrenIds],
      },
      files: requestFiles,
      background_tasks: {
        title_generation: true,
        tags_generation: true,
        follow_up_generation: true,
      },
      stream_options: {
        include_usage: true,
      },
      params: {
        ...(chat.params ?? {}),
        knowledge_ids: [...selectedKnowledgeIds.value],
      },
      filter_ids: [...selectedKnowledgeIds.value],
      web_search_enabled: webSearchEnabled.value,
    }

    requestController.value = new AbortController()
    isGenerating.value = true
    settlingStreamIds.add(assistantMessageId)
    streamError.value = ''
    stoppedByUser.value = false
    compressionState.value = null
    isRetrievingKnowledge.value = selectedKnowledgeIds.value.length > 0
    activeAssistantId.value = assistantMessageId
    chatStore.setStreaming(assistantMessageId, true)

    let streamId = ''
    let lastStreamSeq = -1
    let resumeAttempt = 0
    let pendingStreamError: Error | null = null

    const rememberStreamEvent = (nextStreamId: string, nextSeq: number) => {
      streamId = nextStreamId
      lastStreamSeq = Math.max(lastStreamSeq, nextSeq)
      saveStreamResumeState({
        streamId,
        lastSeq: lastStreamSeq,
        chatId: streamChatId,
        assistantMessageId,
      })
    }

    try {
      let response = await chatApi.sendMessage(request, requestController.value.signal)
      while (true) {
        pendingStreamError = null
        await startStream(response, {
          onStreamEvent(nextStreamId, nextSeq) {
            rememberStreamEvent(nextStreamId, nextSeq)
          },
          onRouteSwitch() {
            streamError.value = ''
          },
        onDelta(delta) {
          applyStreamDelta(delta, assistantMessage, streamChatId)
        },
        onDone() {
          cancelScheduledStreamFlush()
          flushPendingStreamContent(assistantMessage, streamChatId)
          finalizeAssistantMessageInChat(chat, assistantMessageId, null)
          clearStreamResumeState(streamChatId, assistantMessageId)
        },
        onError(error) {
          pendingStreamError = error
        },
      })

        if (pendingStreamError && streamId && resumeAttempt < STREAM_RESUME_DELAYS.length && !stoppedByUser.value) {
          const delay = STREAM_RESUME_DELAYS[resumeAttempt]
          resumeAttempt += 1
          await wait(delay)
          response = await chatApi.resumeStream(streamId, lastStreamSeq, requestController.value?.signal)
          continue
        }

        if (pendingStreamError) {
          cancelScheduledStreamFlush()
          flushPendingStreamContent(assistantMessage, streamChatId)
          const message = streamId ? '连接中断，可继续生成' : pendingStreamError.message
          finalizeAssistantMessageInChat(chat, assistantMessageId, message)
          if (chatStore.currentChat?.id === streamChatId) {
            streamError.value = message
          }
        }
        break
      }

      if (stoppedByUser.value) {
        cancelScheduledStreamFlush()
        flushPendingStreamContent(assistantMessage, streamChatId)
        finalizeAssistantMessageInChat(chat, assistantMessageId, null)
        clearStreamResumeState(streamChatId, assistantMessageId)
      }
    } catch (error) {
      if (!isAbortError(error) || !stoppedByUser.value) {
        const message = getErrorMessage(error)
        cancelScheduledStreamFlush()
        flushPendingStreamContent(assistantMessage, streamChatId)
        finalizeAssistantMessageInChat(chat, assistantMessageId, message)
        if (chatStore.currentChat?.id === streamChatId) {
          streamError.value = message
        }
      }
    } finally {
      cancelScheduledStreamFlush()
      flushPendingStreamContent(assistantMessage, streamChatId)
      if (chatStore.currentChat?.id === streamChatId) {
        isRetrievingKnowledge.value = false
      }

      const isActiveStream = activeAssistantId.value === assistantMessageId
      const assistantStillExists = Boolean(chat.history.messages[assistantMessageId])

      if (isActiveStream) {
        activeAssistantId.value = null
        requestController.value = null
        isGenerating.value = false
      }

      chatStore.setStreaming(assistantMessageId, false)
      await saveChatSnapshotForChat(chat)
      if (assistantStillExists && !chat.history.messages[assistantMessageId]?.error) {
        await completeChatTurnForChat(chat, streamModelId, assistantMessageId)
      }
      if (chatStore.currentChat?.id === streamChatId) {
        await refreshContextStatus()
      }
      if (chatStore.currentChat?.id === streamChatId && contextStatus.value?.compressed) {
        compressionState.value = null
      }
      settlingStreamIds.delete(assistantMessageId)
    }
  }

  async function sendMessage(content: string, promptCommand?: string) {
    const chat = chatStore.currentChat
    if (!chat || isGenerating.value || !selectedModel.value) {
      return
    }

    await membershipStore.loadMe().catch(() => undefined)
    if (!membershipStore.isModelAllowed(selectedModel.value.id)) {
      streamError.value = '当前会员不可使用该模型，请切换到会员权益内的模型。'
      return
    }

    const messageContent = content.trim()
    if (!messageContent) {
      return
    }

    const commandToken = promptCommand?.trim() ?? ''
    const runtimePrompt = commandToken ? await getPromptByCommand(commandToken) : null
    const resolvedPrompt = runtimePrompt
      ? resolvePromptCommand(messageContent, [runtimePrompt])
      : null
    const finalMessageContent = resolvedPrompt?.expandedContent ?? messageContent

    const now = Date.now()
    const parentId = chat.history.currentId
    const assistantMessage = createAssistantMessage('')
    const messageFiles = [...(chat.files ?? [])]
    const userMessage: MessageNode = {
      id: crypto.randomUUID(),
      parentId,
      childrenIds: [assistantMessage.id],
      role: 'user',
      content: finalMessageContent,
      timestamp: now,
      done: true,
      files: messageFiles,
      error: null,
      usage: null,
    }

    assistantMessage.parentId = userMessage.id
    assistantMessage.timestamp = now + 1

    attachMessage(parentId, userMessage)
    attachMessage(userMessage.id, assistantMessage)
    chat.history.currentId = assistantMessage.id
    chat.files = []

    if (!chat.models.includes(selectedModel.value.id)) {
      chat.models = [selectedModel.value.id]
    }

    if (!normalizeChatTitle(chat.title, '') || chat.title === 'New Chat' || chat.title === 'Untitled Chat') {
      chat.title = finalMessageContent.slice(0, 48)
    }

    refreshVisibleMessages()
    chatStore.updateChatInList(chat.id, {
      title: normalizeChatTitle(chat.title),
      models: [...chat.models],
      updated_at: Date.now(),
    })

    await saveChatSnapshotForChat(chat)
    await refreshContextStatus(userMessage)

    await streamAssistantReply(userMessage.id, assistantMessage.id)
  }

  async function updateKnowledgeIds(ids: string[]) {
    const chat = chatStore.currentChat
    const normalizedIds = ids
      .filter((value): value is string => typeof value === 'string' && value.trim().length > 0)
      .map((value) => value.trim())

    selectedKnowledgeIds.value = normalizedIds

    if (!chat) {
      return
    }

    chat.params = {
      ...(chat.params ?? {}),
      knowledge_ids: normalizedIds,
    }
    chat.filter_ids = [...normalizedIds]

    await saveChatSnapshot()
    await refreshContextStatus()
  }

  async function uploadFiles(files: File[]) {
    const chat = chatStore.currentChat
    if (!chat || !files.length) {
      return 0
    }

    isUploadingFiles.value = true

    try {
      const uploaded: ChatFile[] = []

      for (const file of files) {
        const result = await fileApi.upload(file, { chat_id: chat.id })
        const mapped = toChatFile(result)
        if (!chat.files.some((item) => item.id === mapped.id)) {
          chat.files.push(mapped)
          uploaded.push(mapped)
        }
      }

      if (uploaded.length) {
        await saveChatSnapshot()
        await refreshContextStatus()
      }

      return uploaded.length
    } finally {
      isUploadingFiles.value = false
    }
  }

  async function removeFile(fileId: string) {
    const chat = chatStore.currentChat
    if (!chat) {
      return
    }

    isUploadingFiles.value = true

    try {
      await fileApi.delete(fileId)
    } catch {
      // Ignore backend delete failures and keep local removal to unblock UX.
    } finally {
      chat.files = chat.files.filter((file) => file.id !== fileId)
      isUploadingFiles.value = false
    }

    await saveChatSnapshot()
    await refreshContextStatus()
  }

  function wait(ms: number) {
    return new Promise((resolve) => window.setTimeout(resolve, ms))
  }

  async function waitForActiveStreamToSettle(timeoutMs = 2500) {
    const startedAt = Date.now()
    while (settlingStreamIds.size > 0 && Date.now() - startedAt < timeoutMs) {
      await wait(50)
    }
  }

  async function stopGeneration() {
    if (!isGenerating.value) {
      return
    }

    stoppedByUser.value = true
    requestController.value?.abort()
    stopStream()

    if (activeAssistantId.value) {
      finalizeAssistantMessage(activeAssistantId.value, null)
    }

    isGenerating.value = false
    await saveChatSnapshot()
    await refreshContextStatus()
  }

  async function switchBranch(_parentId: string, childId: string) {
    const chat = chatStore.currentChat
    if (!chat) {
      return
    }

    chat.history.currentId = resolveLeafId(chat.history, childId)
    refreshVisibleMessages()
    await saveChatSnapshot()
    await refreshContextStatus()
  }

  function collectDescendantIds(history: ChatHistory, messageId: string, output = new Set<string>()) {
    const message = history.messages[messageId]
    if (!message || output.has(messageId)) {
      return output
    }

    output.add(messageId)
    for (const childId of message.childrenIds) {
      collectDescendantIds(history, childId, output)
    }

    return output
  }

  async function deleteMessage(messageId: string) {
    const chat = chatStore.currentChat
    if (!chat || isGenerating.value) {
      return
    }

    const message = chat.history.messages[messageId]
    if (!message) {
      return
    }

    const descendants = collectDescendantIds(chat.history, messageId)
    if (message.parentId) {
      const parent = chat.history.messages[message.parentId]
      if (parent) {
        parent.childrenIds = parent.childrenIds.filter((childId) => childId !== messageId)
      }
    }

    for (const id of descendants) {
      delete chat.history.messages[id]
    }

    if (descendants.has(chat.history.currentId ?? '')) {
      chat.history.currentId = message.parentId ? resolveLeafId(chat.history, message.parentId) : resolveLeafId(chat.history, null)
    }

    refreshVisibleMessages()
    await saveChatSnapshot()
    await refreshContextStatus()
  }

  async function editMessage(messageId: string, content?: string) {
    const chat = chatStore.currentChat
    if (!chat || !selectedModel.value) {
      return
    }

    const message = chat.history.messages[messageId]
    if (!message || message.role !== 'user') {
      return
    }

    if (content !== undefined) {
      const nextContent = (content ?? '').trim()
      if (!nextContent) {
        return
      }

      if (isGenerating.value) {
        stoppedByUser.value = true
        requestController.value?.abort()
        stopStream()
        if (activeAssistantId.value) {
          finalizeAssistantMessage(activeAssistantId.value, null)
        }
        isGenerating.value = false
        await waitForActiveStreamToSettle()
      }

      const latestChat = chatStore.currentChat
      const latestMessage = latestChat?.history.messages[messageId]
      if (!latestChat || !latestMessage || latestMessage.role !== 'user') {
        return
      }

      const descendants = new Set<string>()
      for (const childId of latestMessage.childrenIds) {
        collectDescendantIds(latestChat.history, childId, descendants)
      }

      for (const id of descendants) {
        chatStore.setStreaming(id, false)
        delete latestChat.history.messages[id]
      }

      latestMessage.content = nextContent
      latestMessage.childrenIds = []
      latestMessage.timestamp = Date.now()
      cancelScheduledStreamFlush()
      pendingStreamContent = ''

      const assistantMessage = createAssistantMessage(latestMessage.id)
      assistantMessage.timestamp = latestMessage.timestamp + 1
      attachMessage(latestMessage.id, assistantMessage)
      latestChat.history.currentId = assistantMessage.id

      refreshVisibleMessages()
      await saveChatSnapshotForChat(latestChat)
      await refreshContextStatus(latestMessage)
      await streamAssistantReply(latestMessage.id, assistantMessage.id)
      return
    }

    const nextContent = await prompt({
      title: '编辑消息',
      description: '修改后会更新当前分支的这条用户消息。',
      initialValue: message.content,
      confirmLabel: '保存',
      cancelLabel: '取消',
      placeholder: '请输入消息内容',
    })
    if (nextContent === null) {
      return
    }

    message.content = nextContent.trim()
    refreshVisibleMessages()
    await saveChatSnapshot()
    await refreshContextStatus(message)
  }

  async function regenerateMessage(messageId: string) {
    const chat = chatStore.currentChat
    if (!chat || isGenerating.value) {
      return
    }

    const message = chat.history.messages[messageId]
    if (!message || message.role !== 'assistant' || !message.parentId) {
      return
    }

    const parent = chat.history.messages[message.parentId]
    if (!parent) {
      return
    }

    const descendants = collectDescendantIds(chat.history, messageId)
    parent.childrenIds = parent.childrenIds.filter((childId) => childId !== messageId)

    for (const id of descendants) {
      delete chat.history.messages[id]
    }

    const assistantMessage = createAssistantMessage(parent.id)
    assistantMessage.timestamp = Date.now()
    attachMessage(parent.id, assistantMessage)
    chat.history.currentId = assistantMessage.id
    refreshVisibleMessages()

    await saveChatSnapshotForChat(chat)
    await refreshContextStatus(parent)
    await streamAssistantReply(parent.id, assistantMessage.id)
  }

  return {
    currentChat,
    flatMessages,
    selectedModel,
    isLoading,
    isGenerating,
    isStreaming,
    isUploadingFiles,
    isLoadingMoreMessages,
    hasMoreMessages,
    loadError,
    streamError,
    contextStatus,
    compressionState,
    isContextStatusLoading,
    isRetrievingKnowledge,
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
  }
}
