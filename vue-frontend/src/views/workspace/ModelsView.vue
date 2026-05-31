<script setup lang="ts">
import { getModelAvatarUrl } from '@/api/client'
import { modelApi } from '@/api/models'
import { openaiApi, type OpenAiUpstreamItem } from '@/api/openai'
import WorkspaceTopNav from '@/components/layout/WorkspaceTopNav.vue'
import { useDialog } from '@/composables/useDialog'
import { useRedirectNavigation } from '@/composables/useRedirectNavigation'
import type { ApiError, CreateModelAdminRequest, Model, ModelAdminDetail, ModelAdminListItem } from '@/types'
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { toast } from 'vue-sonner'

const PAGE_SIZE = 50

type JsonObject = Record<string, unknown>
type BaseUrlParamKey = 'baseUrl' | 'base_url'
type ApiKeyParamKey = 'apiKey' | 'api_key'
type ReasoningEffort = '' | 'low' | 'medium' | 'high' | 'xhigh'
type ModelEndpointMode = 'chat' | 'responses' | 'custom'

const PARAM_KEYS_HIDDEN_FROM_ADVANCED = [
  'endpoint',
  'baseUrl',
  'base_url',
  'apiKey',
  'api_key',
  'upstream_id',
  'upstreamId',
  'context_window',
  'max_context_tokens',
  'max_tokens',
  'reasoning_effort',
]

const REASONING_EFFORT_VALUES = ['low', 'medium', 'high', 'xhigh'] as const

interface ModelFormState {
  id: string
  name: string
  provider: string
  upstreamId: string
  baseModelId: string
  description: string
  profileImageUrl: string
  tagsText: string
  endpoint: string
  endpointMode: ModelEndpointMode
  baseUrl: string
  baseUrlParamKey: BaseUrlParamKey
  apiKey: string
  apiKeyParamKey: ApiKeyParamKey
  contextWindow: string
  maxContextTokens: string
  maxTokens: string
  reasoningEffort: ReasoningEffort
  metaText: string
  paramsText: string
  accessGrantsText: string
  isActive: boolean
}

interface RemoteModelCandidate {
  id: string
  upstreamModelId: string
  name: string
  provider: string
  description: string
  profileImageUrl: string
  rawMeta: JsonObject
  isAdded: boolean
}

const props = withDefaults(defineProps<{
  mode?: 'list' | 'create' | 'edit'
  modelId?: string
  embedded?: boolean
}>(), {
  mode: 'list',
  modelId: '',
  embedded: false,
})

const { pushWithCurrentRedirect, replaceWithCurrentRedirect } = useRedirectNavigation('/')
const { t, locale } = useI18n()
const { confirm } = useDialog()

const models = ref<ModelAdminListItem[]>([])
const baseModels = ref<Model[]>([])
const tags = ref<string[]>([])
const currentModelDetail = ref<ModelAdminDetail | null>(null)
const isLoading = ref(true)
const isLoadingEditor = ref(false)
const isSaving = ref(false)
const loadError = ref('')
const searchQuery = ref('')
const selectedViewOption = ref('')
const selectedTag = ref('')
const currentPage = ref(1)
const hasNextPage = ref(false)

const upstreams = ref<OpenAiUpstreamItem[]>([])
const selectedUpstreamId = ref('')
const isUpstreamSelectorOpen = ref(false)
const remoteModels = ref<RemoteModelCandidate[]>([])
const selectedRemoteModelIds = ref<string[]>([])
const isFetchingRemoteModels = ref(false)
const isAddingRemoteModels = ref(false)
const remoteFetchError = ref('')

let searchTimer: number | undefined

function createEmptyForm(): ModelFormState {
  return {
    id: '',
    name: '',
    provider: 'openai',
    upstreamId: '',
    baseModelId: '',
    description: '',
    profileImageUrl: '',
    tagsText: '',
    endpoint: '',
    endpointMode: 'chat',
    baseUrl: '',
    baseUrlParamKey: 'baseUrl',
    apiKey: '',
    apiKeyParamKey: 'apiKey',
    contextWindow: '',
    maxContextTokens: '',
    maxTokens: '',
    reasoningEffort: '',
    metaText: '{}',
    paramsText: '{}',
    accessGrantsText: '[]',
    isActive: true,
  }
}

const form = ref<ModelFormState>(createEmptyForm())

const isEditorRoute = computed(() => props.mode === 'create' || props.mode === 'edit')
const isCreateMode = computed(() => props.mode === 'create')
const isEditMode = computed(() => props.mode === 'edit')
const hasTags = computed(() => tags.value.length > 0)
const activeModelCount = computed(() => models.value.filter((model) => model.isActive).length)
const inactiveModelCount = computed(() => Math.max(models.value.length - activeModelCount.value, 0))
const providerCount = computed(() => new Set(models.value.map((model) => model.provider || 'openai')).size)
const canSubmit = computed(() => {
  return !!form.value.id.trim() && !!form.value.name.trim() && !!form.value.provider.trim()
})
const selectableRemoteModels = computed(() => remoteModels.value.filter((model) => !model.isAdded))
const selectedRemoteModels = computed(() => {
  const selectedIds = new Set(selectedRemoteModelIds.value)
  return remoteModels.value.filter((model) => selectedIds.has(model.id) && !model.isAdded)
})
const areAllRemoteModelsSelected = computed(() => {
  return selectableRemoteModels.value.length > 0
    && selectedRemoteModels.value.length === selectableRemoteModels.value.length
})
const canFetchRemoteModels = computed(() => {
  return !!selectedUpstreamId.value.trim()
})
const canAddSelectedRemoteModels = computed(() => {
  return selectedRemoteModels.value.length > 0 && !isAddingRemoteModels.value
})
const activeUpstreams = computed(() => upstreams.value.filter((item) => item.enabled !== false))
const selectedUpstream = computed(() => (
  activeUpstreams.value.find((item) => item.id === selectedUpstreamId.value) ?? null
))
const modelListPath = computed(() => props.embedded ? '/admin/settings/models' : '/workspace/models')
const modelCreatePath = computed(() => props.embedded ? '/admin/settings/models/create' : '/workspace/models/create')
const getModelEditPath = (modelId: string) => (
  props.embedded ? `/admin/settings/models/edit/${modelId}` : `/workspace/models/edit/${modelId}`
)
const reasoningEffortOptions = computed<Array<{ label: string, value: ReasoningEffort }>>(() => [
  { label: t('models.reasoning.off'), value: '' },
  { label: t('models.reasoning.low'), value: 'low' },
  { label: t('models.reasoning.medium'), value: 'medium' },
  { label: t('models.reasoning.high'), value: 'high' },
  { label: t('models.reasoning.xhigh'), value: 'xhigh' },
])
const endpointModeOptions = computed<Array<{ label: string, value: ModelEndpointMode }>>(() => [
  { label: t('models.endpointModes.chat'), value: 'chat' },
  { label: t('models.endpointModes.responses'), value: 'responses' },
  { label: t('models.endpointModes.custom'), value: 'custom' },
])

const baseModelOptions = computed(() => [
  { label: t('common.none'), value: '' },
  ...baseModels.value.map((baseModel) => ({
    label: `${baseModel.name} (${baseModel.id})`,
    value: baseModel.id,
  })),
])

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

function getRemoteErrorMessage(error: unknown) {
  if (error instanceof TypeError) {
    return t('models.messages.remoteFetchNetworkError')
  }

  return getErrorMessage(error)
}

function resetForm() {
  form.value = createEmptyForm()
}

function formatTimestamp(timestamp?: number | null) {
  if (!timestamp) {
    return '—'
  }

  return new Intl.DateTimeFormat(locale.value === 'zh-CN' ? 'zh-CN' : 'en-US', {
    year: 'numeric',
    month: '2-digit',
    day: '2-digit',
    hour: '2-digit',
    minute: '2-digit',
  }).format(timestamp)
}

function hasTimestamp(timestamp?: number | null) {
  return Boolean(timestamp)
}

function getModelInitials(model: ModelAdminListItem) {
  const source = (model.name || model.id || '?').trim()
  return source.slice(0, 2).toUpperCase()
}

function prettyJson(value: unknown) {
  return JSON.stringify(value, null, 2)
}

function omitKeys(record: JsonObject, keys: string[]) {
  const next: JsonObject = { ...record }
  for (const key of keys) {
    delete next[key]
  }
  return next
}

function normalizeTags(value: unknown) {
  if (Array.isArray(value)) {
    return value.map((item) => String(item)).filter(Boolean).join(', ')
  }

  if (typeof value === 'string') {
    return value
  }

  return ''
}

function resolvePreferredStringKey<T extends string>(record: JsonObject, keys: T[], fallback: T) {
  for (const key of keys) {
    const value = record[key]
    if (typeof value === 'string' && value.trim()) {
      return {
        key,
        value,
      }
    }
  }

  return {
    key: fallback,
    value: '',
  }
}

function parseJsonObject(value: string, fieldLabel: string) {
  const trimmed = value.trim()
  if (!trimmed) {
    return {}
  }

  const parsed = JSON.parse(trimmed)
  if (!parsed || Array.isArray(parsed) || typeof parsed !== 'object') {
    throw new Error(t('models.messages.invalidJsonObject', { field: fieldLabel }))
  }

  return parsed as JsonObject
}

function parseJsonArray(value: string, fieldLabel: string) {
  const trimmed = value.trim()
  if (!trimmed) {
    return []
  }

  const parsed = JSON.parse(trimmed)
  if (!Array.isArray(parsed)) {
    throw new Error(t('models.messages.invalidJsonArray', { field: fieldLabel }))
  }

  return parsed as unknown[]
}

function extractNumericParam(params: JsonObject, keys: string[]) {
  for (const key of keys) {
    const value = params[key]
    if (typeof value === 'number' && Number.isFinite(value) && value > 0) {
      return String(Math.round(value))
    }
    if (typeof value === 'string' && value.trim()) {
      const parsed = Number.parseInt(value.trim(), 10)
      if (Number.isFinite(parsed) && parsed > 0) {
        return String(parsed)
      }
    }
  }
  return ''
}

function extractReasoningEffort(params: JsonObject, meta: JsonObject): ReasoningEffort {
  const value = params.reasoning_effort ?? meta.reasoning_effort
  if (typeof value !== 'string') {
    return ''
  }

  const normalized = value.trim().toLowerCase()
  if (normalized === 'minimal') {
    return ''
  }
  return REASONING_EFFORT_VALUES.includes(normalized as Exclude<ReasoningEffort, ''>)
    ? normalized as ReasoningEffort
    : ''
}

function resolveEndpointMode(endpoint: unknown): ModelEndpointMode {
  if (typeof endpoint !== 'string' || !endpoint.trim()) {
    return 'chat'
  }

  const normalized = endpoint.trim().toLowerCase()
  if (normalized === '/v1/responses' || normalized === '/responses') {
    return 'responses'
  }
  if (normalized === '/v1/chat/completions' || normalized === '/chat/completions') {
    return 'chat'
  }
  return 'custom'
}

function resolveEndpointValue(mode: ModelEndpointMode, endpoint: string) {
  if (mode === 'responses') {
    return '/v1/responses'
  }
  if (mode === 'chat') {
    return '/v1/chat/completions'
  }
  return endpoint.trim()
}

function assignNumericParam(params: JsonObject, key: string, rawValue: string) {
  delete params[key]
  const trimmed = rawValue.trim()
  if (!trimmed) {
    return
  }

  const parsed = Number.parseInt(trimmed, 10)
  if (!Number.isFinite(parsed) || parsed <= 0) {
    throw new Error(t('models.messages.invalidPositiveInteger', { field: key }))
  }

  params[key] = parsed
}

function fillForm(model: ModelAdminDetail) {
  const meta = model.meta ?? {}
  const params = model.params ?? {}
  const baseUrl = resolvePreferredStringKey(params, ['baseUrl', 'base_url'], 'baseUrl')
  const apiKey = resolvePreferredStringKey(params, ['apiKey', 'api_key'], 'apiKey')
  const upstreamId = typeof model.upstreamId === 'string' && model.upstreamId.trim()
    ? model.upstreamId.trim()
    : typeof params.upstream_id === 'string' && params.upstream_id.trim()
      ? params.upstream_id.trim()
      : typeof params.upstreamId === 'string' && params.upstreamId.trim()
        ? params.upstreamId.trim()
        : ''

  form.value = {
    id: model.id,
    name: model.name,
    provider: model.provider || 'openai',
    upstreamId,
    baseModelId: model.baseModelId ?? '',
    description: String(model.description ?? meta.description ?? ''),
    profileImageUrl: String(model.profileImageUrl ?? meta.profile_image_url ?? ''),
    tagsText: normalizeTags(meta.tags),
    endpoint: typeof params.endpoint === 'string' ? params.endpoint : '',
    endpointMode: resolveEndpointMode(params.endpoint),
    baseUrl: baseUrl.value,
    baseUrlParamKey: baseUrl.key,
    apiKey: apiKey.value,
    apiKeyParamKey: apiKey.key,
    contextWindow: extractNumericParam(params, ['context_window']),
    maxContextTokens: extractNumericParam(params, ['max_context_tokens']),
    maxTokens: extractNumericParam(params, ['max_tokens']),
    reasoningEffort: extractReasoningEffort(params, meta),
    metaText: prettyJson(omitKeys(meta, ['description', 'profile_image_url', 'tags', 'reasoning_effort'])),
    paramsText: prettyJson(omitKeys(params, PARAM_KEYS_HIDDEN_FROM_ADVANCED)),
    accessGrantsText: prettyJson(model.accessGrants ?? []),
    isActive: model.isActive !== false,
  }
  if (upstreamId) {
    selectedUpstreamId.value = upstreamId
  }
}

function resetRemoteFetcher() {
  remoteModels.value = []
  selectedRemoteModelIds.value = []
  remoteFetchError.value = ''
}

function deriveProvider(baseUrl: string, rawItem: JsonObject) {
  const ownedBy = rawItem.owned_by
  if (typeof ownedBy === 'string' && ownedBy.trim()) {
    return ownedBy.trim()
  }

  try {
    const hostname = new URL(baseUrl).hostname.replace(/^www\./, '')
    return hostname || 'openai'
  } catch {
    return 'openai'
  }
}

function normalizeUpstreams(items?: OpenAiUpstreamItem[] | null) {
  if (!items?.length) {
    return []
  }

  return items.filter((item) => !!item.baseUrl && !!item.apiKey)
}

function updateRemoteModelAddedState() {
  const existingIds = new Set(models.value.map((model) => model.id))
  const existingRouteKeys = new Set(models.value.map((model) => {
    const params = 'params' in model && model.params && typeof model.params === 'object'
      ? model.params as JsonObject
      : {}
    const upstreamId = typeof params.upstream_id === 'string' ? params.upstream_id : ''
    const upstreamModelId = typeof params.model === 'string' ? params.model : model.baseModelId ?? model.id
    return upstreamId ? `${upstreamId}:${upstreamModelId}` : model.id
  }))
  remoteModels.value = remoteModels.value.map((model) => ({
    ...model,
    isAdded: existingIds.has(model.id) || existingRouteKeys.has(`${selectedUpstreamId.value}:${model.upstreamModelId}`),
  }))
  selectedRemoteModelIds.value = selectedRemoteModelIds.value.filter((id) => !existingIds.has(id))
}

function mapRemoteModelCandidate(rawItem: JsonObject, baseUrl: string, upstreamId: string): RemoteModelCandidate | null {
  const upstreamModelId = typeof rawItem.id === 'string' ? rawItem.id.trim() : ''
  if (!upstreamModelId) {
    return null
  }

  const meta = rawItem.meta && typeof rawItem.meta === 'object' && !Array.isArray(rawItem.meta)
    ? { ...(rawItem.meta as JsonObject) }
    : {}

  const id = upstreamId ? `${upstreamId}/${upstreamModelId}` : upstreamModelId
  const name = typeof rawItem.name === 'string' && rawItem.name.trim() ? rawItem.name.trim() : upstreamModelId
  const description = typeof meta.description === 'string' ? meta.description : ''
  const profileImageUrl = typeof meta.profile_image_url === 'string' ? meta.profile_image_url : ''

  return {
    id,
    upstreamModelId,
    name,
    provider: deriveProvider(baseUrl, rawItem),
    description,
    profileImageUrl,
    rawMeta: meta,
    isAdded: models.value.some((model) => model.id === id),
  }
}

async function closeEditor() {
  currentModelDetail.value = null
  resetForm()
  resetRemoteFetcher()
  await replaceWithCurrentRedirect(modelListPath.value)
}

async function handleCreate() {
  if (isCreateMode.value) {
    await closeEditor()
    return
  }

  currentModelDetail.value = null
  resetForm()
  resetRemoteFetcher()
  await pushWithCurrentRedirect(modelCreatePath.value)
}

async function syncEditorState() {
  if (isCreateMode.value) {
    currentModelDetail.value = null
    resetForm()
    resetRemoteFetcher()
    return
  }

  if (!isEditMode.value || !props.modelId) {
    return
  }

  isLoadingEditor.value = true
  try {
    const model = await modelApi.getById(props.modelId)
    currentModelDetail.value = model
    fillForm(model)
  } catch (error) {
    toast.error(getErrorMessage(error))
    await replaceWithCurrentRedirect(modelListPath.value)
  } finally {
    isLoadingEditor.value = false
  }
}

async function loadBaseModels() {
  try {
    const response = await modelApi.getBaseModels()
    baseModels.value = response.data ?? []
  } catch {
    baseModels.value = []
  }
}

async function loadOpenAiUpstreams() {
  try {
    const config = await openaiApi.getConfig()
    upstreams.value = normalizeUpstreams(config.OPENAI_UPSTREAMS)
    selectedUpstreamId.value = config.OPENAI_DEFAULT_UPSTREAM_ID ?? upstreams.value[0]?.id ?? ''
  } catch {
    upstreams.value = []
    selectedUpstreamId.value = ''
  }
}

async function loadTags() {
  try {
    tags.value = await modelApi.getTags()
  } catch {
    tags.value = []
  }
}

async function loadModels() {
  isLoading.value = true
  loadError.value = ''

  try {
    const list = await modelApi.list({
      query: searchQuery.value.trim() || undefined,
      view_option: selectedViewOption.value || undefined,
      tag: selectedTag.value || undefined,
      page: currentPage.value,
    })

    models.value = list
    hasNextPage.value = list.length >= PAGE_SIZE
    updateRemoteModelAddedState()
  } catch (error) {
    loadError.value = getErrorMessage(error)
    models.value = []
    hasNextPage.value = false
  } finally {
    isLoading.value = false
  }
}

function buildPayload(): CreateModelAdminRequest {
  const meta = parseJsonObject(form.value.metaText, t('models.fields.meta'))
  const params = parseJsonObject(form.value.paramsText, t('models.fields.params'))
  const accessGrants = parseJsonArray(form.value.accessGrantsText, t('models.fields.accessGrants'))

  const description = form.value.description.trim()
  const profileImageUrl = form.value.profileImageUrl.trim()
  const tagsList = form.value.tagsText
    .split(',')
    .map((item) => item.trim())
    .filter(Boolean)

  if (description) {
    meta.description = description
  } else {
    delete meta.description
  }

  if (profileImageUrl) {
    meta.profile_image_url = profileImageUrl
  } else {
    delete meta.profile_image_url
  }

  if (tagsList.length) {
    meta.tags = tagsList
  } else {
    delete meta.tags
  }

  delete params.endpoint
  const endpoint = resolveEndpointValue(form.value.endpointMode, form.value.endpoint)
  if (endpoint) {
    params.endpoint = endpoint
  }

  delete params.baseUrl
  delete params.base_url
  if (form.value.baseUrl.trim()) {
    params[form.value.baseUrlParamKey] = form.value.baseUrl.trim()
  }

  delete params.apiKey
  delete params.api_key
  if (form.value.apiKey.trim()) {
    params[form.value.apiKeyParamKey] = form.value.apiKey.trim()
  }

  delete params.upstream_id
  delete params.upstreamId
  const upstreamId = form.value.upstreamId.trim() || selectedUpstreamId.value.trim()
  if (upstreamId) {
    params.upstream_id = upstreamId
  }

  assignNumericParam(params, 'context_window', form.value.contextWindow)
  assignNumericParam(params, 'max_context_tokens', form.value.maxContextTokens)
  assignNumericParam(params, 'max_tokens', form.value.maxTokens)
  delete params.reasoning_effort
  delete meta.reasoning_effort
  if (form.value.reasoningEffort) {
    params.reasoning_effort = form.value.reasoningEffort
  }

  return {
    id: form.value.id.trim(),
    name: form.value.name.trim(),
    provider: form.value.provider.trim() || 'openai',
    upstreamId: upstreamId || null,
    baseModelId: form.value.baseModelId.trim() || null,
    description: description || null,
    profileImageUrl: profileImageUrl || null,
    meta,
    params,
    accessGrants,
    isActive: form.value.isActive,
  }
}

async function fetchRemoteModels() {
  if (!canFetchRemoteModels.value) {
    return
  }

  isFetchingRemoteModels.value = true
  remoteFetchError.value = ''
  remoteModels.value = []
  selectedRemoteModelIds.value = []

  try {
    const selectedUpstream = activeUpstreams.value.find((item) => item.id === selectedUpstreamId.value)
    if (!selectedUpstream) {
      remoteFetchError.value = t('models.messages.selectUpstreamFirst')
      return
    }

    const payload = await openaiApi.getModelsByUpstreamId(selectedUpstream.id)
    const data = Array.isArray(payload.data) ? payload.data : []

    remoteModels.value = data
      .filter((item): item is JsonObject => !!item && typeof item === 'object' && !Array.isArray(item))
      .map((item) => mapRemoteModelCandidate(item, selectedUpstream.baseUrl, selectedUpstream.id))
      .filter((item): item is RemoteModelCandidate => item !== null)
    updateRemoteModelAddedState()

    if (!remoteModels.value.length) {
      remoteFetchError.value = t('models.remoteEmptyDescription')
      return
    }

    toast.success(t('models.messages.remoteModelsFetched', { count: remoteModels.value.length }))
  } catch (error) {
    remoteFetchError.value = getRemoteErrorMessage(error)
  } finally {
    isFetchingRemoteModels.value = false
  }
}

function toggleRemoteSelection(id: string) {
  const selectedIds = new Set(selectedRemoteModelIds.value)
  if (selectedIds.has(id)) {
    selectedIds.delete(id)
  } else {
    selectedIds.add(id)
  }
  selectedRemoteModelIds.value = Array.from(selectedIds)
}

function toggleSelectAllRemoteModels() {
  if (areAllRemoteModelsSelected.value) {
    selectedRemoteModelIds.value = []
    return
  }

  selectedRemoteModelIds.value = selectableRemoteModels.value.map((model) => model.id)
}

function buildCreatePayloadFromRemoteModel(model: RemoteModelCandidate): CreateModelAdminRequest {
  const meta: JsonObject = { ...model.rawMeta }
  const params: JsonObject = {
    endpoint: resolveEndpointValue(form.value.endpointMode, form.value.endpoint),
  }
  const upstreamId = selectedUpstreamId.value.trim()

  if (upstreamId) {
    params.upstream_id = upstreamId
  }
  params.model = model.upstreamModelId

  assignNumericParam(params, 'context_window', form.value.contextWindow)
  assignNumericParam(params, 'max_context_tokens', form.value.maxContextTokens)
  assignNumericParam(params, 'max_tokens', form.value.maxTokens)
  if (form.value.reasoningEffort) {
    params.reasoning_effort = form.value.reasoningEffort
  }

  if (model.description) {
    meta.description = model.description
  }

  if (model.profileImageUrl) {
    meta.profile_image_url = model.profileImageUrl
  }

  return {
    id: model.id,
    name: model.name,
    provider: model.provider || 'openai',
    baseModelId: model.upstreamModelId,
    description: model.description || null,
    profileImageUrl: model.profileImageUrl || null,
    meta,
    params,
    accessGrants: [],
    isActive: true,
  }
}

async function addSelectedRemoteModels() {
  if (!selectedRemoteModels.value.length) {
    toast.error(t('models.messages.selectRemoteModelsFirst'))
    return
  }

  isAddingRemoteModels.value = true

  try {
    const results = await Promise.allSettled(
      selectedRemoteModels.value.map((model) => modelApi.create(buildCreatePayloadFromRemoteModel(model)))
    )

    const successCount = results.filter((result) => result.status === 'fulfilled').length
    const failedResult = results.find((result) => result.status === 'rejected')

    await Promise.all([loadModels(), loadTags()])

    if (successCount > 0) {
      toast.success(t('models.messages.modelsAdded', { count: successCount }))
      if (!failedResult) {
        await replaceWithCurrentRedirect(modelListPath.value)
        return
      }
    }

    if (failedResult && failedResult.status === 'rejected') {
      toast.error(getErrorMessage(failedResult.reason))
    }
  } finally {
    isAddingRemoteModels.value = false
  }
}

async function handleSubmit() {
  isSaving.value = true

  try {
    const payload = buildPayload()
    currentModelDetail.value = isCreateMode.value
      ? await modelApi.create(payload)
      : await modelApi.update(payload)
    toast.success(t(isCreateMode.value ? 'models.messages.created' : 'models.messages.updated'))

    await Promise.all([loadModels(), loadTags()])
    await replaceWithCurrentRedirect(modelListPath.value)
  } catch (error) {
    toast.error(getErrorMessage(error))
  } finally {
    isSaving.value = false
  }
}

async function handleToggle(model: ModelAdminListItem) {
  try {
    const response = await modelApi.toggle(model.id)
    model.isActive = response.isActive
    updateRemoteModelAddedState()
    toast.success(t('models.messages.statusUpdated'))
  } catch (error) {
    toast.error(getErrorMessage(error))
  }
}

async function handleDelete(model: ModelAdminListItem) {
  const confirmed = await confirm({
    title: t('common.delete'),
    description: t('models.confirmDelete', { name: model.name }),
    confirmLabel: t('common.delete'),
    cancelLabel: t('common.cancel'),
    tone: 'danger',
  })
  if (!confirmed) {
    return
  }

  try {
    await modelApi.delete(model.id)

    if (models.value.length === 1 && currentPage.value > 1) {
      currentPage.value -= 1
    } else {
      await loadModels()
    }

    await loadTags()

    if (props.modelId === model.id) {
      currentModelDetail.value = null
      await replaceWithCurrentRedirect(modelListPath.value)
    }

    toast.success(t('models.messages.deleted'))
  } catch (error) {
    toast.error(getErrorMessage(error))
  }
}

async function handleResetEditor() {
  await syncEditorState()
}

async function handleRefresh() {
  await Promise.all([loadModels(), loadTags()])
  if (isEditMode.value) {
    await syncEditorState()
  }
}

function setViewOption(value: string) {
  selectedViewOption.value = value
}

function setTag(value: string) {
  selectedTag.value = value
}

function selectUpstream(id: string) {
  selectedUpstreamId.value = id
  if (isEditorRoute.value) {
    form.value.upstreamId = id
  }
  isUpstreamSelectorOpen.value = false
}

watch(
  [() => props.mode, () => props.modelId],
  () => {
    void syncEditorState()
  },
  { immediate: true }
)

watch(
  [isCreateMode, selectedUpstreamId],
  ([createMode, upstreamId], [previousCreateMode, previousUpstreamId]) => {
    if (!createMode || !upstreamId) {
      return
    }

    if (createMode === previousCreateMode && upstreamId === previousUpstreamId) {
      return
    }

    void fetchRemoteModels()
  }
)

watch([selectedViewOption, selectedTag], () => {
  if (currentPage.value !== 1) {
    currentPage.value = 1
    return
  }

  void loadModels()
})

watch(currentPage, () => {
  void loadModels()
})

watch(searchQuery, () => {
  if (searchTimer) {
    window.clearTimeout(searchTimer)
  }

  if (currentPage.value !== 1) {
    currentPage.value = 1
    return
  }

  searchTimer = window.setTimeout(() => {
    void loadModels()
  }, 250)
})

onMounted(async () => {
  await Promise.all([loadBaseModels(), loadTags(), loadModels(), loadOpenAiUpstreams()])
})

onBeforeUnmount(() => {
  if (searchTimer) {
    window.clearTimeout(searchTimer)
  }
})
</script>

<template>
  <div class="flex h-full w-full flex-col">
    <WorkspaceTopNav v-if="!embedded" />

    <div class="mx-auto flex w-full max-w-7xl flex-col gap-4 px-3 py-4 md:px-5">
      <section class="overflow-hidden rounded-[28px] border border-gray-200 bg-white shadow-sm dark:border-gray-800 dark:bg-gray-950">
        <div class="flex flex-col gap-5 border-b border-gray-100 px-5 py-5 dark:border-gray-850 md:flex-row md:items-start md:justify-between">
          <div class="min-w-0">
            <div class="inline-flex items-center gap-2 rounded-full border border-blue-100 bg-blue-50 px-3 py-1 text-xs font-medium text-blue-700 dark:border-blue-900/70 dark:bg-blue-950/40 dark:text-blue-200">
              <span class="h-1.5 w-1.5 rounded-full bg-blue-500"></span>
              {{ t('models.registryLabel') }}
            </div>
            <div class="mt-3 flex flex-wrap items-end gap-x-3 gap-y-1">
              <h1 class="text-2xl font-semibold tracking-tight text-gray-950 dark:text-gray-50">{{ t('models.title') }}</h1>
              <span class="pb-1 text-sm text-gray-500 dark:text-gray-400">
                {{ t('models.recordCount', { count: models.length }) }}
              </span>
            </div>
            <p class="mt-2 max-w-2xl text-sm leading-6 text-gray-500 dark:text-gray-400">
              {{ t('models.editorDescription') }}
            </p>
          </div>

          <div class="flex w-full flex-col gap-2 sm:w-auto sm:flex-row sm:justify-end">
            <button
              type="button"
              class="inline-flex min-h-10 items-center justify-center gap-2 rounded-2xl border border-gray-200 bg-white px-4 py-2 text-sm font-medium text-gray-700 shadow-sm transition hover:border-gray-300 hover:bg-gray-50 focus:outline-none focus:ring-2 focus:ring-blue-500/20 dark:border-gray-800 dark:bg-gray-900 dark:text-gray-100 dark:hover:bg-gray-850"
              @click="handleRefresh"
            >
              <svg viewBox="0 0 20 20" fill="none" stroke="currentColor" stroke-width="1.8" class="h-4 w-4">
                <path d="M16.25 10a6.25 6.25 0 1 1-1.83-4.42M16.25 4.25v4h-4" stroke-linecap="round" stroke-linejoin="round" />
              </svg>
              {{ t('common.refresh') }}
            </button>
            <button
              type="button"
              class="inline-flex min-h-10 items-center justify-center gap-2 rounded-2xl bg-blue-600 px-4 py-2 text-sm font-semibold text-white shadow-sm shadow-blue-600/20 transition hover:bg-blue-500 focus:outline-none focus:ring-2 focus:ring-blue-500/30 dark:bg-blue-500 dark:hover:bg-blue-400"
              @click="handleCreate"
            >
              <svg viewBox="0 0 20 20" fill="none" stroke="currentColor" stroke-width="1.9" class="h-4 w-4">
                <path d="M10 4.25v11.5M4.25 10h11.5" stroke-linecap="round" />
              </svg>
              {{ isCreateMode ? t('common.collapse') : t('models.addModels') }}
            </button>
          </div>
        </div>

        <div class="grid gap-3 border-b border-gray-100 px-5 py-4 dark:border-gray-850 md:grid-cols-3">
          <div class="rounded-2xl border border-gray-100 bg-gray-50/80 px-4 py-3 dark:border-gray-800 dark:bg-gray-900/60">
            <div class="text-xs font-medium uppercase tracking-wide text-gray-500 dark:text-gray-400">{{ t('models.enabledCountLabel') }}</div>
            <div class="mt-1 flex items-end gap-2">
              <span class="text-2xl font-semibold text-gray-950 dark:text-gray-50">{{ activeModelCount }}</span>
              <span class="pb-1 text-xs text-emerald-600 dark:text-emerald-300">{{ t('common.enabled') }}</span>
            </div>
          </div>
          <div class="rounded-2xl border border-gray-100 bg-gray-50/80 px-4 py-3 dark:border-gray-800 dark:bg-gray-900/60">
            <div class="text-xs font-medium uppercase tracking-wide text-gray-500 dark:text-gray-400">{{ t('models.disabledCountLabel') }}</div>
            <div class="mt-1 flex items-end gap-2">
              <span class="text-2xl font-semibold text-gray-950 dark:text-gray-50">{{ inactiveModelCount }}</span>
              <span class="pb-1 text-xs text-gray-500 dark:text-gray-400">{{ t('common.disabled') }}</span>
            </div>
          </div>
          <div class="rounded-2xl border border-gray-100 bg-gray-50/80 px-4 py-3 dark:border-gray-800 dark:bg-gray-900/60">
            <div class="text-xs font-medium uppercase tracking-wide text-gray-500 dark:text-gray-400">{{ t('models.providerCountLabel') }}</div>
            <div class="mt-1 flex items-end gap-2">
              <span class="text-2xl font-semibold text-gray-950 dark:text-gray-50">{{ providerCount }}</span>
              <span class="pb-1 text-xs text-gray-500 dark:text-gray-400">{{ t('models.fields.provider') }}</span>
            </div>
          </div>
        </div>

        <div class="grid gap-3 px-5 py-4 lg:grid-cols-[minmax(0,1fr)_auto] lg:items-center">
          <div class="flex min-h-11 items-center rounded-2xl border border-gray-200 bg-gray-50 px-3.5 transition focus-within:border-blue-300 focus-within:bg-white focus-within:ring-4 focus-within:ring-blue-500/10 dark:border-gray-800 dark:bg-gray-900 dark:focus-within:border-blue-700 dark:focus-within:bg-gray-950">
            <div class="mr-3 self-center text-gray-400">
            <svg viewBox="0 0 20 20" fill="none" class="h-3.5 w-3.5" stroke="currentColor" stroke-width="1.75">
              <circle cx="9" cy="9" r="5.5" />
              <path d="m13.5 13.5 4 4" stroke-linecap="round" />
            </svg>
          </div>
          <input
            v-model="searchQuery"
            class="w-full bg-transparent py-2 text-sm text-gray-900 outline-none placeholder:text-gray-400 dark:text-gray-100"
            :placeholder="t('models.searchPlaceholder')"
          />
          <button
            v-if="searchQuery"
            type="button"
            class="rounded-full p-1 text-gray-400 transition hover:bg-gray-100 hover:text-gray-700 dark:hover:bg-gray-800 dark:hover:text-gray-200"
            @click="searchQuery = ''"
          >
            <svg viewBox="0 0 20 20" fill="none" class="h-3 w-3" stroke="currentColor" stroke-width="2">
              <path d="M5 5l10 10M15 5 5 15" stroke-linecap="round" />
            </svg>
          </button>
          </div>

          <div class="flex overflow-x-auto rounded-2xl border border-gray-200 bg-gray-50 p-1 scrollbar-none dark:border-gray-800 dark:bg-gray-900">
            <div class="flex gap-1 whitespace-nowrap text-sm">
            <button
              type="button"
              class="min-h-9 rounded-xl px-3 py-1.5 font-medium transition"
              :class="selectedViewOption === ''
                ? 'bg-white text-blue-700 shadow-sm ring-1 ring-gray-200 dark:bg-gray-950 dark:text-blue-200 dark:ring-gray-800'
                : 'text-gray-500 hover:bg-white/70 hover:text-gray-900 dark:text-gray-400 dark:hover:bg-gray-950 dark:hover:text-white'"
              @click="setViewOption('')"
            >
              {{ t('common.all') }}
            </button>
            <button
              type="button"
              class="min-h-9 rounded-xl px-3 py-1.5 font-medium transition"
              :class="selectedViewOption === 'active'
                ? 'bg-white text-blue-700 shadow-sm ring-1 ring-gray-200 dark:bg-gray-950 dark:text-blue-200 dark:ring-gray-800'
                : 'text-gray-500 hover:bg-white/70 hover:text-gray-900 dark:text-gray-400 dark:hover:bg-gray-950 dark:hover:text-white'"
              @click="setViewOption('active')"
            >
              {{ t('common.enabled') }}
            </button>
            <button
              type="button"
              class="min-h-9 rounded-xl px-3 py-1.5 font-medium transition"
              :class="selectedViewOption === 'inactive'
                ? 'bg-white text-blue-700 shadow-sm ring-1 ring-gray-200 dark:bg-gray-950 dark:text-blue-200 dark:ring-gray-800'
                : 'text-gray-500 hover:bg-white/70 hover:text-gray-900 dark:text-gray-400 dark:hover:bg-gray-950 dark:hover:text-white'"
              @click="setViewOption('inactive')"
            >
              {{ t('common.disabled') }}
            </button>
            </div>
          </div>
        </div>

        <div v-if="hasTags" class="flex overflow-x-auto border-t border-gray-100 px-5 pb-4 pt-0 scrollbar-none dark:border-gray-850">
          <div class="flex gap-1 whitespace-nowrap px-0.5 text-xs">
            <button
              type="button"
              class="rounded-full px-3 py-1.5 transition"
              :class="selectedTag === ''
                ? 'bg-blue-50 text-blue-700 dark:bg-blue-950/40 dark:text-blue-200'
                : 'text-gray-500 hover:bg-gray-100 hover:text-gray-900 dark:text-gray-400 dark:hover:bg-gray-800 dark:hover:text-white'"
              @click="setTag('')"
            >
              # {{ t('common.all') }}
            </button>
            <button
              v-for="tag in tags"
              :key="tag"
              type="button"
              class="rounded-full px-3 py-1.5 transition"
              :class="selectedTag === tag
                ? 'bg-blue-50 text-blue-700 dark:bg-blue-950/40 dark:text-blue-200'
                : 'text-gray-500 hover:bg-gray-100 hover:text-gray-900 dark:text-gray-400 dark:hover:bg-gray-800 dark:hover:text-white'"
              @click="setTag(tag)"
            >
              # {{ tag }}
            </button>
          </div>
        </div>
      </section>

      <section
        v-if="isCreateMode"
        class="rounded-3xl border border-gray-200 bg-white p-6 shadow-sm dark:border-gray-800 dark:bg-gray-950"
      >
        <div class="mb-6 flex flex-col gap-3 md:flex-row md:items-start md:justify-between">
          <div>
            <h2 class="text-lg font-semibold text-gray-900 dark:text-gray-100">{{ t('models.fetchConfigTitle') }}</h2>
            <p class="mt-1 text-sm text-gray-500 dark:text-gray-400">
              {{ t('models.fetchConfigDescription') }}
            </p>
          </div>
          <button
            type="button"
            class="rounded-xl border border-gray-300 px-4 py-2 text-sm text-gray-700 hover:border-blue-500 hover:text-blue-600 dark:border-gray-700 dark:text-gray-200 dark:hover:border-blue-400 dark:hover:text-blue-300"
            @click="closeEditor"
          >
            {{ t('common.close') }}
          </button>
        </div>

        <div class="grid gap-4 md:grid-cols-2">
          <div class="relative">
            <span class="mb-2 block text-sm font-medium text-gray-700 dark:text-gray-200">{{ t('models.fields.upstream') }}</span>
            <button
              type="button"
              class="flex w-full items-center justify-between gap-3 rounded-2xl border border-gray-300 bg-white px-4 py-3 text-left text-sm outline-none transition hover:border-blue-300 focus:border-blue-500 dark:border-gray-700 dark:bg-gray-900 dark:text-gray-100"
              @click="isUpstreamSelectorOpen = !isUpstreamSelectorOpen"
            >
              <span v-if="selectedUpstream" class="min-w-0">
                <span class="flex items-center gap-2">
                  <span class="h-2 w-2 rounded-full bg-emerald-500"></span>
                  <span class="font-medium text-gray-950 dark:text-gray-100">{{ selectedUpstream.name }}</span>
                </span>
                <span class="mt-1 block truncate text-xs text-gray-500 dark:text-gray-400">
                  {{ selectedUpstream.baseUrl }}
                </span>
              </span>
              <span v-else class="text-gray-500 dark:text-gray-400">
                {{ t('models.placeholders.selectUpstream') }}
              </span>
              <svg
                viewBox="0 0 20 20"
                fill="none"
                stroke="currentColor"
                stroke-width="1.8"
                class="h-4 w-4 shrink-0 text-gray-400 transition"
                :class="isUpstreamSelectorOpen ? 'rotate-180' : ''"
              >
                <path d="m5 8 5 5 5-5" stroke-linecap="round" stroke-linejoin="round" />
              </svg>
            </button>

            <div
              v-if="isUpstreamSelectorOpen"
              class="absolute z-20 mt-2 max-h-72 w-full overflow-y-auto rounded-2xl border border-gray-200 bg-white p-2 shadow-xl shadow-gray-900/10 dark:border-gray-800 dark:bg-gray-950"
            >
              <button
                v-for="item in activeUpstreams"
                :key="item.id"
                type="button"
                class="flex w-full items-start gap-3 rounded-xl px-3 py-2.5 text-left transition hover:bg-gray-50 dark:hover:bg-gray-900"
                :class="selectedUpstreamId === item.id ? 'bg-blue-50 dark:bg-blue-950/30' : ''"
                @click="selectUpstream(item.id)"
              >
                <span class="mt-1 h-2 w-2 rounded-full bg-emerald-500"></span>
                <span class="min-w-0 flex-1">
                  <span class="flex items-center gap-2">
                    <span class="truncate text-sm font-medium text-gray-950 dark:text-gray-100">{{ item.name }}</span>
                    <span
                      v-if="selectedUpstreamId === item.id"
                      class="rounded-full bg-blue-100 px-2 py-0.5 text-[10px] font-medium text-blue-700 dark:bg-blue-900/50 dark:text-blue-200"
                    >
                      当前
                    </span>
                  </span>
                  <span class="mt-1 block truncate text-xs text-gray-500 dark:text-gray-400">{{ item.baseUrl }}</span>
                </span>
              </button>

              <div
                v-if="!activeUpstreams.length"
                class="rounded-xl border border-dashed border-gray-200 px-3 py-5 text-center text-xs text-gray-500 dark:border-gray-800 dark:text-gray-400"
              >
                暂无可用上游渠道，请先到管理员设置中新增并保存。
              </div>
            </div>
            <div class="mt-2 text-xs text-gray-500 dark:text-gray-400">
              {{ t('models.fetchConfigDescription') }}
            </div>
          </div>
        </div>

        <div class="mt-5 rounded-[28px] border border-blue-100 bg-blue-50/40 p-4 dark:border-blue-900/40 dark:bg-blue-950/10">
          <div class="mb-4 flex flex-col gap-1 sm:flex-row sm:items-end sm:justify-between">
            <div>
              <div class="text-sm font-semibold text-gray-900 dark:text-gray-100">{{ t('models.fields.runtimeParams') }}</div>
              <p class="mt-1 text-xs leading-5 text-gray-500 dark:text-gray-400">{{ t('models.hints.runtimeParams') }}</p>
            </div>
            <span class="rounded-full bg-white px-3 py-1 text-[11px] font-medium text-blue-700 ring-1 ring-blue-100 dark:bg-gray-950 dark:text-blue-200 dark:ring-blue-900/60">
              {{ t('models.fields.paramsVisualMode') }}
            </span>
          </div>

          <div class="grid gap-4 lg:grid-cols-[1.1fr_1.4fr]">
            <div class="rounded-3xl border border-gray-200 bg-white p-4 shadow-sm dark:border-gray-800 dark:bg-gray-950">
              <div class="mb-4">
                <div class="mb-2 text-xs font-medium uppercase tracking-wide text-gray-500 dark:text-gray-400">{{ t('models.fields.endpointMode') }}</div>
                <div class="grid grid-cols-3 gap-1 rounded-2xl bg-gray-100 p-1 dark:bg-gray-900">
                  <button
                    v-for="option in endpointModeOptions"
                    :key="option.value"
                    type="button"
                    class="min-h-10 rounded-xl px-2 text-xs font-semibold transition focus:outline-none focus:ring-2 focus:ring-blue-500/25"
                    :class="form.endpointMode === option.value
                      ? 'bg-white text-blue-700 shadow-sm ring-1 ring-blue-100 dark:bg-gray-950 dark:text-blue-200 dark:ring-blue-900/50'
                      : 'text-gray-500 hover:bg-white/70 hover:text-gray-900 dark:text-gray-400 dark:hover:bg-gray-950 dark:hover:text-white'"
                    @click="form.endpointMode = option.value"
                  >
                    {{ option.label }}
                  </button>
                </div>
                <p class="mt-2 text-xs leading-5 text-gray-500 dark:text-gray-400">{{ t('models.hints.endpointMode') }}</p>
              </div>

              <div class="mb-2 text-xs font-medium uppercase tracking-wide text-gray-500 dark:text-gray-400">{{ t('models.fields.reasoningEffort') }}</div>
              <div class="grid grid-cols-5 gap-1 rounded-2xl bg-gray-100 p-1 dark:bg-gray-900">
                <button
                  v-for="option in reasoningEffortOptions"
                  :key="option.value"
                  type="button"
                  class="min-h-10 rounded-xl px-2 text-xs font-semibold transition focus:outline-none focus:ring-2 focus:ring-blue-500/25"
                  :class="form.reasoningEffort === option.value
                    ? 'bg-white text-blue-700 shadow-sm ring-1 ring-blue-100 dark:bg-gray-950 dark:text-blue-200 dark:ring-blue-900/50'
                    : 'text-gray-500 hover:bg-white/70 hover:text-gray-900 dark:text-gray-400 dark:hover:bg-gray-950 dark:hover:text-white'"
                  @click="form.reasoningEffort = option.value"
                >
                  {{ option.label }}
                </button>
              </div>
              <p class="mt-2 text-xs leading-5 text-gray-500 dark:text-gray-400">{{ t('models.hints.reasoningEffort') }}</p>
            </div>

            <div class="grid gap-3 sm:grid-cols-3">
              <label class="block rounded-3xl border border-gray-200 bg-white p-4 shadow-sm transition focus-within:border-blue-300 focus-within:ring-4 focus-within:ring-blue-500/10 dark:border-gray-800 dark:bg-gray-950 dark:focus-within:border-blue-700">
                <span class="mb-2 block text-xs font-medium text-gray-500 dark:text-gray-400">{{ t('models.fields.contextWindow') }}</span>
                <input
                  v-model="form.contextWindow"
                  inputmode="numeric"
                  class="w-full bg-transparent text-lg font-semibold text-gray-950 outline-none placeholder:text-gray-400 dark:text-gray-100"
                  :placeholder="t('models.placeholders.contextWindow')"
                />
              </label>

              <label class="block rounded-3xl border border-gray-200 bg-white p-4 shadow-sm transition focus-within:border-blue-300 focus-within:ring-4 focus-within:ring-blue-500/10 dark:border-gray-800 dark:bg-gray-950 dark:focus-within:border-blue-700">
                <span class="mb-2 block text-xs font-medium text-gray-500 dark:text-gray-400">{{ t('models.fields.maxContextTokens') }}</span>
                <input
                  v-model="form.maxContextTokens"
                  inputmode="numeric"
                  class="w-full bg-transparent text-lg font-semibold text-gray-950 outline-none placeholder:text-gray-400 dark:text-gray-100"
                  :placeholder="t('models.placeholders.maxContextTokens')"
                />
              </label>

              <label class="block rounded-3xl border border-gray-200 bg-white p-4 shadow-sm transition focus-within:border-blue-300 focus-within:ring-4 focus-within:ring-blue-500/10 dark:border-gray-800 dark:bg-gray-950 dark:focus-within:border-blue-700">
                <span class="mb-2 block text-xs font-medium text-gray-500 dark:text-gray-400">{{ t('models.fields.maxTokens') }}</span>
                <input
                  v-model="form.maxTokens"
                  inputmode="numeric"
                  class="w-full bg-transparent text-lg font-semibold text-gray-950 outline-none placeholder:text-gray-400 dark:text-gray-100"
                  :placeholder="t('models.placeholders.maxTokens')"
                />
              </label>

              <label
                v-if="form.endpointMode === 'custom'"
                class="block rounded-3xl border border-gray-200 bg-white p-4 shadow-sm transition focus-within:border-blue-300 focus-within:ring-4 focus-within:ring-blue-500/10 dark:border-gray-800 dark:bg-gray-950 dark:focus-within:border-blue-700 sm:col-span-3"
              >
                <span class="mb-2 block text-xs font-medium text-gray-500 dark:text-gray-400">{{ t('models.fields.endpoint') }}</span>
                <input
                  v-model="form.endpoint"
                  class="w-full bg-transparent text-sm font-semibold text-gray-950 outline-none placeholder:text-gray-400 dark:text-gray-100"
                  :placeholder="t('models.placeholders.endpoint')"
                />
              </label>
            </div>
          </div>
        </div>

        <div class="mt-4 flex flex-wrap gap-2">
          <button
            type="button"
            class="rounded-2xl bg-blue-600 px-5 py-3 text-sm font-medium text-white hover:bg-blue-500 disabled:cursor-not-allowed disabled:opacity-60"
            :disabled="isFetchingRemoteModels || !canFetchRemoteModels"
            @click="fetchRemoteModels"
          >
            {{ isFetchingRemoteModels ? t('models.fetchingRemoteModels') : t('models.fetchModelsAction') }}
          </button>
          <button
            type="button"
            class="rounded-2xl border border-gray-300 px-5 py-3 text-sm font-medium text-gray-700 hover:border-gray-400 disabled:cursor-not-allowed disabled:opacity-60 dark:border-gray-700 dark:text-gray-200"
            :disabled="!canAddSelectedRemoteModels"
            @click="addSelectedRemoteModels"
          >
            {{ isAddingRemoteModels ? t('common.saving') : t('models.addSelected') }}
          </button>
          <button
            type="button"
            class="rounded-2xl border border-gray-300 px-5 py-3 text-sm font-medium text-gray-700 hover:border-gray-400 disabled:cursor-not-allowed disabled:opacity-60 dark:border-gray-700 dark:text-gray-200"
            :disabled="!selectableRemoteModels.length"
            @click="toggleSelectAllRemoteModels"
          >
            {{ areAllRemoteModelsSelected ? t('common.clear') : t('models.selectAllAvailable') }}
          </button>
        </div>

        <div
          v-if="remoteFetchError"
          class="mt-4 rounded-2xl bg-red-50 px-4 py-3 text-sm text-red-600 dark:bg-red-950/40 dark:text-red-300"
        >
          {{ remoteFetchError }}
        </div>

        <div
          v-else-if="!remoteModels.length"
          class="mt-6 flex flex-col items-center justify-center rounded-3xl border border-gray-200 bg-gray-50 py-14 text-center dark:border-gray-800 dark:bg-gray-900/60"
        >
          <div class="mb-3 text-3xl">:/</div>
          <div class="text-lg font-medium text-gray-900 dark:text-gray-100">{{ t('models.remoteEmptyTitle') }}</div>
          <div class="mt-1 max-w-xl text-xs text-gray-500 dark:text-gray-400">
            {{ t('models.remoteEmptyDescription') }}
          </div>
        </div>

        <div v-else class="mt-6 rounded-3xl border border-gray-200 dark:border-gray-800">
          <div class="border-b border-gray-200 px-4 py-3 text-sm text-gray-500 dark:border-gray-800 dark:text-gray-400">
            {{ t('models.remoteListTitle', { count: remoteModels.length }) }}
          </div>

          <div class="grid gap-1 p-3 lg:grid-cols-2">
            <article
              v-for="model in remoteModels"
              :key="model.id"
              class="rounded-2xl border px-3 py-3 transition"
              :class="model.isAdded
                ? 'border-emerald-200 bg-emerald-50/60 dark:border-emerald-900 dark:bg-emerald-950/20'
                : selectedRemoteModelIds.includes(model.id)
                  ? 'border-blue-300 bg-blue-50 dark:border-blue-700 dark:bg-blue-950/20'
                  : 'border-gray-200 hover:bg-gray-50 dark:border-gray-800 dark:hover:bg-gray-900/60'"
            >
              <div class="flex items-start gap-3">
                <input
                  :checked="selectedRemoteModelIds.includes(model.id)"
                  :disabled="model.isAdded"
                  type="checkbox"
                  class="mt-1 h-4 w-4"
                  @change="toggleRemoteSelection(model.id)"
                />

                <div class="min-w-0 flex-1">
                  <div class="flex flex-wrap items-center gap-2">
                    <div class="truncate font-medium text-gray-900 dark:text-gray-100">{{ model.name }}</div>
                    <span
                      v-if="model.isAdded"
                      class="rounded-full bg-emerald-100 px-2 py-0.5 text-[11px] font-medium text-emerald-700 dark:bg-emerald-950/40 dark:text-emerald-300"
                    >
                      {{ t('models.alreadyAdded') }}
                    </span>
                  </div>

                  <div class="mt-1 truncate text-xs text-gray-500 dark:text-gray-400">{{ model.id }}</div>
                  <div class="mt-1 text-xs text-gray-500 dark:text-gray-400">
                    {{ t('models.fields.provider') }}: {{ model.provider }}
                  </div>
                  <div class="mt-2 line-clamp-2 text-xs text-gray-500 dark:text-gray-400">
                    {{ model.description || model.id }}
                  </div>
                </div>
              </div>
            </article>
          </div>
        </div>
      </section>

      <section
        v-if="isEditMode"
        class="rounded-3xl border border-gray-200 bg-white p-6 shadow-sm dark:border-gray-800 dark:bg-gray-950"
      >
        <div class="mb-6 flex flex-col gap-4 md:flex-row md:items-start md:justify-between">
          <div>
            <h2 class="text-lg font-semibold text-gray-900 dark:text-gray-100">{{ t('models.editModel') }}</h2>
            <p class="mt-1 text-sm text-gray-500 dark:text-gray-400">
              {{ t('models.editDescription') }}
            </p>
          </div>

          <div class="flex gap-2">
            <button
              type="button"
              class="rounded-xl border border-gray-300 px-4 py-2 text-sm text-gray-700 hover:border-blue-500 hover:text-blue-600 dark:border-gray-700 dark:text-gray-200 dark:hover:border-blue-400 dark:hover:text-blue-300"
              @click="closeEditor"
            >
              {{ t('common.close') }}
            </button>
          </div>
        </div>

        <div
          v-if="isLoadingEditor"
          class="mb-4 rounded-2xl border border-gray-200 bg-gray-50 px-4 py-3 text-sm text-gray-500 dark:border-gray-800 dark:bg-gray-900 dark:text-gray-400"
        >
          {{ t('models.loading') }}
        </div>

        <div v-else class="mb-5 grid gap-3 text-xs text-gray-500 dark:text-gray-400 md:grid-cols-2">
          <div class="rounded-2xl border border-gray-200 px-4 py-3 dark:border-gray-800">
            <div class="font-medium text-gray-700 dark:text-gray-200">{{ t('models.fields.createdAt') }}</div>
            <div class="mt-1">{{ formatTimestamp(currentModelDetail?.createdAt) }}</div>
          </div>
          <div class="rounded-2xl border border-gray-200 px-4 py-3 dark:border-gray-800">
            <div class="font-medium text-gray-700 dark:text-gray-200">{{ t('models.fields.updatedAt') }}</div>
            <div class="mt-1">{{ formatTimestamp(currentModelDetail?.updatedAt) }}</div>
          </div>
        </div>

        <form class="grid gap-4 md:grid-cols-2" @submit.prevent="handleSubmit">
          <label class="block">
            <span class="mb-2 block text-sm font-medium text-gray-700 dark:text-gray-200">{{ t('models.fields.id') }}</span>
            <input
              v-model="form.id"
              disabled
              class="w-full rounded-2xl border border-gray-300 bg-white px-4 py-3 text-sm outline-none disabled:bg-gray-100 dark:border-gray-700 dark:bg-gray-900 dark:text-gray-100 dark:disabled:bg-gray-900/60"
            />
          </label>

          <label class="block">
            <span class="mb-2 block text-sm font-medium text-gray-700 dark:text-gray-200">{{ t('models.fields.name') }}</span>
            <input
              v-model="form.name"
              class="w-full rounded-2xl border border-gray-300 bg-white px-4 py-3 text-sm outline-none transition focus:border-blue-500 focus:ring-4 focus:ring-blue-500/10 dark:border-gray-700 dark:bg-gray-900 dark:text-gray-100"
            />
          </label>

          <label class="block">
            <span class="mb-2 block text-sm font-medium text-gray-700 dark:text-gray-200">{{ t('models.fields.provider') }}</span>
            <input
              v-model="form.provider"
              class="w-full rounded-2xl border border-gray-300 bg-white px-4 py-3 text-sm outline-none transition focus:border-blue-500 focus:ring-4 focus:ring-blue-500/10 dark:border-gray-700 dark:bg-gray-900 dark:text-gray-100"
            />
          </label>

          <label class="block">
            <span class="mb-2 block text-sm font-medium text-gray-700 dark:text-gray-200">{{ t('models.fields.baseModel') }}</span>
            <input
              v-model="form.baseModelId"
              class="w-full rounded-2xl border border-gray-300 bg-white px-4 py-3 text-sm outline-none transition focus:border-blue-500 focus:ring-4 focus:ring-blue-500/10 dark:border-gray-700 dark:bg-gray-900 dark:text-gray-100"
            />
          </label>

          <label class="flex items-center gap-3 rounded-2xl border border-gray-200 bg-gray-50 px-4 py-3 text-sm text-gray-700 dark:border-gray-800 dark:bg-gray-900/60 dark:text-gray-200">
            <input v-model="form.isActive" type="checkbox" class="h-4 w-4 rounded border-gray-300 text-blue-600 focus:ring-blue-500" />
            {{ t('models.fields.enable') }}
          </label>

          <label class="block">
            <span class="mb-2 block text-sm font-medium text-gray-700 dark:text-gray-200">{{ t('models.fields.tags') }}</span>
            <input
              v-model="form.tagsText"
              class="w-full rounded-2xl border border-gray-300 bg-white px-4 py-3 text-sm outline-none transition focus:border-blue-500 focus:ring-4 focus:ring-blue-500/10 dark:border-gray-700 dark:bg-gray-900 dark:text-gray-100"
              :placeholder="t('models.placeholders.tags')"
            />
          </label>

          <label class="block md:col-span-2">
            <span class="mb-2 block text-sm font-medium text-gray-700 dark:text-gray-200">{{ t('common.description') }}</span>
            <textarea
              v-model="form.description"
              rows="3"
              class="w-full rounded-2xl border border-gray-300 bg-white px-4 py-3 text-sm outline-none transition focus:border-blue-500 focus:ring-4 focus:ring-blue-500/10 dark:border-gray-700 dark:bg-gray-900 dark:text-gray-100"
            ></textarea>
          </label>

          <label class="block md:col-span-2">
            <span class="mb-2 block text-sm font-medium text-gray-700 dark:text-gray-200">{{ t('common.avatarUrl') }}</span>
            <input
              v-model="form.profileImageUrl"
              type="url"
              class="w-full rounded-2xl border border-gray-300 bg-white px-4 py-3 text-sm outline-none transition focus:border-blue-500 focus:ring-4 focus:ring-blue-500/10 dark:border-gray-700 dark:bg-gray-900 dark:text-gray-100"
              placeholder="https://example.com/model.png"
            />
          </label>

          <div class="md:col-span-2 rounded-[28px] border border-blue-100 bg-blue-50/40 p-4 dark:border-blue-900/40 dark:bg-blue-950/10">
            <div class="mb-4 flex flex-col gap-1 sm:flex-row sm:items-end sm:justify-between">
              <div>
                <div class="text-sm font-semibold text-gray-900 dark:text-gray-100">{{ t('models.fields.runtimeParams') }}</div>
                <p class="mt-1 text-xs leading-5 text-gray-500 dark:text-gray-400">{{ t('models.hints.runtimeParams') }}</p>
              </div>
              <span class="rounded-full bg-white px-3 py-1 text-[11px] font-medium text-blue-700 ring-1 ring-blue-100 dark:bg-gray-950 dark:text-blue-200 dark:ring-blue-900/60">
                {{ t('models.fields.paramsVisualMode') }}
              </span>
            </div>

            <div class="grid gap-4 lg:grid-cols-[1.1fr_1.4fr]">
              <div class="rounded-3xl border border-gray-200 bg-white p-4 shadow-sm dark:border-gray-800 dark:bg-gray-950">
                <div class="mb-4">
                  <div class="mb-2 text-xs font-medium uppercase tracking-wide text-gray-500 dark:text-gray-400">{{ t('models.fields.endpointMode') }}</div>
                  <div class="grid grid-cols-3 gap-1 rounded-2xl bg-gray-100 p-1 dark:bg-gray-900">
                    <button
                      v-for="option in endpointModeOptions"
                      :key="option.value"
                      type="button"
                      class="min-h-10 rounded-xl px-2 text-xs font-semibold transition focus:outline-none focus:ring-2 focus:ring-blue-500/25"
                      :class="form.endpointMode === option.value
                        ? 'bg-white text-blue-700 shadow-sm ring-1 ring-blue-100 dark:bg-gray-950 dark:text-blue-200 dark:ring-blue-900/50'
                        : 'text-gray-500 hover:bg-white/70 hover:text-gray-900 dark:text-gray-400 dark:hover:bg-gray-950 dark:hover:text-white'"
                      @click="form.endpointMode = option.value"
                    >
                      {{ option.label }}
                    </button>
                  </div>
                  <p class="mt-2 text-xs leading-5 text-gray-500 dark:text-gray-400">{{ t('models.hints.endpointMode') }}</p>
                </div>

                <div class="mb-2 text-xs font-medium uppercase tracking-wide text-gray-500 dark:text-gray-400">{{ t('models.fields.reasoningEffort') }}</div>
                <div class="grid grid-cols-5 gap-1 rounded-2xl bg-gray-100 p-1 dark:bg-gray-900">
                  <button
                    v-for="option in reasoningEffortOptions"
                    :key="option.value"
                    type="button"
                    class="min-h-10 rounded-xl px-2 text-xs font-semibold transition focus:outline-none focus:ring-2 focus:ring-blue-500/25"
                    :class="form.reasoningEffort === option.value
                      ? 'bg-white text-blue-700 shadow-sm ring-1 ring-blue-100 dark:bg-gray-950 dark:text-blue-200 dark:ring-blue-900/50'
                      : 'text-gray-500 hover:bg-white/70 hover:text-gray-900 dark:text-gray-400 dark:hover:bg-gray-950 dark:hover:text-white'"
                    @click="form.reasoningEffort = option.value"
                  >
                    {{ option.label }}
                  </button>
                </div>
                <p class="mt-2 text-xs leading-5 text-gray-500 dark:text-gray-400">{{ t('models.hints.reasoningEffort') }}</p>
              </div>

              <div class="grid gap-3 sm:grid-cols-3">
                <label class="block rounded-3xl border border-gray-200 bg-white p-4 shadow-sm transition focus-within:border-blue-300 focus-within:ring-4 focus-within:ring-blue-500/10 dark:border-gray-800 dark:bg-gray-950 dark:focus-within:border-blue-700">
                  <span class="mb-2 block text-xs font-medium text-gray-500 dark:text-gray-400">{{ t('models.fields.contextWindow') }}</span>
                  <input
                    v-model="form.contextWindow"
                    inputmode="numeric"
                    class="w-full bg-transparent text-lg font-semibold text-gray-950 outline-none placeholder:text-gray-400 dark:text-gray-100"
                    :placeholder="t('models.placeholders.contextWindow')"
                  />
                </label>

                <label class="block rounded-3xl border border-gray-200 bg-white p-4 shadow-sm transition focus-within:border-blue-300 focus-within:ring-4 focus-within:ring-blue-500/10 dark:border-gray-800 dark:bg-gray-950 dark:focus-within:border-blue-700">
                  <span class="mb-2 block text-xs font-medium text-gray-500 dark:text-gray-400">{{ t('models.fields.maxContextTokens') }}</span>
                  <input
                    v-model="form.maxContextTokens"
                    inputmode="numeric"
                    class="w-full bg-transparent text-lg font-semibold text-gray-950 outline-none placeholder:text-gray-400 dark:text-gray-100"
                    :placeholder="t('models.placeholders.maxContextTokens')"
                  />
                </label>

                <label class="block rounded-3xl border border-gray-200 bg-white p-4 shadow-sm transition focus-within:border-blue-300 focus-within:ring-4 focus-within:ring-blue-500/10 dark:border-gray-800 dark:bg-gray-950 dark:focus-within:border-blue-700">
                  <span class="mb-2 block text-xs font-medium text-gray-500 dark:text-gray-400">{{ t('models.fields.maxTokens') }}</span>
                  <input
                    v-model="form.maxTokens"
                    inputmode="numeric"
                    class="w-full bg-transparent text-lg font-semibold text-gray-950 outline-none placeholder:text-gray-400 dark:text-gray-100"
                    :placeholder="t('models.placeholders.maxTokens')"
                  />
                </label>

                <label
                  v-if="form.endpointMode === 'custom'"
                  class="block rounded-3xl border border-gray-200 bg-white p-4 shadow-sm transition focus-within:border-blue-300 focus-within:ring-4 focus-within:ring-blue-500/10 dark:border-gray-800 dark:bg-gray-950 dark:focus-within:border-blue-700 sm:col-span-3"
                >
                  <span class="mb-2 block text-xs font-medium text-gray-500 dark:text-gray-400">{{ t('models.fields.endpoint') }}</span>
                  <input
                    v-model="form.endpoint"
                    class="w-full bg-transparent text-sm font-semibold text-gray-950 outline-none placeholder:text-gray-400 dark:text-gray-100"
                    :placeholder="t('models.placeholders.endpoint')"
                  />
                </label>
              </div>
            </div>
          </div>

          <div class="md:col-span-2">
            <div class="mb-2 text-sm font-medium text-gray-700 dark:text-gray-200">{{ t('models.fields.commonParams') }}</div>
            <div class="grid gap-4 md:grid-cols-3">
              <label v-if="form.endpointMode === 'custom'" class="block">
                <span class="mb-2 block text-xs font-medium text-gray-500 dark:text-gray-400">{{ t('models.fields.endpoint') }}</span>
                <input
                  v-model="form.endpoint"
                  class="w-full rounded-2xl border border-gray-300 bg-white px-4 py-3 text-sm outline-none transition focus:border-blue-500 focus:ring-4 focus:ring-blue-500/10 dark:border-gray-700 dark:bg-gray-900 dark:text-gray-100"
                  :placeholder="t('models.placeholders.endpoint')"
                />
              </label>

              <label class="block">
                <span class="mb-2 block text-xs font-medium text-gray-500 dark:text-gray-400">{{ t('models.fields.baseUrl') }}</span>
                <input
                  v-model="form.baseUrl"
                  class="w-full rounded-2xl border border-gray-300 bg-white px-4 py-3 text-sm outline-none transition focus:border-blue-500 focus:ring-4 focus:ring-blue-500/10 dark:border-gray-700 dark:bg-gray-900 dark:text-gray-100"
                  :placeholder="t('models.placeholders.baseUrl')"
                />
              </label>

              <label class="block">
                <span class="mb-2 block text-xs font-medium text-gray-500 dark:text-gray-400">{{ t('models.fields.apiKey') }}</span>
                <input
                  v-model="form.apiKey"
                  class="w-full rounded-2xl border border-gray-300 bg-white px-4 py-3 text-sm outline-none transition focus:border-blue-500 focus:ring-4 focus:ring-blue-500/10 dark:border-gray-700 dark:bg-gray-900 dark:text-gray-100"
                  :placeholder="t('models.placeholders.apiKey')"
                />
              </label>
            </div>
          </div>

          <label class="block md:col-span-2">
            <span class="mb-2 block text-sm font-medium text-gray-700 dark:text-gray-200">{{ t('models.fields.params') }}</span>
            <textarea
              v-model="form.paramsText"
              rows="8"
              class="w-full rounded-2xl border border-gray-300 bg-white px-4 py-3 font-mono text-sm outline-none transition focus:border-blue-500 focus:ring-4 focus:ring-blue-500/10 dark:border-gray-700 dark:bg-gray-900 dark:text-gray-100"
              :placeholder="t('models.placeholders.params')"
            ></textarea>
          </label>

          <label class="block md:col-span-2">
            <span class="mb-2 block text-sm font-medium text-gray-700 dark:text-gray-200">{{ t('models.fields.meta') }}</span>
            <textarea
              v-model="form.metaText"
              rows="8"
              class="w-full rounded-2xl border border-gray-300 bg-white px-4 py-3 font-mono text-sm outline-none transition focus:border-blue-500 focus:ring-4 focus:ring-blue-500/10 dark:border-gray-700 dark:bg-gray-900 dark:text-gray-100"
              :placeholder="t('models.placeholders.meta')"
            ></textarea>
          </label>

          <label class="block md:col-span-2">
            <span class="mb-2 block text-sm font-medium text-gray-700 dark:text-gray-200">{{ t('models.fields.accessGrants') }}</span>
            <textarea
              v-model="form.accessGrantsText"
              rows="6"
              class="w-full rounded-2xl border border-gray-300 bg-white px-4 py-3 font-mono text-sm outline-none transition focus:border-blue-500 focus:ring-4 focus:ring-blue-500/10 dark:border-gray-700 dark:bg-gray-900 dark:text-gray-100"
              :placeholder="t('models.placeholders.accessGrants')"
            ></textarea>
          </label>

          <div class="flex justify-end gap-2 md:col-span-2">
            <button
              type="button"
              class="rounded-2xl border border-gray-300 px-5 py-3 text-sm font-medium text-gray-700 hover:border-gray-400 dark:border-gray-700 dark:text-gray-200"
              @click="handleResetEditor"
            >
              {{ t('common.reset') }}
            </button>
            <button
              type="button"
              class="rounded-2xl border border-gray-300 px-5 py-3 text-sm font-medium text-gray-700 hover:border-gray-400 dark:border-gray-700 dark:text-gray-200"
              @click="closeEditor"
            >
              {{ t('common.close') }}
            </button>
            <button
              type="submit"
              class="rounded-2xl bg-blue-600 px-5 py-3 text-sm font-semibold text-white shadow-sm shadow-blue-600/20 transition hover:bg-blue-500 disabled:cursor-not-allowed disabled:opacity-60 dark:bg-blue-500 dark:hover:bg-blue-400"
              :disabled="isSaving || !canSubmit"
            >
              {{ isSaving ? t('common.saving') : t('common.saveChanges') }}
            </button>
          </div>
        </form>
      </section>

      <div
        v-if="isLoading"
        class="flex justify-center rounded-[28px] border border-gray-200 bg-white py-12 shadow-sm dark:border-gray-800 dark:bg-gray-950"
      >
        <div class="text-sm text-gray-500 dark:text-gray-400">{{ t('models.loading') }}</div>
      </div>

      <div
        v-else-if="loadError"
        class="rounded-3xl bg-red-50 px-5 py-4 text-sm text-red-600 dark:bg-red-950/40 dark:text-red-300"
      >
        {{ loadError }}
      </div>

      <div
        v-else-if="!models.length"
        class="flex flex-col items-center justify-center rounded-[28px] border border-gray-200 bg-white py-16 text-center shadow-sm dark:border-gray-800 dark:bg-gray-950"
      >
        <div class="mb-4 flex h-12 w-12 items-center justify-center rounded-2xl border border-gray-200 bg-gray-50 text-gray-400 dark:border-gray-800 dark:bg-gray-900">
          <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" class="h-6 w-6">
            <path d="M7 7.5h10M7 12h7M7 16.5h5" stroke-linecap="round" />
            <rect x="4" y="4" width="16" height="16" rx="3.5" />
          </svg>
        </div>
        <div class="text-lg font-medium text-gray-900 dark:text-gray-100">{{ t('models.emptyTitle') }}</div>
        <div class="mt-1 text-xs text-gray-500 dark:text-gray-400">
          {{ t('models.emptyDescription') }}
        </div>
      </div>

      <div
        v-else
        class="overflow-hidden rounded-[28px] border border-gray-200 bg-white shadow-sm dark:border-gray-800 dark:bg-gray-950"
      >
        <div class="hidden grid-cols-[minmax(0,1.45fr)_minmax(8rem,0.55fr)_minmax(8rem,0.55fr)_minmax(11rem,0.7fr)_auto] gap-4 border-b border-gray-100 bg-gray-50/70 px-5 py-3 text-xs font-medium uppercase tracking-wide text-gray-500 dark:border-gray-850 dark:bg-gray-900/60 dark:text-gray-400 lg:grid">
          <div>{{ t('models.fields.name') }}</div>
          <div>{{ t('models.fields.provider') }}</div>
          <div>{{ t('models.columns.status') }}</div>
          <div>{{ t('models.fields.updatedAt') }}</div>
          <div class="text-right">{{ t('models.columns.actions') }}</div>
        </div>

        <div class="divide-y divide-gray-100 dark:divide-gray-850">
          <article
            v-for="model in models"
            :key="model.id"
            class="group grid gap-4 px-4 py-4 transition hover:bg-blue-50/30 dark:hover:bg-blue-950/10 lg:grid-cols-[minmax(0,1.45fr)_minmax(8rem,0.55fr)_minmax(8rem,0.55fr)_minmax(11rem,0.7fr)_auto] lg:items-center lg:px-5"
          >
            <div class="flex min-w-0 items-start gap-3">
              <div class="relative flex h-12 w-12 shrink-0 items-center justify-center rounded-2xl bg-gradient-to-br from-slate-50 to-blue-50 ring-1 ring-gray-200 dark:from-gray-900 dark:to-blue-950/30 dark:ring-gray-800">
                <img
                  :src="getModelAvatarUrl(model.id)"
                  :alt="model.name"
                  class="h-8 w-8 rounded-xl object-cover"
                />
                <span class="absolute -bottom-1 -right-1 flex h-5 min-w-5 items-center justify-center rounded-full border border-white bg-white px-1 text-[9px] font-semibold text-gray-500 shadow-sm dark:border-gray-950 dark:bg-gray-900 dark:text-gray-400">
                  {{ getModelInitials(model) }}
                </span>
              </div>

              <div class="min-w-0 flex-1">
                <div class="flex min-w-0 flex-wrap items-center gap-2">
                  <h3 class="truncate text-[15px] font-semibold text-gray-950 dark:text-gray-100">
                    {{ model.name }}
                  </h3>
                  <span
                    v-if="model.baseModelId"
                    class="rounded-full border border-gray-200 bg-white px-2 py-0.5 text-[11px] font-medium text-gray-500 dark:border-gray-800 dark:bg-gray-900 dark:text-gray-400"
                  >
                    {{ t('models.baseLabel') }} {{ model.baseModelId }}
                  </span>
                </div>
                <div class="mt-1 truncate font-mono text-xs text-gray-500 dark:text-gray-400">
                  {{ model.id }}
                </div>
              </div>
            </div>

            <div class="flex items-center justify-between gap-3 lg:block">
              <span class="text-xs font-medium text-gray-500 dark:text-gray-400 lg:hidden">{{ t('models.fields.provider') }}</span>
              <span class="inline-flex max-w-full items-center rounded-full bg-gray-100 px-2.5 py-1 text-xs font-medium text-gray-700 dark:bg-gray-900 dark:text-gray-300">
                <span class="truncate">{{ model.provider || 'openai' }}</span>
              </span>
            </div>

            <div class="flex items-center justify-between gap-3 lg:block">
              <span class="text-xs font-medium text-gray-500 dark:text-gray-400 lg:hidden">{{ t('models.columns.status') }}</span>
              <button
                type="button"
                class="inline-flex min-h-9 shrink-0 items-center gap-1.5 rounded-full px-3 py-1 text-xs font-medium transition focus:outline-none focus:ring-2 focus:ring-blue-500/20"
                :class="model.isActive
                  ? 'bg-emerald-50 text-emerald-700 ring-1 ring-emerald-100 hover:bg-emerald-100 dark:bg-emerald-950/40 dark:text-emerald-300 dark:ring-emerald-900/60 dark:hover:bg-emerald-950/60'
                  : 'bg-gray-100 text-gray-600 ring-1 ring-gray-200 hover:bg-gray-200 dark:bg-gray-900 dark:text-gray-300 dark:ring-gray-800 dark:hover:bg-gray-850'"
                @click="handleToggle(model)"
              >
                <span
                  class="h-1.5 w-1.5 rounded-full"
                  :class="model.isActive ? 'bg-emerald-500' : 'bg-gray-400'"
                ></span>
                {{ model.isActive ? t('common.enabled') : t('common.disabled') }}
              </button>
            </div>

            <div class="flex items-center justify-between gap-3 text-xs text-gray-500 dark:text-gray-400 lg:block">
              <span class="font-medium lg:hidden">{{ t('models.fields.updatedAt') }}</span>
              <span v-if="hasTimestamp(model.updatedAt)">{{ formatTimestamp(model.updatedAt) }}</span>
              <span v-else class="text-gray-400 dark:text-gray-500">{{ t('models.noUpdateRecord') }}</span>
            </div>

            <div class="flex justify-end gap-1.5">
              <button
                type="button"
                class="inline-flex min-h-9 items-center gap-1.5 rounded-xl border border-gray-200 bg-white px-3 py-1.5 text-xs font-medium text-gray-600 shadow-sm transition hover:border-blue-200 hover:bg-blue-50 hover:text-blue-700 focus:outline-none focus:ring-2 focus:ring-blue-500/20 dark:border-gray-800 dark:bg-gray-900 dark:text-gray-300 dark:hover:border-blue-900 dark:hover:bg-blue-950/30 dark:hover:text-blue-300"
                @click="pushWithCurrentRedirect(getModelEditPath(model.id))"
              >
                <svg viewBox="0 0 20 20" fill="none" stroke="currentColor" stroke-width="1.8" class="h-3.5 w-3.5">
                  <path d="M2.75 10s2.5-4.25 7.25-4.25S17.25 10 17.25 10 14.75 14.25 10 14.25 2.75 10 2.75 10Z" stroke-linecap="round" stroke-linejoin="round" />
                  <circle cx="10" cy="10" r="1.75" />
                </svg>
                {{ t('models.viewAction') }}
              </button>
              <button
                type="button"
                class="inline-flex min-h-9 items-center gap-1.5 rounded-xl border border-transparent px-3 py-1.5 text-xs font-medium text-red-500 transition hover:border-red-100 hover:bg-red-50 hover:text-red-600 focus:outline-none focus:ring-2 focus:ring-red-500/20 dark:hover:border-red-950 dark:hover:bg-red-950/30"
                @click="handleDelete(model)"
              >
                <svg viewBox="0 0 20 20" fill="none" stroke="currentColor" stroke-width="1.8" class="h-3.5 w-3.5">
                  <path d="M7.25 3.75h5.5M4.75 6.25h10.5M8.25 8.75v5M11.75 8.75v5M6 6.25l.6 9.05a1.5 1.5 0 0 0 1.5 1.4h3.8a1.5 1.5 0 0 0 1.5-1.4l.6-9.05" stroke-linecap="round" stroke-linejoin="round" />
                </svg>
                {{ t('common.delete') }}
              </button>
            </div>
          </article>
        </div>

        <div class="flex items-center justify-between border-t border-gray-100 bg-gray-50/70 px-5 py-4 text-sm text-gray-500 dark:border-gray-850 dark:bg-gray-900/60 dark:text-gray-400">
          <div>{{ t('common.pageSummary', { currentPage, totalPages: hasNextPage ? '…' : currentPage }) }}</div>
          <div class="flex gap-2">
            <button
              type="button"
              class="rounded-xl border border-gray-200 px-3 py-1.5 transition hover:bg-gray-50 disabled:cursor-not-allowed disabled:border-gray-100 disabled:bg-gray-50 disabled:text-gray-300 dark:border-gray-800 dark:hover:bg-gray-850 dark:disabled:border-gray-850 dark:disabled:bg-gray-950 dark:disabled:text-gray-700"
              :disabled="currentPage <= 1"
              @click="currentPage -= 1"
            >
              {{ t('common.previousPage') }}
            </button>
            <button
              type="button"
              class="rounded-xl border border-gray-200 px-3 py-1.5 transition hover:bg-gray-50 disabled:cursor-not-allowed disabled:border-gray-100 disabled:bg-gray-50 disabled:text-gray-300 dark:border-gray-800 dark:hover:bg-gray-850 dark:disabled:border-gray-850 dark:disabled:bg-gray-950 dark:disabled:text-gray-700"
              :disabled="!hasNextPage"
              @click="currentPage += 1"
            >
              {{ t('common.nextPage') }}
            </button>
          </div>
        </div>
      </div>
    </div>
  </div>
</template>
