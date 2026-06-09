<script setup lang="ts">
import { modelApi } from '@/api/models'
import { openaiApi, type OpenAiUpstreamItem } from '@/api/openai'
import WorkspaceTopNav from '@/components/layout/WorkspaceTopNav.vue'
import { useDialog } from '@/composables/useDialog'
import { useBrandingStore } from '@/stores/branding'
import type { ApiError, CreateModelAdminRequest, Model, ModelAdminDetail, ModelAdminListItem } from '@/types'
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { toast } from 'vue-sonner'

const PAGE_SIZE = 50
const brandingStore = useBrandingStore()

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
  'route_weight',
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
  routeWeight: string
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
  readonly?: boolean
}>(), {
  mode: 'list',
  modelId: '',
  embedded: false,
  readonly: false,
})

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
let baseModelsRequest: Promise<void> | null = null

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
    routeWeight: '100',
    reasoningEffort: '',
    metaText: '{}',
    paramsText: '{}',
    accessGrantsText: '[]',
    isActive: true,
  }
}

const form = ref<ModelFormState>(createEmptyForm())
const isFormModalOpen = ref(false)
const formMode = ref<'create' | 'edit'>('create')
const formModelId = ref('')

const isCreateMode = computed(() => formMode.value === 'create')
const isEditMode = computed(() => formMode.value === 'edit')
const hasTags = computed(() => tags.value.length > 0)
const activeModelCount = computed(() => models.value.filter((model) => model.isActive).length)
const inactiveModelCount = computed(() => Math.max(models.value.length - activeModelCount.value, 0))
const providerCount = computed(() => new Set(models.value.map((model) => model.provider || 'openai')).size)
const routeModelIdPreview = computed(() => {
  const upstreamId = form.value.upstreamId.trim()
  const upstreamModelId = form.value.baseModelId.trim()
  if (upstreamId && upstreamModelId) {
    return `${upstreamId}/${upstreamModelId}`
  }
  return form.value.id
})
const canSubmit = computed(() => {
  const hasRouteId = form.value.upstreamId.trim()
    ? !!form.value.baseModelId.trim()
    : !!form.value.id.trim()
  return hasRouteId && !!form.value.name.trim() && !!form.value.provider.trim()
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

function getModelInitials(model: ModelAdminListItem) {
  const source = (model.name || model.id || '?').trim()
  return source.slice(0, 2).toUpperCase()
}

function getModelAvatar(model: ModelAdminListItem) {
  return model.profileImageUrl || brandingStore.defaultModelAvatarDisplayUrl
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
      return { key, value }
    }
  }
  return { key: fallback, value: '' }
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

function resolveRouteModelId(upstreamId: string, upstreamModelId: string, fallbackModelId: string) {
  if (upstreamId && upstreamModelId) {
    return `${upstreamId}/${upstreamModelId}`
  }
  return fallbackModelId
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
    routeWeight: String((model.routeWeight ?? extractNumericParam(params, ['route_weight'])) || '100'),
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
    const upstreamId = typeof model.upstreamId === 'string' && model.upstreamId.trim()
      ? model.upstreamId.trim()
      : typeof params.upstream_id === 'string' ? params.upstream_id : ''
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

function closeFormModal() {
  isFormModalOpen.value = false
  currentModelDetail.value = null
  resetForm()
  resetRemoteFetcher()
}

function openCreateModal() {
  if (props.readonly) {
    return
  }
  void loadBaseModels()
  formMode.value = 'create'
  formModelId.value = ''
  currentModelDetail.value = null
  resetForm()
  form.value.upstreamId = selectedUpstreamId.value
  resetRemoteFetcher()
  isFormModalOpen.value = true
}

async function openEditModal(modelId: string) {
  if (props.readonly) {
    return
  }
  void loadBaseModels()
  formMode.value = 'edit'
  formModelId.value = modelId
  isFormModalOpen.value = true
  isLoadingEditor.value = true
  try {
    const model = await modelApi.getById(modelId)
    currentModelDetail.value = model
    fillForm(model)
  } catch (error) {
    toast.error(getErrorMessage(error))
    closeFormModal()
  } finally {
    isLoadingEditor.value = false
  }
}

async function loadBaseModels() {
  if (baseModels.value.length) {
    return
  }
  if (baseModelsRequest) {
    return baseModelsRequest
  }

  baseModelsRequest = modelApi.getBaseModels()
    .then((response) => {
      baseModels.value = response.data ?? []
    })
    .catch(() => {
      baseModels.value = []
    })
    .finally(() => {
      baseModelsRequest = null
    })

  return baseModelsRequest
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
  const tagsList = form.value.tagsText.split(',').map((item) => item.trim()).filter(Boolean)

  if (description) { meta.description = description } else { delete meta.description }
  if (profileImageUrl) { meta.profile_image_url = profileImageUrl } else { delete meta.profile_image_url }
  if (tagsList.length) { meta.tags = tagsList } else { delete meta.tags }

  delete params.endpoint
  const endpoint = resolveEndpointValue(form.value.endpointMode, form.value.endpoint)
  if (endpoint) { params.endpoint = endpoint }

  delete params.baseUrl
  delete params.base_url
  if (form.value.baseUrl.trim()) { params[form.value.baseUrlParamKey] = form.value.baseUrl.trim() }

  delete params.apiKey
  delete params.api_key
  if (form.value.apiKey.trim()) { params[form.value.apiKeyParamKey] = form.value.apiKey.trim() }

  delete params.upstream_id
  delete params.upstreamId
  const upstreamId = form.value.upstreamId.trim()
  if (upstreamId) { params.upstream_id = upstreamId }

  assignNumericParam(params, 'context_window', form.value.contextWindow)
  assignNumericParam(params, 'max_context_tokens', form.value.maxContextTokens)
  assignNumericParam(params, 'max_tokens', form.value.maxTokens)
  assignNumericParam(params, 'route_weight', form.value.routeWeight)
  delete params.reasoning_effort
  delete meta.reasoning_effort
  if (form.value.reasoningEffort) { params.reasoning_effort = form.value.reasoningEffort }

  return {
    id: isEditMode.value
      ? form.value.id.trim()
      : resolveRouteModelId(upstreamId, form.value.baseModelId.trim(), form.value.id.trim()),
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
    const upstream = activeUpstreams.value.find((item) => item.id === selectedUpstreamId.value)
    if (!upstream) {
      remoteFetchError.value = t('models.messages.selectUpstreamFirst')
      return
    }
    const payload = await openaiApi.getModelsByUpstreamId(upstream.id)
    const data = Array.isArray(payload.data) ? payload.data : []
    remoteModels.value = data
      .filter((item): item is JsonObject => !!item && typeof item === 'object' && !Array.isArray(item))
      .map((item) => mapRemoteModelCandidate(item, upstream.baseUrl, upstream.id))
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
  if (selectedIds.has(id)) { selectedIds.delete(id) } else { selectedIds.add(id) }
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
  const upstream = selectedUpstream.value
  const upstreamId = selectedUpstreamId.value.trim()
  const params: JsonObject = { endpoint: '/v1/chat/completions' }

  if (upstreamId) { params.upstream_id = upstreamId }
  params.model = model.upstreamModelId
  params.route_weight = 100
  if (upstream?.baseUrl) { params.base_url = upstream.baseUrl }
  if (upstream?.apiKey) { params.api_key = upstream.apiKey }
  if (model.description) { meta.description = model.description }
  if (model.profileImageUrl) { meta.profile_image_url = model.profileImageUrl }

  return {
    id: model.id,
    name: model.name,
    provider: model.provider || 'openai',
    upstreamId: upstreamId || null,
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
      if (!failedResult) { resetRemoteFetcher(); return }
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
    if (isCreateMode.value) { await modelApi.create(payload) } else { await modelApi.update(payload) }
    toast.success(t(isCreateMode.value ? 'models.messages.created' : 'models.messages.updated'))
    await Promise.all([loadModels(), loadTags()])
    closeFormModal()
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
  if (props.readonly) {
    return
  }
  const confirmed = await confirm({
    title: t('common.delete'),
    description: t('models.confirmDelete', { name: model.name }),
    confirmLabel: t('common.delete'),
    cancelLabel: t('common.cancel'),
    tone: 'danger',
  })
  if (!confirmed) { return }
  try {
    await modelApi.delete(model.id)
    if (models.value.length === 1 && currentPage.value > 1) { currentPage.value -= 1 } else { await loadModels() }
    await loadTags()
    if (formModelId.value === model.id) { closeFormModal() }
    toast.success(t('models.messages.deleted'))
  } catch (error) {
    toast.error(getErrorMessage(error))
  }
}

async function handleResetEditor() {
  if (isEditMode.value && formModelId.value) { await openEditModal(formModelId.value) } else { resetForm() }
}

async function handleRefresh() {
  await Promise.all([loadModels(), loadTags()])
}

function setViewOption(value: string) { selectedViewOption.value = value }
function setTag(value: string) { selectedTag.value = value }

function selectUpstream(id: string) {
  selectedUpstreamId.value = id
  if (isFormModalOpen.value) { form.value.upstreamId = id }
  isUpstreamSelectorOpen.value = false
}

function handleFormUpstreamChange() {
  selectedUpstreamId.value = form.value.upstreamId
  resetRemoteFetcher()
}

watch(
  [isFormModalOpen, isCreateMode, selectedUpstreamId],
  ([open, createMode, upstreamId], [prevOpen, prevCreateMode, prevUpstreamId]) => {
    if (!open || !createMode || !upstreamId) { return }
    if (createMode === prevCreateMode && upstreamId === prevUpstreamId && open === prevOpen) { return }
    void fetchRemoteModels()
  }
)

watch([selectedViewOption, selectedTag], () => {
  if (currentPage.value !== 1) { currentPage.value = 1; return }
  void loadModels()
})

watch(currentPage, () => { void loadModels() })

watch(searchQuery, () => {
  if (searchTimer) { window.clearTimeout(searchTimer) }
  if (currentPage.value !== 1) { currentPage.value = 1; return }
  searchTimer = window.setTimeout(() => { void loadModels() }, 250)
})

onMounted(async () => {
  await Promise.all([loadTags(), loadModels(), loadOpenAiUpstreams()])
})

onBeforeUnmount(() => {
  if (searchTimer) { window.clearTimeout(searchTimer) }
})
</script>

<template>
  <div class="flex h-full w-full flex-col">
    <WorkspaceTopNav v-if="!embedded" />

    <div class="mx-auto flex w-full max-w-7xl flex-col gap-6 px-4 py-6 md:px-6">
      <!-- Page Header -->
      <div class="flex flex-col gap-4 sm:flex-row sm:items-center sm:justify-between">
        <div>
          <h1 class="text-xl font-semibold text-gray-900 dark:text-gray-50">{{ t('models.title') }}</h1>
          <p class="mt-1 text-sm text-gray-500 dark:text-gray-400">
            {{ t('models.recordCount', { count: models.length }) }} · {{ activeModelCount }} {{ t('common.enabled') }}
          </p>
        </div>
        <div class="flex gap-2">
          <button
            type="button"
            class="inline-flex items-center gap-1.5 rounded-lg border border-gray-200 bg-white px-3 py-2 text-sm text-gray-600 transition hover:bg-gray-50 dark:border-gray-700 dark:bg-gray-900 dark:text-gray-300 dark:hover:bg-gray-800"
            @click="handleRefresh"
          >
            <svg viewBox="0 0 20 20" fill="none" stroke="currentColor" stroke-width="1.8" class="h-4 w-4">
              <path d="M16.25 10a6.25 6.25 0 1 1-1.83-4.42M16.25 4.25v4h-4" stroke-linecap="round" stroke-linejoin="round" />
            </svg>
            {{ t('common.refresh') }}
          </button>
          <button
            v-if="!props.readonly"
            type="button"
            class="inline-flex items-center gap-1.5 rounded-lg bg-blue-600 px-3.5 py-2 text-sm font-medium text-white transition hover:bg-blue-700 dark:bg-blue-600 dark:hover:bg-blue-500"
            @click="openCreateModal"
          >
            <svg viewBox="0 0 20 20" fill="none" stroke="currentColor" stroke-width="2" class="h-4 w-4">
              <path d="M10 4.25v11.5M4.25 10h11.5" stroke-linecap="round" />
            </svg>
            {{ t('models.addModels') }}
          </button>
        </div>
      </div>

      <!-- Toolbar: Search + Filters + Tags -->
      <div class="flex flex-col gap-3 sm:flex-row sm:items-center sm:justify-between">
        <div class="flex items-center gap-2">
          <div class="relative">
            <svg viewBox="0 0 20 20" fill="none" class="absolute left-3 top-1/2 h-4 w-4 -translate-y-1/2 text-gray-400" stroke="currentColor" stroke-width="1.75">
              <circle cx="9" cy="9" r="5.5" />
              <path d="m13.5 13.5 4 4" stroke-linecap="round" />
            </svg>
            <input
              v-model="searchQuery"
              class="h-9 w-56 rounded-lg border border-gray-200 bg-white pl-9 pr-3 text-sm text-gray-900 outline-none transition focus:border-blue-400 focus:ring-1 focus:ring-blue-400 dark:border-gray-700 dark:bg-gray-900 dark:text-gray-100 dark:focus:border-blue-500 dark:focus:ring-blue-500"
              :placeholder="t('models.searchPlaceholder')"
            />
          </div>
          <div class="flex rounded-lg border border-gray-200 bg-white dark:border-gray-700 dark:bg-gray-900">
            <button
              v-for="opt in [
                { value: '', label: t('common.all') },
                { value: 'active', label: t('common.enabled') },
                { value: 'inactive', label: t('common.disabled') },
              ]"
              :key="opt.value"
              type="button"
              class="px-3 py-1.5 text-xs font-medium transition first:rounded-l-lg last:rounded-r-lg"
              :class="selectedViewOption === opt.value
                ? 'bg-gray-100 text-gray-900 dark:bg-gray-800 dark:text-gray-100'
                : 'text-gray-500 hover:text-gray-700 dark:text-gray-400 dark:hover:text-gray-200'"
              @click="setViewOption(opt.value)"
            >
              {{ opt.label }}
            </button>
          </div>
        </div>
        <div v-if="hasTags" class="flex gap-1 overflow-x-auto scrollbar-none">
          <button
            type="button"
            class="whitespace-nowrap rounded-md px-2 py-1 text-xs transition"
            :class="selectedTag === ''
              ? 'bg-gray-100 text-gray-800 dark:bg-gray-800 dark:text-gray-200'
              : 'text-gray-500 hover:bg-gray-50 hover:text-gray-700 dark:text-gray-400 dark:hover:bg-gray-800 dark:hover:text-gray-200'"
            @click="setTag('')"
          >
            # {{ t('common.all') }}
          </button>
          <button
            v-for="tag in tags"
            :key="tag"
            type="button"
            class="whitespace-nowrap rounded-md px-2 py-1 text-xs transition"
            :class="selectedTag === tag
              ? 'bg-gray-100 text-gray-800 dark:bg-gray-800 dark:text-gray-200'
              : 'text-gray-500 hover:bg-gray-50 hover:text-gray-700 dark:text-gray-400 dark:hover:bg-gray-800 dark:hover:text-gray-200'"
            @click="setTag(tag)"
          >
            # {{ tag }}
          </button>
        </div>
      </div>

      <!-- Loading / Error / Empty -->
      <div
        v-if="isLoading"
        class="flex justify-center py-16 text-sm text-gray-500 dark:text-gray-400"
      >
        {{ t('models.loading') }}
      </div>

      <div
        v-else-if="loadError"
        class="rounded-lg border border-red-200 bg-red-50 px-4 py-3 text-sm text-red-600 dark:border-red-900 dark:bg-red-950/40 dark:text-red-300"
      >
        {{ loadError }}
      </div>

      <div
        v-else-if="!models.length"
        class="flex flex-col items-center justify-center rounded-lg border border-dashed border-gray-300 py-16 text-center dark:border-gray-700"
      >
        <div class="text-sm text-gray-500 dark:text-gray-400">{{ t('models.emptyTitle') }}</div>
        <div class="mt-1 text-xs text-gray-400 dark:text-gray-500">{{ t('models.emptyDescription') }}</div>
      </div>

      <!-- Model Table -->
      <div v-else class="overflow-hidden rounded-lg border border-gray-200 bg-white dark:border-gray-800 dark:bg-gray-950">
        <table class="w-full text-left text-sm">
          <thead>
            <tr class="border-b border-gray-100 bg-gray-50 text-xs font-medium uppercase tracking-wide text-gray-500 dark:border-gray-800 dark:bg-gray-900/50 dark:text-gray-400">
              <th class="px-4 py-3 w-[40%]">{{ t('models.fields.name') }}</th>
              <th class="px-4 py-3 w-[15%]">{{ t('models.fields.provider') }}</th>
              <th class="px-4 py-3 w-[10%]">{{ t('models.fields.routeWeight') }}</th>
              <th class="px-4 py-3 w-[12%]">用户端展示</th>
              <th class="px-4 py-3 w-[13%]">{{ t('models.fields.updatedAt') }}</th>
              <th class="px-4 py-3 w-[10%] text-right">{{ t('models.columns.actions') }}</th>
            </tr>
          </thead>
          <tbody class="divide-y divide-gray-100 dark:divide-gray-800">
            <tr
              v-for="model in models"
              :key="model.id"
              class="transition hover:bg-gray-50 dark:hover:bg-gray-900/50"
            >
              <!-- Name -->
              <td class="px-4 py-3">
                <div class="flex items-center gap-3">
                  <img
                    :src="getModelAvatar(model)"
                    :alt="model.name"
                    class="h-8 w-8 rounded-lg object-cover ring-1 ring-gray-200 dark:ring-gray-700"
                  />
                  <div class="min-w-0">
                    <div class="flex items-center gap-2">
                      <span class="truncate font-medium text-gray-900 dark:text-gray-100">{{ model.name }}</span>
                      <span v-if="model.baseModelId" class="shrink-0 text-xs text-gray-400 dark:text-gray-500">
                        {{ model.baseModelId }}
                      </span>
                    </div>
                    <div class="truncate font-mono text-xs text-gray-400 dark:text-gray-500">{{ model.id }}</div>
                  </div>
                </div>
              </td>
              <!-- Provider -->
              <td class="px-4 py-3 text-gray-600 dark:text-gray-400">
                {{ model.provider || 'openai' }}
              </td>
              <td class="px-4 py-3 font-mono text-xs text-gray-500 dark:text-gray-400">
                {{ model.routeWeight ?? 100 }}
              </td>
              <!-- Status -->
              <td class="px-4 py-3">
                <button
                  type="button"
                  class="inline-flex items-center gap-1.5 rounded-full border px-2.5 py-1 text-xs font-medium transition disabled:cursor-not-allowed disabled:opacity-60"
                  :class="model.isActive
                    ? 'border-emerald-200 bg-emerald-50 text-emerald-700 hover:border-emerald-300 dark:border-emerald-900/70 dark:bg-emerald-950/30 dark:text-emerald-300'
                    : 'border-gray-200 bg-gray-50 text-gray-500 hover:border-gray-300 dark:border-gray-800 dark:bg-gray-900 dark:text-gray-400'"
                  @click="handleToggle(model)"
                >
                  <span class="h-1.5 w-1.5 rounded-full" :class="model.isActive ? 'bg-emerald-500' : 'bg-gray-400'"></span>
                  {{ model.isActive ? t('common.enabled') : t('common.disabled') }}
                </button>
              </td>
              <!-- Updated -->
              <td class="px-4 py-3 text-xs text-gray-500 dark:text-gray-400">
                <span v-if="model.updatedAt">{{ formatTimestamp(model.updatedAt) }}</span>
                <span v-else>—</span>
              </td>
              <!-- Actions -->
              <td class="px-4 py-3">
                <div v-if="props.readonly" class="flex justify-end">
                  <button
                    type="button"
                    class="rounded-md border px-2.5 py-1.5 text-xs font-medium transition disabled:cursor-not-allowed disabled:opacity-60"
                    :class="model.isActive
                      ? 'border-amber-200 text-amber-700 hover:bg-amber-50 dark:border-amber-900/70 dark:text-amber-300 dark:hover:bg-amber-950/30'
                      : 'border-emerald-200 text-emerald-700 hover:bg-emerald-50 dark:border-emerald-900/70 dark:text-emerald-300 dark:hover:bg-emerald-950/30'"
                    @click="handleToggle(model)"
                  >
                    {{ model.isActive ? t('common.disable') : t('common.enable') }}
                  </button>
                </div>
                <div v-else class="flex justify-end gap-1">
                  <button
                    type="button"
                    class="inline-flex items-center gap-1 rounded-md px-2 py-1.5 text-xs text-gray-500 transition hover:bg-gray-100 hover:text-gray-700 dark:text-gray-400 dark:hover:bg-gray-800 dark:hover:text-gray-200"
                    @click="openEditModal(model.id)"
              >
                <svg viewBox="0 0 20 20" fill="none" stroke="currentColor" stroke-width="1.8" class="h-3.5 w-3.5">
                  <path d="M11.5 3.5l5 5M4 12l-1 6 6-1 9.5-9.5a2.12 2.12 0 0 0-3-3L4 12Z" stroke-linecap="round" stroke-linejoin="round" />
                </svg>
                {{ t('common.edit') }}
              </button>
              <button
                    type="button"
                    class="inline-flex items-center gap-1 rounded-md px-2 py-1.5 text-xs text-red-500 transition hover:bg-red-50 hover:text-red-600 dark:text-red-400 dark:hover:bg-red-950/30"
                    @click="handleDelete(model)"
                  >
                    <svg viewBox="0 0 20 20" fill="none" stroke="currentColor" stroke-width="1.8" class="h-3.5 w-3.5">
                      <path d="M7.25 3.75h5.5M4.75 6.25h10.5M8.25 8.75v5M11.75 8.75v5M6 6.25l.6 9.05a1.5 1.5 0 0 0 1.5 1.4h3.8a1.5 1.5 0 0 0 1.5-1.4l.6-9.05" stroke-linecap="round" stroke-linejoin="round" />
                    </svg>
                    {{ t('common.delete') }}
                  </button>
                </div>
              </td>
            </tr>
          </tbody>
        </table>

        <!-- Pagination -->
        <div class="flex items-center justify-between border-t border-gray-100 px-4 py-3 text-xs text-gray-500 dark:border-gray-800 dark:text-gray-400">
          <span>{{ t('common.pageSummary', { currentPage, totalPages: hasNextPage ? '…' : currentPage }) }}</span>
          <div class="flex gap-1">
            <button
              type="button"
              class="rounded-md border border-gray-200 px-2.5 py-1 transition hover:bg-gray-50 disabled:cursor-not-allowed disabled:opacity-40 dark:border-gray-700 dark:hover:bg-gray-800"
              :disabled="currentPage <= 1"
              @click="currentPage -= 1"
            >
              {{ t('common.previousPage') }}
            </button>
            <button
              type="button"
              class="rounded-md border border-gray-200 px-2.5 py-1 transition hover:bg-gray-50 disabled:cursor-not-allowed disabled:opacity-40 dark:border-gray-700 dark:hover:bg-gray-800"
              :disabled="!hasNextPage"
              @click="currentPage += 1"
            >
              {{ t('common.nextPage') }}
            </button>
          </div>
        </div>
      </div>

    </div>

    <!-- Model Form Modal -->
    <Teleport v-if="!props.readonly" to="body">
      <div
        v-if="isFormModalOpen"
        class="fixed inset-0 z-50 flex items-start justify-center overflow-y-auto bg-black/40 px-4 py-8"
      >
        <div class="relative w-full max-w-5xl rounded-xl border border-gray-200 bg-white shadow-2xl dark:border-gray-800 dark:bg-gray-950">
          <!-- Header -->
          <div class="flex items-center justify-between border-b border-gray-100 px-6 py-4 dark:border-gray-850">
            <div>
              <h2 class="text-lg font-semibold text-gray-900 dark:text-gray-100">
                {{ isCreateMode ? t('models.addModels') : t('models.editModel') }}
              </h2>
              <p class="mt-0.5 text-sm text-gray-500 dark:text-gray-400">
                {{ isCreateMode ? t('models.fetchConfigDescription') : t('models.editDescription') }}
              </p>
            </div>
            <button
              type="button"
              class="rounded-md p-1.5 text-gray-400 transition hover:bg-gray-100 hover:text-gray-600 dark:hover:bg-gray-800 dark:hover:text-gray-300"
              @click="closeFormModal"
            >
              <svg viewBox="0 0 20 20" fill="none" stroke="currentColor" stroke-width="2" class="h-5 w-5">
                <path d="M5 5l10 10M15 5 5 15" stroke-linecap="round" />
              </svg>
            </button>
          </div>

          <!-- Body -->
          <div class="max-h-[calc(90vh-8rem)] overflow-y-auto px-6 py-5">
            <div
              v-if="isLoadingEditor"
              class="flex items-center justify-center py-12 text-sm text-gray-500 dark:text-gray-400"
            >
              {{ t('models.loading') }}
            </div>

            <form v-else @submit.prevent="handleSubmit">
              <section
                v-if="isCreateMode"
                class="mb-5 rounded-xl border border-blue-100 bg-blue-50/60 p-4 dark:border-blue-900/50 dark:bg-blue-950/20"
              >
                <div class="flex flex-col gap-3 md:flex-row md:items-start md:justify-between">
                  <div>
                    <h3 class="text-sm font-semibold text-gray-900 dark:text-gray-100">{{ t('models.fetchConfigTitle') }}</h3>
                    <p class="mt-1 text-xs leading-5 text-gray-600 dark:text-gray-300">{{ t('models.fetchConfigDescription') }}</p>
                  </div>
                  <div class="flex shrink-0 flex-wrap gap-2">
                    <button
                      type="button"
                      class="rounded-lg bg-blue-600 px-3.5 py-2 text-sm font-medium text-white hover:bg-blue-700 disabled:cursor-not-allowed disabled:opacity-50"
                      :disabled="isFetchingRemoteModels || !canFetchRemoteModels"
                      @click="fetchRemoteModels"
                    >
                      {{ isFetchingRemoteModels ? t('models.fetchingRemoteModels') : t('models.fetchModelsAction') }}
                    </button>
                    <button
                      type="button"
                      class="rounded-lg border border-gray-200 bg-white px-3.5 py-2 text-sm text-gray-700 hover:bg-gray-50 disabled:cursor-not-allowed disabled:opacity-50 dark:border-gray-700 dark:bg-gray-950 dark:text-gray-200 dark:hover:bg-gray-900"
                      :disabled="!canAddSelectedRemoteModels"
                      @click="addSelectedRemoteModels"
                    >
                      {{ isAddingRemoteModels ? t('common.saving') : t('models.addSelected') }}
                    </button>
                    <button
                      type="button"
                      class="rounded-lg border border-gray-200 bg-white px-3.5 py-2 text-sm text-gray-700 hover:bg-gray-50 disabled:cursor-not-allowed disabled:opacity-50 dark:border-gray-700 dark:bg-gray-950 dark:text-gray-200 dark:hover:bg-gray-900"
                      :disabled="!selectableRemoteModels.length"
                      @click="toggleSelectAllRemoteModels"
                    >
                      {{ areAllRemoteModelsSelected ? t('common.clear') : t('models.selectAllAvailable') }}
                    </button>
                  </div>
                </div>

                <label class="mt-4 block">
                  <span class="mb-1.5 block text-sm font-medium text-gray-700 dark:text-gray-200">{{ t('models.fields.upstream') }}</span>
                  <select
                    v-model="selectedUpstreamId"
                    class="w-full rounded-lg border border-gray-200 bg-white px-3 py-2.5 text-sm text-gray-900 outline-none transition focus:border-blue-400 focus:ring-1 focus:ring-blue-400 dark:border-gray-700 dark:bg-gray-950 dark:text-gray-100"
                    @change="selectUpstream(selectedUpstreamId)"
                  >
                    <option value="">{{ t('models.placeholders.selectUpstream') }}</option>
                    <option
                      v-for="item in activeUpstreams"
                      :key="item.id"
                      :value="item.id"
                    >
                      {{ item.name }} · {{ item.baseUrl }}
                    </option>
                  </select>
                </label>

                <div
                  v-if="!activeUpstreams.length"
                  class="mt-3 rounded-lg border border-amber-200 bg-amber-50 px-3 py-2 text-xs text-amber-700 dark:border-amber-900/60 dark:bg-amber-950/30 dark:text-amber-200"
                >
                  暂无可用上游渠道，请先到管理员设置中新增并保存。
                </div>

                <div
                  v-if="remoteFetchError"
                  class="mt-3 rounded-lg border border-red-200 bg-red-50 px-3 py-2 text-sm text-red-600 dark:border-red-900 dark:bg-red-950/40 dark:text-red-300"
                >
                  {{ remoteFetchError }}
                </div>

                <div
                  v-else-if="remoteModels.length"
                  class="mt-3 overflow-hidden rounded-lg border border-gray-200 bg-white dark:border-gray-800 dark:bg-gray-950"
                >
                  <div class="flex items-center justify-between border-b border-gray-100 px-3 py-2 text-xs font-medium text-gray-500 dark:border-gray-800 dark:text-gray-400">
                    <span>{{ t('models.remoteListTitle', { count: remoteModels.length }) }}</span>
                    <span v-if="selectedRemoteModels.length">{{ selectedRemoteModels.length }} selected</span>
                  </div>
                  <div class="max-h-72 divide-y divide-gray-100 overflow-y-auto dark:divide-gray-800">
                    <label
                      v-for="model in remoteModels"
                      :key="model.id"
                      class="flex cursor-pointer items-center gap-3 px-3 py-2.5 transition hover:bg-gray-50 dark:hover:bg-gray-900/50"
                      :class="model.isAdded ? 'cursor-not-allowed opacity-60' : ''"
                    >
                      <input
                        :checked="selectedRemoteModelIds.includes(model.id)"
                        :disabled="model.isAdded"
                        type="checkbox"
                        class="h-4 w-4 rounded border-gray-300 text-blue-600 focus:ring-blue-500"
                        @change="toggleRemoteSelection(model.id)"
                      />
                      <div class="min-w-0 flex-1">
                        <div class="flex items-center gap-2">
                          <span class="truncate text-sm font-medium text-gray-900 dark:text-gray-100">{{ model.name }}</span>
                          <span v-if="model.isAdded" class="text-xs text-emerald-600 dark:text-emerald-400">{{ t('models.alreadyAdded') }}</span>
                        </div>
                        <div class="truncate font-mono text-xs text-gray-400 dark:text-gray-500">{{ model.id }}</div>
                      </div>
                      <span class="shrink-0 text-xs text-gray-400 dark:text-gray-500">{{ model.provider }}</span>
                    </label>
                  </div>
                </div>
              </section>

              <!-- Timestamps (edit only) -->
              <div v-if="isEditMode && currentModelDetail" class="mb-5 grid gap-3 text-xs text-gray-500 dark:text-gray-400 md:grid-cols-2">
                <div class="rounded-lg border border-gray-200 px-3 py-2 dark:border-gray-800">
                  <div class="font-medium text-gray-700 dark:text-gray-200">{{ t('models.fields.createdAt') }}</div>
                  <div class="mt-1">{{ formatTimestamp(currentModelDetail.createdAt) }}</div>
                </div>
                <div class="rounded-lg border border-gray-200 px-3 py-2 dark:border-gray-800">
                  <div class="font-medium text-gray-700 dark:text-gray-200">{{ t('models.fields.updatedAt') }}</div>
                  <div class="mt-1">{{ formatTimestamp(currentModelDetail.updatedAt) }}</div>
                </div>
              </div>

              <!-- Basic Info -->
              <div class="mb-5">
                <h3 class="mb-3 text-xs font-medium uppercase tracking-wide text-gray-500 dark:text-gray-400">基本信息</h3>
                <div class="grid gap-3 md:grid-cols-2">
                  <label class="block">
                    <span class="mb-1.5 block text-sm font-medium text-gray-700 dark:text-gray-200">{{ t('models.fields.routeModelId') }}</span>
                    <input
                      v-model="form.id"
                      :disabled="isEditMode"
                      class="w-full rounded-lg border border-gray-200 bg-white px-3 py-2 text-sm text-gray-900 outline-none transition focus:border-blue-400 focus:ring-1 focus:ring-blue-400 disabled:bg-gray-100 disabled:text-gray-500 dark:border-gray-700 dark:bg-gray-900 dark:text-gray-100 dark:focus:border-blue-500 dark:focus:ring-blue-500 dark:disabled:bg-gray-900/60 dark:disabled:text-gray-500"
                      placeholder="my-model-id"
                    />
                    <span v-if="form.upstreamId && form.baseModelId" class="mt-1.5 block truncate font-mono text-xs text-gray-500 dark:text-gray-400">
                      {{ routeModelIdPreview }}
                    </span>
                  </label>
                  <label class="block">
                    <span class="mb-1.5 block text-sm font-medium text-gray-700 dark:text-gray-200">{{ t('models.fields.name') }}</span>
                    <input
                      v-model="form.name"
                      class="w-full rounded-lg border border-gray-200 bg-white px-3 py-2 text-sm text-gray-900 outline-none transition focus:border-blue-400 focus:ring-1 focus:ring-blue-400 dark:border-gray-700 dark:bg-gray-900 dark:text-gray-100 dark:focus:border-blue-500 dark:focus:ring-blue-500"
                    />
                  </label>
                  <label class="block">
                    <span class="mb-1.5 block text-sm font-medium text-gray-700 dark:text-gray-200">{{ t('models.fields.provider') }}</span>
                    <input
                      v-model="form.provider"
                      class="w-full rounded-lg border border-gray-200 bg-white px-3 py-2 text-sm text-gray-900 outline-none transition focus:border-blue-400 focus:ring-1 focus:ring-blue-400 dark:border-gray-700 dark:bg-gray-900 dark:text-gray-100 dark:focus:border-blue-500 dark:focus:ring-blue-500"
                    />
                  </label>
                  <label class="block">
                    <span class="mb-1.5 block text-sm font-medium text-gray-700 dark:text-gray-200">{{ t('models.fields.upstreamModelId') }}</span>
                    <input
                      v-model="form.baseModelId"
                      class="w-full rounded-lg border border-gray-200 bg-white px-3 py-2 text-sm text-gray-900 outline-none transition focus:border-blue-400 focus:ring-1 focus:ring-blue-400 dark:border-gray-700 dark:bg-gray-900 dark:text-gray-100 dark:focus:border-blue-500 dark:focus:ring-blue-500"
                    />
                  </label>
                  <label class="block md:col-span-2">
                    <span class="mb-1.5 block text-sm font-medium text-gray-700 dark:text-gray-200">{{ t('models.fields.tags') }}</span>
                    <input
                      v-model="form.tagsText"
                      class="w-full rounded-lg border border-gray-200 bg-white px-3 py-2 text-sm text-gray-900 outline-none transition focus:border-blue-400 focus:ring-1 focus:ring-blue-400 dark:border-gray-700 dark:bg-gray-900 dark:text-gray-100 dark:focus:border-blue-500 dark:focus:ring-blue-500"
                      :placeholder="t('models.placeholders.tags')"
                    />
                  </label>
                  <label class="block md:col-span-2">
                    <span class="mb-1.5 block text-sm font-medium text-gray-700 dark:text-gray-200">{{ t('common.description') }}</span>
                    <textarea
                      v-model="form.description"
                      rows="2"
                      class="w-full rounded-lg border border-gray-200 bg-white px-3 py-2 text-sm text-gray-900 outline-none transition focus:border-blue-400 focus:ring-1 focus:ring-blue-400 dark:border-gray-700 dark:bg-gray-900 dark:text-gray-100 dark:focus:border-blue-500 dark:focus:ring-blue-500"
                    ></textarea>
                  </label>
                  <label class="block md:col-span-2">
                    <span class="mb-1.5 block text-sm font-medium text-gray-700 dark:text-gray-200">{{ t('common.avatarUrl') }}</span>
                    <input
                      v-model="form.profileImageUrl"
                      type="url"
                      class="w-full rounded-lg border border-gray-200 bg-white px-3 py-2 text-sm text-gray-900 outline-none transition focus:border-blue-400 focus:ring-1 focus:ring-blue-400 dark:border-gray-700 dark:bg-gray-900 dark:text-gray-100 dark:focus:border-blue-500 dark:focus:ring-blue-500"
                      placeholder="https://example.com/model.png"
                    />
                  </label>
                  <label class="flex items-center gap-3 rounded-lg border border-gray-200 bg-gray-50 px-3 py-2 text-sm text-gray-700 dark:border-gray-800 dark:bg-gray-900/60 dark:text-gray-200">
                    <input v-model="form.isActive" type="checkbox" class="h-4 w-4 rounded border-gray-300 text-blue-600 focus:ring-blue-500" />
                    {{ t('models.fields.enable') }}
                  </label>
                </div>
              </div>

              <!-- Connection -->
              <div class="mb-5">
                <h3 class="mb-3 text-xs font-medium uppercase tracking-wide text-gray-500 dark:text-gray-400">连接配置</h3>
                <div class="grid gap-3 md:grid-cols-2">
                  <label class="block md:col-span-2">
                    <span class="mb-1.5 block text-sm font-medium text-gray-700 dark:text-gray-200">{{ t('models.fields.upstream') }}</span>
                    <select
                      v-model="form.upstreamId"
                      class="w-full rounded-lg border border-gray-200 bg-white px-3 py-2.5 text-sm text-gray-900 outline-none transition focus:border-blue-400 focus:ring-1 focus:ring-blue-400 dark:border-gray-700 dark:bg-gray-900 dark:text-gray-100"
                      @change="handleFormUpstreamChange"
                    >
                      <option value="">不绑定上游渠道</option>
                      <option
                        v-for="item in activeUpstreams"
                        :key="item.id"
                        :value="item.id"
                      >
                        {{ item.name }} · {{ item.baseUrl }}
                      </option>
                    </select>
                    <span class="mt-1.5 block text-xs text-gray-500 dark:text-gray-400">
                      选择已保存的上游渠道后，聊天请求会按该渠道路由；下方 Base URL 和 API Key 仅用于特殊覆盖。
                    </span>
                  </label>
                  <div class="block">
                    <span class="mb-1.5 block text-sm font-medium text-gray-700 dark:text-gray-200">{{ t('models.fields.endpointMode') }}</span>
                    <div class="grid grid-cols-3 gap-1 rounded-lg bg-gray-100 p-0.5 dark:bg-gray-900">
                      <button
                        v-for="option in endpointModeOptions"
                        :key="option.value"
                        type="button"
                        class="min-h-8 rounded-md px-2 text-xs font-medium transition focus:outline-none focus:ring-1 focus:ring-blue-400"
                        :class="form.endpointMode === option.value
                          ? 'bg-white text-blue-700 shadow-sm ring-1 ring-blue-100 dark:bg-gray-950 dark:text-blue-200 dark:ring-blue-900/50'
                          : 'text-gray-500 hover:bg-white/70 hover:text-gray-900 dark:text-gray-400 dark:hover:bg-gray-950 dark:hover:text-white'"
                        @click="form.endpointMode = option.value"
                      >
                        {{ option.label }}
                      </button>
                    </div>
                  </div>
                  <label v-if="form.endpointMode === 'custom'" class="block">
                    <span class="mb-1.5 block text-sm font-medium text-gray-700 dark:text-gray-200">{{ t('models.fields.endpoint') }}</span>
                    <input
                      v-model="form.endpoint"
                      class="w-full rounded-lg border border-gray-200 bg-white px-3 py-2 text-sm text-gray-900 outline-none transition focus:border-blue-400 focus:ring-1 focus:ring-blue-400 dark:border-gray-700 dark:bg-gray-900 dark:text-gray-100 dark:focus:border-blue-500 dark:focus:ring-blue-500"
                      :placeholder="t('models.placeholders.endpoint')"
                    />
                  </label>
                  <label class="block">
                    <span class="mb-1.5 block text-sm font-medium text-gray-700 dark:text-gray-200">{{ t('models.fields.baseUrl') }}</span>
                    <input
                      v-model="form.baseUrl"
                      class="w-full rounded-lg border border-gray-200 bg-white px-3 py-2 text-sm text-gray-900 outline-none transition focus:border-blue-400 focus:ring-1 focus:ring-blue-400 dark:border-gray-700 dark:bg-gray-900 dark:text-gray-100 dark:focus:border-blue-500 dark:focus:ring-blue-500"
                      :placeholder="t('models.placeholders.baseUrl')"
                    />
                  </label>
                  <label class="block">
                    <span class="mb-1.5 block text-sm font-medium text-gray-700 dark:text-gray-200">{{ t('models.fields.apiKey') }}</span>
                    <input
                      v-model="form.apiKey"
                      type="password"
                      class="w-full rounded-lg border border-gray-200 bg-white px-3 py-2 text-sm text-gray-900 outline-none transition focus:border-blue-400 focus:ring-1 focus:ring-blue-400 dark:border-gray-700 dark:bg-gray-900 dark:text-gray-100 dark:focus:border-blue-500 dark:focus:ring-blue-500"
                      :placeholder="t('models.placeholders.apiKey')"
                    />
                  </label>
                </div>
              </div>

              <!-- Runtime Params -->
              <div class="mb-5">
                <h3 class="mb-3 text-xs font-medium uppercase tracking-wide text-gray-500 dark:text-gray-400">{{ t('models.fields.runtimeParams') }}</h3>
                <div class="grid gap-3 sm:grid-cols-2 lg:grid-cols-5">
                  <div class="block">
                    <span class="mb-1.5 block text-xs font-medium text-gray-500 dark:text-gray-400">{{ t('models.fields.reasoningEffort') }}</span>
                    <div class="grid grid-cols-5 gap-0.5 rounded-lg bg-gray-100 p-0.5 dark:bg-gray-900">
                      <button
                        v-for="option in reasoningEffortOptions"
                        :key="option.value"
                        type="button"
                        class="min-h-9 rounded-xl px-1 text-[11px] font-semibold transition focus:outline-none focus:ring-2 focus:ring-blue-500/25"
                        :class="form.reasoningEffort === option.value
                          ? 'bg-white text-blue-700 shadow-sm ring-1 ring-blue-100 dark:bg-gray-950 dark:text-blue-200 dark:ring-blue-900/50'
                          : 'text-gray-500 hover:bg-white/70 hover:text-gray-900 dark:text-gray-400 dark:hover:bg-gray-950 dark:hover:text-white'"
                        @click="form.reasoningEffort = option.value"
                      >
                        {{ option.label }}
                      </button>
                    </div>
                  </div>
                  <label class="block rounded-lg border border-gray-200 bg-gray-50 px-3 py-2 dark:border-gray-800 dark:bg-gray-900/60">
                    <span class="mb-1 block text-xs font-medium text-gray-500 dark:text-gray-400">{{ t('models.fields.contextWindow') }}</span>
                    <input
                      v-model="form.contextWindow"
                      inputmode="numeric"
                      class="w-full bg-transparent text-sm text-gray-900 outline-none placeholder:text-gray-400 dark:text-gray-100"
                      :placeholder="t('models.placeholders.contextWindow')"
                    />
                  </label>
                  <label class="block rounded-lg border border-gray-200 bg-gray-50 px-3 py-2 dark:border-gray-800 dark:bg-gray-900/60">
                    <span class="mb-1 block text-xs font-medium text-gray-500 dark:text-gray-400">{{ t('models.fields.maxContextTokens') }}</span>
                    <input
                      v-model="form.maxContextTokens"
                      inputmode="numeric"
                      class="w-full bg-transparent text-sm text-gray-900 outline-none placeholder:text-gray-400 dark:text-gray-100"
                      :placeholder="t('models.placeholders.maxContextTokens')"
                    />
                  </label>
                  <label class="block rounded-lg border border-gray-200 bg-gray-50 px-3 py-2 dark:border-gray-800 dark:bg-gray-900/60">
                    <span class="mb-1 block text-xs font-medium text-gray-500 dark:text-gray-400">{{ t('models.fields.maxTokens') }}</span>
                    <input
                      v-model="form.maxTokens"
                      inputmode="numeric"
                      class="w-full bg-transparent text-sm text-gray-900 outline-none placeholder:text-gray-400 dark:text-gray-100"
                      :placeholder="t('models.placeholders.maxTokens')"
                    />
                  </label>
                  <label class="block rounded-lg border border-gray-200 bg-gray-50 px-3 py-2 dark:border-gray-800 dark:bg-gray-900/60">
                    <span class="mb-1 block text-xs font-medium text-gray-500 dark:text-gray-400">{{ t('models.fields.routeWeight') }}</span>
                    <input
                      v-model="form.routeWeight"
                      inputmode="numeric"
                      class="w-full bg-transparent text-sm text-gray-900 outline-none placeholder:text-gray-400 dark:text-gray-100"
                      :placeholder="t('models.placeholders.routeWeight')"
                    />
                  </label>
                </div>
              </div>

              <!-- Advanced JSON -->
              <div class="mb-5">
                <h3 class="mb-3 text-xs font-medium uppercase tracking-wide text-gray-500 dark:text-gray-400">高级配置</h3>
                <div class="grid gap-3">
                  <label class="block">
                    <span class="mb-1.5 block text-sm font-medium text-gray-700 dark:text-gray-200">{{ t('models.fields.meta') }}</span>
                    <textarea
                      v-model="form.metaText"
                      rows="4"
                      class="w-full rounded-lg border border-gray-200 bg-white px-3 py-2 font-mono text-xs text-gray-900 outline-none transition focus:border-blue-400 focus:ring-1 focus:ring-blue-400 dark:border-gray-700 dark:bg-gray-900 dark:text-gray-100 dark:focus:border-blue-500 dark:focus:ring-blue-500"
                    ></textarea>
                  </label>
                  <label class="block">
                    <span class="mb-1.5 block text-sm font-medium text-gray-700 dark:text-gray-200">{{ t('models.fields.params') }}</span>
                    <textarea
                      v-model="form.paramsText"
                      rows="4"
                      class="w-full rounded-lg border border-gray-200 bg-white px-3 py-2 font-mono text-xs text-gray-900 outline-none transition focus:border-blue-400 focus:ring-1 focus:ring-blue-400 dark:border-gray-700 dark:bg-gray-900 dark:text-gray-100 dark:focus:border-blue-500 dark:focus:ring-blue-500"
                    ></textarea>
                  </label>
                  <label class="block">
                    <span class="mb-1.5 block text-sm font-medium text-gray-700 dark:text-gray-200">{{ t('models.fields.accessGrants') }}</span>
                    <textarea
                      v-model="form.accessGrantsText"
                      rows="3"
                      class="w-full rounded-lg border border-gray-200 bg-white px-3 py-2 font-mono text-xs text-gray-900 outline-none transition focus:border-blue-400 focus:ring-1 focus:ring-blue-400 dark:border-gray-700 dark:bg-gray-900 dark:text-gray-100 dark:focus:border-blue-500 dark:focus:ring-blue-500"
                    ></textarea>
                  </label>
                </div>
              </div>
            </form>
          </div>

          <!-- Footer -->
          <div class="flex items-center justify-between border-t border-gray-100 px-6 py-4 dark:border-gray-850">
            <button
              v-if="isEditMode"
              type="button"
              class="rounded-md px-3 py-1.5 text-sm text-gray-500 transition hover:bg-gray-100 hover:text-gray-700 dark:text-gray-400 dark:hover:bg-gray-800 dark:hover:text-gray-200"
              @click="handleResetEditor"
            >
              {{ t('common.reset') }}
            </button>
            <span v-else></span>
            <div class="flex gap-2">
              <button
                type="button"
                class="rounded-lg border border-gray-200 px-4 py-2 text-sm text-gray-600 transition hover:bg-gray-50 dark:border-gray-700 dark:text-gray-300 dark:hover:bg-gray-800"
                @click="closeFormModal"
              >
                {{ t('common.cancel') }}
              </button>
              <button
                type="submit"
                class="rounded-lg bg-blue-600 px-4 py-2 text-sm font-medium text-white transition hover:bg-blue-700 disabled:cursor-not-allowed disabled:opacity-50 dark:bg-blue-600 dark:hover:bg-blue-500"
                :disabled="isSaving || !canSubmit"
                @click="handleSubmit"
              >
                {{ isSaving ? t('common.saving') : t('common.saveChanges') }}
              </button>
            </div>
          </div>
        </div>
      </div>
    </Teleport>
  </div>
</template>
