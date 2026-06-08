<script setup lang="ts">
import { mcpApi, type McpServerItem, type McpToolItem, type McpToolMetadata } from '@/api/mcp'
import AdminTopNav from '@/components/layout/AdminTopNav.vue'
import { useRedirectNavigation } from '@/composables/useRedirectNavigation'
import { useAuthStore } from '@/stores/auth'
import type { ApiError } from '@/types'
import { computed, onMounted, ref } from 'vue'
import { toast } from 'vue-sonner'

type ServerDraft = Partial<McpServerItem> & {
  headersText: string
  toolMetadataText: string
}

interface ToolSummary {
  name: string
  description: string
  capability?: string
  requires?: string[]
  acceptsTaskIds?: boolean
  autoInvoke?: boolean
  source: 'discovered' | 'metadata'
}

const authStore = useAuthStore()
const { router } = useRedirectNavigation('/')

const servers = ref<McpServerItem[]>([])
const tools = ref<McpToolItem[]>([])
const selectedServerId = ref('')
const searchText = ref('')
const isLoading = ref(true)
const isSaving = ref(false)
const isRefreshingTools = ref(false)
const connectingServerId = ref('')
const togglingServerId = ref('')
const deletingServerId = ref('')
const draft = ref<ServerDraft>(createDraft())

const filteredServers = computed(() => {
  const keyword = searchText.value.trim().toLowerCase()
  if (!keyword) {
    return servers.value
  }

  return servers.value.filter((server) => [
    server.name,
    server.baseUrl,
    server.lastStatus,
    ...capabilityTags(server),
  ].join(' ').toLowerCase().includes(keyword))
})

const selectedServer = computed(() => servers.value.find((server) => server.id === selectedServerId.value) ?? null)
const selectedServerTools = computed(() => tools.value.filter((tool) => tool.serverId === selectedServerId.value))
const selectedToolSummaries = computed<ToolSummary[]>(() => {
  if (selectedServerTools.value.length) {
    return selectedServerTools.value.map((tool) => ({
      name: tool.name,
      description: tool.description || '',
      capability: tool.capability,
      requires: tool.requires,
      acceptsTaskIds: tool.acceptsTaskIds,
      autoInvoke: tool.autoInvoke,
      source: 'discovered',
    }))
  }

  return (selectedServer.value?.toolMetadata ?? []).map((metadata) => ({
    name: metadata.name,
    description: typeof metadata.metadata?.description === 'string' ? metadata.metadata.description : '',
    capability: metadata.capability,
    requires: metadata.requires,
    acceptsTaskIds: metadata.acceptsTaskIds,
    autoInvoke: metadata.autoInvoke,
    source: 'metadata',
  }))
})
const enabledCount = computed(() => servers.value.filter((server) => server.enabled !== false).length)
const connectedCount = computed(() => servers.value.filter((server) => server.lastStatus === 'connected' || server.lastStatus === 'ok').length)
const capabilityCount = computed(() => {
  const values = new Set<string>()
  for (const server of servers.value) {
    for (const tag of capabilityTags(server)) {
      values.add(tag)
    }
  }
  return values.size
})

const statCards = computed(() => [
  { label: '系统 MCP', value: padStat(servers.value.length), tone: 'slate' },
  { label: '已启用', value: padStat(enabledCount.value), tone: 'emerald' },
  { label: '连接正常', value: padStat(connectedCount.value), tone: 'cyan' },
  { label: '能力声明', value: padStat(capabilityCount.value), tone: 'violet' },
])

function createDraft(server?: McpServerItem): ServerDraft {
  return {
    id: server?.id ?? '',
    name: server?.name ?? '',
    baseUrl: server?.baseUrl ?? '',
    transport: server?.transport ?? 'streamable_http',
    enabled: server?.enabled ?? true,
    authType: server?.authType ?? 'none',
    bearerToken: server?.bearerToken ?? '',
    timeoutSeconds: server?.timeoutSeconds ?? 30,
    headers: server?.headers ?? {},
    headersText: JSON.stringify(server?.headers ?? {}, null, 2),
    toolMetadataText: JSON.stringify(server?.toolMetadata ?? [], null, 2),
  }
}

function getErrorMessage(error: unknown) {
  if (typeof error === 'object' && error !== null && 'detail' in error) {
    const detail = (error as ApiError).detail
    return Array.isArray(detail) ? detail.map((item) => item.msg).join('，') : detail
  }

  return error instanceof Error ? error.message : '操作失败'
}

function parseJsonObject(text: string, label: string) {
  try {
    const value = JSON.parse(text || '{}')
    if (!value || typeof value !== 'object' || Array.isArray(value)) {
      throw new Error(`${label} 必须是 JSON 对象`)
    }
    return value as Record<string, unknown>
  } catch (error) {
    throw new Error(error instanceof Error ? error.message : `${label} 不是合法 JSON`)
  }
}

function parseJsonArray(text: string, label: string) {
  try {
    const value = JSON.parse(text || '[]')
    if (!Array.isArray(value)) {
      throw new Error(`${label} 必须是 JSON 数组`)
    }
    return value
  } catch (error) {
    throw new Error(error instanceof Error ? error.message : `${label} 不是合法 JSON`)
  }
}

function parseToolMetadata(text: string): McpToolMetadata[] {
  return parseJsonArray(text, '工具能力元数据')
    .map((item) => {
      if (!item || typeof item !== 'object' || Array.isArray(item)) {
        return null
      }

      const raw = item as McpToolMetadata
      const name = typeof raw.name === 'string' ? raw.name.trim() : ''
      if (!name) {
        return null
      }

      return {
        name,
        capability: typeof raw.capability === 'string' ? raw.capability.trim() || undefined : undefined,
        requires: Array.isArray(raw.requires)
          ? raw.requires.filter((value): value is string => typeof value === 'string' && value.trim()).map((value) => value.trim())
          : [],
        task: raw.task && typeof raw.task === 'object' && !Array.isArray(raw.task) ? raw.task : undefined,
        acceptsTaskIds: raw.acceptsTaskIds ?? false,
        autoInvoke: raw.autoInvoke ?? true,
        metadata: raw.metadata && typeof raw.metadata === 'object' && !Array.isArray(raw.metadata) ? raw.metadata : undefined,
      } satisfies McpToolMetadata
    })
    .filter((item): item is McpToolMetadata => item !== null)
}

function inferToolCapability(tool: McpToolItem) {
  const name = String(tool.name ?? '').toLowerCase()
  const description = String(tool.description ?? '').toLowerCase()
  const schemaText = JSON.stringify(tool.inputSchema ?? {}).toLowerCase()
  const text = [
    name,
    description,
    schemaText,
  ].join(' ').toLowerCase()
  const compact = text.replace(/[^a-z0-9\u4e00-\u9fa5]+/g, '')
  const hasTaskIdInput = ['task_id', 'taskid', 'task_ids', 'taskids', 'job_id', 'jobid', '"id"'].some((key) => schemaText.includes(key))
  const looksSubmit = compact.includes('submittask') || compact.includes('submit')
  const looksQuery = !looksSubmit && (
    compact.includes('fetchresult')
    || compact.includes('taskstatus')
    || compact.includes('querystatus')
    || compact.includes('querytask')
    || compact.includes('gettask')
    || compact.includes('polltask')
    || hasTaskIdInput
  )
  const looksVideo = compact.includes('video') || compact.includes('imagetovideo') || compact.includes('texttovideo') || compact.includes('img2video') || compact.includes('txt2video')
  const looksAudio = compact.includes('audio') || compact.includes('voice') || compact.includes('tts') || compact.includes('speech')
  const looksImageSubmit = compact.includes('imagegeneration')
    || compact.includes('generateimage')
    || compact.includes('texttoimage')
    || compact.includes('txt2img')
    || compact.includes('t2i')
    || compact.includes('textimageinterleavegeneration')

  if (compact.includes('urltobase64')) {
    return 'internal.url_to_base64'
  }
  if (
    looksSubmit
    && looksVideo
  ) {
    return 'video.generation.submit'
  }
  if (
    looksQuery
    && looksVideo
  ) {
    return 'video.generation.query'
  }
  if (
    looksSubmit
    && looksAudio
  ) {
    return 'audio.generation.submit'
  }
  if (
    looksQuery
    && looksAudio
  ) {
    return 'audio.generation.query'
  }
  if (looksImageSubmit) {
    return 'image.generation.submit'
  }
  if (
    compact.includes('editimage')
    || compact.includes('imageedit')
    || compact.includes('inpaint')
    || text.includes('编辑图片')
    || text.includes('图像编辑')
    || text.includes('改图')
  ) {
    return 'image.edit.submit'
  }
  if (
    (compact.includes('task') || compact.includes('status') || text.includes('任务') || text.includes('状态'))
    && (compact.includes('video') || compact.includes('wan26') || text.includes('视频'))
  ) {
    return 'video.generation.query'
  }
  if (
    compact.includes('imagetovideo')
    || compact.includes('image2video')
    || compact.includes('img2video')
    || compact.includes('texttovideo')
    || compact.includes('txt2video')
    || compact.includes('generatevideo')
    || compact.includes('videosubmit')
    || text.includes('视频生成')
    || text.includes('图生视频')
  ) {
    return 'video.generation.submit'
  }
  if (
    (compact.includes('task') || compact.includes('status') || text.includes('任务') || text.includes('状态'))
    && (compact.includes('audio') || compact.includes('voice') || compact.includes('tts') || text.includes('音频') || text.includes('语音'))
  ) {
    return 'audio.generation.query'
  }
  if (
    compact.includes('generateaudio')
    || compact.includes('audiogenerate')
    || compact.includes('texttoaudio')
    || compact.includes('texttospeech')
    || compact.includes('tts')
    || compact.includes('voicegenerate')
    || text.includes('音频生成')
    || text.includes('语音生成')
  ) {
    return 'audio.generation.submit'
  }
  if (
    (compact.includes('task') || compact.includes('status') || text.includes('任务') || text.includes('状态'))
    && (compact.includes('image') || text.includes('图片') || text.includes('图像'))
  ) {
    return 'image.generation.query'
  }
  if (
    compact.includes('generateimage')
    || compact.includes('texttoimage')
    || compact.includes('txt2img')
    || text.includes('文生图')
    || text.includes('生成图片')
    || text.includes('图像生成')
  ) {
    return 'image.generation.submit'
  }
  if (compact.includes('weather') || text.includes('天气')) {
    return text.includes('搜索') || compact.includes('search') ? 'web.search' : 'weather.query'
  }
  if (
    compact.includes('websearch')
    || compact.includes('search')
    || text.includes('联网')
    || text.includes('搜索')
    || text.includes('检索')
    || text.includes('新闻')
    || text.includes('百科')
    || text.includes('实时信息')
  ) {
    return 'web.search'
  }
  if (
    compact.includes('fetch')
    || compact.includes('browser')
    || compact.includes('url')
    || text.includes('网页')
  ) {
    return 'web.fetch'
  }
  return 'general.tool'
}

function categoryForCapability(capability: string) {
  if (capability.startsWith('web.')) {
    return '联网搜索'
  }
  if (capability.startsWith('weather.')) {
    return '天气'
  }
  if (capability.startsWith('image.')) {
    return '图像'
  }
  if (capability.startsWith('video.')) {
    return '视频'
  }
  if (capability.startsWith('audio.')) {
    return '音频'
  }
  if (capability.startsWith('code.')) {
    return '代码'
  }
  if (capability.startsWith('internal.')) {
    return '内部工具'
  }
  return '通用工具'
}

function metadataFromTool(tool: McpToolItem): McpToolMetadata {
  const capability = inferToolCapability(tool)
  const mediaGenerationSubmit = capability.match(/^(image|audio|video)\.generation\.submit$/)
  const task = mediaGenerationSubmit
    ? { async: true, resultCapability: `${mediaGenerationSubmit[1]}.generation.query` }
    : {}

  return {
    name: tool.name,
    capability,
    requires: capability === 'image.edit.submit' ? ['image_input'] : [],
    task,
    acceptsTaskIds: /^(image|audio|video)\.generation\.query$/.test(capability),
    autoInvoke: !capability.startsWith('internal.'),
    metadata: {
      category: categoryForCapability(capability),
      description: tool.description || tool.name,
      source: 'connection_test',
    },
  }
}

function mergeDiscoveredToolMetadata(
  existingMetadata: McpToolMetadata[] | undefined,
  discoveredTools: McpToolItem[],
  aiMetadata: McpToolMetadata[] = [],
) {
  const merged = [...(existingMetadata ?? [])]
  const indexByName = new Map(merged.map((item, index) => [item.name, index]))
  const aiMetadataByName = new Map(aiMetadata.map((item) => [item.name, item]))
  let changed = false

  for (const tool of discoveredTools) {
    const name = tool.name?.trim()
    if (!name) {
      continue
    }

    const inferred = aiMetadataByName.get(name) ?? metadataFromTool(tool)
    const existingIndex = indexByName.get(name)
    if (existingIndex === undefined) {
      indexByName.set(name, merged.length)
      merged.push(inferred)
      changed = true
      continue
    }

    const current = merged[existingIndex]
    const autoInferred = current.metadata?.source === 'connection_test' || current.metadata?.source === 'ai_connection_test'
    const aiInferred = inferred.metadata?.source === 'ai_connection_test'
    const shouldRefreshAutoInference = autoInferred && (
      current.capability !== inferred.capability
      || current.acceptsTaskIds !== inferred.acceptsTaskIds
      || JSON.stringify(current.task ?? {}) !== JSON.stringify(inferred.task ?? {})
      || current.metadata?.category !== inferred.metadata?.category
    )
    if (!current.capability?.trim() || shouldRefreshAutoInference || aiInferred) {
      merged[existingIndex] = {
        ...current,
        capability: inferred.capability,
        requires: autoInferred ? inferred.requires : current.requires?.length ? current.requires : inferred.requires,
        task: autoInferred ? inferred.task : current.task && Object.keys(current.task).length ? current.task : inferred.task,
        acceptsTaskIds: autoInferred ? inferred.acceptsTaskIds : current.acceptsTaskIds ?? inferred.acceptsTaskIds,
        autoInvoke: current.autoInvoke ?? inferred.autoInvoke,
        metadata: autoInferred
          ? {
              ...(current.metadata ?? {}),
              ...inferred.metadata,
            }
          : {
              ...inferred.metadata,
              ...(current.metadata ?? {}),
            },
      }
      changed = true
    }
  }

  return { metadata: merged, changed }
}

async function generateAiToolMetadata(server: McpServerItem, discoveredTools: McpToolItem[]) {
  if (!discoveredTools.length) {
    return []
  }
  try {
    const response = await mcpApi.generateToolMetadata({
      serverId: server.id,
      serverName: server.name,
      tools: discoveredTools,
    })
    return response.generated ? response.toolMetadata : []
  } catch (error) {
    toast.info(`AI 能力声明未生效，已使用本地规则：${getErrorMessage(error)}`)
    return []
  }
}

async function autoSaveDiscoveredMetadata(server: McpServerItem, discoveredTools: McpToolItem[], aiMetadata: McpToolMetadata[] = []) {
  const { metadata, changed } = mergeDiscoveredToolMetadata(server.toolMetadata, discoveredTools, aiMetadata)
  if (!changed) {
    return false
  }

  const saved = await mcpApi.saveServer({
    ...server,
    toolMetadata: metadata,
  })
  servers.value = servers.value.map((item) => (item.id === saved.id ? saved : item))
  if (draft.value.id === saved.id) {
    draft.value = createDraft(saved)
  }
  return true
}

function applyMetadataToDiscoveredTools(serverId: string, metadata: McpToolMetadata[]) {
  const metadataByName = new Map(metadata.map((item) => [item.name, item]))
  tools.value = tools.value.map((tool) => {
    if (tool.serverId !== serverId) {
      return tool
    }
    const item = metadataByName.get(tool.name)
    if (!item) {
      return tool
    }
    return {
      ...tool,
      capability: item.capability,
      requires: item.requires,
      task: item.task,
      acceptsTaskIds: item.acceptsTaskIds,
      autoInvoke: item.autoInvoke,
      metadata: item.metadata,
    }
  })
}

async function loadServers() {
  isLoading.value = true
  try {
    servers.value = await mcpApi.listServers()
    if (!servers.value.some((server) => server.id === selectedServerId.value)) {
      selectedServerId.value = servers.value[0]?.id ?? ''
    }
  } catch (error) {
    toast.error(getErrorMessage(error))
  } finally {
    isLoading.value = false
  }
}

async function refreshTools(showToast = true) {
  isRefreshingTools.value = true
  try {
    tools.value = await mcpApi.listTools(true)
    if (showToast) {
      toast.success(`已发现 ${tools.value.length} 个 MCP 工具`)
    }
  } catch (error) {
    if (showToast) {
      toast.error(getErrorMessage(error))
    }
  } finally {
    isRefreshingTools.value = false
  }
}

async function saveServer() {
  let headers: Record<string, unknown>
  let toolMetadata: McpToolMetadata[]

  try {
    headers = parseJsonObject(draft.value.headersText, 'Headers')
    toolMetadata = parseToolMetadata(draft.value.toolMetadataText)
  } catch (error) {
    toast.error(getErrorMessage(error))
    return
  }

  isSaving.value = true
  try {
    const saved = await mcpApi.saveServer({
      id: draft.value.id || undefined,
      name: draft.value.name?.trim(),
      baseUrl: draft.value.baseUrl?.trim(),
      transport: draft.value.transport || 'streamable_http',
      enabled: draft.value.enabled !== false,
      authType: draft.value.authType ?? 'none',
      bearerToken: draft.value.authType === 'bearer' ? draft.value.bearerToken ?? '' : '',
      timeoutSeconds: Number(draft.value.timeoutSeconds || 30),
      headers: headers as Record<string, string>,
      toolMetadata,
    })

    await loadServers()
    selectedServerId.value = saved.id
    draft.value = createDraft()
    toast.success('MCP 连接已保存')
  } catch (error) {
    toast.error(getErrorMessage(error))
  } finally {
    isSaving.value = false
  }
}

function editServer(server: McpServerItem) {
  draft.value = createDraft(server)
  selectedServerId.value = server.id
}

async function toggleServer(server: McpServerItem) {
  togglingServerId.value = server.id
  try {
    const saved = await mcpApi.saveServer({
      ...server,
      enabled: server.enabled === false,
    })
    servers.value = servers.value.map((item) => (item.id === saved.id ? saved : item))
    if (draft.value.id === saved.id) {
      draft.value = createDraft(saved)
    }
    toast.success(saved.enabled ? 'MCP 已启用' : 'MCP 已禁用')
  } catch (error) {
    toast.error(getErrorMessage(error))
  } finally {
    togglingServerId.value = ''
  }
}

async function connectServer(server: McpServerItem) {
  connectingServerId.value = server.id
  try {
    const response = await mcpApi.connect(server.id)
    if (response.success) {
      tools.value = [
        ...tools.value.filter((tool) => tool.serverId !== server.id),
        ...response.tools,
      ]
      selectedServerId.value = server.id
      const aiMetadata = await generateAiToolMetadata(server, response.tools)
      const mergedMetadata = mergeDiscoveredToolMetadata(server.toolMetadata, response.tools, aiMetadata).metadata
      const autoSaved = await autoSaveDiscoveredMetadata(server, response.tools, aiMetadata)
      if (autoSaved) {
        applyMetadataToDiscoveredTools(server.id, mergedMetadata)
      }
      toast.success(autoSaved
        ? `连接正常，发现 ${response.toolCount} 个工具，已自动补齐 capability`
        : `连接正常，发现 ${response.toolCount} 个工具`)
    } else {
      toast.error(response.message)
    }
    await loadServers()
  } catch (error) {
    toast.error(getErrorMessage(error))
  } finally {
    connectingServerId.value = ''
  }
}

async function deleteServer(server: McpServerItem) {
  if (!window.confirm(`确认删除系统 MCP「${server.name}」吗？已添加此工具的用户将无法继续使用。`)) {
    return
  }

  deletingServerId.value = server.id
  try {
    await mcpApi.deleteServer(server.id)
    servers.value = servers.value.filter((item) => item.id !== server.id)
    tools.value = tools.value.filter((tool) => tool.serverId !== server.id)
    if (selectedServerId.value === server.id) {
      selectedServerId.value = servers.value[0]?.id ?? ''
    }
    if (draft.value.id === server.id) {
      draft.value = createDraft()
    }
    toast.success('系统 MCP 已删除')
  } catch (error) {
    toast.error(getErrorMessage(error))
  } finally {
    deletingServerId.value = ''
  }
}

function capabilityTags(server: McpServerItem) {
  const values = new Set<string>()
  for (const item of server.toolMetadata ?? []) {
    if (item.capability?.trim()) {
      values.add(item.capability.trim())
    }
  }
  return Array.from(values)
}

function discoveredToolCount(server: McpServerItem) {
  return tools.value.filter((tool) => tool.serverId === server.id).length
}

function toolCount(server: McpServerItem) {
  return server.toolMetadata?.length || discoveredToolCount(server)
}

function formatTime(timestamp?: number) {
  if (!timestamp) {
    return '未测试'
  }
  return new Date(timestamp * 1000).toLocaleString()
}

function padStat(value: number) {
  return String(value).padStart(2, '0')
}

function shortStatus(server: McpServerItem) {
  if (server.enabled === false) {
    return 'Disabled'
  }
  return server.lastStatus || 'Ready'
}

function statusClass(server: McpServerItem) {
  if (server.enabled === false) {
    return 'bg-gray-100 text-gray-500 ring-gray-200 dark:bg-white/5 dark:text-gray-400 dark:ring-white/10'
  }
  if (server.lastError) {
    return 'bg-red-50 text-red-700 ring-red-100 dark:bg-red-500/10 dark:text-red-200 dark:ring-red-400/15'
  }
  return 'bg-emerald-50 text-emerald-700 ring-emerald-100 dark:bg-emerald-400/10 dark:text-emerald-200 dark:ring-emerald-400/15'
}

onMounted(async () => {
  if (!authStore.canAccessAdmin) {
    void router.replace('/')
    return
  }

  await loadServers()
  await refreshTools(false)
})
</script>

<template>
  <div class="flex h-full w-full flex-col bg-slate-100 text-slate-950 dark:bg-slate-950 dark:text-slate-100">
    <AdminTopNav />

    <main class="min-h-0 flex-1 overflow-y-auto">
      <div class="mx-auto flex w-full max-w-[1500px] flex-col gap-5 px-4 py-5 lg:px-6">
        <section class="rounded-xl border border-slate-200/80 bg-white p-5 shadow-sm dark:border-slate-800 dark:bg-slate-900">
          <div class="flex flex-col gap-5 lg:flex-row lg:items-start lg:justify-between">
            <div class="min-w-0">
              <div class="text-xs font-semibold uppercase tracking-[0.14em] text-slate-400 dark:text-slate-500">
                MCP 管理后台
              </div>
              <h1 class="mt-2 text-2xl font-semibold text-slate-950 dark:text-slate-100">MCP 管理</h1>
              <p class="mt-2 max-w-3xl text-sm leading-6 text-slate-500 dark:text-slate-400">
                统一维护系统级 MCP 连接、工具发现和 capability 声明。用户侧只负责在工具广场选择可用服务。
              </p>
            </div>

            <div class="grid w-full grid-cols-2 gap-3 sm:w-auto sm:min-w-[460px] sm:grid-cols-4">
              <div
                v-for="stat in statCards"
                :key="stat.label"
                class="rounded-lg border border-slate-200 bg-slate-50 px-3.5 py-3 dark:border-slate-800 dark:bg-slate-950/60"
              >
                <div class="text-xs uppercase tracking-[0.12em] text-slate-400 dark:text-slate-500">{{ stat.label }}</div>
                <div class="mt-2 text-2xl font-semibold text-slate-950 dark:text-slate-100">{{ stat.value }}</div>
              </div>
            </div>
          </div>
        </section>

        <section class="grid items-start gap-5 xl:grid-cols-[360px_minmax(0,1fr)]">
          <form class="mcp-panel p-4 xl:sticky xl:top-5" @submit.prevent="saveServer">
              <div class="flex items-start justify-between gap-3">
                <div>
                  <h2 class="text-base font-semibold text-slate-950 dark:text-slate-100">
                    {{ draft.id ? '编辑 MCP 连接' : '新增 MCP 连接' }}
                  </h2>
                  <p class="mt-1 text-xs leading-5 text-slate-500 dark:text-slate-400">
                    保存后可立即执行连接测试，并自动补齐工具能力声明。
                  </p>
                </div>
                <button
                  type="button"
                  class="rounded-lg border border-slate-300 px-3 py-1.5 text-xs font-medium text-slate-600 transition hover:border-slate-400 hover:bg-slate-50 dark:border-slate-700 dark:text-slate-300 dark:hover:bg-slate-800"
                  @click="draft = createDraft()"
                >
                  清空
                </button>
              </div>

              <div class="mt-4 grid gap-3.5">
                <label class="block">
                  <span class="mcp-label">名称</span>
                  <input v-model="draft.name" class="mcp-input" placeholder="Web Search MCP" />
                </label>

                <label class="block">
                  <span class="mcp-label">MCP HTTP Endpoint</span>
                  <input v-model="draft.baseUrl" class="mcp-input" placeholder="https://example.com/mcp" />
                </label>

                <div class="grid gap-3 sm:grid-cols-2">
                  <label class="block">
                    <span class="mcp-label">鉴权方式</span>
                    <select v-model="draft.authType" class="mcp-input">
                      <option value="none">None</option>
                      <option value="bearer">Bearer Token</option>
                    </select>
                  </label>

                  <label class="block">
                    <span class="mcp-label">超时秒数</span>
                    <input v-model.number="draft.timeoutSeconds" type="number" min="3" max="300" class="mcp-input" />
                  </label>
                </div>

                <label v-if="draft.authType === 'bearer'" class="block">
                  <span class="mcp-label">Bearer Token</span>
                  <input v-model="draft.bearerToken" type="password" class="mcp-input" placeholder="mcp_..." />
                </label>

                <label class="flex items-center justify-between rounded-lg border border-slate-200 bg-slate-50 px-3.5 py-2.5 dark:border-slate-800 dark:bg-slate-950/60">
                  <span class="text-sm font-medium text-slate-800 dark:text-slate-200">启用此系统 MCP</span>
                  <input v-model="draft.enabled" type="checkbox" class="h-4 w-4 rounded border-slate-300 text-slate-900 focus:ring-2 focus:ring-slate-500/30 dark:border-slate-700 dark:bg-slate-950 dark:text-white" />
                </label>

                <details class="mcp-advanced group">
                  <summary class="flex cursor-pointer list-none items-center justify-between gap-3 text-sm font-semibold text-slate-800 dark:text-slate-200">
                    高级配置
                    <span class="text-xs font-medium text-slate-400 transition group-open:rotate-180 dark:text-slate-500">展开</span>
                  </summary>
                  <div class="mt-3 grid gap-3">
                    <label class="block">
                      <span class="mcp-label">自定义 Headers JSON</span>
                      <textarea v-model="draft.headersText" rows="3" class="mcp-code-input" spellcheck="false" />
                    </label>

                    <label class="block">
                      <span class="mcp-label">工具能力元数据 JSON</span>
                      <textarea v-model="draft.toolMetadataText" rows="5" class="mcp-code-input" spellcheck="false" />
                    </label>
                  </div>
                </details>
              </div>

              <button
                type="submit"
                class="group mt-4 flex w-full items-center justify-between rounded-full bg-slate-950 py-2.5 pl-5 pr-2.5 text-sm font-semibold text-white transition-all duration-500 ease-[cubic-bezier(0.32,0.72,0,1)] hover:bg-slate-800 active:scale-[0.98] disabled:cursor-not-allowed disabled:opacity-60 dark:bg-white dark:text-slate-950 dark:hover:bg-slate-100"
                :disabled="isSaving"
              >
                <span>{{ isSaving ? '保存中...' : '保存连接' }}</span>
                <span class="grid h-8 w-8 place-items-center rounded-full bg-white/10 transition-transform duration-500 ease-[cubic-bezier(0.32,0.72,0,1)] group-hover:translate-x-0.5 group-hover:-translate-y-0.5 dark:bg-slate-950/10">
                  <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.5" class="h-4 w-4">
                    <path d="M5 12h13M13 6l6 6-6 6" stroke-linecap="round" stroke-linejoin="round" />
                  </svg>
                </span>
              </button>
          </form>

          <div class="min-w-0 space-y-5">
              <section class="mcp-panel overflow-hidden">
                <div class="flex flex-col gap-3 border-b border-slate-200/80 px-4 py-4 dark:border-slate-800 lg:flex-row lg:items-center lg:justify-between">
                  <div>
                    <h2 class="text-base font-semibold text-slate-950 dark:text-slate-100">系统 MCP 连接</h2>
                    <p class="mt-1 text-xs text-slate-500 dark:text-slate-400">
                      点击任意连接可查看发现工具和能力声明。
                    </p>
                  </div>
                  <div class="flex flex-col gap-2 sm:flex-row sm:items-center">
                    <label class="flex w-full items-center gap-2 rounded-lg border border-slate-300 bg-white px-3.5 py-2.5 transition focus-within:border-blue-500 focus-within:ring-2 focus-within:ring-blue-500/15 dark:border-slate-700 dark:bg-slate-950 dark:focus-within:border-blue-400 dark:focus-within:ring-blue-400/15 sm:w-80">
                      <svg viewBox="0 0 24 24" fill="none" class="h-4 w-4 shrink-0 text-slate-400" stroke="currentColor" stroke-width="1.5">
                        <path d="m20 20-4.25-4.25M10.75 18.25a7.5 7.5 0 1 1 0-15 7.5 7.5 0 0 1 0 15Z" stroke-linecap="round" stroke-linejoin="round" />
                      </svg>
                      <input
                        v-model="searchText"
                        class="w-full bg-transparent text-sm text-slate-900 outline-none placeholder:text-slate-400 dark:text-slate-100"
                        placeholder="搜索名称、Endpoint、Capability"
                      />
                    </label>
                    <button
                      type="button"
                      class="inline-flex items-center justify-center rounded-lg border border-slate-300 px-3.5 py-2.5 text-sm font-medium text-slate-700 transition hover:border-slate-400 hover:bg-slate-50 disabled:cursor-not-allowed disabled:opacity-60 dark:border-slate-700 dark:text-slate-200 dark:hover:bg-slate-800"
                      :disabled="isLoading"
                      @click="loadServers"
                    >
                      {{ isLoading ? '加载中...' : '刷新列表' }}
                    </button>
                  </div>
                </div>

                <div v-if="isLoading" class="px-4 py-8 text-center text-sm text-slate-500 dark:text-slate-400">
                  正在加载 MCP 连接...
                </div>
                <div v-else-if="!filteredServers.length" class="mx-4 mb-4 rounded-lg border border-dashed border-slate-300 px-5 py-8 text-center text-sm text-slate-500 dark:border-slate-700 dark:text-slate-400">
                  暂无 MCP 连接
                </div>
                <div v-else class="max-h-[500px] space-y-2 overflow-y-auto p-3">
                  <article
                    v-for="server in filteredServers"
                    :key="server.id"
                    class="cursor-pointer rounded-lg border border-slate-200 bg-white px-3.5 py-3 transition hover:border-slate-300 hover:bg-slate-50 dark:border-slate-800 dark:bg-slate-900 dark:hover:border-slate-700 dark:hover:bg-slate-950/40"
                    :class="selectedServerId === server.id ? 'border-blue-200 bg-blue-50/40 ring-2 ring-blue-500/10 dark:border-blue-400/30 dark:bg-blue-500/10 dark:ring-blue-400/10' : ''"
                    @click="selectedServerId = server.id"
                  >
                    <div class="flex flex-col gap-3 lg:flex-row lg:items-start lg:justify-between">
                      <div class="min-w-0">
                        <div class="flex flex-wrap items-center gap-2">
                          <span
                            class="h-2 w-2 rounded-full"
                            :class="server.enabled === false ? 'bg-slate-400' : server.lastError ? 'bg-red-500' : 'bg-emerald-500'"
                          ></span>
                          <h3 class="min-w-0 truncate text-sm font-semibold text-slate-950 dark:text-slate-100">{{ server.name }}</h3>
                          <span class="rounded-md px-2.5 py-1 text-xs font-medium ring-1" :class="statusClass(server)">
                            {{ shortStatus(server) }}
                          </span>
                        </div>
                        <div class="mt-1.5 line-clamp-1 break-all text-xs leading-5 text-slate-500 dark:text-slate-400">{{ server.baseUrl }}</div>
                        <div class="mt-2.5 flex flex-wrap items-center gap-1.5">
                          <span class="mcp-chip">{{ toolCount(server) }} tools</span>
                          <span class="mcp-chip">{{ formatTime(server.lastConnectedAt) }}</span>
                          <span
                            v-for="tag in capabilityTags(server).slice(0, 2)"
                            :key="tag"
                            class="mcp-chip"
                          >
                            {{ tag }}
                          </span>
                          <span v-if="capabilityTags(server).length > 2" class="mcp-chip">
                            +{{ capabilityTags(server).length - 2 }}
                          </span>
                          <span v-if="!capabilityTags(server).length" class="mcp-warning-chip">
                            未声明 capability
                          </span>
                        </div>
                        <div v-if="server.lastError" class="mt-2 line-clamp-2 text-xs leading-5 text-red-600 dark:text-red-300">{{ server.lastError }}</div>
                      </div>

                      <div class="grid grid-cols-4 gap-2 lg:flex lg:shrink-0 lg:flex-wrap lg:justify-end">
                        <button type="button" class="mcp-row-button" :disabled="connectingServerId === server.id || server.enabled === false" @click.stop="connectServer(server)">
                          {{ connectingServerId === server.id ? '测试中...' : '测试' }}
                        </button>
                        <button type="button" class="mcp-row-button" :disabled="togglingServerId === server.id" @click.stop="toggleServer(server)">
                          {{ togglingServerId === server.id ? '处理中...' : (server.enabled === false ? '启用' : '禁用') }}
                        </button>
                        <button type="button" class="mcp-row-button" @click.stop="editServer(server)">编辑</button>
                        <button type="button" class="mcp-danger-button" :disabled="deletingServerId === server.id" @click.stop="deleteServer(server)">
                          {{ deletingServerId === server.id ? '删除中...' : '删除' }}
                        </button>
                      </div>
                    </div>
                  </article>
                </div>
              </section>

              <section class="grid min-w-0 gap-5 lg:grid-cols-[minmax(0,1fr)_minmax(0,1fr)]">
                <div class="mcp-panel min-w-0 p-4">
                  <div class="flex items-start justify-between gap-3">
                    <div>
                      <h2 class="text-base font-semibold text-slate-950 dark:text-slate-100">工具发现</h2>
                      <p class="mt-1 text-xs leading-5 text-slate-500 dark:text-slate-400">
                        来自当前选中 MCP 的实时工具列表。
                      </p>
                    </div>
                    <button
                      type="button"
                      class="rounded-lg border border-slate-300 px-3 py-2 text-xs font-medium text-slate-700 transition hover:border-slate-400 hover:bg-slate-50 disabled:cursor-not-allowed disabled:opacity-60 dark:border-slate-700 dark:text-slate-200 dark:hover:bg-slate-800"
                      :disabled="isRefreshingTools"
                      @click="refreshTools"
                    >
                      {{ isRefreshingTools ? '刷新中...' : '刷新工具' }}
                    </button>
                  </div>

                  <div v-if="!selectedServer" class="mt-4 rounded-lg border border-dashed border-slate-300 px-5 py-8 text-center text-sm text-slate-500 dark:border-slate-700 dark:text-slate-400">
                    选择一个 MCP 查看工具。
                  </div>
                  <div v-else-if="!selectedToolSummaries.length" class="mt-4 rounded-lg border border-slate-200 bg-slate-50 px-5 py-8 text-center text-sm text-slate-500 dark:border-slate-800 dark:bg-slate-950/60 dark:text-slate-400">
                    暂未发现工具，可先执行连接测试。
                  </div>
                  <div v-else class="mt-4 max-h-[380px] space-y-2.5 overflow-y-auto pr-1">
                    <article
                      v-for="tool in selectedToolSummaries"
                      :key="`${selectedServerId}:${tool.name}:${tool.source}`"
                      class="rounded-lg border border-slate-200 bg-slate-50 px-3.5 py-3 dark:border-slate-800 dark:bg-slate-950/60"
                    >
                      <div class="flex items-start justify-between gap-3">
                        <div class="min-w-0">
                          <div class="truncate text-sm font-semibold text-slate-950 dark:text-slate-100">{{ tool.name }}</div>
                          <p class="mt-1 line-clamp-2 text-xs leading-5 text-slate-500 dark:text-slate-400">{{ tool.description || '暂无描述' }}</p>
                        </div>
                        <span class="rounded-md bg-white px-2.5 py-1 text-[11px] font-medium text-slate-500 ring-1 ring-slate-200 dark:bg-slate-900 dark:text-slate-400 dark:ring-slate-800">
                          {{ tool.source === 'metadata' ? 'metadata' : tool.autoInvoke === false ? 'manual' : 'auto' }}
                        </span>
                      </div>
                      <div class="mt-3 flex flex-wrap gap-2">
                        <span class="mcp-chip">{{ tool.capability || '未声明 capability' }}</span>
                        <span v-if="tool.requires?.length" class="mcp-warning-chip">
                          requires: {{ tool.requires.join(', ') }}
                        </span>
                        <span v-if="tool.acceptsTaskIds" class="mcp-info-chip">
                          accepts task ids
                        </span>
                      </div>
                    </article>
                  </div>
                </div>

                <div class="mcp-panel min-w-0 p-4">
                  <div class="flex items-start justify-between gap-3">
                    <div>
                      <h2 class="text-base font-semibold text-slate-950 dark:text-slate-100">能力声明</h2>
                      <p class="mt-1 text-xs leading-5 text-slate-500 dark:text-slate-400">
                        保存到当前连接的 toolMetadata。
                      </p>
                    </div>
                    <div class="rounded-md bg-slate-100 px-2.5 py-1 text-xs text-slate-500 dark:bg-slate-950 dark:text-slate-400">
                      {{ selectedServer?.toolMetadata?.length ?? 0 }} rules
                    </div>
                  </div>

                  <pre class="mcp-capability-pre mt-4 max-h-[380px] overflow-auto rounded-lg border border-slate-800 bg-slate-950 p-4 text-xs leading-5 text-slate-200">{{ JSON.stringify(selectedServer?.toolMetadata ?? [], null, 2) }}</pre>
                </div>
              </section>
          </div>
        </section>
      </div>
    </main>
  </div>
</template>

<style scoped>
.mcp-label {
  display: block;
  margin-bottom: 0.375rem;
  font-size: 0.75rem;
  font-weight: 500;
  color: rgb(71 85 105);
}

.mcp-panel {
  border-radius: 0.75rem;
  border: 1px solid rgb(226 232 240);
  background: white;
  box-shadow: 0 1px 2px rgb(15 23 42 / 0.04);
}

.mcp-input {
  width: 100%;
  border-radius: 0.625rem;
  border: 1px solid rgb(203 213 225);
  background: white;
  padding: 0.5625rem 0.75rem;
  font-size: 0.875rem;
  color: rgb(15 23 42);
  outline: none;
  transition: border-color 180ms ease, box-shadow 180ms ease, background-color 180ms ease;
}

.mcp-input:focus {
  border-color: rgb(59 130 246);
  box-shadow: 0 0 0 3px rgb(59 130 246 / 0.15);
}

.mcp-code-input {
  width: 100%;
  resize: vertical;
  border-radius: 0.625rem;
  border: 1px solid rgb(30 41 59);
  background: rgb(15 23 42);
  padding: 0.625rem 0.75rem;
  font-family: ui-monospace, SFMono-Regular, Menlo, Monaco, Consolas, "Liberation Mono", monospace;
  font-size: 0.75rem;
  line-height: 1.55;
  color: rgb(226 232 240);
  outline: none;
  transition: border-color 180ms ease, box-shadow 180ms ease;
}

.mcp-code-input:focus {
  border-color: rgb(96 165 250);
  box-shadow: 0 0 0 3px rgb(59 130 246 / 0.18);
}

.mcp-capability-pre {
  max-width: 100%;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
  word-break: break-word;
}

.mcp-advanced {
  border-radius: 0.625rem;
  border: 1px solid rgb(226 232 240);
  background: rgb(248 250 252);
  padding: 0.75rem;
}

.mcp-advanced summary::-webkit-details-marker {
  display: none;
}

.mcp-chip,
.mcp-warning-chip,
.mcp-info-chip {
  border-radius: 0.375rem;
  padding: 0.25rem 0.625rem;
  font-size: 0.6875rem;
  font-weight: 500;
}

.mcp-chip {
  background: rgb(241 245 249);
  color: rgb(71 85 105);
}

.mcp-warning-chip {
  background: rgb(255 251 235);
  color: rgb(180 83 9);
}

.mcp-info-chip {
  background: rgb(239 246 255);
  color: rgb(29 78 216);
}

.mcp-row-button,
.mcp-danger-button {
  display: inline-flex;
  min-height: 2rem;
  align-items: center;
  justify-content: center;
  border-radius: 0.5rem;
  border: 1px solid rgb(203 213 225);
  padding: 0.375rem 0.625rem;
  font-size: 0.75rem;
  font-weight: 500;
  white-space: nowrap;
  transition: border-color 180ms ease, background-color 180ms ease, color 180ms ease, opacity 180ms ease;
}

.mcp-row-button {
  color: rgb(51 65 85);
}

.mcp-row-button:hover {
  border-color: rgb(148 163 184);
  background: rgb(248 250 252);
}

.mcp-danger-button {
  border-color: rgb(254 202 202);
  color: rgb(220 38 38);
}

.mcp-danger-button:hover {
  background: rgb(254 242 242);
}

.mcp-row-button:disabled,
.mcp-danger-button:disabled {
  cursor: not-allowed;
  opacity: 0.55;
}

:global(.dark) .mcp-label {
  color: rgb(148 163 184);
}

:global(.dark) .mcp-panel {
  border-color: rgb(30 41 59);
  background: rgb(15 23 42);
  box-shadow: none;
}

:global(.dark) .mcp-input {
  border-color: rgb(51 65 85);
  background: rgb(15 23 42);
  color: rgb(241 245 249);
}

:global(.dark) .mcp-input:focus {
  border-color: rgb(96 165 250);
  box-shadow: 0 0 0 3px rgb(96 165 250 / 0.16);
}

:global(.dark) .mcp-advanced {
  border-color: rgb(51 65 85);
  background: rgb(2 6 23 / 0.45);
}

:global(.dark) .mcp-chip {
  background: rgb(15 23 42);
  color: rgb(148 163 184);
}

:global(.dark) .mcp-warning-chip {
  background: rgb(120 53 15 / 0.35);
  color: rgb(252 211 77);
}

:global(.dark) .mcp-info-chip {
  background: rgb(30 58 138 / 0.35);
  color: rgb(147 197 253);
}

:global(.dark) .mcp-row-button {
  border-color: rgb(51 65 85);
  color: rgb(226 232 240);
}

:global(.dark) .mcp-row-button:hover {
  border-color: rgb(71 85 105);
  background: rgb(30 41 59);
}

:global(.dark) .mcp-danger-button {
  border-color: rgb(127 29 29 / 0.7);
  color: rgb(252 165 165);
}

:global(.dark) .mcp-danger-button:hover {
  background: rgb(127 29 29 / 0.35);
}
</style>
