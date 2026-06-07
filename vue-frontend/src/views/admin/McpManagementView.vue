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
  <div class="flex h-full w-full flex-col bg-[#f6f7f4] text-[#101214] dark:bg-[#050607] dark:text-white">
    <AdminTopNav />

    <main class="min-h-0 flex-1 overflow-y-auto">
      <div class="mx-auto flex w-full max-w-[1480px] flex-col gap-8 px-4 pb-12 pt-6 sm:px-6 lg:px-8">
        <header class="relative overflow-hidden rounded-[2rem] bg-[#111513] p-1.5 ring-1 ring-black/5 dark:bg-white/[0.035] dark:ring-white/10">
          <div class="relative overflow-hidden rounded-[calc(2rem-0.375rem)] bg-[#eff2e9] px-6 py-8 shadow-[inset_0_1px_0_rgba(255,255,255,0.75)] dark:bg-[#0b0d0e] dark:shadow-[inset_0_1px_0_rgba(255,255,255,0.08)] sm:px-8 lg:px-10">
            <div class="absolute right-8 top-8 hidden h-24 w-24 rounded-full border border-black/10 opacity-40 dark:border-white/10 lg:block"></div>
            <div class="relative grid gap-8 lg:grid-cols-[1fr_560px] lg:items-end">
              <div>
                <div class="inline-flex rounded-full bg-white/70 px-3 py-1 text-[10px] font-semibold uppercase tracking-[0.2em] text-[#667064] ring-1 ring-black/5 dark:bg-white/5 dark:text-white/55 dark:ring-white/10">
                  MCP CONTROL PLANE
                </div>
                <h1 class="mt-5 max-w-3xl text-4xl font-semibold tracking-normal text-[#101214] dark:text-white sm:text-5xl">
                  MCP 管理
                </h1>
                <p class="mt-4 max-w-2xl text-sm leading-6 text-[#667064] dark:text-white/55">
                  管理员定义系统 MCP，用户只在工具广场选择连接。这里负责连接、启停、能力声明和工具发现。
                </p>
              </div>

              <div class="grid grid-cols-2 gap-3 sm:grid-cols-4">
                <div
                  v-for="stat in statCards"
                  :key="stat.label"
                  class="rounded-[1.35rem] bg-white/70 p-4 ring-1 ring-black/5 shadow-[0_18px_50px_rgba(38,44,38,0.08)] transition-transform duration-700 ease-[cubic-bezier(0.32,0.72,0,1)] hover:-translate-y-1 dark:bg-white/[0.055] dark:ring-white/10 dark:shadow-none"
                >
                  <div class="text-[10px] font-medium uppercase tracking-[0.16em] text-[#7d877a] dark:text-white/45">{{ stat.label }}</div>
                  <div class="mt-3 text-3xl font-semibold tracking-normal text-[#101214] dark:text-white">{{ stat.value }}</div>
                </div>
              </div>
            </div>
          </div>
        </header>

        <section class="grid gap-6 xl:grid-cols-[430px_minmax(0,1fr)]">
          <form class="rounded-[2rem] bg-black/[0.035] p-1.5 ring-1 ring-black/5 dark:bg-white/[0.045] dark:ring-white/10" @submit.prevent="saveServer">
            <div class="rounded-[calc(2rem-0.375rem)] bg-white p-5 shadow-[inset_0_1px_0_rgba(255,255,255,0.9),0_22px_70px_rgba(22,27,21,0.08)] dark:bg-[#0b0d0e] dark:shadow-[inset_0_1px_0_rgba(255,255,255,0.08)]">
              <div class="flex items-start justify-between gap-4">
                <div>
                  <div class="text-[10px] font-semibold uppercase tracking-[0.2em] text-[#8a927f] dark:text-white/40">CONNECTION</div>
                  <h2 class="mt-2 text-lg font-semibold text-[#101214] dark:text-white">{{ draft.id ? '编辑 MCP 连接' : '定义 MCP 连接' }}</h2>
                </div>
                <button
                  type="button"
                  class="rounded-full px-3 py-1.5 text-xs font-medium text-[#687063] transition duration-700 ease-[cubic-bezier(0.32,0.72,0,1)] hover:bg-[#eef1ea] hover:text-[#101214] dark:text-white/55 dark:hover:bg-white/10 dark:hover:text-white"
                  @click="draft = createDraft()"
                >
                  清空
                </button>
              </div>

              <div class="mt-5 grid gap-4">
                <label class="block">
                  <span class="mb-2 block text-xs font-medium text-[#596052] dark:text-white/55">名称</span>
                  <input v-model="draft.name" class="mcp-input" placeholder="Web Search MCP" />
                </label>

                <label class="block">
                  <span class="mb-2 block text-xs font-medium text-[#596052] dark:text-white/55">MCP HTTP Endpoint</span>
                  <input v-model="draft.baseUrl" class="mcp-input" placeholder="https://example.com/mcp" />
                </label>

                <div class="grid gap-4 sm:grid-cols-2">
                  <label class="block">
                    <span class="mb-2 block text-xs font-medium text-[#596052] dark:text-white/55">鉴权</span>
                    <select v-model="draft.authType" class="mcp-input">
                      <option value="none">None</option>
                      <option value="bearer">Bearer Token</option>
                    </select>
                  </label>

                  <label class="block">
                    <span class="mb-2 block text-xs font-medium text-[#596052] dark:text-white/55">超时秒数</span>
                    <input v-model.number="draft.timeoutSeconds" type="number" min="3" max="300" class="mcp-input" />
                  </label>
                </div>

                <label v-if="draft.authType === 'bearer'" class="block">
                  <span class="mb-2 block text-xs font-medium text-[#596052] dark:text-white/55">Bearer Token</span>
                  <input v-model="draft.bearerToken" type="password" class="mcp-input" placeholder="mcp_..." />
                </label>

                <label class="flex items-center justify-between rounded-[1.25rem] bg-[#f4f6f0] px-4 py-3 ring-1 ring-black/5 dark:bg-white/[0.045] dark:ring-white/10">
                  <span class="text-sm font-medium text-[#20251f] dark:text-white/80">启用此系统 MCP</span>
                  <input v-model="draft.enabled" type="checkbox" class="h-4 w-4 rounded border-gray-300 text-emerald-600 focus:ring-emerald-500" />
                </label>

                <label class="block">
                  <span class="mb-2 block text-xs font-medium text-[#596052] dark:text-white/55">自定义 Headers JSON</span>
                  <textarea v-model="draft.headersText" rows="4" class="mcp-code-input" />
                </label>

                <label class="block">
                  <span class="mb-2 block text-xs font-medium text-[#596052] dark:text-white/55">工具能力元数据 JSON</span>
                  <textarea v-model="draft.toolMetadataText" rows="8" class="mcp-code-input" />
                </label>
              </div>

              <button
                type="submit"
                class="group mt-5 flex w-full items-center justify-between rounded-full bg-[#101214] py-2.5 pl-5 pr-2.5 text-sm font-semibold text-white transition duration-700 ease-[cubic-bezier(0.32,0.72,0,1)] hover:bg-[#1b211b] active:scale-[0.98] disabled:cursor-not-allowed disabled:opacity-60 dark:bg-white dark:text-[#101214]"
                :disabled="isSaving"
              >
                <span>{{ isSaving ? '保存中...' : '保存连接' }}</span>
                <span class="grid h-8 w-8 place-items-center rounded-full bg-white/10 transition duration-700 ease-[cubic-bezier(0.32,0.72,0,1)] group-hover:translate-x-1 group-hover:-translate-y-[1px] dark:bg-black/10">
                  <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.45" class="h-4 w-4">
                    <path d="M5 12h13M13 6l6 6-6 6" stroke-linecap="round" stroke-linejoin="round" />
                  </svg>
                </span>
              </button>
            </div>
          </form>

          <div class="min-w-0 space-y-6 overflow-hidden">
            <section class="rounded-[2rem] bg-black/[0.035] p-1.5 ring-1 ring-black/5 dark:bg-white/[0.045] dark:ring-white/10">
              <div class="rounded-[calc(2rem-0.375rem)] bg-white p-5 shadow-[inset_0_1px_0_rgba(255,255,255,0.9),0_22px_70px_rgba(22,27,21,0.08)] dark:bg-[#0b0d0e] dark:shadow-[inset_0_1px_0_rgba(255,255,255,0.08)]">
                <div class="flex flex-col gap-4 lg:flex-row lg:items-center lg:justify-between">
                  <div>
                    <div class="text-[10px] font-semibold uppercase tracking-[0.2em] text-[#8a927f] dark:text-white/40">REGISTRY</div>
                    <h2 class="mt-2 text-lg font-semibold text-[#101214] dark:text-white">系统 MCP 连接</h2>
                  </div>
                  <div class="flex flex-col gap-3 sm:flex-row sm:items-center">
                    <input v-model="searchText" class="mcp-input sm:w-72" placeholder="搜索名称、Endpoint、Capability" />
                    <button
                      type="button"
                      class="rounded-full bg-[#edf0e8] px-4 py-2.5 text-sm font-medium text-[#20251f] transition duration-700 ease-[cubic-bezier(0.32,0.72,0,1)] hover:-translate-y-0.5 hover:bg-[#e2e7dc] dark:bg-white/10 dark:text-white dark:hover:bg-white/15"
                      :disabled="isLoading"
                      @click="loadServers"
                    >
                      {{ isLoading ? '加载中...' : '刷新列表' }}
                    </button>
                  </div>
                </div>

                <div v-if="isLoading" class="mt-5 rounded-[1.5rem] bg-[#f4f6f0] p-8 text-center text-sm text-[#687063] dark:bg-white/[0.045] dark:text-white/55">
                  正在加载 MCP 连接...
                </div>
                <div v-else-if="!filteredServers.length" class="mt-5 rounded-[1.5rem] border border-dashed border-black/10 p-8 text-center text-sm text-[#687063] dark:border-white/10 dark:text-white/55">
                  暂无 MCP 连接
                </div>
                <div v-else class="mt-5 grid gap-3">
                  <article
                    v-for="server in filteredServers"
                    :key="server.id"
                    class="group rounded-[1.5rem] bg-[#f7f8f3] p-4 ring-1 ring-black/5 transition duration-700 ease-[cubic-bezier(0.32,0.72,0,1)] hover:-translate-y-0.5 hover:bg-[#f1f4ee] dark:bg-white/[0.045] dark:ring-white/10 dark:hover:bg-white/[0.07]"
                    :class="selectedServerId === server.id ? 'outline outline-2 outline-[#101214]/10 dark:outline-white/15' : ''"
                    @click="selectedServerId = server.id"
                  >
                    <div class="flex flex-col gap-4 lg:flex-row lg:items-start lg:justify-between">
                      <div class="min-w-0">
                        <div class="flex flex-wrap items-center gap-2">
                          <h3 class="truncate text-base font-semibold text-[#101214] dark:text-white">{{ server.name }}</h3>
                          <span class="rounded-full px-2.5 py-1 text-[10px] font-semibold ring-1" :class="statusClass(server)">
                            {{ shortStatus(server) }}
                          </span>
                        </div>
                        <div class="mt-2 break-all text-xs leading-5 text-[#687063] dark:text-white/50">{{ server.baseUrl }}</div>
                        <div class="mt-3 flex flex-wrap items-center gap-2">
                          <span class="rounded-full bg-white px-2.5 py-1 text-[10px] font-medium text-[#687063] ring-1 ring-black/5 dark:bg-black/20 dark:text-white/45 dark:ring-white/10">
                            {{ toolCount(server) }} tools
                          </span>
                          <span class="rounded-full bg-white px-2.5 py-1 text-[10px] font-medium text-[#687063] ring-1 ring-black/5 dark:bg-black/20 dark:text-white/45 dark:ring-white/10">
                            {{ formatTime(server.lastConnectedAt) }}
                          </span>
                          <span
                            v-for="tag in capabilityTags(server).slice(0, 3)"
                            :key="tag"
                            class="rounded-full bg-[#e9efe4] px-2.5 py-1 text-[10px] font-medium text-[#44513f] dark:bg-emerald-400/10 dark:text-emerald-100"
                          >
                            {{ tag }}
                          </span>
                          <span v-if="!capabilityTags(server).length" class="rounded-full bg-amber-50 px-2.5 py-1 text-[10px] font-medium text-amber-700 dark:bg-amber-400/10 dark:text-amber-100">
                            未声明 capability
                          </span>
                        </div>
                        <div v-if="server.lastError" class="mt-3 text-xs leading-5 text-red-600 dark:text-red-300">{{ server.lastError }}</div>
                      </div>

                      <div class="flex flex-wrap gap-2 lg:justify-end">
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
              </div>
            </section>

            <section class="grid min-w-0 gap-6 lg:grid-cols-[minmax(0,0.95fr)_minmax(0,1.05fr)]">
              <div class="min-w-0 rounded-[2rem] bg-black/[0.035] p-1.5 ring-1 ring-black/5 dark:bg-white/[0.045] dark:ring-white/10">
                <div class="min-h-[360px] rounded-[calc(2rem-0.375rem)] bg-white p-5 shadow-[inset_0_1px_0_rgba(255,255,255,0.9)] dark:bg-[#0b0d0e] dark:shadow-[inset_0_1px_0_rgba(255,255,255,0.08)]">
                  <div class="flex items-center justify-between gap-4">
                    <div>
                      <div class="text-[10px] font-semibold uppercase tracking-[0.2em] text-[#8a927f] dark:text-white/40">DISCOVERY</div>
                      <h2 class="mt-2 text-lg font-semibold text-[#101214] dark:text-white">工具发现</h2>
                    </div>
                    <button
                      type="button"
                      class="rounded-full bg-[#edf0e8] px-4 py-2 text-sm font-medium text-[#20251f] transition duration-700 ease-[cubic-bezier(0.32,0.72,0,1)] hover:-translate-y-0.5 hover:bg-[#e2e7dc] disabled:opacity-60 dark:bg-white/10 dark:text-white dark:hover:bg-white/15"
                      :disabled="isRefreshingTools"
                      @click="refreshTools"
                    >
                      {{ isRefreshingTools ? '刷新中...' : '刷新工具' }}
                    </button>
                  </div>

                  <div v-if="!selectedServer" class="mt-6 rounded-[1.5rem] bg-[#f4f6f0] p-8 text-center text-sm text-[#687063] dark:bg-white/[0.045] dark:text-white/55">
                    选择一个 MCP 查看工具。
                  </div>
                  <div v-else-if="!selectedServerTools.length" class="mt-6 rounded-[1.5rem] bg-[#f4f6f0] p-8 text-center text-sm text-[#687063] dark:bg-white/[0.045] dark:text-white/55">
                    暂未发现工具，可先执行连接测试。
                  </div>
                  <div v-else class="mt-6 space-y-3">
                    <article
                      v-for="tool in selectedServerTools"
                      :key="`${tool.serverId}:${tool.name}`"
                      class="rounded-[1.25rem] bg-[#f7f8f3] p-4 ring-1 ring-black/5 dark:bg-white/[0.045] dark:ring-white/10"
                    >
                      <div class="flex flex-wrap items-start justify-between gap-3">
                        <div class="min-w-0">
                          <div class="truncate text-sm font-semibold text-[#101214] dark:text-white">{{ tool.name }}</div>
                          <p class="mt-1 line-clamp-2 text-xs leading-5 text-[#687063] dark:text-white/50">{{ tool.description || '暂无描述' }}</p>
                        </div>
                        <span class="rounded-full bg-white px-2.5 py-1 text-[10px] font-medium text-[#596052] ring-1 ring-black/5 dark:bg-black/20 dark:text-white/45 dark:ring-white/10">
                          {{ tool.autoInvoke === false ? 'manual' : 'auto' }}
                        </span>
                      </div>
                      <div class="mt-3 flex flex-wrap gap-2">
                        <span class="rounded-full bg-[#e9efe4] px-2.5 py-1 text-[10px] font-medium text-[#44513f] dark:bg-emerald-400/10 dark:text-emerald-100">
                          {{ tool.capability || '未声明 capability' }}
                        </span>
                        <span v-if="tool.requires?.length" class="rounded-full bg-amber-50 px-2.5 py-1 text-[10px] font-medium text-amber-700 dark:bg-amber-400/10 dark:text-amber-100">
                          requires: {{ tool.requires.join(', ') }}
                        </span>
                        <span v-if="tool.acceptsTaskIds" class="rounded-full bg-cyan-50 px-2.5 py-1 text-[10px] font-medium text-cyan-700 dark:bg-cyan-400/10 dark:text-cyan-100">
                          accepts task ids
                        </span>
                      </div>
                    </article>
                  </div>
                </div>
              </div>

              <div class="min-w-0 rounded-[2rem] bg-black/[0.035] p-1.5 ring-1 ring-black/5 dark:bg-white/[0.045] dark:ring-white/10">
                <div class="min-h-[360px] min-w-0 rounded-[calc(2rem-0.375rem)] bg-[#101214] p-5 text-white shadow-[inset_0_1px_0_rgba(255,255,255,0.1)] dark:bg-black">
                  <div class="flex items-center justify-between">
                    <div>
                      <div class="text-[10px] font-semibold uppercase tracking-[0.2em] text-white/35">CAPABILITY MAP</div>
                      <h2 class="mt-2 text-lg font-semibold">能力声明</h2>
                    </div>
                    <div class="rounded-full bg-white/10 px-3 py-1 text-xs text-white/55">
                      {{ selectedServer?.toolMetadata?.length ?? 0 }} rules
                    </div>
                  </div>

                  <pre class="mcp-capability-pre mt-6 max-h-[430px] overflow-auto rounded-[1.25rem] bg-black/35 p-4 text-xs leading-5 text-white/70 ring-1 ring-white/10">{{ JSON.stringify(selectedServer?.toolMetadata ?? [], null, 2) }}</pre>
                </div>
              </div>
            </section>
          </div>
        </section>
      </div>
    </main>
  </div>
</template>

<style scoped>
.mcp-input {
  width: 100%;
  border-radius: 1rem;
  background: #f4f6f0;
  padding: 0.7rem 0.95rem;
  font-size: 0.875rem;
  color: #101214;
  outline: none;
  box-shadow: inset 0 0 0 1px rgb(16 18 20 / 0.06);
  transition: box-shadow 700ms cubic-bezier(0.32, 0.72, 0, 1), background-color 700ms cubic-bezier(0.32, 0.72, 0, 1), transform 700ms cubic-bezier(0.32, 0.72, 0, 1);
}

.mcp-input:focus {
  background: #ffffff;
  box-shadow: inset 0 0 0 1px rgb(16 18 20 / 0.16), 0 0 0 4px rgb(16 18 20 / 0.045);
}

.mcp-code-input {
  width: 100%;
  resize: vertical;
  border-radius: 1rem;
  background: #101214;
  padding: 0.8rem 0.95rem;
  font-family: ui-monospace, SFMono-Regular, Menlo, Monaco, Consolas, "Liberation Mono", monospace;
  font-size: 0.75rem;
  line-height: 1.55;
  color: rgb(255 255 255 / 0.82);
  outline: none;
  box-shadow: inset 0 0 0 1px rgb(255 255 255 / 0.08);
  transition: box-shadow 700ms cubic-bezier(0.32, 0.72, 0, 1), transform 700ms cubic-bezier(0.32, 0.72, 0, 1);
}

.mcp-code-input:focus {
  box-shadow: inset 0 0 0 1px rgb(255 255 255 / 0.18), 0 0 0 4px rgb(16 18 20 / 0.06);
}

.mcp-capability-pre {
  max-width: 100%;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
  word-break: break-word;
}

.mcp-row-button,
.mcp-danger-button {
  border-radius: 999px;
  padding: 0.45rem 0.8rem;
  font-size: 0.75rem;
  font-weight: 600;
  transition: transform 700ms cubic-bezier(0.32, 0.72, 0, 1), background-color 700ms cubic-bezier(0.32, 0.72, 0, 1), color 700ms cubic-bezier(0.32, 0.72, 0, 1), opacity 700ms cubic-bezier(0.32, 0.72, 0, 1);
}

.mcp-row-button {
  background: rgb(255 255 255 / 0.75);
  color: #20251f;
  box-shadow: inset 0 0 0 1px rgb(16 18 20 / 0.06);
}

.mcp-row-button:hover {
  transform: translateY(-1px);
  background: #101214;
  color: white;
}

.mcp-danger-button {
  background: rgb(254 242 242 / 0.9);
  color: #b42318;
  box-shadow: inset 0 0 0 1px rgb(252 165 165 / 0.3);
}

.mcp-danger-button:hover {
  transform: translateY(-1px);
  background: #b42318;
  color: white;
}

.mcp-row-button:disabled,
.mcp-danger-button:disabled {
  cursor: not-allowed;
  opacity: 0.55;
  transform: none;
}

:global(.dark) .mcp-input {
  background: rgb(255 255 255 / 0.055);
  color: white;
  box-shadow: inset 0 0 0 1px rgb(255 255 255 / 0.1);
}

:global(.dark) .mcp-input:focus {
  background: rgb(255 255 255 / 0.08);
  box-shadow: inset 0 0 0 1px rgb(255 255 255 / 0.2), 0 0 0 4px rgb(255 255 255 / 0.05);
}

:global(.dark) .mcp-row-button {
  background: rgb(255 255 255 / 0.08);
  color: rgb(255 255 255 / 0.78);
  box-shadow: inset 0 0 0 1px rgb(255 255 255 / 0.1);
}

:global(.dark) .mcp-row-button:hover {
  background: white;
  color: #101214;
}

:global(.dark) .mcp-danger-button {
  background: rgb(239 68 68 / 0.12);
  color: rgb(254 202 202);
  box-shadow: inset 0 0 0 1px rgb(248 113 113 / 0.18);
}
</style>
