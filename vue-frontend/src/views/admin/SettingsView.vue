<script setup lang="ts">
import { knowledgeApi } from '@/api/knowledge'
import { fileApi } from '@/api/files'
import { openaiApi, type OpenAiUpstreamItem } from '@/api/openai'
import { systemApi } from '@/api/system'
import AppSelect from '@/components/common/AppSelect.vue'
import AdminTopNav from '@/components/layout/AdminTopNav.vue'
import { useRedirectNavigation } from '@/composables/useRedirectNavigation'
import type {
  AdminConfig,
  ApiError,
  RetrievalConfigResponse,
  RetrievalEmbeddingConnectionTestResponse,
  RetrievalEmbeddingConfigResponse,
  RetrievalQuerySettingsResponse,
  RetrievalRerankingConfigResponse,
  VersionResponse,
} from '@/types'
import { useAuthStore } from '@/stores/auth'
import { useBrandingStore } from '@/stores/branding'
import { computed, nextTick, onMounted, ref, useTemplateRef, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { toast } from 'vue-sonner'

interface AdminTab {
  id: string
  label: string
  keywords: string[]
  implemented: boolean
}

interface GroupOption {
  id: string
  name: string
  description?: string
}

type ToggleKey =
  | 'ENABLE_COMMUNITY_SHARING'
  | 'ENABLE_MESSAGE_RATING'
  | 'ENABLE_FOLDERS'
  | 'ENABLE_MEMORIES'
  | 'ENABLE_NOTES'
  | 'ENABLE_CHANNELS'
  | 'ENABLE_CALENDAR'
  | 'ENABLE_AUTOMATIONS'
  | 'ENABLE_USER_WEBHOOKS'
  | 'ENABLE_USER_STATUS'

type BrandingImageKey =
  | 'APP_LOGO_URL'
  | 'APP_FAVICON_URL'
  | 'DEFAULT_USER_AVATAR_URL'
  | 'DEFAULT_MODEL_AVATAR_URL'

interface BrandingImageField {
  key: BrandingImageKey
  label: string
  fallback: string
  shape: 'rounded' | 'circle'
}

const authStore = useAuthStore()
const brandingStore = useBrandingStore()
const props = withDefaults(defineProps<{
  tab?: string
}>(), {
  tab: '',
})
const { route, router, replaceWithCurrentRedirect } = useRedirectNavigation('/')
const { t } = useI18n()

const adminTabs: AdminTab[] = [
  { id: 'general', label: 'adminSettings.tabs.general', keywords: ['general', 'auth', 'features'], implemented: true },
  { id: 'email', label: 'adminSettings.tabs.email', keywords: ['email', 'smtp', 'verification'], implemented: true },
  { id: 'evaluations', label: 'adminSettings.tabs.evaluations', keywords: ['evaluations', 'feedback'], implemented: false },
  { id: 'integrations', label: 'adminSettings.tabs.integrations', keywords: ['integrations', 'tools'], implemented: true },
  { id: 'documents', label: 'adminSettings.tabs.documents', keywords: ['documents', 'rag', 'knowledge'], implemented: true },
  { id: 'web', label: 'adminSettings.tabs.web', keywords: ['web', 'search'], implemented: true },
  { id: 'code-execution', label: 'adminSettings.tabs.codeExecution', keywords: ['code', 'sandbox'], implemented: false },
  { id: 'interface', label: 'adminSettings.tabs.interface', keywords: ['interface', 'tasks', 'banners'], implemented: false },
  { id: 'audio', label: 'adminSettings.tabs.audio', keywords: ['audio', 'voice'], implemented: false },
  { id: 'images', label: 'adminSettings.tabs.images', keywords: ['images', 'generation'], implemented: false },
  { id: 'pipelines', label: 'adminSettings.tabs.pipelines', keywords: ['pipelines', 'workflows'], implemented: false },
  { id: 'db', label: 'adminSettings.tabs.db', keywords: ['database', 'backup'], implemented: false },
]

const featureRows: Array<{ key: ToggleKey; label: string; note?: string }> = [
  { key: 'ENABLE_COMMUNITY_SHARING', label: 'adminSettings.features.communitySharing' },
  { key: 'ENABLE_MESSAGE_RATING', label: 'adminSettings.features.messageRating' },
  { key: 'ENABLE_FOLDERS', label: 'adminSettings.features.folders' },
  { key: 'ENABLE_MEMORIES', label: 'adminSettings.features.memories', note: 'common.beta' },
  { key: 'ENABLE_NOTES', label: 'adminSettings.features.notes', note: 'common.beta' },
  { key: 'ENABLE_CHANNELS', label: 'adminSettings.features.channels', note: 'common.beta' },
  { key: 'ENABLE_CALENDAR', label: 'adminSettings.features.calendar' },
  { key: 'ENABLE_AUTOMATIONS', label: 'adminSettings.features.automations' },
  { key: 'ENABLE_USER_WEBHOOKS', label: 'adminSettings.features.userWebhooks' },
  { key: 'ENABLE_USER_STATUS', label: 'adminSettings.features.userStatus' },
]

const brandingImageFields: BrandingImageField[] = [
  { key: 'APP_LOGO_URL', label: 'adminSettings.branding.appLogo', fallback: '/static/qyu-mark.svg', shape: 'rounded' },
  { key: 'APP_FAVICON_URL', label: 'adminSettings.branding.favicon', fallback: '/static/favicon.png', shape: 'rounded' },
  { key: 'DEFAULT_USER_AVATAR_URL', label: 'adminSettings.branding.defaultUserAvatar', fallback: '/static/qyu-user-avatar.svg', shape: 'circle' },
  { key: 'DEFAULT_MODEL_AVATAR_URL', label: 'adminSettings.branding.defaultModelAvatar', fallback: '/static/favicon.png', shape: 'circle' },
]

const isLoading = ref(true)
const isSaving = ref(false)
const isLoadingRag = ref(false)
const isSavingRag = ref(false)
const isTestingEmbedding = ref(false)
const loadError = ref('')
const version = ref<VersionResponse | null>(null)
const search = ref('')
const showUpcomingSettings = ref(false)
const form = ref<AdminConfig>(createDefaultConfig())
const webhookUrl = ref('')
const groups = ref<GroupOption[]>([])
const upstreams = ref<OpenAiUpstreamItem[]>([])
const retrievalConfig = ref<RetrievalConfigResponse>({
  provider: 'qdrant',
  topK: 4,
  candidatePoolSize: 30,
  scoreThreshold: 0,
  chunk: {
    chunkSize: 800,
    chunkOverlap: 120,
  },
  qdrant: {
    url: null,
    apiKey: null,
    collectionName: 'rag_document_chunk',
  },
})
const embeddingConfig = ref<RetrievalEmbeddingConfigResponse>({
  embeddingEngine: 'openai',
  embeddingModel: 'text-embedding-3-small',
  openaiConfig: {},
  enabled: true,
})
const querySettings = ref<RetrievalQuerySettingsResponse | null>(null)
const rerankingConfig = ref<RetrievalRerankingConfigResponse>({
  provider: 'deterministic',
  rerankingModel: 'bge-reranker-base',
  baseUrl: null,
  apiKey: null,
})
const embeddingTestResult = ref<RetrievalEmbeddingConnectionTestResponse | null>(null)
const mcpMetadataAiModels = ref<string[]>([])
const isFetchingMcpMetadataAiModels = ref(false)
const mcpMetadataAiModelError = ref('')
const contentSectionRef = useTemplateRef<HTMLElement>('contentSectionRef')
const brandingImageInputRef = useTemplateRef<HTMLInputElement>('brandingImageInputRef')
const brandingUploadTarget = ref<BrandingImageKey | null>(null)
const uploadingBrandingImageKey = ref<BrandingImageKey | null>(null)
const brandingImageAcceptedTypes = ['image/png', 'image/jpeg', 'image/gif', 'image/webp', 'image/svg+xml']
const brandingImageMaxSize = 5 * 1024 * 1024

function normalizeRetrievalConfig(payload?: Partial<RetrievalConfigResponse> | null): RetrievalConfigResponse {
  return {
    provider: payload?.provider ?? 'qdrant',
    topK: typeof payload?.topK === 'number' ? payload.topK : 4,
    candidatePoolSize: typeof payload?.candidatePoolSize === 'number' ? payload.candidatePoolSize : 30,
    scoreThreshold: typeof payload?.scoreThreshold === 'number' ? payload.scoreThreshold : 0,
    chunk: {
      chunkSize: typeof payload?.chunk?.chunkSize === 'number' ? payload.chunk.chunkSize : 800,
      chunkOverlap: typeof payload?.chunk?.chunkOverlap === 'number' ? payload.chunk.chunkOverlap : 120,
    },
    qdrant: {
      url: payload?.qdrant?.url ?? null,
      apiKey: payload?.qdrant?.apiKey ?? null,
      collectionName: payload?.qdrant?.collectionName ?? 'rag_document_chunk',
    },
  }
}

function normalizeEmbeddingConfig(payload?: Partial<RetrievalEmbeddingConfigResponse> | null): RetrievalEmbeddingConfigResponse {
  const openaiConfig = payload?.openaiConfig && typeof payload.openaiConfig === 'object'
    ? payload.openaiConfig
    : {}

  return {
    embeddingEngine: payload?.embeddingEngine ?? 'openai',
    embeddingModel: payload?.embeddingModel ?? 'text-embedding-3-small',
    openaiConfig: {
      upstreamId: typeof openaiConfig.upstreamId === 'string' ? openaiConfig.upstreamId : undefined,
      baseUrl: typeof openaiConfig.baseUrl === 'string' ? openaiConfig.baseUrl : '',
      apiKey: typeof openaiConfig.apiKey === 'string' ? openaiConfig.apiKey : '',
    },
    enabled: payload?.enabled !== false,
  }
}

function normalizeRerankingConfig(payload?: Partial<RetrievalRerankingConfigResponse> | null): RetrievalRerankingConfigResponse {
  return {
    provider: payload?.provider ?? 'deterministic',
    rerankingModel: payload?.rerankingModel ?? 'bge-reranker-base',
    baseUrl: payload?.baseUrl ?? null,
    apiKey: payload?.apiKey ?? null,
  }
}

function createDefaultConfig(): AdminConfig {
  return {
    APP_NAME: 'QYU.AI',
    APP_LOGO_URL: '/static/qyu-mark.svg',
    APP_FAVICON_URL: '/static/favicon.png',
    DEFAULT_USER_AVATAR_URL: '/static/qyu-user-avatar.svg',
    DEFAULT_MODEL_AVATAR_URL: '/static/favicon.png',
    SHOW_ADMIN_DETAILS: false,
    ADMIN_EMAIL: '',
    WEBUI_URL: '',
    ENABLE_SIGNUP: true,
    ENABLE_API_KEYS: false,
    ENABLE_API_KEYS_ENDPOINT_RESTRICTIONS: false,
    API_KEYS_ALLOWED_ENDPOINTS: '',
    DEFAULT_USER_ROLE: 'pending',
    DEFAULT_GROUP_ID: '',
    JWT_EXPIRES_IN: '7d',
    ENABLE_COMMUNITY_SHARING: false,
    ENABLE_MESSAGE_RATING: false,
    ENABLE_FOLDERS: false,
    FOLDER_MAX_FILE_COUNT: '',
    AUTOMATION_MAX_COUNT: '',
    AUTOMATION_MIN_INTERVAL: '',
    ENABLE_AUTOMATIONS: false,
    ENABLE_CHANNELS: false,
    ENABLE_CALENDAR: false,
    ENABLE_MEMORIES: false,
    ENABLE_NOTES: false,
    ENABLE_USER_WEBHOOKS: false,
    ENABLE_USER_STATUS: false,
    PENDING_USER_OVERLAY_TITLE: '',
    PENDING_USER_OVERLAY_CONTENT: '',
    RESPONSE_WATERMARK: '',
    ENABLE_CONTEXT_SUMMARY_COMPRESSION: false,
    CONTEXT_SUMMARY_MODEL: '',
    CONTEXT_SUMMARY_THRESHOLD_TOKENS: 8000,
    DEFAULT_CONTEXT_WINDOW_TOKENS: 100000,
    OBJECT_STORAGE_ENABLED: false,
    OBJECT_STORAGE_ENDPOINT: '',
    OBJECT_STORAGE_REGION: 'auto',
    OBJECT_STORAGE_BUCKET: '',
    OBJECT_STORAGE_ACCESS_KEY: '',
    OBJECT_STORAGE_SECRET_KEY: '',
    OBJECT_STORAGE_PUBLIC_BASE_URL: '',
    OBJECT_STORAGE_PATH_PREFIX: 'uploads',
    OBJECT_STORAGE_FORCE_PATH_STYLE: true,
    EMAIL_VERIFICATION_ENABLED: false,
    EMAIL_VERIFICATION_EXPIRE_SECONDS: 300,
    SMTP_HOST: '',
    SMTP_PORT: 587,
    SMTP_USERNAME: '',
    SMTP_PASSWORD: '',
    SMTP_FROM_ADDRESS: '',
    SMTP_FROM_NAME: 'QYU.AI',
    SMTP_SSL: false,
    SMTP_STARTTLS: true,
    MODEL_GATEWAY_CLIENT: 'python',
    PYTHON_AI_GATEWAY_BASE_URL: 'http://localhost:8001',
    PYTHON_AI_GATEWAY_API_KEY: '',
    PYTHON_AI_GATEWAY_CONNECT_TIMEOUT_MS: 5000,
    PYTHON_AI_GATEWAY_READ_TIMEOUT_MS: 120000,
    PYTHON_AI_GATEWAY_MCP_AGENT_ENABLED: true,
    WEB_SEARCH_ENABLED: false,
    WEB_SEARCH_PROVIDER: 'tavily',
    WEB_SEARCH_ENDPOINT: '',
    WEB_SEARCH_API_KEY: '',
    WEB_SEARCH_MAX_RESULTS: 5,
    WEB_SEARCH_DEPTH: 'basic',
    WEB_SEARCH_INCLUDE_RAW_CONTENT: false,
    WEB_SEARCH_TIMEOUT_SECONDS: 20,
    MCP_METADATA_AI_ENABLED: false,
    MCP_METADATA_AI_MODE: 'upstream',
    MCP_METADATA_AI_UPSTREAM_ID: '',
    MCP_METADATA_AI_MODEL: '',
    MCP_METADATA_AI_BASE_URL: '',
    MCP_METADATA_AI_API_KEY: '',
  }
}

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

function normalizeDefaultUserAvatarUrl(value: string | undefined) {
  if (!value || value === '/static/favicon.png') {
    return '/static/qyu-user-avatar.svg'
  }

  return value
}

function normalizeAdminConfig(payload?: Partial<AdminConfig> | null): AdminConfig {
  const defaults = createDefaultConfig()

  return {
    ...defaults,
    ...payload,
    APP_NAME: payload?.APP_NAME ?? defaults.APP_NAME,
    APP_LOGO_URL: payload?.APP_LOGO_URL ?? defaults.APP_LOGO_URL,
    APP_FAVICON_URL: payload?.APP_FAVICON_URL ?? defaults.APP_FAVICON_URL,
    DEFAULT_USER_AVATAR_URL: normalizeDefaultUserAvatarUrl(payload?.DEFAULT_USER_AVATAR_URL),
    DEFAULT_MODEL_AVATAR_URL: payload?.DEFAULT_MODEL_AVATAR_URL ?? defaults.DEFAULT_MODEL_AVATAR_URL,
    ADMIN_EMAIL: payload?.ADMIN_EMAIL ?? '',
    WEBUI_URL: payload?.WEBUI_URL ?? '',
    API_KEYS_ALLOWED_ENDPOINTS: payload?.API_KEYS_ALLOWED_ENDPOINTS ?? '',
    DEFAULT_USER_ROLE: payload?.DEFAULT_USER_ROLE ?? defaults.DEFAULT_USER_ROLE,
    DEFAULT_GROUP_ID: payload?.DEFAULT_GROUP_ID ?? '',
    JWT_EXPIRES_IN: payload?.JWT_EXPIRES_IN ?? defaults.JWT_EXPIRES_IN,
    FOLDER_MAX_FILE_COUNT: payload?.FOLDER_MAX_FILE_COUNT ?? '',
    AUTOMATION_MAX_COUNT: payload?.AUTOMATION_MAX_COUNT ?? '',
    AUTOMATION_MIN_INTERVAL: payload?.AUTOMATION_MIN_INTERVAL ?? '',
    PENDING_USER_OVERLAY_TITLE: payload?.PENDING_USER_OVERLAY_TITLE ?? '',
    PENDING_USER_OVERLAY_CONTENT: payload?.PENDING_USER_OVERLAY_CONTENT ?? '',
    RESPONSE_WATERMARK: payload?.RESPONSE_WATERMARK ?? '',
    ENABLE_CONTEXT_SUMMARY_COMPRESSION: payload?.ENABLE_CONTEXT_SUMMARY_COMPRESSION ?? defaults.ENABLE_CONTEXT_SUMMARY_COMPRESSION,
    CONTEXT_SUMMARY_MODEL: payload?.CONTEXT_SUMMARY_MODEL ?? '',
    CONTEXT_SUMMARY_THRESHOLD_TOKENS: payload?.CONTEXT_SUMMARY_THRESHOLD_TOKENS ?? defaults.CONTEXT_SUMMARY_THRESHOLD_TOKENS,
    DEFAULT_CONTEXT_WINDOW_TOKENS: payload?.DEFAULT_CONTEXT_WINDOW_TOKENS ?? defaults.DEFAULT_CONTEXT_WINDOW_TOKENS,
    OBJECT_STORAGE_ENABLED: payload?.OBJECT_STORAGE_ENABLED ?? defaults.OBJECT_STORAGE_ENABLED,
    OBJECT_STORAGE_ENDPOINT: payload?.OBJECT_STORAGE_ENDPOINT ?? '',
    OBJECT_STORAGE_REGION: payload?.OBJECT_STORAGE_REGION ?? 'auto',
    OBJECT_STORAGE_BUCKET: payload?.OBJECT_STORAGE_BUCKET ?? '',
    OBJECT_STORAGE_ACCESS_KEY: payload?.OBJECT_STORAGE_ACCESS_KEY ?? '',
    OBJECT_STORAGE_SECRET_KEY: payload?.OBJECT_STORAGE_SECRET_KEY ?? '',
    OBJECT_STORAGE_PUBLIC_BASE_URL: payload?.OBJECT_STORAGE_PUBLIC_BASE_URL ?? '',
    OBJECT_STORAGE_PATH_PREFIX: payload?.OBJECT_STORAGE_PATH_PREFIX ?? 'uploads',
    OBJECT_STORAGE_FORCE_PATH_STYLE: payload?.OBJECT_STORAGE_FORCE_PATH_STYLE ?? defaults.OBJECT_STORAGE_FORCE_PATH_STYLE,
    EMAIL_VERIFICATION_ENABLED: payload?.EMAIL_VERIFICATION_ENABLED ?? defaults.EMAIL_VERIFICATION_ENABLED,
    EMAIL_VERIFICATION_EXPIRE_SECONDS: payload?.EMAIL_VERIFICATION_EXPIRE_SECONDS ?? defaults.EMAIL_VERIFICATION_EXPIRE_SECONDS,
    SMTP_HOST: payload?.SMTP_HOST ?? '',
    SMTP_PORT: payload?.SMTP_PORT ?? defaults.SMTP_PORT,
    SMTP_USERNAME: payload?.SMTP_USERNAME ?? '',
    SMTP_PASSWORD: payload?.SMTP_PASSWORD ?? '',
    SMTP_FROM_ADDRESS: payload?.SMTP_FROM_ADDRESS ?? '',
    SMTP_FROM_NAME: payload?.SMTP_FROM_NAME ?? 'QYU.AI',
    SMTP_SSL: payload?.SMTP_SSL ?? defaults.SMTP_SSL,
    SMTP_STARTTLS: payload?.SMTP_STARTTLS ?? defaults.SMTP_STARTTLS,
    MODEL_GATEWAY_CLIENT: 'python',
    PYTHON_AI_GATEWAY_BASE_URL: payload?.PYTHON_AI_GATEWAY_BASE_URL ?? defaults.PYTHON_AI_GATEWAY_BASE_URL,
    PYTHON_AI_GATEWAY_API_KEY: payload?.PYTHON_AI_GATEWAY_API_KEY ?? '',
    PYTHON_AI_GATEWAY_CONNECT_TIMEOUT_MS: payload?.PYTHON_AI_GATEWAY_CONNECT_TIMEOUT_MS ?? defaults.PYTHON_AI_GATEWAY_CONNECT_TIMEOUT_MS,
    PYTHON_AI_GATEWAY_READ_TIMEOUT_MS: payload?.PYTHON_AI_GATEWAY_READ_TIMEOUT_MS ?? defaults.PYTHON_AI_GATEWAY_READ_TIMEOUT_MS,
    PYTHON_AI_GATEWAY_MCP_AGENT_ENABLED: payload?.PYTHON_AI_GATEWAY_MCP_AGENT_ENABLED ?? defaults.PYTHON_AI_GATEWAY_MCP_AGENT_ENABLED,
    WEB_SEARCH_ENABLED: payload?.WEB_SEARCH_ENABLED ?? defaults.WEB_SEARCH_ENABLED,
    WEB_SEARCH_PROVIDER: payload?.WEB_SEARCH_PROVIDER ?? defaults.WEB_SEARCH_PROVIDER,
    WEB_SEARCH_ENDPOINT: payload?.WEB_SEARCH_ENDPOINT ?? '',
    WEB_SEARCH_API_KEY: payload?.WEB_SEARCH_API_KEY ?? '',
    WEB_SEARCH_MAX_RESULTS: payload?.WEB_SEARCH_MAX_RESULTS ?? defaults.WEB_SEARCH_MAX_RESULTS,
    WEB_SEARCH_DEPTH: payload?.WEB_SEARCH_DEPTH ?? defaults.WEB_SEARCH_DEPTH,
    WEB_SEARCH_INCLUDE_RAW_CONTENT: payload?.WEB_SEARCH_INCLUDE_RAW_CONTENT ?? defaults.WEB_SEARCH_INCLUDE_RAW_CONTENT,
    WEB_SEARCH_TIMEOUT_SECONDS: payload?.WEB_SEARCH_TIMEOUT_SECONDS ?? defaults.WEB_SEARCH_TIMEOUT_SECONDS,
    MCP_METADATA_AI_ENABLED: payload?.MCP_METADATA_AI_ENABLED ?? defaults.MCP_METADATA_AI_ENABLED,
    MCP_METADATA_AI_MODE: payload?.MCP_METADATA_AI_MODE ?? defaults.MCP_METADATA_AI_MODE,
    MCP_METADATA_AI_UPSTREAM_ID: payload?.MCP_METADATA_AI_UPSTREAM_ID ?? '',
    MCP_METADATA_AI_MODEL: payload?.MCP_METADATA_AI_MODEL ?? '',
    MCP_METADATA_AI_BASE_URL: payload?.MCP_METADATA_AI_BASE_URL ?? '',
    MCP_METADATA_AI_API_KEY: payload?.MCP_METADATA_AI_API_KEY ?? '',
  }
}

function toNullableString(value: string | null) {
  const normalized = (value ?? '').trim()
  return normalized || null
}

function buildPayload() {
  return {
    ...form.value,
    APP_NAME: form.value.APP_NAME?.trim() || 'QYU.AI',
    APP_LOGO_URL: form.value.APP_LOGO_URL?.trim() || '/static/qyu-mark.svg',
    APP_FAVICON_URL: form.value.APP_FAVICON_URL?.trim() || '/static/favicon.png',
    DEFAULT_USER_AVATAR_URL: form.value.DEFAULT_USER_AVATAR_URL?.trim() || '/static/qyu-user-avatar.svg',
    DEFAULT_MODEL_AVATAR_URL: form.value.DEFAULT_MODEL_AVATAR_URL?.trim() || '/static/favicon.png',
    ADMIN_EMAIL: toNullableString(form.value.ADMIN_EMAIL),
    PENDING_USER_OVERLAY_TITLE: toNullableString(form.value.PENDING_USER_OVERLAY_TITLE),
    PENDING_USER_OVERLAY_CONTENT: toNullableString(form.value.PENDING_USER_OVERLAY_CONTENT),
    RESPONSE_WATERMARK: toNullableString(form.value.RESPONSE_WATERMARK),
    PYTHON_AI_GATEWAY_BASE_URL: form.value.PYTHON_AI_GATEWAY_BASE_URL?.trim() || '',
    PYTHON_AI_GATEWAY_API_KEY: form.value.PYTHON_AI_GATEWAY_API_KEY?.trim() || '',
    WEB_SEARCH_PROVIDER: form.value.WEB_SEARCH_PROVIDER || 'tavily',
    WEB_SEARCH_ENDPOINT: form.value.WEB_SEARCH_ENDPOINT?.trim() || '',
    WEB_SEARCH_API_KEY: form.value.WEB_SEARCH_API_KEY?.trim() || '',
    WEB_SEARCH_DEPTH: form.value.WEB_SEARCH_DEPTH || 'basic',
    MCP_METADATA_AI_MODE: form.value.MCP_METADATA_AI_MODE === 'custom' ? 'custom' : 'upstream',
    MCP_METADATA_AI_UPSTREAM_ID: form.value.MCP_METADATA_AI_UPSTREAM_ID?.trim() || '',
    MCP_METADATA_AI_MODEL: form.value.MCP_METADATA_AI_MODEL?.trim() || '',
    MCP_METADATA_AI_BASE_URL: form.value.MCP_METADATA_AI_BASE_URL?.trim() || '',
    MCP_METADATA_AI_API_KEY: form.value.MCP_METADATA_AI_API_KEY?.trim() || '',
  } satisfies AdminConfig
}

function normalizeUpstreams(items?: OpenAiUpstreamItem[] | null) {
  if (!items?.length) {
    return []
  }

  return items
    .map((item, index) => ({
      id: item.id?.trim() || `upstream_${index + 1}`,
      name: item.name?.trim() || `Upstream ${index + 1}`,
      baseUrl: item.baseUrl?.trim() || '',
      apiKey: item.apiKey?.trim() || '',
      enabled: item.enabled !== false,
    }))
    .filter((item) => item.baseUrl && item.apiKey)
}

const selectedEmbeddingUpstreamId = computed({
  get: () => {
    const upstreamId = embeddingConfig.value.openaiConfig?.upstreamId
    return typeof upstreamId === 'string' ? upstreamId : ''
  },
  set: (value: string) => {
    embeddingConfig.value = {
      ...embeddingConfig.value,
      openaiConfig: {
        ...embeddingConfig.value.openaiConfig,
        upstreamId: value || undefined,
      },
    }
  },
})

const defaultUserRoleOptions = computed(() => [
  { label: t('settings.roles.pending'), value: 'pending' },
  { label: t('settings.roles.user'), value: 'user' },
  { label: t('settings.roles.admin'), value: 'admin' },
])

const groupOptions = computed(() => [
  { label: t('common.none'), value: '' },
  ...groups.value.map((group) => ({
    label: group.name,
    value: group.id,
  })),
])

const retrievalProviderOptions = [
  { label: 'Qdrant', value: 'qdrant' },
]

const embeddingEngineOptions = [
  { label: 'OpenAI Compatible', value: 'openai' },
]

const rerankingProviderOptions = [
  { label: 'Deterministic lexical', value: 'deterministic' },
  { label: 'HTTP / Rerank API', value: 'http' },
  { label: 'OpenAI Compatible', value: 'openai_compatible' },
]

const webSearchProviderOptions = [
  { label: 'Tavily', value: 'tavily' },
  { label: 'Brave Search', value: 'brave' },
  { label: 'Exa', value: 'exa' },
  { label: 'Serper', value: 'serper' },
  { label: 'Custom HTTP', value: 'custom' },
]

const webSearchDepthOptions = computed(() => [
  { label: t('adminSettings.web.depthBasic'), value: 'basic' },
  { label: t('adminSettings.web.depthAdvanced'), value: 'advanced' },
])

const embeddingUpstreamOptions = computed(() => [
  { label: '跟随默认上游渠道', value: '' },
  ...upstreams.value
    .filter((upstream) => upstream.enabled !== false)
    .map((upstream) => ({
      label: `${upstream.name} · ${upstream.baseUrl}`,
      value: upstream.id,
    })),
])

const mcpMetadataAiUpstreamOptions = computed(() => [
  { label: '跟随默认模型商', value: '' },
  ...upstreams.value
    .filter((upstream) => upstream.enabled !== false)
    .map((upstream) => ({
      label: `${upstream.name} · ${upstream.baseUrl}`,
      value: upstream.id,
    })),
])

const mcpMetadataAiModelOptions = computed(() => mcpMetadataAiModels.value.map((model) => ({
  label: model,
  value: model,
})))

function extractModelIds(payload: unknown) {
  if (!payload || typeof payload !== 'object' || !('data' in payload)) {
    return []
  }
  const data = (payload as { data?: unknown }).data
  if (!Array.isArray(data)) {
    return []
  }
  return data
    .map((item) => {
      if (!item || typeof item !== 'object' || !('id' in item)) {
        return ''
      }
      const id = (item as { id?: unknown }).id
      return typeof id === 'string' ? id.trim() : ''
    })
    .filter((id): id is string => Boolean(id))
}

async function fetchMcpMetadataAiModels() {
  isFetchingMcpMetadataAiModels.value = true
  mcpMetadataAiModelError.value = ''
  mcpMetadataAiModels.value = []

  try {
    const mode = form.value.MCP_METADATA_AI_MODE === 'custom' ? 'custom' : 'upstream'
    const payload = mode === 'custom'
      ? await openaiApi.previewModelsByUpstream({
          id: 'mcp_metadata_ai_custom',
          name: 'MCP Metadata AI',
          baseUrl: form.value.MCP_METADATA_AI_BASE_URL?.trim() || '',
          apiKey: form.value.MCP_METADATA_AI_API_KEY?.trim() || '',
          enabled: true,
        })
      : await openaiApi.getModelsByUpstreamId(
          form.value.MCP_METADATA_AI_UPSTREAM_ID?.trim()
          || upstreams.value.find((upstream) => upstream.enabled !== false)?.id
          || '',
        )
    mcpMetadataAiModels.value = extractModelIds(payload)
    if (!mcpMetadataAiModels.value.length) {
      mcpMetadataAiModelError.value = '没有拉取到可用模型'
      return
    }
    if (!form.value.MCP_METADATA_AI_MODEL || !mcpMetadataAiModels.value.includes(form.value.MCP_METADATA_AI_MODEL)) {
      form.value.MCP_METADATA_AI_MODEL = mcpMetadataAiModels.value[0]
    }
    toast.success(`已拉取 ${mcpMetadataAiModels.value.length} 个模型`)
  } catch (error) {
    mcpMetadataAiModelError.value = getErrorMessage(error)
  } finally {
    isFetchingMcpMetadataAiModels.value = false
  }
}

const filteredTabs = computed(() => {
  const query = search.value.trim().toLowerCase()
  if (!query) {
    return adminTabs
  }

  return adminTabs.filter((tab) => (
    t(tab.label).toLowerCase().includes(query)
    || tab.keywords.some((keyword) => keyword.includes(query))
  ))
})

// 已实现 Tab 平铺展示；未实现 Tab 收进可折叠的“即将推出”分组，避免空白占位造成的半成品观感。
const filteredImplementedTabs = computed(() => filteredTabs.value.filter((tab) => tab.implemented))
const filteredUpcomingTabs = computed(() => filteredTabs.value.filter((tab) => !tab.implemented))
const isUpcomingSettingsOpen = computed(() => (
  showUpcomingSettings.value
  || !selectedTabMeta.value.implemented
  || Boolean(search.value.trim())
))

function toggleUpcomingSettings() {
  showUpcomingSettings.value = !showUpcomingSettings.value
}

const selectedTab = computed(() => {
  const tab = props.tab || String(route.params.tab ?? 'general')
  return adminTabs.some((item) => item.id === tab) ? tab : 'general'
})
const selectedTabMeta = computed(() => (
  adminTabs.find((item) => item.id === selectedTab.value) ?? adminTabs[0]
))
const versionText = computed(() => version.value?.version ?? t('adminSettings.unknownVersion'))
const canEditAdminEmail = computed(() => form.value.SHOW_ADMIN_DETAILS)
const canEditApiRestrictions = computed(() => (
  form.value.ENABLE_API_KEYS && form.value.ENABLE_API_KEYS_ENDPOINT_RESTRICTIONS
))
const showFolderLimit = computed(() => form.value.ENABLE_FOLDERS)
const showAutomationLimits = computed(() => form.value.ENABLE_AUTOMATIONS)
const showJwtWarning = computed(() => form.value.JWT_EXPIRES_IN === '-1')

function getBrandingImageSrc(field: BrandingImageField) {
  if (field.key === 'APP_LOGO_URL') {
    return brandingStore.appLogoDisplayUrl
  }
  if (field.key === 'APP_FAVICON_URL') {
    return brandingStore.faviconDisplayUrl
  }
  if (field.key === 'DEFAULT_USER_AVATAR_URL') {
    return brandingStore.defaultUserAvatarDisplayUrl
  }
  return brandingStore.defaultModelAvatarDisplayUrl
}

function openBrandingImagePicker(key: BrandingImageKey) {
  brandingUploadTarget.value = key
  brandingImageInputRef.value?.click()
}

function resetBrandingImage(field: BrandingImageField) {
  form.value[field.key] = field.fallback
  brandingStore.applyAdminConfig(form.value)
}

function isValidBrandingImage(file: File) {
  if (!brandingImageAcceptedTypes.includes(file.type)) {
    toast.error(t('settings.account.avatarInvalidType'))
    return false
  }

  if (file.size > brandingImageMaxSize) {
    toast.error(t('settings.account.avatarTooLarge'))
    return false
  }

  return true
}

async function handleBrandingImageChange(event: Event) {
  const input = event.target as HTMLInputElement
  const file = input.files?.[0]
  const target = brandingUploadTarget.value

  if (!file || !target) {
    input.value = ''
    return
  }

  if (!isValidBrandingImage(file)) {
    input.value = ''
    return
  }

  uploadingBrandingImageKey.value = target
  try {
    const uploaded = await fileApi.upload(file, {
      purpose: 'admin_branding',
      branding_key: target,
    })
    form.value[target] = uploaded.url || `/api/v1/files/${encodeURIComponent(uploaded.id)}/content`
    brandingStore.applyAdminConfig(form.value)
    toast.success(t('adminSettings.branding.uploaded'))
  } catch (error) {
    toast.error(getErrorMessage(error))
  } finally {
    uploadingBrandingImageKey.value = null
    brandingUploadTarget.value = null
    input.value = ''
  }
}

async function loadSettings() {
  isLoading.value = true
  loadError.value = ''

  const [configResult, versionResult, webhookResult, groupsResult] = await Promise.allSettled([
    systemApi.getAdminConfig(),
    systemApi.getVersion(),
    systemApi.getWebhookUrl(),
    systemApi.listGroups(),
  ])
  const openAiConfigResult = await Promise.allSettled([
    openaiApi.getConfig(),
  ])

  if (configResult.status === 'rejected') {
    loadError.value = getErrorMessage(configResult.reason)
    isLoading.value = false
    return
  }

  form.value = normalizeAdminConfig(configResult.value)
  brandingStore.applyAdminConfig(form.value)
  version.value = versionResult.status === 'fulfilled' ? versionResult.value : null
  webhookUrl.value = webhookResult.status === 'fulfilled' ? webhookResult.value.url ?? '' : ''
  groups.value = groupsResult.status === 'fulfilled' ? groupsResult.value : []
  if (openAiConfigResult[0].status === 'fulfilled') {
    upstreams.value = normalizeUpstreams(openAiConfigResult[0].value.OPENAI_UPSTREAMS)
  } else {
    upstreams.value = []
  }
  isLoading.value = false
}

async function loadRagSettings() {
  isLoadingRag.value = true
  try {
    const [retrievalResult, embeddingResult, queryResult, rerankingResult] = await Promise.allSettled([
      knowledgeApi.getRetrievalConfig(),
      knowledgeApi.getEmbeddingConfig(),
      knowledgeApi.getQuerySettings(),
      knowledgeApi.getRerankingConfig(),
    ])

    if (retrievalResult.status === 'fulfilled') {
      retrievalConfig.value = normalizeRetrievalConfig(retrievalResult.value)
    }
    if (embeddingResult.status === 'fulfilled') {
      embeddingConfig.value = normalizeEmbeddingConfig(embeddingResult.value)
    }
    querySettings.value = queryResult.status === 'fulfilled' ? queryResult.value : null
    rerankingConfig.value = rerankingResult.status === 'fulfilled'
      ? normalizeRerankingConfig(rerankingResult.value)
      : normalizeRerankingConfig()
  } catch (error) {
    toast.error(getErrorMessage(error))
  } finally {
    isLoadingRag.value = false
  }
}

function buildSanitizedEmbeddingConfig() {
  return {
    ...embeddingConfig.value,
    openaiConfig: {
      ...embeddingConfig.value.openaiConfig,
      upstreamId: selectedEmbeddingUpstreamId.value || undefined,
      baseUrl: typeof embeddingConfig.value.openaiConfig?.baseUrl === 'string'
        ? embeddingConfig.value.openaiConfig.baseUrl.trim() || undefined
        : undefined,
      apiKey: typeof embeddingConfig.value.openaiConfig?.apiKey === 'string'
        ? embeddingConfig.value.openaiConfig.apiKey.trim() || undefined
        : undefined,
    },
  }
}

function buildSanitizedRerankingConfig() {
  return {
    provider: rerankingConfig.value.provider || 'deterministic',
    rerankingModel: rerankingConfig.value.rerankingModel?.trim() || null,
    baseUrl: rerankingConfig.value.baseUrl?.trim() || null,
    apiKey: rerankingConfig.value.apiKey?.trim() || null,
  }
}

async function saveRagSettings() {
  isSavingRag.value = true

  try {
    const sanitizedEmbeddingConfig = buildSanitizedEmbeddingConfig()
    const sanitizedRerankingConfig = buildSanitizedRerankingConfig()

    const [nextRetrievalConfig, nextEmbeddingConfig, nextRerankingConfig] = await Promise.all([
      knowledgeApi.updateRetrievalConfig({
        provider: retrievalConfig.value.provider,
        topK: Number(retrievalConfig.value.topK),
        candidatePoolSize: Number(retrievalConfig.value.candidatePoolSize),
        scoreThreshold: Number(retrievalConfig.value.scoreThreshold),
        chunk: {
          chunkSize: Number(retrievalConfig.value.chunk.chunkSize),
          chunkOverlap: Number(retrievalConfig.value.chunk.chunkOverlap),
        },
        qdrant: {
          url: retrievalConfig.value.qdrant.url?.trim() || null,
          apiKey: retrievalConfig.value.qdrant.apiKey?.trim() || null,
          collectionName: retrievalConfig.value.qdrant.collectionName.trim(),
        },
      }),
      knowledgeApi.updateEmbeddingConfig({
        embeddingEngine: sanitizedEmbeddingConfig.embeddingEngine,
        embeddingModel: sanitizedEmbeddingConfig.embeddingModel.trim(),
        openaiConfig: sanitizedEmbeddingConfig.openaiConfig,
        enabled: sanitizedEmbeddingConfig.enabled,
      }),
      knowledgeApi.updateRerankingConfig(sanitizedRerankingConfig),
    ])

    retrievalConfig.value = normalizeRetrievalConfig(nextRetrievalConfig)
    embeddingConfig.value = normalizeEmbeddingConfig(nextEmbeddingConfig)
    rerankingConfig.value = normalizeRerankingConfig(nextRerankingConfig)
    toast.success('RAG 配置已保存')
  } catch (error) {
    toast.error(getErrorMessage(error))
  } finally {
    isSavingRag.value = false
  }
}

async function testEmbeddingConnection() {
  isTestingEmbedding.value = true

  try {
    const sanitizedEmbeddingConfig = buildSanitizedEmbeddingConfig()
    const result = await knowledgeApi.testEmbeddingConnection({
      embeddingEngine: sanitizedEmbeddingConfig.embeddingEngine,
      embeddingModel: sanitizedEmbeddingConfig.embeddingModel.trim(),
      openaiConfig: sanitizedEmbeddingConfig.openaiConfig,
      enabled: sanitizedEmbeddingConfig.enabled,
      sampleText: '前端知识库测试',
    })

    embeddingTestResult.value = result
    if (result.success) {
      toast.success('Embedding 连通性测试成功')
    } else {
      toast.error(result.message || 'Embedding 连通性测试失败')
    }
  } catch (error) {
    embeddingTestResult.value = null
    toast.error(getErrorMessage(error))
  } finally {
    isTestingEmbedding.value = false
  }
}

async function saveSettings() {
  isSaving.value = true

  try {
    const [configResponse, webhookResponse] = await Promise.all([
      systemApi.updateAdminConfig(buildPayload()),
      systemApi.updateWebhookUrl(webhookUrl.value.trim()),
    ])

    form.value = normalizeAdminConfig(configResponse)
    brandingStore.applyAdminConfig(form.value)
    void brandingStore.loadConfig().catch(() => undefined)
    webhookUrl.value = webhookResponse.url ?? ''
    toast.success(t('settings.messages.saved'))
  } catch (error) {
    toast.error(getErrorMessage(error))
  } finally {
    isSaving.value = false
  }
}

onMounted(() => {
  if (!authStore.canAccessAdmin) {
    void router.replace('/')
    return
  }

  void loadSettings()
  void loadRagSettings()
})

watch(
  () => route.params.tab,
  async (tab) => {
    const normalized = String(tab ?? 'general')
    if (!adminTabs.some((item) => item.id === normalized)) {
      void replaceWithCurrentRedirect('/admin/settings/general')
      return
    }

    if (window.innerWidth < 1024) {
      await nextTick()
      contentSectionRef.value?.scrollIntoView({
        block: 'start',
        behavior: 'smooth',
      })
    }
  },
  { immediate: true }
)
</script>

<template>
  <div class="flex h-full w-full flex-col">
    <AdminTopNav />

    <div class="mx-auto flex h-full w-full max-w-7xl flex-col px-4 py-4 lg:px-6">
      <div class="mb-4">
        <h1 class="text-2xl font-semibold text-gray-900 dark:text-gray-100">{{ t('adminSettings.title') }}</h1>
        <p class="mt-1 text-sm text-gray-500 dark:text-gray-400">{{ t('adminSettings.description') }}</p>
      </div>

      <div
        v-if="isLoading"
        class="rounded-3xl border border-gray-200 bg-white p-8 text-center text-sm text-gray-500 dark:border-gray-800 dark:bg-gray-950 dark:text-gray-400"
      >
        {{ t('adminSettings.loading') }}
      </div>

      <div
        v-else-if="loadError"
        class="rounded-3xl bg-red-50 px-5 py-4 text-sm text-red-600 dark:bg-red-950/40 dark:text-red-300"
      >
        {{ loadError }}
      </div>

      <div v-else class="flex h-full flex-col gap-4 lg:flex-row">
        <aside
          class="flex flex-col gap-3 rounded-3xl border border-gray-200 bg-white p-3 dark:border-gray-800 dark:bg-gray-950 lg:w-56 lg:flex-none"
        >
        <label class="hidden lg:block">
          <span class="sr-only">{{ t('adminSettings.search') }}</span>
          <input
            v-model="search"
            type="search"
            :placeholder="t('adminSettings.search')"
            class="w-full rounded-full border border-gray-200 bg-gray-50 px-4 py-2 text-sm outline-none focus:border-blue-500 dark:border-gray-700 dark:bg-gray-900 dark:text-gray-100"
          />
        </label>

        <div class="flex gap-2 overflow-x-auto lg:flex-col lg:overflow-visible">
          <RouterLink
            v-for="tab in filteredImplementedTabs"
            :key="tab.id"
            :to="{ name: 'AdminSettings', params: { tab: tab.id }, query: route.query }"
            class="admin-settings-tab flex min-w-fit items-center justify-between gap-3 rounded-2xl px-3 py-2 text-left text-sm no-underline transition lg:w-full"
            :class="selectedTab === tab.id
              ? 'bg-gray-100 text-gray-950 dark:bg-gray-800 dark:text-gray-100'
              : 'text-gray-900 hover:bg-gray-50 dark:text-gray-200 dark:hover:bg-gray-900'"
          >
            <span>{{ t(tab.label) }}</span>
          </RouterLink>

          <div v-if="filteredUpcomingTabs.length" class="min-w-fit lg:w-full">
            <button
              type="button"
              class="flex w-full items-center justify-between gap-2 rounded-2xl px-3 py-2 text-left text-sm text-gray-500 transition hover:bg-gray-50 hover:text-gray-800 dark:text-gray-500 dark:hover:bg-gray-900 dark:hover:text-gray-200"
              :aria-expanded="isUpcomingSettingsOpen"
              @click="toggleUpcomingSettings"
            >
              <span class="flex min-w-0 items-center gap-2">
                <svg viewBox="0 0 24 24" fill="none" class="h-[18px] w-[18px] shrink-0" stroke="currentColor" stroke-width="1.8">
                  <path d="M12 6.75v5.25l3.25 2M21 12a9 9 0 1 1-18 0 9 9 0 0 1 18 0Z" stroke-linecap="round" stroke-linejoin="round" />
                </svg>
                <span class="truncate">{{ t('adminSettings.upcoming.title') }}</span>
              </span>
              <svg
                viewBox="0 0 20 20"
                fill="none"
                class="h-4 w-4 shrink-0 transition-transform"
                :class="isUpcomingSettingsOpen ? 'rotate-180' : ''"
                stroke="currentColor"
                stroke-width="1.8"
              >
                <path d="m5.5 8 4.5 4.5L14.5 8" stroke-linecap="round" stroke-linejoin="round" />
              </svg>
            </button>

            <div
              v-if="isUpcomingSettingsOpen"
              class="mt-1 space-y-1 rounded-2xl border border-dashed border-gray-200 bg-gray-50/70 p-1 dark:border-gray-800 dark:bg-gray-950/70"
            >
              <RouterLink
                v-for="tab in filteredUpcomingTabs"
                :key="tab.id"
                :to="{ name: 'AdminSettings', params: { tab: tab.id }, query: route.query }"
                class="admin-settings-tab flex w-full items-center gap-2 rounded-xl px-2.5 py-2 text-left text-sm text-gray-500 no-underline transition hover:bg-white hover:text-gray-800 dark:text-gray-500 dark:hover:bg-gray-900 dark:hover:text-gray-200"
                :class="selectedTab === tab.id ? 'bg-white text-gray-900 shadow-sm dark:bg-gray-900 dark:text-gray-100' : ''"
              >
                <span class="h-1.5 w-1.5 shrink-0 rounded-full bg-gray-300 dark:bg-gray-700"></span>
                <span class="min-w-0 flex-1 truncate">{{ t(tab.label) }}</span>
                <span class="rounded-full bg-gray-200 px-2 py-0.5 text-[10px] font-medium uppercase tracking-wide text-gray-600 dark:bg-gray-800 dark:text-gray-400">
                  {{ t('common.wip') }}
                </span>
              </RouterLink>
            </div>
          </div>
        </div>
        </aside>

        <section
          ref="contentSectionRef"
          class="min-h-0 flex-1 rounded-3xl border border-gray-200 bg-white p-5 dark:border-gray-800 dark:bg-gray-950 lg:p-6"
        >
        <form
          v-if="selectedTab === 'general'"
          class="flex h-full flex-col text-sm"
          @submit.prevent="saveSettings"
        >
          <div class="min-h-0 flex-1 space-y-8 overflow-y-auto pr-1">
            <section>
              <div class="mb-2.5 text-base font-medium text-gray-900 dark:text-gray-100">{{ t('adminSettings.branding.title') }}</div>
              <hr class="border-gray-200 dark:border-gray-800" />

              <div class="space-y-5 pt-3">
                <label class="block">
                  <span class="mb-2 block text-xs font-medium text-gray-900 dark:text-gray-100">{{ t('adminSettings.branding.appName') }}</span>
                  <input
                    v-model="form.APP_NAME"
                    type="text"
                    class="w-full rounded-xl border border-gray-200 bg-gray-50 px-4 py-2.5 text-sm outline-none transition hover:border-gray-300 focus:border-blue-500 focus:bg-white focus:ring-2 focus:ring-blue-500/15 dark:border-gray-800 dark:bg-gray-900 dark:text-gray-100 dark:focus:bg-gray-950"
                    placeholder="QYU.AI"
                  />
                </label>

                <input
                  ref="brandingImageInputRef"
                  type="file"
                  class="hidden"
                  accept="image/png,image/jpeg,image/gif,image/webp,image/svg+xml"
                  @change="handleBrandingImageChange"
                />

                <div class="grid gap-4 md:grid-cols-2 xl:grid-cols-4">
                  <div
                    v-for="field in brandingImageFields"
                    :key="field.key"
                    class="rounded-2xl border border-gray-200 bg-gray-50 p-4 dark:border-gray-800 dark:bg-gray-900/60"
                  >
                    <div class="flex items-start justify-between gap-3">
                      <div class="min-w-0">
                        <div class="truncate text-xs font-medium text-gray-900 dark:text-gray-100">{{ t(field.label) }}</div>
                        <div class="mt-1 text-[11px] text-gray-500 dark:text-gray-400">
                          {{ t('adminSettings.branding.imageHint') }}
                        </div>
                      </div>
                      <img
                        :src="getBrandingImageSrc(field)"
                        :alt="t(field.label)"
                        class="h-12 w-12 shrink-0 border border-gray-200 bg-white object-cover dark:border-gray-800 dark:bg-gray-950"
                        :class="field.shape === 'circle' ? 'rounded-full' : 'rounded-2xl'"
                      />
                    </div>

                    <div class="mt-4 flex flex-wrap gap-2">
                      <button
                        type="button"
                        class="rounded-full border border-gray-300 bg-white px-3 py-1.5 text-xs font-medium text-gray-700 transition hover:border-blue-500 hover:text-blue-600 disabled:cursor-not-allowed disabled:opacity-60 dark:border-gray-700 dark:bg-gray-950 dark:text-gray-200 dark:hover:border-blue-400 dark:hover:text-blue-300"
                        :disabled="uploadingBrandingImageKey === field.key"
                        @click="openBrandingImagePicker(field.key)"
                      >
                        {{ uploadingBrandingImageKey === field.key ? t('settings.processing') : t('adminSettings.branding.uploadImage') }}
                      </button>
                      <button
                        type="button"
                        class="rounded-full px-3 py-1.5 text-xs font-medium text-gray-500 transition hover:bg-gray-100 hover:text-gray-900 dark:text-gray-400 dark:hover:bg-gray-800 dark:hover:text-gray-100"
                        @click="resetBrandingImage(field)"
                      >
                        {{ t('adminSettings.branding.resetDefault') }}
                      </button>
                    </div>
                  </div>
                </div>

                <div class="rounded-2xl border border-gray-200 bg-white p-4 dark:border-gray-800 dark:bg-gray-950">
                  <div class="text-xs font-medium text-gray-900 dark:text-gray-100">{{ t('adminSettings.branding.preview') }}</div>
                  <div class="mt-4 flex items-center gap-3">
                    <img
                      :src="brandingStore.appLogoDisplayUrl"
                      :alt="form.APP_NAME || 'QYU.AI'"
                      class="h-12 w-12 rounded-2xl border border-gray-200 bg-white object-cover dark:border-gray-800 dark:bg-gray-950"
                    />
                    <div class="min-w-0">
                      <div class="truncate text-sm font-semibold text-gray-900 dark:text-gray-100">{{ form.APP_NAME || 'QYU.AI' }}</div>
                      <div class="mt-1 text-xs text-gray-500 dark:text-gray-400">{{ t('adminSettings.branding.previewHint') }}</div>
                    </div>
                  </div>
                </div>

                <p class="text-xs leading-5 text-gray-500 dark:text-gray-400">
                  {{ t('adminSettings.branding.hint') }}
                </p>
              </div>
            </section>

            <section>
              <div class="mb-2.5 text-base font-medium text-gray-900 dark:text-gray-100">{{ t('adminSettings.sections.general') }}</div>
              <hr class="border-gray-200 dark:border-gray-800" />

              <div class="space-y-3 pt-3">
                <div class="flex flex-col gap-3 rounded-2xl bg-gray-50 px-4 py-3 dark:bg-gray-900/60 sm:flex-row sm:items-center sm:justify-between">
                  <div>
                    <div class="text-xs font-medium text-gray-900 dark:text-gray-100">{{ t('adminSettings.fields.version') }}</div>
                    <div class="mt-1 text-xs text-gray-500 dark:text-gray-400">
                      v{{ versionText }}
                    </div>
                  </div>
                  <button
                    type="button"
                    class="rounded-full border border-gray-300 px-3 py-1.5 text-xs font-medium text-gray-700 hover:border-blue-500 hover:text-blue-600 dark:border-gray-700 dark:text-gray-200 dark:hover:border-blue-400 dark:hover:text-blue-300"
                    @click="loadSettings"
                  >
                    {{ t('common.refresh') }}
                  </button>
                </div>

                <div class="flex flex-col gap-3 rounded-2xl bg-gray-50 px-4 py-3 dark:bg-gray-900/60 sm:flex-row sm:items-center sm:justify-between">
                  <div>
                    <div class="text-xs font-medium text-gray-900 dark:text-gray-100">{{ t('adminSettings.fields.help') }}</div>
                    <div class="mt-1 text-xs text-gray-500 dark:text-gray-400">
                      {{ t('adminSettings.helpDescription') }}
                    </div>
                  </div>
                  <div class="flex flex-wrap gap-2">
                    <a
                      href="https://docs.openwebui.com/"
                      target="_blank"
                      class="rounded-full border border-gray-300 px-3 py-1.5 text-xs font-medium text-gray-700 hover:border-blue-500 hover:text-blue-600 dark:border-gray-700 dark:text-gray-200 dark:hover:border-blue-400 dark:hover:text-blue-300"
                    >
                      {{ t('adminSettings.documentation') }}
                    </a>
                    <a
                      href="https://github.com/open-webui/open-webui"
                      target="_blank"
                      class="rounded-full border border-gray-300 px-3 py-1.5 text-xs font-medium text-gray-700 hover:border-blue-500 hover:text-blue-600 dark:border-gray-700 dark:text-gray-200 dark:hover:border-blue-400 dark:hover:text-blue-300"
                    >
                      {{ t('adminSettings.github') }}
                    </a>
                  </div>
                </div>
              </div>
            </section>

            <section>
              <div class="mb-2.5 text-base font-medium text-gray-900 dark:text-gray-100">{{ t('adminSettings.sections.authentication') }}</div>
              <hr class="border-gray-200 dark:border-gray-800" />

              <div class="divide-y divide-gray-200 dark:divide-gray-800">
                <div class="flex items-center justify-between gap-4 py-3">
                  <div class="text-xs font-medium text-gray-900 dark:text-gray-100">{{ t('adminSettings.fields.defaultUserRole') }}</div>
                  <div class="w-36">
                    <AppSelect v-model="form.DEFAULT_USER_ROLE" :options="defaultUserRoleOptions" size="sm" tone="ghost" />
                  </div>
                </div>

                <div class="flex items-center justify-between gap-4 py-3">
                  <div class="text-xs font-medium text-gray-900 dark:text-gray-100">{{ t('adminSettings.fields.defaultGroup') }}</div>
                  <div v-if="groups.length" class="w-56 max-w-56">
                    <AppSelect v-model="form.DEFAULT_GROUP_ID" :options="groupOptions" size="sm" tone="ghost" />
                  </div>
                  <input
                    v-else
                    v-model="form.DEFAULT_GROUP_ID"
                    type="text"
                    class="w-56 rounded-lg border border-gray-300 bg-white px-3 py-2 text-xs outline-none focus:border-blue-500 dark:border-gray-700 dark:bg-gray-900 dark:text-gray-100"
                    :placeholder="t('adminSettings.groupIdPlaceholder')"
                  />
                </div>

                <div class="flex items-center justify-between gap-4 py-3">
                  <div class="text-xs font-medium text-gray-900 dark:text-gray-100">{{ t('adminSettings.fields.enableSignup') }}</div>
                  <input
                    v-model="form.ENABLE_SIGNUP"
                    type="checkbox"
                    class="h-4 w-4 rounded border-gray-300 text-blue-600 focus:ring-blue-500"
                  />
                </div>

                <div class="py-3">
                  <div class="flex items-center justify-between gap-4">
                    <div>
                      <div class="text-xs font-medium text-gray-900 dark:text-gray-100">邮箱验证码注册</div>
                      <p class="mt-1 text-xs leading-5 text-gray-500 dark:text-gray-400">
                        开启后，新用户注册必须先通过邮箱验证码验证；请同步配置 SMTP 发件邮箱。
                      </p>
                    </div>
                    <input
                      v-model="form.EMAIL_VERIFICATION_ENABLED"
                      type="checkbox"
                      class="h-4 w-4 rounded border-gray-300 text-blue-600 focus:ring-blue-500"
                    />
                  </div>

                  <div v-if="form.EMAIL_VERIFICATION_ENABLED" class="mt-4 grid gap-3 rounded-2xl bg-gray-50 p-4 dark:bg-gray-900/70 sm:grid-cols-2">
                    <label class="block sm:col-span-2">
                      <span class="mb-1.5 block text-xs font-medium text-gray-700 dark:text-gray-300">SMTP Host</span>
                      <input
                        v-model="form.SMTP_HOST"
                        type="text"
                        class="w-full rounded-xl border border-gray-200 bg-white px-4 py-2.5 text-sm outline-none focus:border-blue-500 focus:ring-2 focus:ring-blue-500/15 dark:border-gray-800 dark:bg-gray-950 dark:text-gray-100"
                        placeholder="smtp.example.com"
                      />
                    </label>

                    <label class="block">
                      <span class="mb-1.5 block text-xs font-medium text-gray-700 dark:text-gray-300">SMTP Port</span>
                      <input
                        v-model="form.SMTP_PORT"
                        type="number"
                        class="w-full rounded-xl border border-gray-200 bg-white px-4 py-2.5 text-sm outline-none focus:border-blue-500 focus:ring-2 focus:ring-blue-500/15 dark:border-gray-800 dark:bg-gray-950 dark:text-gray-100"
                        placeholder="587"
                      />
                    </label>

                    <label class="block">
                      <span class="mb-1.5 block text-xs font-medium text-gray-700 dark:text-gray-300">验证码有效期（秒）</span>
                      <input
                        v-model="form.EMAIL_VERIFICATION_EXPIRE_SECONDS"
                        type="number"
                        min="60"
                        class="w-full rounded-xl border border-gray-200 bg-white px-4 py-2.5 text-sm outline-none focus:border-blue-500 focus:ring-2 focus:ring-blue-500/15 dark:border-gray-800 dark:bg-gray-950 dark:text-gray-100"
                        placeholder="300"
                      />
                    </label>

                    <label class="block">
                      <span class="mb-1.5 block text-xs font-medium text-gray-700 dark:text-gray-300">SMTP Username</span>
                      <input
                        v-model="form.SMTP_USERNAME"
                        type="text"
                        class="w-full rounded-xl border border-gray-200 bg-white px-4 py-2.5 text-sm outline-none focus:border-blue-500 focus:ring-2 focus:ring-blue-500/15 dark:border-gray-800 dark:bg-gray-950 dark:text-gray-100"
                        placeholder="通常为邮箱地址"
                      />
                    </label>

                    <label class="block">
                      <span class="mb-1.5 block text-xs font-medium text-gray-700 dark:text-gray-300">SMTP Password / 授权码</span>
                      <input
                        v-model="form.SMTP_PASSWORD"
                        type="password"
                        class="w-full rounded-xl border border-gray-200 bg-white px-4 py-2.5 text-sm outline-none focus:border-blue-500 focus:ring-2 focus:ring-blue-500/15 dark:border-gray-800 dark:bg-gray-950 dark:text-gray-100"
                        placeholder="邮箱 SMTP 授权码"
                      />
                    </label>

                    <label class="block">
                      <span class="mb-1.5 block text-xs font-medium text-gray-700 dark:text-gray-300">发件邮箱</span>
                      <input
                        v-model="form.SMTP_FROM_ADDRESS"
                        type="email"
                        class="w-full rounded-xl border border-gray-200 bg-white px-4 py-2.5 text-sm outline-none focus:border-blue-500 focus:ring-2 focus:ring-blue-500/15 dark:border-gray-800 dark:bg-gray-950 dark:text-gray-100"
                        placeholder="no-reply@example.com"
                      />
                    </label>

                    <label class="block">
                      <span class="mb-1.5 block text-xs font-medium text-gray-700 dark:text-gray-300">发件名称</span>
                      <input
                        v-model="form.SMTP_FROM_NAME"
                        type="text"
                        class="w-full rounded-xl border border-gray-200 bg-white px-4 py-2.5 text-sm outline-none focus:border-blue-500 focus:ring-2 focus:ring-blue-500/15 dark:border-gray-800 dark:bg-gray-950 dark:text-gray-100"
                        placeholder="QYU.AI"
                      />
                    </label>

                    <div class="flex items-center justify-between rounded-xl bg-white px-4 py-3 text-xs font-medium text-gray-800 ring-1 ring-gray-200 dark:bg-gray-950 dark:text-gray-200 dark:ring-gray-800">
                      SSL 直连
                      <input
                        v-model="form.SMTP_SSL"
                        type="checkbox"
                        class="h-4 w-4 rounded border-gray-300 text-blue-600 focus:ring-blue-500"
                      />
                    </div>

                    <div class="flex items-center justify-between rounded-xl bg-white px-4 py-3 text-xs font-medium text-gray-800 ring-1 ring-gray-200 dark:bg-gray-950 dark:text-gray-200 dark:ring-gray-800">
                      STARTTLS
                      <input
                        v-model="form.SMTP_STARTTLS"
                        type="checkbox"
                        class="h-4 w-4 rounded border-gray-300 text-blue-600 focus:ring-blue-500"
                      />
                    </div>
                  </div>
                </div>

                <div class="flex items-center justify-between gap-4 py-3">
                  <div class="text-xs font-medium text-gray-900 dark:text-gray-100">
                    {{ t('adminSettings.fields.showAdminDetails') }}
                  </div>
                  <input
                    v-model="form.SHOW_ADMIN_DETAILS"
                    type="checkbox"
                    class="h-4 w-4 rounded border-gray-300 text-blue-600 focus:ring-blue-500"
                  />
                </div>

                <div v-if="canEditAdminEmail" class="py-3">
                  <div class="mb-2 text-xs font-medium text-gray-900 dark:text-gray-100">{{ t('adminSettings.fields.adminEmail') }}</div>
                  <input
                    v-model="form.ADMIN_EMAIL"
                    type="email"
                    class="w-full rounded-xl bg-gray-50 px-4 py-2.5 text-sm outline-none focus:ring-2 focus:ring-blue-500 dark:bg-gray-900 dark:text-gray-100"
                    :placeholder="t('adminSettings.adminEmailPlaceholder')"
                  />
                </div>

                <div class="py-3">
                  <div class="mb-2 text-xs font-medium text-gray-900 dark:text-gray-100">{{ t('adminSettings.fields.pendingOverlayTitle') }}</div>
                  <textarea
                    v-model="form.PENDING_USER_OVERLAY_TITLE"
                    rows="3"
                    class="w-full rounded-xl bg-gray-50 px-4 py-3 text-sm outline-none focus:ring-2 focus:ring-blue-500 dark:bg-gray-900 dark:text-gray-100"
                    :placeholder="t('adminSettings.pendingOverlayTitlePlaceholder')"
                  ></textarea>
                </div>

                <div class="py-3">
                  <div class="mb-2 text-xs font-medium text-gray-900 dark:text-gray-100">{{ t('adminSettings.fields.pendingOverlayContent') }}</div>
                  <textarea
                    v-model="form.PENDING_USER_OVERLAY_CONTENT"
                    rows="4"
                    class="w-full rounded-xl bg-gray-50 px-4 py-3 text-sm outline-none focus:ring-2 focus:ring-blue-500 dark:bg-gray-900 dark:text-gray-100"
                    :placeholder="t('adminSettings.pendingOverlayContentPlaceholder')"
                  ></textarea>
                </div>

                <div class="flex items-center justify-between gap-4 py-3">
                  <div class="text-xs font-medium text-gray-900 dark:text-gray-100">{{ t('adminSettings.fields.enableApiKeys') }}</div>
                  <input
                    v-model="form.ENABLE_API_KEYS"
                    type="checkbox"
                    class="h-4 w-4 rounded border-gray-300 text-blue-600 focus:ring-blue-500"
                  />
                </div>

                <div v-if="form.ENABLE_API_KEYS" class="flex items-center justify-between gap-4 py-3">
                  <div class="text-xs font-medium text-gray-900 dark:text-gray-100">{{ t('adminSettings.fields.apiKeyRestrictions') }}</div>
                  <input
                    v-model="form.ENABLE_API_KEYS_ENDPOINT_RESTRICTIONS"
                    type="checkbox"
                    class="h-4 w-4 rounded border-gray-300 text-blue-600 focus:ring-blue-500"
                  />
                </div>

                <div v-if="canEditApiRestrictions" class="py-3">
                  <div class="mb-2 text-xs font-medium text-gray-900 dark:text-gray-100">{{ t('adminSettings.fields.allowedEndpoints') }}</div>
                  <input
                    v-model="form.API_KEYS_ALLOWED_ENDPOINTS"
                    type="text"
                    class="w-full rounded-xl bg-gray-50 px-4 py-2.5 text-sm outline-none focus:ring-2 focus:ring-blue-500 dark:bg-gray-900 dark:text-gray-100"
                    placeholder="/api/v1/messages, /api/v1/channels"
                  />
                  <div class="mt-2 text-xs text-gray-500 dark:text-gray-400">
                    {{ t('adminSettings.allowedEndpointsHint') }}
                  </div>
                </div>

                <div class="py-3">
                  <div class="mb-2 text-xs font-medium text-gray-900 dark:text-gray-100">{{ t('adminSettings.fields.jwtExpiration') }}</div>
                  <input
                    v-model="form.JWT_EXPIRES_IN"
                    type="text"
                    class="w-full rounded-xl bg-gray-50 px-4 py-2.5 text-sm outline-none focus:ring-2 focus:ring-blue-500 dark:bg-gray-900 dark:text-gray-100"
                    :placeholder="t('adminSettings.jwtPlaceholder')"
                  />
                  <div class="mt-2 text-xs text-gray-500 dark:text-gray-400">
                    {{ t('adminSettings.jwtHint') }}
                  </div>
                  <div
                    v-if="showJwtWarning"
                    class="mt-3 rounded-xl bg-amber-100 px-3 py-2 text-xs text-amber-800 dark:bg-amber-950/40 dark:text-amber-300"
                  >
                    {{ t('adminSettings.jwtWarning') }}
                  </div>
                </div>
              </div>
            </section>

            <section>
              <div class="mb-2.5 text-base font-medium text-gray-900 dark:text-gray-100">{{ t('adminSettings.sections.features') }}</div>
              <hr class="border-gray-200 dark:border-gray-800" />

              <div class="divide-y divide-gray-200 dark:divide-gray-800">
                <div
                  v-for="item in featureRows"
                  :key="item.key"
                  class="flex items-center justify-between gap-4 py-3"
                >
                  <div class="text-xs font-medium text-gray-900 dark:text-gray-100">
                    {{ t(item.label) }}
                    <span v-if="item.note" class="ml-1 text-gray-400 dark:text-gray-500">({{ t(item.note) }})</span>
                  </div>
                  <input
                    v-model="form[item.key]"
                    type="checkbox"
                    class="h-4 w-4 rounded border-gray-300 text-blue-600 focus:ring-blue-500"
                  />
                </div>

                <div v-if="showFolderLimit" class="py-3">
                  <div class="mb-2 text-xs font-medium text-gray-900 dark:text-gray-100">{{ t('adminSettings.fields.folderMaxFileCount') }}</div>
                  <input
                    v-model="form.FOLDER_MAX_FILE_COUNT"
                    type="number"
                    min="0"
                    class="w-full rounded-xl bg-gray-50 px-4 py-2.5 text-sm outline-none focus:ring-2 focus:ring-blue-500 dark:bg-gray-900 dark:text-gray-100"
                    :placeholder="t('adminSettings.folderMaxFileCountPlaceholder')"
                  />
                </div>

                <div v-if="showAutomationLimits" class="grid gap-3 py-3 md:grid-cols-2">
                  <label class="block">
                    <div class="mb-2 text-xs font-medium text-gray-900 dark:text-gray-100">{{ t('adminSettings.fields.automationMaxCount') }}</div>
                    <input
                      v-model="form.AUTOMATION_MAX_COUNT"
                      type="number"
                      min="0"
                      class="w-full rounded-xl bg-gray-50 px-4 py-2.5 text-sm outline-none focus:ring-2 focus:ring-blue-500 dark:bg-gray-900 dark:text-gray-100"
                      :placeholder="t('adminSettings.automationMaxCountPlaceholder')"
                    />
                  </label>

                  <label class="block">
                    <div class="mb-2 text-xs font-medium text-gray-900 dark:text-gray-100">{{ t('adminSettings.fields.automationMinInterval') }}</div>
                    <input
                      v-model="form.AUTOMATION_MIN_INTERVAL"
                      type="number"
                      min="0"
                      class="w-full rounded-xl bg-gray-50 px-4 py-2.5 text-sm outline-none focus:ring-2 focus:ring-blue-500 dark:bg-gray-900 dark:text-gray-100"
                      :placeholder="t('adminSettings.automationMinIntervalPlaceholder')"
                    />
                  </label>
                </div>
              </div>
            </section>

            <section>
              <div class="mb-2.5 text-base font-medium text-gray-900 dark:text-gray-100">{{ t('adminSettings.sections.ui') }}</div>
              <hr class="border-gray-200 dark:border-gray-800" />

              <div class="space-y-4 pt-3">
                <div class="rounded-2xl border border-gray-200 bg-gray-50 px-4 py-4 dark:border-gray-800 dark:bg-gray-900/60">
                  <div class="mb-3 text-sm font-medium text-gray-900 dark:text-gray-100">上下文摘要压缩</div>
                  <label class="flex items-center justify-between gap-4 py-1">
                    <span class="text-xs font-medium text-gray-900 dark:text-gray-100">启用管理员压缩模型</span>
                    <input
                      v-model="form.ENABLE_CONTEXT_SUMMARY_COMPRESSION"
                      type="checkbox"
                      class="h-4 w-4 rounded border-gray-300 text-blue-600 focus:ring-blue-500"
                    />
                  </label>
                  <div class="mt-3">
                    <div class="mb-2 text-xs font-medium text-gray-900 dark:text-gray-100">最大上下文窗口（tokens）</div>
                    <input
                      v-model="form.DEFAULT_CONTEXT_WINDOW_TOKENS"
                      type="number"
                      min="1000"
                      step="1000"
                      class="w-full rounded-xl bg-white px-4 py-2.5 text-sm outline-none focus:ring-2 focus:ring-blue-500 dark:bg-gray-950 dark:text-gray-100"
                      placeholder="例如：100000"
                    />
                    <div class="mt-2 text-xs text-gray-500 dark:text-gray-400">
                      当前模型没有单独配置 context_window 时，聊天上下文预算会使用这里的最大上下文窗口；新增模型也会默认写入这个值。
                    </div>
                  </div>

                  <div v-if="form.ENABLE_CONTEXT_SUMMARY_COMPRESSION" class="mt-3">
                    <div class="mb-2 text-xs font-medium text-gray-900 dark:text-gray-100">摘要触发阈值（tokens）</div>
                    <input
                      v-model="form.CONTEXT_SUMMARY_THRESHOLD_TOKENS"
                      type="number"
                      min="1000"
                      step="500"
                      class="w-full rounded-xl bg-white px-4 py-2.5 text-sm outline-none focus:ring-2 focus:ring-blue-500 dark:bg-gray-950 dark:text-gray-100"
                      placeholder="例如：8000"
                    />
                    <div class="mt-2 text-xs text-gray-500 dark:text-gray-400">
                      当会话上下文预算达到这里设定的 token 阈值附近时，后端会开始对较早历史做摘要压缩。
                    </div>

                    <div class="mb-2 text-xs font-medium text-gray-900 dark:text-gray-100">压缩模型 ID</div>
                    <input
                      v-model="form.CONTEXT_SUMMARY_MODEL"
                      type="text"
                      class="w-full rounded-xl bg-white px-4 py-2.5 text-sm outline-none focus:ring-2 focus:ring-blue-500 dark:bg-gray-950 dark:text-gray-100"
                      placeholder="例如：gpt-4o-mini"
                    />
                    <div class="mt-2 text-xs text-gray-500 dark:text-gray-400">
                      当聊天上下文超预算时，后端会优先调用这里指定的模型做摘要压缩，并将摘要持久化到会话快照。
                    </div>
                  </div>
                </div>

                <div>
                  <div class="mb-2 text-xs font-medium text-gray-900 dark:text-gray-100">{{ t('adminSettings.fields.responseWatermark') }}</div>
                  <textarea
                    v-model="form.RESPONSE_WATERMARK"
                    rows="4"
                    class="w-full rounded-xl bg-gray-50 px-4 py-3 text-sm outline-none focus:ring-2 focus:ring-blue-500 dark:bg-gray-900 dark:text-gray-100"
                    :placeholder="t('adminSettings.responseWatermarkPlaceholder')"
                  ></textarea>
                </div>

                <div>
                  <div class="mb-2 text-xs font-medium text-gray-900 dark:text-gray-100">模型调用通道</div>
                  <div class="rounded-2xl border border-gray-200 bg-gray-50 p-4 dark:border-gray-800 dark:bg-gray-900/60">
                    <div class="grid gap-4 md:grid-cols-2">
                      <div class="block">
                        <div class="mb-2 text-xs font-medium text-gray-900 dark:text-gray-100">当前通道</div>
                        <div class="rounded-xl bg-white px-4 py-2.5 text-sm font-medium text-gray-900 dark:bg-gray-950 dark:text-gray-100">
                          FastAPI Python
                        </div>
                        <div class="mt-2 text-xs text-gray-500 dark:text-gray-400">
                          Java 后端只转发业务上下文；模型请求、MCP 工具调用和 agent loop 均由 Python 网关负责。
                        </div>
                      </div>

                      <label class="flex items-end">
                        <span class="flex w-full items-center gap-2 rounded-xl bg-white px-4 py-3 text-sm text-gray-700 dark:bg-gray-950 dark:text-gray-200">
                          <input v-model="form.PYTHON_AI_GATEWAY_MCP_AGENT_ENABLED" type="checkbox" class="h-4 w-4" />
                          Python 网关启用 MCP Agent
                        </span>
                      </label>

                      <label class="block md:col-span-2">
                        <div class="mb-2 text-xs font-medium text-gray-900 dark:text-gray-100">FastAPI 网关地址</div>
                        <input
                          v-model="form.PYTHON_AI_GATEWAY_BASE_URL"
                          type="text"
                          class="w-full rounded-xl bg-white px-4 py-2.5 text-sm outline-none focus:ring-2 focus:ring-blue-500 dark:bg-gray-950 dark:text-gray-100"
                          placeholder="http://localhost:8001"
                        />
                      </label>

                      <label class="block md:col-span-2">
                        <div class="mb-2 text-xs font-medium text-gray-900 dark:text-gray-100">内部服务 Token</div>
                        <input
                          v-model="form.PYTHON_AI_GATEWAY_API_KEY"
                          type="password"
                          class="w-full rounded-xl bg-white px-4 py-2.5 text-sm outline-none focus:ring-2 focus:ring-blue-500 dark:bg-gray-950 dark:text-gray-100"
                          placeholder="与 AI_GATEWAY_INTERNAL_TOKEN 保持一致；为空则不发送"
                        />
                      </label>

                      <label class="block">
                        <div class="mb-2 text-xs font-medium text-gray-900 dark:text-gray-100">连接超时（ms）</div>
                        <input
                          v-model="form.PYTHON_AI_GATEWAY_CONNECT_TIMEOUT_MS"
                          type="number"
                          min="1000"
                          step="500"
                          class="w-full rounded-xl bg-white px-4 py-2.5 text-sm outline-none focus:ring-2 focus:ring-blue-500 dark:bg-gray-950 dark:text-gray-100"
                        />
                      </label>

                      <label class="block">
                        <div class="mb-2 text-xs font-medium text-gray-900 dark:text-gray-100">读取超时（ms）</div>
                        <input
                          v-model="form.PYTHON_AI_GATEWAY_READ_TIMEOUT_MS"
                          type="number"
                          min="1000"
                          step="1000"
                          class="w-full rounded-xl bg-white px-4 py-2.5 text-sm outline-none focus:ring-2 focus:ring-blue-500 dark:bg-gray-950 dark:text-gray-100"
                        />
                      </label>
                    </div>
                  </div>
                </div>

                <div>
                  <div class="mb-2 text-xs font-medium text-gray-900 dark:text-gray-100">{{ t('adminSettings.fields.webuiUrl') }}</div>
                  <input
                    v-model="form.WEBUI_URL"
                    type="text"
                    class="w-full rounded-xl bg-gray-50 px-4 py-2.5 text-sm outline-none focus:ring-2 focus:ring-blue-500 dark:bg-gray-900 dark:text-gray-100"
                    placeholder="http://localhost:3000"
                  />
                  <div class="mt-2 text-xs text-gray-500 dark:text-gray-400">
                    {{ t('adminSettings.webuiUrlHint') }}
                  </div>
                </div>

                <section class="rounded-3xl border border-blue-100 bg-blue-50/60 p-4 dark:border-blue-900/50 dark:bg-blue-950/20">
                  <div class="flex flex-col gap-3 sm:flex-row sm:items-start sm:justify-between">
                    <div>
                      <div class="text-sm font-semibold text-gray-900 dark:text-gray-100">对象存储</div>
                      <p class="mt-1 text-xs leading-5 text-gray-500 dark:text-gray-400">
                        用于把上传图片同步到 S3 兼容对象存储，给上游模型和 MCP 工具提供可访问图片 URL。
                      </p>
                    </div>
                    <label class="inline-flex shrink-0 items-center gap-2 rounded-full bg-white px-3 py-2 text-xs font-medium text-gray-700 shadow-sm dark:bg-gray-900 dark:text-gray-200">
                      <input v-model="form.OBJECT_STORAGE_ENABLED" type="checkbox" class="h-4 w-4" />
                      启用对象存储
                    </label>
                  </div>

                  <div v-if="form.OBJECT_STORAGE_ENABLED" class="mt-4 grid gap-4 md:grid-cols-2">
                    <label class="block md:col-span-2">
                      <div class="mb-2 text-xs font-medium text-gray-900 dark:text-gray-100">Endpoint</div>
                      <input
                        v-model="form.OBJECT_STORAGE_ENDPOINT"
                        type="text"
                        class="w-full rounded-xl bg-white px-4 py-2.5 text-sm outline-none focus:ring-2 focus:ring-blue-500 dark:bg-gray-900 dark:text-gray-100"
                        placeholder="https://s3.example.com"
                      />
                    </label>

                    <label class="block">
                      <div class="mb-2 text-xs font-medium text-gray-900 dark:text-gray-100">Region</div>
                      <input
                        v-model="form.OBJECT_STORAGE_REGION"
                        type="text"
                        class="w-full rounded-xl bg-white px-4 py-2.5 text-sm outline-none focus:ring-2 focus:ring-blue-500 dark:bg-gray-900 dark:text-gray-100"
                        placeholder="auto / us-east-1 / cn-hangzhou"
                      />
                    </label>

                    <label class="block">
                      <div class="mb-2 text-xs font-medium text-gray-900 dark:text-gray-100">Bucket</div>
                      <input
                        v-model="form.OBJECT_STORAGE_BUCKET"
                        type="text"
                        class="w-full rounded-xl bg-white px-4 py-2.5 text-sm outline-none focus:ring-2 focus:ring-blue-500 dark:bg-gray-900 dark:text-gray-100"
                        placeholder="my-open-gpt"
                      />
                    </label>

                    <label class="block">
                      <div class="mb-2 text-xs font-medium text-gray-900 dark:text-gray-100">Access Key</div>
                      <input
                        v-model="form.OBJECT_STORAGE_ACCESS_KEY"
                        type="text"
                        class="w-full rounded-xl bg-white px-4 py-2.5 text-sm outline-none focus:ring-2 focus:ring-blue-500 dark:bg-gray-900 dark:text-gray-100"
                        placeholder="AKIA..."
                      />
                    </label>

                    <label class="block">
                      <div class="mb-2 text-xs font-medium text-gray-900 dark:text-gray-100">Secret Key</div>
                      <input
                        v-model="form.OBJECT_STORAGE_SECRET_KEY"
                        type="password"
                        class="w-full rounded-xl bg-white px-4 py-2.5 text-sm outline-none focus:ring-2 focus:ring-blue-500 dark:bg-gray-900 dark:text-gray-100"
                        placeholder="secret"
                      />
                    </label>

                    <label class="block">
                      <div class="mb-2 text-xs font-medium text-gray-900 dark:text-gray-100">Path Prefix</div>
                      <input
                        v-model="form.OBJECT_STORAGE_PATH_PREFIX"
                        type="text"
                        class="w-full rounded-xl bg-white px-4 py-2.5 text-sm outline-none focus:ring-2 focus:ring-blue-500 dark:bg-gray-900 dark:text-gray-100"
                        placeholder="uploads"
                      />
                    </label>

                    <label class="block">
                      <div class="mb-2 text-xs font-medium text-gray-900 dark:text-gray-100">Public Base URL</div>
                      <input
                        v-model="form.OBJECT_STORAGE_PUBLIC_BASE_URL"
                        type="text"
                        class="w-full rounded-xl bg-white px-4 py-2.5 text-sm outline-none focus:ring-2 focus:ring-blue-500 dark:bg-gray-900 dark:text-gray-100"
                        placeholder="https://cdn.example.com/uploads-bucket"
                      />
                    </label>

                    <label class="flex items-center gap-2 rounded-xl bg-white px-4 py-3 text-sm text-gray-700 dark:bg-gray-900 dark:text-gray-200 md:col-span-2">
                      <input v-model="form.OBJECT_STORAGE_FORCE_PATH_STYLE" type="checkbox" class="h-4 w-4" />
                      使用 Path Style 地址，适合 MinIO、R2 和大多数 S3 兼容服务
                    </label>

                    <p class="text-xs leading-5 text-gray-500 dark:text-gray-400 md:col-span-2">
                      保存后新上传文件会同步到对象存储。Bucket 或 Public Base URL 必须能被 MCP 服务访问，否则上游仍然无法读取图片。Bucket 含点号或使用腾讯云 COS 加速域名时，建议开启 Path Style，避免 HTTPS 证书域名不匹配。
                    </p>
                  </div>
                </section>

                <div>
                  <div class="mb-2 text-xs font-medium text-gray-900 dark:text-gray-100">{{ t('adminSettings.fields.webhookUrl') }}</div>
                  <input
                    v-model="webhookUrl"
                    type="text"
                    class="w-full rounded-xl bg-gray-50 px-4 py-2.5 text-sm outline-none focus:ring-2 focus:ring-blue-500 dark:bg-gray-900 dark:text-gray-100"
                    placeholder="https://example.com/webhook"
                  />
                </div>
              </div>
            </section>
          </div>

          <div class="mt-6 flex justify-end pt-3">
            <button
              type="submit"
              class="rounded-full bg-black px-4 py-2 text-sm font-medium text-white transition hover:bg-gray-900 disabled:cursor-not-allowed disabled:opacity-60 dark:bg-white dark:text-black dark:hover:bg-gray-100"
              :disabled="isSaving"
            >
              {{ isSaving ? t('common.saving') : t('common.save') }}
            </button>
          </div>
        </form>

        <form
          v-else-if="selectedTab === 'email'"
          class="flex h-full flex-col text-sm"
          @submit.prevent="saveSettings"
        >
          <div class="min-h-0 flex-1 space-y-6 overflow-y-auto pr-1">
            <section class="overflow-hidden rounded-[2rem] border border-blue-100 bg-gradient-to-br from-blue-50 via-white to-sky-50 p-5 dark:border-blue-950/70 dark:from-blue-950/20 dark:via-gray-950 dark:to-sky-950/20">
              <div class="flex flex-col gap-4 sm:flex-row sm:items-start sm:justify-between">
                <div>
                  <div class="inline-flex rounded-full bg-blue-100 px-3 py-1 text-[11px] font-semibold uppercase tracking-[0.16em] text-blue-700 dark:bg-blue-950/70 dark:text-blue-200">
                    Registration Email
                  </div>
                  <h2 class="mt-4 text-2xl font-semibold tracking-tight text-gray-950 dark:text-gray-50">
                    邮箱验证码注册
                  </h2>
                  <p class="mt-2 max-w-2xl text-sm leading-6 text-gray-600 dark:text-gray-300">
                    开启后，新用户注册时必须先接收并填写邮箱验证码。这里配置的是 {{ brandingStore.appName }} 后端发送验证码邮件使用的 SMTP 发件服务。
                  </p>
                </div>

                <label class="flex shrink-0 items-center gap-3 rounded-2xl border border-blue-100 bg-white px-4 py-3 text-sm font-medium text-gray-900 shadow-sm dark:border-blue-950/70 dark:bg-gray-950 dark:text-gray-100">
                  <input
                    v-model="form.EMAIL_VERIFICATION_ENABLED"
                    type="checkbox"
                    class="h-4 w-4 rounded border-gray-300 text-blue-600 focus:ring-blue-500"
                  />
                  启用邮箱验证码
                </label>
              </div>
            </section>

            <section class="grid gap-4 xl:grid-cols-[1fr_0.82fr]">
              <div class="space-y-4 rounded-3xl border border-gray-200 bg-white p-5 dark:border-gray-800 dark:bg-gray-950">
                <div>
                  <div class="text-base font-medium text-gray-900 dark:text-gray-100">SMTP 发件配置</div>
                  <p class="mt-1 text-xs leading-5 text-gray-500 dark:text-gray-400">
                    常见配置：465 通常开启 SSL 直连；587 通常关闭 SSL 并开启 STARTTLS。密码一般填写邮箱服务商生成的 SMTP 授权码。
                  </p>
                </div>

                <div class="grid gap-4 md:grid-cols-2">
                  <label class="block md:col-span-2">
                    <div class="mb-2 text-xs font-medium text-gray-900 dark:text-gray-100">SMTP Host</div>
                    <input
                      v-model="form.SMTP_HOST"
                      type="text"
                      class="w-full rounded-xl border border-gray-200 bg-gray-50 px-4 py-2.5 text-sm outline-none transition placeholder:text-gray-400 hover:border-gray-300 focus:border-blue-500 focus:bg-white focus:ring-2 focus:ring-blue-500/15 dark:border-gray-800 dark:bg-gray-900 dark:text-gray-100 dark:focus:bg-gray-950"
                      placeholder="smtp.example.com"
                    />
                  </label>

                  <label class="block">
                    <div class="mb-2 text-xs font-medium text-gray-900 dark:text-gray-100">SMTP Port</div>
                    <input
                      v-model="form.SMTP_PORT"
                      type="number"
                      min="1"
                      class="w-full rounded-xl border border-gray-200 bg-gray-50 px-4 py-2.5 text-sm outline-none transition placeholder:text-gray-400 hover:border-gray-300 focus:border-blue-500 focus:bg-white focus:ring-2 focus:ring-blue-500/15 dark:border-gray-800 dark:bg-gray-900 dark:text-gray-100 dark:focus:bg-gray-950"
                      placeholder="587"
                    />
                  </label>

                  <label class="block">
                    <div class="mb-2 text-xs font-medium text-gray-900 dark:text-gray-100">验证码有效期（秒）</div>
                    <input
                      v-model="form.EMAIL_VERIFICATION_EXPIRE_SECONDS"
                      type="number"
                      min="60"
                      class="w-full rounded-xl border border-gray-200 bg-gray-50 px-4 py-2.5 text-sm outline-none transition placeholder:text-gray-400 hover:border-gray-300 focus:border-blue-500 focus:bg-white focus:ring-2 focus:ring-blue-500/15 dark:border-gray-800 dark:bg-gray-900 dark:text-gray-100 dark:focus:bg-gray-950"
                      placeholder="300"
                    />
                  </label>

                  <label class="block">
                    <div class="mb-2 text-xs font-medium text-gray-900 dark:text-gray-100">SMTP Username</div>
                    <input
                      v-model="form.SMTP_USERNAME"
                      type="text"
                      class="w-full rounded-xl border border-gray-200 bg-gray-50 px-4 py-2.5 text-sm outline-none transition placeholder:text-gray-400 hover:border-gray-300 focus:border-blue-500 focus:bg-white focus:ring-2 focus:ring-blue-500/15 dark:border-gray-800 dark:bg-gray-900 dark:text-gray-100 dark:focus:bg-gray-950"
                      placeholder="通常为邮箱地址"
                    />
                  </label>

                  <label class="block">
                    <div class="mb-2 text-xs font-medium text-gray-900 dark:text-gray-100">SMTP Password / 授权码</div>
                    <input
                      v-model="form.SMTP_PASSWORD"
                      type="password"
                      class="w-full rounded-xl border border-gray-200 bg-gray-50 px-4 py-2.5 text-sm outline-none transition placeholder:text-gray-400 hover:border-gray-300 focus:border-blue-500 focus:bg-white focus:ring-2 focus:ring-blue-500/15 dark:border-gray-800 dark:bg-gray-900 dark:text-gray-100 dark:focus:bg-gray-950"
                      placeholder="邮箱 SMTP 授权码"
                    />
                  </label>

                  <label class="block">
                    <div class="mb-2 text-xs font-medium text-gray-900 dark:text-gray-100">发件邮箱</div>
                    <input
                      v-model="form.SMTP_FROM_ADDRESS"
                      type="email"
                      class="w-full rounded-xl border border-gray-200 bg-gray-50 px-4 py-2.5 text-sm outline-none transition placeholder:text-gray-400 hover:border-gray-300 focus:border-blue-500 focus:bg-white focus:ring-2 focus:ring-blue-500/15 dark:border-gray-800 dark:bg-gray-900 dark:text-gray-100 dark:focus:bg-gray-950"
                      placeholder="no-reply@example.com"
                    />
                  </label>

                  <label class="block">
                    <div class="mb-2 text-xs font-medium text-gray-900 dark:text-gray-100">发件名称</div>
                    <input
                      v-model="form.SMTP_FROM_NAME"
                      type="text"
                      class="w-full rounded-xl border border-gray-200 bg-gray-50 px-4 py-2.5 text-sm outline-none transition placeholder:text-gray-400 hover:border-gray-300 focus:border-blue-500 focus:bg-white focus:ring-2 focus:ring-blue-500/15 dark:border-gray-800 dark:bg-gray-900 dark:text-gray-100 dark:focus:bg-gray-950"
                      placeholder="QYU.AI"
                    />
                  </label>
                </div>
              </div>

              <div class="space-y-4">
                <section class="rounded-3xl border border-gray-200 bg-white p-5 dark:border-gray-800 dark:bg-gray-950">
                  <div class="text-base font-medium text-gray-900 dark:text-gray-100">安全连接</div>
                  <div class="mt-4 space-y-3">
                    <label class="flex items-center justify-between rounded-2xl bg-gray-50 px-4 py-3 text-sm text-gray-700 dark:bg-gray-900 dark:text-gray-200">
                      <span>SSL 直连</span>
                      <input
                        v-model="form.SMTP_SSL"
                        type="checkbox"
                        class="h-4 w-4 rounded border-gray-300 text-blue-600 focus:ring-blue-500"
                      />
                    </label>

                    <label class="flex items-center justify-between rounded-2xl bg-gray-50 px-4 py-3 text-sm text-gray-700 dark:bg-gray-900 dark:text-gray-200">
                      <span>STARTTLS</span>
                      <input
                        v-model="form.SMTP_STARTTLS"
                        type="checkbox"
                        class="h-4 w-4 rounded border-gray-300 text-blue-600 focus:ring-blue-500"
                      />
                    </label>
                  </div>
                </section>

                <section class="rounded-3xl border border-dashed border-blue-200 bg-blue-50/70 p-5 text-sm text-blue-900 dark:border-blue-900/70 dark:bg-blue-950/20 dark:text-blue-100">
                  <div class="font-medium">开启步骤</div>
                  <ol class="mt-3 list-decimal space-y-2 pl-4 text-xs leading-5">
                    <li>打开“启用邮箱验证码”。</li>
                    <li>填写 SMTP Host、端口、账号、授权码和发件邮箱。</li>
                    <li>根据端口选择 SSL 或 STARTTLS。</li>
                    <li>点击右下角保存，然后去注册弹窗点击“获取验证码”测试。</li>
                  </ol>
                </section>
              </div>
            </section>
          </div>

          <div class="mt-6 flex justify-end pt-3">
            <button
              type="submit"
              class="rounded-full bg-black px-4 py-2 text-sm font-medium text-white transition hover:bg-gray-900 disabled:cursor-not-allowed disabled:opacity-60 dark:bg-white dark:text-black dark:hover:bg-gray-100"
              :disabled="isSaving"
            >
              {{ isSaving ? t('common.saving') : t('common.save') }}
            </button>
          </div>
        </form>

        <form
          v-else-if="selectedTab === 'integrations'"
          class="flex h-full flex-col text-sm"
          @submit.prevent="saveSettings"
        >
          <div class="min-h-0 flex-1 space-y-6 overflow-y-auto pr-1">
            <section class="rounded-3xl border border-gray-200 bg-gray-50/80 p-5 dark:border-gray-800 dark:bg-gray-900/50">
              <div class="flex flex-col gap-3 sm:flex-row sm:items-start sm:justify-between">
                <div>
                  <div class="text-base font-medium text-gray-900 dark:text-gray-100">MCP 能力声明 AI</div>
                  <p class="mt-1 max-w-3xl text-xs leading-5 text-gray-500 dark:text-gray-400">
                    测试连接发现 MCP 工具后，后端会把工具名、描述和 input schema 交给这里配置的模型，由模型生成 capability、异步任务声明和 acceptsTaskIds。
                  </p>
                </div>
                <label class="inline-flex shrink-0 items-center gap-2 rounded-full bg-white px-3 py-2 text-xs font-medium text-gray-700 shadow-sm dark:bg-gray-950 dark:text-gray-200">
                  <input v-model="form.MCP_METADATA_AI_ENABLED" type="checkbox" class="h-4 w-4" />
                  启用
                </label>
              </div>

              <div class="mt-5 grid gap-4 md:grid-cols-2">
                <label class="block">
                  <div class="mb-2 text-xs font-medium text-gray-900 dark:text-gray-100">连接来源</div>
                  <select
                    v-model="form.MCP_METADATA_AI_MODE"
                    class="w-full rounded-xl bg-white px-4 py-2.5 text-sm outline-none focus:ring-2 focus:ring-blue-500 dark:bg-gray-950 dark:text-gray-100"
                  >
                    <option value="upstream">使用已有模型商</option>
                    <option value="custom">自定义 OpenAI Compatible</option>
                  </select>
                </label>

                <label v-if="form.MCP_METADATA_AI_MODE !== 'custom'" class="block">
                  <div class="mb-2 text-xs font-medium text-gray-900 dark:text-gray-100">模型商</div>
                  <AppSelect v-model="form.MCP_METADATA_AI_UPSTREAM_ID" :options="mcpMetadataAiUpstreamOptions" />
                </label>

                <template v-else>
                  <label class="block">
                    <div class="mb-2 text-xs font-medium text-gray-900 dark:text-gray-100">Base URL</div>
                    <input
                      v-model="form.MCP_METADATA_AI_BASE_URL"
                      type="text"
                      class="w-full rounded-xl bg-white px-4 py-2.5 text-sm outline-none focus:ring-2 focus:ring-blue-500 dark:bg-gray-950 dark:text-gray-100"
                      placeholder="https://api.example.com"
                    />
                  </label>
                  <label class="block">
                    <div class="mb-2 text-xs font-medium text-gray-900 dark:text-gray-100">API Key</div>
                    <input
                      v-model="form.MCP_METADATA_AI_API_KEY"
                      type="password"
                      class="w-full rounded-xl bg-white px-4 py-2.5 text-sm outline-none focus:ring-2 focus:ring-blue-500 dark:bg-gray-950 dark:text-gray-100"
                      placeholder="sk-..."
                    />
                  </label>
                </template>

                <label class="block">
                  <div class="mb-2 text-xs font-medium text-gray-900 dark:text-gray-100">模型 ID</div>
                  <AppSelect
                    v-if="mcpMetadataAiModelOptions.length"
                    v-model="form.MCP_METADATA_AI_MODEL"
                    :options="mcpMetadataAiModelOptions"
                  />
                  <input
                    v-else
                    v-model="form.MCP_METADATA_AI_MODEL"
                    type="text"
                    class="w-full rounded-xl bg-white px-4 py-2.5 text-sm outline-none focus:ring-2 focus:ring-blue-500 dark:bg-gray-950 dark:text-gray-100"
                    placeholder="gpt-4o-mini"
                  />
                </label>

                <div class="flex items-end">
                  <button
                    type="button"
                    class="rounded-full border border-gray-300 px-4 py-2 text-xs font-medium text-gray-700 hover:border-blue-500 hover:text-blue-600 disabled:opacity-60 dark:border-gray-700 dark:text-gray-200"
                    :disabled="isFetchingMcpMetadataAiModels"
                    @click="fetchMcpMetadataAiModels"
                  >
                    {{ isFetchingMcpMetadataAiModels ? '拉取中...' : '拉取模型' }}
                  </button>
                </div>

                <p v-if="mcpMetadataAiModelError" class="text-xs text-red-500 md:col-span-2">
                  {{ mcpMetadataAiModelError }}
                </p>
              </div>
            </section>
          </div>

          <div class="mt-6 flex justify-end pt-3">
            <button
              type="submit"
              class="rounded-full bg-black px-4 py-2 text-sm font-medium text-white transition hover:bg-gray-900 disabled:cursor-not-allowed disabled:opacity-60 dark:bg-white dark:text-black dark:hover:bg-gray-100"
              :disabled="isSaving"
            >
              {{ isSaving ? t('common.saving') : t('common.save') }}
            </button>
          </div>
        </form>

        <form
          v-else-if="selectedTab === 'web'"
          class="flex h-full flex-col text-sm"
          @submit.prevent="saveSettings"
        >
          <div class="min-h-0 flex-1 space-y-6 overflow-y-auto pr-1">
            <section class="rounded-3xl border border-gray-200 bg-gray-50/80 p-5 dark:border-gray-800 dark:bg-gray-900/50">
              <div class="flex flex-col gap-4 sm:flex-row sm:items-start sm:justify-between">
                <div>
                  <div class="text-base font-medium text-gray-900 dark:text-gray-100">{{ t('adminSettings.web.title') }}</div>
                  <p class="mt-1 max-w-3xl text-xs leading-5 text-gray-500 dark:text-gray-400">
                    {{ t('adminSettings.web.description') }}
                  </p>
                </div>
                <label class="inline-flex shrink-0 cursor-pointer items-center gap-2 rounded-full bg-white px-3 py-2 text-xs font-medium text-gray-700 shadow-sm dark:bg-gray-950 dark:text-gray-200">
                  <input v-model="form.WEB_SEARCH_ENABLED" type="checkbox" class="h-4 w-4" />
                  {{ form.WEB_SEARCH_ENABLED ? t('adminSettings.web.enabled') : t('adminSettings.web.disabled') }}
                </label>
              </div>
            </section>

            <section class="grid gap-4 xl:grid-cols-[1.05fr_0.95fr]">
              <div class="space-y-4 rounded-3xl border border-gray-200 bg-white p-5 dark:border-gray-800 dark:bg-gray-950">
                <div>
                  <div class="text-sm font-medium text-gray-900 dark:text-gray-100">{{ t('adminSettings.web.providerSection') }}</div>
                  <p class="mt-1 text-xs leading-5 text-gray-500 dark:text-gray-400">
                    {{ t('adminSettings.web.providerHint') }}
                  </p>
                </div>

                <div class="grid gap-4 md:grid-cols-2">
                  <label class="block">
                    <div class="mb-2 text-xs font-medium text-gray-900 dark:text-gray-100">{{ t('adminSettings.web.provider') }}</div>
                    <AppSelect v-model="form.WEB_SEARCH_PROVIDER" :options="webSearchProviderOptions" />
                  </label>

                  <label class="block">
                    <div class="mb-2 text-xs font-medium text-gray-900 dark:text-gray-100">{{ t('adminSettings.web.apiKey') }}</div>
                    <input
                      v-model="form.WEB_SEARCH_API_KEY"
                      type="password"
                      class="w-full rounded-xl border border-gray-200 bg-gray-50 px-4 py-2.5 text-sm outline-none transition placeholder:text-gray-400 hover:border-gray-300 focus:border-blue-500 focus:bg-white focus:ring-2 focus:ring-blue-500/15 dark:border-gray-800 dark:bg-gray-900 dark:text-gray-100 dark:focus:bg-gray-950"
                      placeholder="tvly-..., BSA..., sk-..."
                    />
                  </label>

                  <label class="block md:col-span-2">
                    <div class="mb-2 text-xs font-medium text-gray-900 dark:text-gray-100">{{ t('adminSettings.web.endpoint') }}</div>
                    <input
                      v-model="form.WEB_SEARCH_ENDPOINT"
                      type="url"
                      class="w-full rounded-xl border border-gray-200 bg-gray-50 px-4 py-2.5 text-sm outline-none transition placeholder:text-gray-400 hover:border-gray-300 focus:border-blue-500 focus:bg-white focus:ring-2 focus:ring-blue-500/15 dark:border-gray-800 dark:bg-gray-900 dark:text-gray-100 dark:focus:bg-gray-950"
                      placeholder="https://api.tavily.com/search"
                    />
                    <p class="mt-2 text-xs leading-5 text-gray-500 dark:text-gray-400">
                      {{ t('adminSettings.web.endpointHint') }}
                    </p>
                  </label>
                </div>
              </div>

              <div class="space-y-4 rounded-3xl border border-gray-200 bg-white p-5 dark:border-gray-800 dark:bg-gray-950">
                <div>
                  <div class="text-sm font-medium text-gray-900 dark:text-gray-100">{{ t('adminSettings.web.runtimeSection') }}</div>
                  <p class="mt-1 text-xs leading-5 text-gray-500 dark:text-gray-400">
                    {{ t('adminSettings.web.runtimeHint') }}
                  </p>
                </div>

                <div class="grid gap-4 md:grid-cols-2">
                  <label class="block">
                    <div class="mb-2 text-xs font-medium text-gray-900 dark:text-gray-100">{{ t('adminSettings.web.maxResults') }}</div>
                    <input
                      v-model="form.WEB_SEARCH_MAX_RESULTS"
                      type="number"
                      min="1"
                      max="10"
                      class="w-full rounded-xl border border-gray-200 bg-gray-50 px-4 py-2.5 text-sm outline-none transition hover:border-gray-300 focus:border-blue-500 focus:bg-white focus:ring-2 focus:ring-blue-500/15 dark:border-gray-800 dark:bg-gray-900 dark:text-gray-100 dark:focus:bg-gray-950"
                    />
                  </label>

                  <label class="block">
                    <div class="mb-2 text-xs font-medium text-gray-900 dark:text-gray-100">{{ t('adminSettings.web.timeout') }}</div>
                    <input
                      v-model="form.WEB_SEARCH_TIMEOUT_SECONDS"
                      type="number"
                      min="3"
                      max="60"
                      class="w-full rounded-xl border border-gray-200 bg-gray-50 px-4 py-2.5 text-sm outline-none transition hover:border-gray-300 focus:border-blue-500 focus:bg-white focus:ring-2 focus:ring-blue-500/15 dark:border-gray-800 dark:bg-gray-900 dark:text-gray-100 dark:focus:bg-gray-950"
                    />
                  </label>

                  <label class="block">
                    <div class="mb-2 text-xs font-medium text-gray-900 dark:text-gray-100">{{ t('adminSettings.web.depth') }}</div>
                    <AppSelect v-model="form.WEB_SEARCH_DEPTH" :options="webSearchDepthOptions" />
                  </label>

                  <label class="flex min-h-[44px] cursor-pointer items-center gap-2 rounded-xl bg-gray-50 px-4 py-3 text-sm text-gray-700 dark:bg-gray-900 dark:text-gray-200">
                    <input v-model="form.WEB_SEARCH_INCLUDE_RAW_CONTENT" type="checkbox" class="h-4 w-4" />
                    {{ t('adminSettings.web.includeRawContent') }}
                  </label>
                </div>
              </div>
            </section>

            <section class="rounded-3xl border border-dashed border-blue-200 bg-blue-50/70 p-5 text-xs leading-5 text-blue-900 dark:border-blue-900/70 dark:bg-blue-950/20 dark:text-blue-100">
              {{ t('adminSettings.web.note') }}
            </section>
          </div>

          <div class="mt-6 flex justify-end pt-3">
            <button
              type="submit"
              class="rounded-full bg-black px-4 py-2 text-sm font-medium text-white transition hover:bg-gray-900 disabled:cursor-not-allowed disabled:opacity-60 dark:bg-white dark:text-black dark:hover:bg-gray-100"
              :disabled="isSaving"
            >
              {{ isSaving ? t('common.saving') : t('common.save') }}
            </button>
          </div>
        </form>

        <form
          v-else-if="selectedTab === 'documents'"
          class="flex h-full flex-col text-sm"
          @submit.prevent="saveRagSettings"
        >
          <div class="min-h-0 flex-1 space-y-6 overflow-y-auto pr-1">
            <section class="rounded-3xl border border-gray-200 bg-gray-50/80 p-5 dark:border-gray-800 dark:bg-gray-900/50">
              <div class="flex flex-col gap-3 sm:flex-row sm:items-start sm:justify-between">
                <div>
                  <div class="text-base font-medium text-gray-900 dark:text-gray-100">RAG 检索配置</div>
                  <div class="mt-1 text-xs text-gray-500 dark:text-gray-400">
                    这里配置知识库向量检索、Qdrant 连接和 Embedding 上游。保存后后端会直接使用这些配置。
                  </div>
                </div>
                <button
                  type="button"
                  class="rounded-full border border-gray-300 px-3 py-1.5 text-xs font-medium text-gray-700 hover:border-blue-500 hover:text-blue-600 dark:border-gray-700 dark:text-gray-200 dark:hover:border-blue-400 dark:hover:text-blue-300"
                  :disabled="isLoadingRag"
                  @click="loadRagSettings"
                >
                  {{ isLoadingRag ? '加载中...' : '刷新配置' }}
                </button>
              </div>
            </section>

            <section class="grid gap-4 xl:grid-cols-[1.15fr_0.85fr]">
              <div class="space-y-4 rounded-3xl border border-gray-200 bg-white p-5 dark:border-gray-800 dark:bg-gray-950">
                <div class="text-sm font-medium text-gray-900 dark:text-gray-100">检索参数</div>

                <div class="grid gap-4 md:grid-cols-2">
                  <label class="block">
                    <div class="mb-2 text-xs font-medium text-gray-900 dark:text-gray-100">Provider</div>
                    <AppSelect v-model="retrievalConfig.provider" :options="retrievalProviderOptions" />
                  </label>

                  <label class="block">
                    <div class="mb-2 text-xs font-medium text-gray-900 dark:text-gray-100">Top K</div>
                    <input
                      v-model="retrievalConfig.topK"
                      type="number"
                      min="1"
                      max="20"
                      class="w-full rounded-xl bg-gray-50 px-4 py-2.5 text-sm outline-none focus:ring-2 focus:ring-blue-500 dark:bg-gray-900 dark:text-gray-100"
                    />
                  </label>

                  <label class="block">
                    <div class="mb-2 text-xs font-medium text-gray-900 dark:text-gray-100">Candidate Pool</div>
                    <input
                      v-model="retrievalConfig.candidatePoolSize"
                      type="number"
                      min="4"
                      max="200"
                      class="w-full rounded-xl bg-gray-50 px-4 py-2.5 text-sm outline-none focus:ring-2 focus:ring-blue-500 dark:bg-gray-900 dark:text-gray-100"
                    />
                  </label>

                  <label class="block">
                    <div class="mb-2 text-xs font-medium text-gray-900 dark:text-gray-100">Score Threshold</div>
                    <input
                      v-model="retrievalConfig.scoreThreshold"
                      type="number"
                      min="0"
                      max="1"
                      step="0.01"
                      class="w-full rounded-xl bg-gray-50 px-4 py-2.5 text-sm outline-none focus:ring-2 focus:ring-blue-500 dark:bg-gray-900 dark:text-gray-100"
                    />
                  </label>

                  <label class="block">
                    <div class="mb-2 text-xs font-medium text-gray-900 dark:text-gray-100">Chunk Size</div>
                    <input
                      v-model="retrievalConfig.chunk.chunkSize"
                      type="number"
                      min="100"
                      step="10"
                      class="w-full rounded-xl bg-gray-50 px-4 py-2.5 text-sm outline-none focus:ring-2 focus:ring-blue-500 dark:bg-gray-900 dark:text-gray-100"
                    />
                  </label>

                  <label class="block md:col-span-2">
                    <div class="mb-2 text-xs font-medium text-gray-900 dark:text-gray-100">Chunk Overlap</div>
                    <input
                      v-model="retrievalConfig.chunk.chunkOverlap"
                      type="number"
                      min="0"
                      step="10"
                      class="w-full rounded-xl bg-gray-50 px-4 py-2.5 text-sm outline-none focus:ring-2 focus:ring-blue-500 dark:bg-gray-900 dark:text-gray-100"
                    />
                  </label>
                </div>

                <div class="rounded-2xl border border-dashed border-gray-200 bg-gray-50/70 p-4 text-xs text-gray-500 dark:border-gray-800 dark:bg-gray-900/50 dark:text-gray-400">
                  默认建议：`candidate pool = 30`、`top-k = 4`、`score threshold = 0`。先扩大召回池，再由 rerank 选择最终上下文。
                </div>
              </div>

              <div class="space-y-4 rounded-3xl border border-gray-200 bg-white p-5 dark:border-gray-800 dark:bg-gray-950">
                <div class="text-sm font-medium text-gray-900 dark:text-gray-100">Qdrant 连接</div>

                <label class="block">
                  <div class="mb-2 text-xs font-medium text-gray-900 dark:text-gray-100">Qdrant URL</div>
                  <input
                    v-model="retrievalConfig.qdrant.url"
                    type="text"
                    class="w-full rounded-xl bg-gray-50 px-4 py-2.5 text-sm outline-none focus:ring-2 focus:ring-blue-500 dark:bg-gray-900 dark:text-gray-100"
                    placeholder="http://127.0.0.1:6333"
                  />
                </label>

                <label class="block">
                  <div class="mb-2 text-xs font-medium text-gray-900 dark:text-gray-100">Qdrant API Key</div>
                  <input
                    v-model="retrievalConfig.qdrant.apiKey"
                    type="password"
                    class="w-full rounded-xl bg-gray-50 px-4 py-2.5 text-sm outline-none focus:ring-2 focus:ring-blue-500 dark:bg-gray-900 dark:text-gray-100"
                    placeholder="可留空"
                  />
                </label>

                <label class="block">
                  <div class="mb-2 text-xs font-medium text-gray-900 dark:text-gray-100">Collection Name</div>
                  <input
                    v-model="retrievalConfig.qdrant.collectionName"
                    type="text"
                    class="w-full rounded-xl bg-gray-50 px-4 py-2.5 text-sm outline-none focus:ring-2 focus:ring-blue-500 dark:bg-gray-900 dark:text-gray-100"
                    placeholder="rag_document_chunk"
                  />
                </label>
              </div>
            </section>

            <section class="grid gap-4 xl:grid-cols-[1fr_1fr]">
              <div class="space-y-4 rounded-3xl border border-gray-200 bg-white p-5 dark:border-gray-800 dark:bg-gray-950">
                <div class="flex items-center justify-between gap-3">
                  <div class="text-sm font-medium text-gray-900 dark:text-gray-100">Embedding 配置</div>
                  <label class="flex items-center gap-2 text-xs text-gray-600 dark:text-gray-300">
                    <input
                      v-model="embeddingConfig.enabled"
                      type="checkbox"
                      class="h-4 w-4 rounded border-gray-300 text-blue-600 focus:ring-blue-500"
                    />
                    启用 Embedding
                  </label>
                </div>

                <div class="grid gap-4 md:grid-cols-2">
                  <label class="block">
                    <div class="mb-2 text-xs font-medium text-gray-900 dark:text-gray-100">Embedding Engine</div>
                    <AppSelect v-model="embeddingConfig.embeddingEngine" :options="embeddingEngineOptions" />
                  </label>

                  <label class="block">
                    <div class="mb-2 text-xs font-medium text-gray-900 dark:text-gray-100">Embedding Model</div>
                    <input
                      v-model="embeddingConfig.embeddingModel"
                      type="text"
                      class="w-full rounded-xl bg-gray-50 px-4 py-2.5 text-sm outline-none focus:ring-2 focus:ring-blue-500 dark:bg-gray-900 dark:text-gray-100"
                      placeholder="text-embedding-3-small"
                    />
                  </label>
                </div>

                <label class="block">
                  <div class="mb-2 text-xs font-medium text-gray-900 dark:text-gray-100">Embedding 上游渠道</div>
                  <AppSelect v-model="selectedEmbeddingUpstreamId" :options="embeddingUpstreamOptions" />
                </label>

                <div class="rounded-2xl border border-gray-200 bg-gray-50/80 p-4 dark:border-gray-800 dark:bg-gray-900/60">
                  <div class="mb-3 text-xs font-medium text-gray-900 dark:text-gray-100">手工覆盖连接（可选）</div>
                  <div class="grid gap-3">
                    <label class="block">
                      <div class="mb-2 text-xs text-gray-500 dark:text-gray-400">Base URL</div>
                      <input
                        v-model="embeddingConfig.openaiConfig.baseUrl"
                        type="text"
                        class="w-full rounded-xl bg-white px-4 py-2.5 text-sm outline-none focus:ring-2 focus:ring-blue-500 dark:bg-gray-950 dark:text-gray-100"
                        placeholder="仅在你不想走上游管理时填写"
                      />
                    </label>

                    <label class="block">
                      <div class="mb-2 text-xs text-gray-500 dark:text-gray-400">API Key</div>
                      <input
                        v-model="embeddingConfig.openaiConfig.apiKey"
                        type="password"
                        class="w-full rounded-xl bg-white px-4 py-2.5 text-sm outline-none focus:ring-2 focus:ring-blue-500 dark:bg-gray-950 dark:text-gray-100"
                        placeholder="sk-..."
                      />
                    </label>
                  </div>
                </div>

                <div class="flex flex-wrap items-center gap-3">
                  <button
                    type="button"
                    class="rounded-full border border-gray-300 px-4 py-2 text-xs font-medium text-gray-700 transition hover:border-gray-400 dark:border-gray-700 dark:text-gray-200"
                    :disabled="isTestingEmbedding"
                    @click="testEmbeddingConnection"
                  >
                    {{ isTestingEmbedding ? '测试中...' : '测试 Embedding 连接' }}
                  </button>

                  <div v-if="embeddingTestResult" class="text-xs" :class="embeddingTestResult.success ? 'text-emerald-600 dark:text-emerald-400' : 'text-red-500 dark:text-red-400'">
                    {{ embeddingTestResult.success ? '连接正常' : '连接失败' }}
                  </div>
                </div>

                <div
                  v-if="embeddingTestResult"
                  class="rounded-2xl border p-4"
                  :class="embeddingTestResult.success
                    ? 'border-emerald-200 bg-emerald-50/70 dark:border-emerald-900/70 dark:bg-emerald-950/20'
                    : 'border-red-200 bg-red-50/70 dark:border-red-900/70 dark:bg-red-950/20'"
                >
                  <div class="flex flex-wrap items-center gap-2">
                    <div class="text-sm font-medium text-gray-900 dark:text-gray-100">
                      {{ embeddingTestResult.success ? 'Embedding 测试成功' : 'Embedding 测试失败' }}
                    </div>
                    <span
                      class="rounded-full px-2.5 py-1 text-[11px] font-medium"
                      :class="embeddingTestResult.success
                        ? 'bg-emerald-100 text-emerald-700 dark:bg-emerald-900/50 dark:text-emerald-300'
                        : 'bg-red-100 text-red-700 dark:bg-red-900/50 dark:text-red-300'"
                    >
                      {{ embeddingTestResult.sourceType || 'unknown' }}
                    </span>
                  </div>

                  <div class="mt-2 text-xs text-gray-600 dark:text-gray-300">
                    {{ embeddingTestResult.message }}
                  </div>

                  <div class="mt-4 grid gap-3 md:grid-cols-2">
                    <div class="rounded-2xl bg-white/70 px-4 py-3 dark:bg-gray-950/60">
                      <div class="text-[11px] uppercase tracking-[0.14em] text-gray-400 dark:text-gray-500">Resolved Base URL</div>
                      <div class="mt-1 break-all text-sm text-gray-900 dark:text-gray-100">{{ embeddingTestResult.resolvedBaseUrl || '-' }}</div>
                    </div>

                    <div class="rounded-2xl bg-white/70 px-4 py-3 dark:bg-gray-950/60">
                      <div class="text-[11px] uppercase tracking-[0.14em] text-gray-400 dark:text-gray-500">Model</div>
                      <div class="mt-1 text-sm text-gray-900 dark:text-gray-100">{{ embeddingTestResult.model || '-' }}</div>
                    </div>

                    <div class="rounded-2xl bg-white/70 px-4 py-3 dark:bg-gray-950/60">
                      <div class="text-[11px] uppercase tracking-[0.14em] text-gray-400 dark:text-gray-500">Upstream</div>
                      <div class="mt-1 text-sm text-gray-900 dark:text-gray-100">
                        {{ embeddingTestResult.upstreamName || embeddingTestResult.upstreamId || '-' }}
                      </div>
                    </div>

                    <div class="rounded-2xl bg-white/70 px-4 py-3 dark:bg-gray-950/60">
                      <div class="text-[11px] uppercase tracking-[0.14em] text-gray-400 dark:text-gray-500">Vector Dimension</div>
                      <div class="mt-1 text-sm text-gray-900 dark:text-gray-100">{{ embeddingTestResult.vectorDimension ?? '-' }}</div>
                    </div>
                  </div>
                </div>
              </div>

              <div class="space-y-4 rounded-3xl border border-gray-200 bg-white p-5 dark:border-gray-800 dark:bg-gray-950">
                <div class="text-sm font-medium text-gray-900 dark:text-gray-100">Rerank 配置</div>

                <div class="grid gap-4 md:grid-cols-2">
                  <label class="block">
                    <div class="mb-2 text-xs font-medium text-gray-900 dark:text-gray-100">Provider</div>
                    <AppSelect v-model="rerankingConfig.provider" :options="rerankingProviderOptions" />
                  </label>

                  <label class="block">
                    <div class="mb-2 text-xs font-medium text-gray-900 dark:text-gray-100">Reranking Model</div>
                    <input
                      v-model="rerankingConfig.rerankingModel"
                      type="text"
                      class="w-full rounded-xl bg-gray-50 px-4 py-2.5 text-sm outline-none focus:ring-2 focus:ring-blue-500 dark:bg-gray-900 dark:text-gray-100"
                      placeholder="bge-reranker-base"
                    />
                  </label>

                  <label class="block md:col-span-2">
                    <div class="mb-2 text-xs font-medium text-gray-900 dark:text-gray-100">Base URL</div>
                    <input
                      v-model="rerankingConfig.baseUrl"
                      type="text"
                      class="w-full rounded-xl bg-gray-50 px-4 py-2.5 text-sm outline-none focus:ring-2 focus:ring-blue-500 dark:bg-gray-900 dark:text-gray-100"
                      placeholder="http://127.0.0.1:9000"
                    />
                  </label>

                  <label class="block md:col-span-2">
                    <div class="mb-2 text-xs font-medium text-gray-900 dark:text-gray-100">API Key</div>
                    <input
                      v-model="rerankingConfig.apiKey"
                      type="password"
                      class="w-full rounded-xl bg-gray-50 px-4 py-2.5 text-sm outline-none focus:ring-2 focus:ring-blue-500 dark:bg-gray-900 dark:text-gray-100"
                      placeholder="可留空"
                    />
                  </label>
                </div>

                <div class="rounded-2xl border border-dashed border-gray-200 bg-gray-50/70 p-4 text-xs text-gray-500 dark:border-gray-800 dark:bg-gray-900/50 dark:text-gray-400">
                  外部 rerank 会请求 `Base URL + /rerank`，请求体包含 `model`、`query`、`documents`、`top_n`。Provider 保持 deterministic 时不调用外部模型。
                </div>

                <div class="grid gap-3 md:grid-cols-2">
                  <div class="rounded-2xl bg-gray-50 px-4 py-3 dark:bg-gray-900">
                    <div class="text-[11px] uppercase tracking-[0.14em] text-gray-400 dark:text-gray-500">Query K</div>
                    <div class="mt-1 text-sm font-medium text-gray-900 dark:text-gray-100">{{ querySettings?.k ?? '-' }}</div>
                  </div>

                  <div class="rounded-2xl bg-gray-50 px-4 py-3 dark:bg-gray-900">
                    <div class="text-[11px] uppercase tracking-[0.14em] text-gray-400 dark:text-gray-500">Query R</div>
                    <div class="mt-1 text-sm font-medium text-gray-900 dark:text-gray-100">{{ querySettings?.r ?? '-' }}</div>
                  </div>
                </div>
              </div>
            </section>
          </div>

          <div class="mt-6 flex justify-end gap-3 pt-3">
            <button
              type="button"
              class="rounded-full border border-gray-300 px-4 py-2 text-sm font-medium text-gray-700 transition hover:border-gray-400 dark:border-gray-700 dark:text-gray-200"
              :disabled="isLoadingRag || isSavingRag"
              @click="loadRagSettings"
            >
              重载配置
            </button>
            <button
              type="submit"
              class="rounded-full bg-black px-4 py-2 text-sm font-medium text-white transition hover:bg-gray-900 disabled:cursor-not-allowed disabled:opacity-60 dark:bg-white dark:text-black dark:hover:bg-gray-100"
              :disabled="isSavingRag"
            >
              {{ isSavingRag ? '保存中...' : '保存 RAG 配置' }}
            </button>
          </div>
        </form>

        <div v-else class="flex h-full flex-col justify-center rounded-2xl border border-dashed border-gray-300 bg-gray-50 p-8 text-center dark:border-gray-700 dark:bg-gray-900/40">
          <div class="text-lg font-medium text-gray-900 dark:text-gray-100">
            {{ t(selectedTabMeta.label) }}
          </div>
          <p class="mt-2 text-sm text-gray-500 dark:text-gray-400">
            {{ t('adminSettings.placeholderDescription') }}
          </p>
        </div>
        </section>
      </div>
    </div>
  </div>
</template>

<style scoped>
.admin-settings-tab {
  text-decoration: none;
}

.admin-settings-tab:link,
.admin-settings-tab:visited {
  color: inherit !important;
  text-decoration: none;
}

.admin-settings-tab > span {
  color: inherit;
}
</style>
