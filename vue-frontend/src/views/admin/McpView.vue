<script setup lang="ts">
import { mcpApi, type McpServerItem, type McpToolItem, type McpToolMetadata } from '@/api/mcp'
import AdminTopNav from '@/components/layout/AdminTopNav.vue'
import type { ApiError } from '@/types'
import { computed, onMounted, ref } from 'vue'
import { toast } from 'vue-sonner'

type ServerDraft = Partial<McpServerItem> & {
  headersText: string
  toolMetadataText: string
}

const props = withDefaults(defineProps<{
  embedded?: boolean
  scope?: 'admin' | 'user'
}>(), {
  embedded: false,
  scope: 'admin',
})

const servers = ref<McpServerItem[]>([])
const tools = ref<McpToolItem[]>([])
const selectedServerId = ref('')
const selectedToolName = ref('')
const argsText = ref('{}')
const resultText = ref('')
const searchText = ref('')
const activeCategory = ref('all')
const isLoading = ref(true)
const isSaving = ref(false)
const isConnecting = ref('')
const isRefreshingTools = ref(false)
const isCalling = ref(false)
const updatingServerId = ref('')
const draft = ref<ServerDraft>(createDraft())

const isUserScope = computed(() => props.scope === 'user')
const scopeLabel = computed(() => (isUserScope.value ? '工具广场' : 'MCP 工具连接'))

const selectedTool = computed(() => tools.value.find((tool) => (
  tool.serverId === selectedServerId.value && tool.name === selectedToolName.value
)))

const installedServers = computed(() => servers.value.filter((server) => server.installed || !isUserScope.value))
const serverOptions = computed(() => installedServers.value.filter((server) => server.enabled !== false))
const toolOptions = computed(() => tools.value.filter((tool) => tool.serverId === selectedServerId.value))
const installedCount = computed(() => servers.value.filter((server) => server.installed).length)

const categoryOptions = computed(() => {
  const counts = new Map<string, number>()
  for (const server of servers.value) {
    const category = serverCategory(server)
    counts.set(category, (counts.get(category) ?? 0) + 1)
  }
  return Array.from(counts.entries())
    .sort((a, b) => a[0].localeCompare(b[0], 'zh-CN'))
    .map(([name, count]) => ({ name, count }))
})

const filteredServers = computed(() => {
  const keyword = searchText.value.trim().toLowerCase()
  return servers.value.filter((server) => {
    if (activeCategory.value === 'installed' && !server.installed) {
      return false
    }
    if (activeCategory.value !== 'all' && activeCategory.value !== 'installed' && serverCategory(server) !== activeCategory.value) {
      return false
    }
    if (!keyword) {
      return true
    }
    const haystack = [
      server.name,
      server.baseUrl,
      serverCategory(server),
      ...capabilityTags(server),
    ].join(' ').toLowerCase()
    return haystack.includes(keyword)
  })
})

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
    return Array.isArray(detail) ? detail.map((item) => item.msg).join('; ') : detail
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
  const items = parseJsonArray(text, '工具能力元数据')
  return items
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
        requires: Array.isArray(raw.requires) ? raw.requires.filter((value): value is string => typeof value === 'string' && value.trim()).map((value) => value.trim()) : [],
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
  if (isUserScope.value) {
    return false
  }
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
    servers.value = isUserScope.value ? await mcpApi.listMarketplaceServers() : await mcpApi.listServers()
    const selectable = serverOptions.value
    if (!selectable.some((server) => server.id === selectedServerId.value)) {
      selectedServerId.value = selectable[0]?.id ?? ''
      selectedToolName.value = ''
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
    tools.value = isUserScope.value ? await mcpApi.listMyTools(true) : await mcpApi.listTools(true)
    if (!selectedToolName.value && toolOptions.value.length) {
      selectedToolName.value = toolOptions.value[0].name
    }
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
  try {
    headers = parseJsonObject(draft.value.headersText, 'Headers')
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
      transport: 'streamable_http',
      enabled: draft.value.enabled !== false,
      authType: draft.value.authType ?? 'none',
      bearerToken: draft.value.bearerToken ?? '',
      timeoutSeconds: Number(draft.value.timeoutSeconds || 30),
      headers: headers as Record<string, string>,
      toolMetadata: parseToolMetadata(draft.value.toolMetadataText),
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

async function deleteServer(server: McpServerItem) {
  if (!window.confirm(`确认删除 MCP 连接「${server.name}」吗？`)) {
    return
  }
  try {
    await mcpApi.deleteServer(server.id)
    servers.value = servers.value.filter((item) => item.id !== server.id)
    tools.value = tools.value.filter((tool) => tool.serverId !== server.id)
    if (selectedServerId.value === server.id) {
      selectedServerId.value = serverOptions.value[0]?.id ?? ''
    }
    toast.success('MCP 连接已删除')
  } catch (error) {
    toast.error(getErrorMessage(error))
  }
}

async function installServer(server: McpServerItem) {
  updatingServerId.value = server.id
  try {
    await mcpApi.saveMyServer({ id: server.id, enabled: true })
    await loadServers()
    selectedServerId.value = server.id
    await refreshTools(false)
    toast.success('已添加到我的工具')
  } catch (error) {
    toast.error(getErrorMessage(error))
  } finally {
    updatingServerId.value = ''
  }
}

async function removeInstalledServer(server: McpServerItem) {
  updatingServerId.value = server.id
  try {
    await mcpApi.deleteMyServer(server.id)
    tools.value = tools.value.filter((tool) => tool.serverId !== server.id)
    await loadServers()
    if (selectedServerId.value === server.id) {
      selectedServerId.value = serverOptions.value[0]?.id ?? ''
      selectedToolName.value = ''
    }
    toast.success('已从我的工具移除')
  } catch (error) {
    toast.error(getErrorMessage(error))
  } finally {
    updatingServerId.value = ''
  }
}

async function connectServer(server: McpServerItem) {
  if (isUserScope.value && !server.installed) {
    toast.error('请先添加此 MCP')
    return
  }
  isConnecting.value = server.id
  try {
    const response = await (isUserScope.value ? mcpApi.connectMyServer : mcpApi.connect)(server.id)
    if (response.success) {
      tools.value = [
        ...tools.value.filter((tool) => tool.serverId !== server.id),
        ...response.tools,
      ]
      selectedServerId.value = server.id
      if (response.tools.length) {
        selectedToolName.value = response.tools[0].name
      }
      const aiMetadata = isUserScope.value ? [] : await generateAiToolMetadata(server, response.tools)
      const mergedMetadata = mergeDiscoveredToolMetadata(server.toolMetadata, response.tools, aiMetadata).metadata
      const autoSaved = await autoSaveDiscoveredMetadata(server, response.tools, aiMetadata)
      if (autoSaved) {
        applyMetadataToDiscoveredTools(server.id, mergedMetadata)
      }
      toast.success(autoSaved
        ? `连接成功，发现 ${response.toolCount} 个工具，已自动补齐 capability`
        : `连接成功，发现 ${response.toolCount} 个工具`)
    } else {
      toast.error(response.message)
    }
    await loadServers()
  } catch (error) {
    toast.error(getErrorMessage(error))
  } finally {
    isConnecting.value = ''
  }
}

async function callTool() {
  if (!selectedServerId.value || !selectedToolName.value) {
    toast.error('请先选择 MCP 服务和工具')
    return
  }

  let args: Record<string, unknown>
  try {
    args = parseJsonObject(argsText.value, '调用参数')
  } catch (error) {
    toast.error(getErrorMessage(error))
    return
  }

  isCalling.value = true
  resultText.value = ''
  try {
    const response = await (isUserScope.value ? mcpApi.callMyTool : mcpApi.callTool)(selectedServerId.value, selectedToolName.value, args)
    resultText.value = JSON.stringify(response.result, null, 2)
    toast.success(response.message || '工具调用成功')
  } catch (error) {
    toast.error(getErrorMessage(error))
  } finally {
    isCalling.value = false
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

function serverCategory(server: McpServerItem) {
  for (const item of server.toolMetadata ?? []) {
    const metadata = item.metadata
    const category = typeof metadata?.category === 'string' ? metadata.category.trim() : ''
    if (category) {
      return category
    }
    const directCategory = item as McpToolMetadata & { category?: unknown }
    if (typeof directCategory.category === 'string' && directCategory.category.trim()) {
      return directCategory.category.trim()
    }
  }
  const capability = capabilityTags(server)[0]
  if (capability?.includes('.')) {
    const domain = capability.split('.')[0]
    if (domain === 'web') {
      return '联网搜索'
    }
    if (domain === 'image') {
      return '图像'
    }
    if (domain === 'code') {
      return '代码'
    }
    return domain
  }
  return '未分类'
}

function toolCount(server: McpServerItem) {
  return server.toolMetadata?.length ?? tools.value.filter((tool) => tool.serverId === server.id).length
}

function formatTime(timestamp?: number) {
  if (!timestamp) {
    return '-'
  }
  return new Date(timestamp * 1000).toLocaleString()
}

onMounted(async () => {
  await loadServers()
  await refreshTools(false)
})
</script>

<template>
  <div
    class="flex h-full min-h-0 flex-col text-gray-900 dark:text-gray-100"
    :class="embedded ? '' : 'bg-white dark:bg-gray-950'"
  >
    <AdminTopNav v-if="!embedded" />

    <main class="min-h-0 flex-1 overflow-y-auto" :class="embedded ? '' : 'px-4 py-5 lg:px-8'">
      <div class="mx-auto flex max-w-7xl flex-col gap-5">
        <header class="flex flex-col gap-3 sm:flex-row sm:items-end sm:justify-between">
          <div>
            <h1 class="text-xl font-semibold">{{ scopeLabel }}</h1>
            <p class="mt-1 text-sm text-gray-500 dark:text-gray-400">
              {{ isUserScope ? '从管理员发布的 MCP 服务中选择并添加到你的工具。' : '管理外部 Streamable HTTP MCP 服务，发现工具并配置能力声明。' }}
            </p>
          </div>
          <button
            type="button"
            class="rounded-lg border border-gray-300 px-4 py-2 text-sm font-medium transition hover:border-gray-400 dark:border-gray-700"
            :disabled="isRefreshingTools"
            @click="refreshTools"
          >
            {{ isRefreshingTools ? '刷新中...' : '刷新工具' }}
          </button>
        </header>

        <template v-if="isUserScope">
          <section class="grid min-h-[520px] gap-5 lg:grid-cols-[220px_1fr]">
            <aside class="rounded-lg border border-gray-200 bg-white p-3 dark:border-gray-800 dark:bg-gray-950">
              <div class="px-2 pb-2 text-xs font-medium text-gray-500 dark:text-gray-400">筛选</div>
              <button
                type="button"
                class="flex w-full items-center justify-between rounded-md px-3 py-2 text-left text-sm transition"
                :class="activeCategory === 'all' ? 'bg-gray-900 text-white dark:bg-gray-100 dark:text-gray-950' : 'text-gray-700 hover:bg-gray-100 dark:text-gray-200 dark:hover:bg-gray-900'"
                @click="activeCategory = 'all'"
              >
                <span>全部</span>
                <span>{{ servers.length }}</span>
              </button>
              <button
                type="button"
                class="mt-1 flex w-full items-center justify-between rounded-md px-3 py-2 text-left text-sm transition"
                :class="activeCategory === 'installed' ? 'bg-gray-900 text-white dark:bg-gray-100 dark:text-gray-950' : 'text-gray-700 hover:bg-gray-100 dark:text-gray-200 dark:hover:bg-gray-900'"
                @click="activeCategory = 'installed'"
              >
                <span>我的开通</span>
                <span>{{ installedCount }}</span>
              </button>
              <div class="my-3 border-t border-gray-100 dark:border-gray-800"></div>
              <button
                v-for="category in categoryOptions"
                :key="category.name"
                type="button"
                class="mt-1 flex w-full items-center justify-between rounded-md px-3 py-2 text-left text-sm transition"
                :class="activeCategory === category.name ? 'bg-gray-900 text-white dark:bg-gray-100 dark:text-gray-950' : 'text-gray-700 hover:bg-gray-100 dark:text-gray-200 dark:hover:bg-gray-900'"
                @click="activeCategory = category.name"
              >
                <span class="truncate">{{ category.name }}</span>
                <span>{{ category.count }}</span>
              </button>
            </aside>

            <section class="min-w-0 space-y-4">
              <div class="flex flex-col gap-3 rounded-lg border border-gray-200 bg-white p-4 dark:border-gray-800 dark:bg-gray-950 sm:flex-row sm:items-center sm:justify-between">
                <input
                  v-model="searchText"
                  class="w-full rounded-lg bg-gray-50 px-4 py-2.5 text-sm outline-none ring-1 ring-gray-200 focus:ring-2 focus:ring-blue-500 dark:bg-gray-900 dark:ring-gray-800"
                  placeholder="搜索 MCP 名称、能力或分类"
                />
                <button
                  type="button"
                  class="shrink-0 rounded-lg border border-gray-300 px-4 py-2.5 text-sm font-medium text-gray-700 hover:border-gray-400 dark:border-gray-700 dark:text-gray-200"
                  :disabled="isLoading"
                  @click="loadServers"
                >
                  {{ isLoading ? '加载中...' : '刷新广场' }}
                </button>
              </div>

              <div v-if="isLoading" class="rounded-lg border border-gray-200 bg-white p-10 text-center text-sm text-gray-500 dark:border-gray-800 dark:bg-gray-950">
                正在加载工具广场...
              </div>
              <div v-else-if="!filteredServers.length" class="rounded-lg border border-dashed border-gray-200 bg-white p-10 text-center text-sm text-gray-500 dark:border-gray-800 dark:bg-gray-950">
                暂无符合条件的 MCP 服务
              </div>
              <div v-else class="grid gap-4 xl:grid-cols-2">
                <article
                  v-for="server in filteredServers"
                  :key="server.id"
                  class="flex min-h-[190px] flex-col rounded-lg border border-gray-200 bg-white p-4 shadow-sm transition hover:border-gray-300 dark:border-gray-800 dark:bg-gray-950 dark:hover:border-gray-700"
                >
                  <div class="flex items-start justify-between gap-3">
                    <div class="min-w-0">
                      <div class="flex flex-wrap items-center gap-2">
                        <h2 class="truncate text-base font-semibold">{{ server.name }}</h2>
                        <span v-if="server.installed" class="rounded-md bg-emerald-50 px-2 py-1 text-[11px] font-medium text-emerald-700 dark:bg-emerald-950/50 dark:text-emerald-300">已添加</span>
                      </div>
                      <div class="mt-1 text-xs text-gray-500 dark:text-gray-400">{{ serverCategory(server) }} · {{ toolCount(server) }} 个工具</div>
                    </div>
                    <span class="rounded-md px-2 py-1 text-[11px]" :class="server.enabled === false ? 'bg-gray-100 text-gray-500 dark:bg-gray-900' : 'bg-blue-50 text-blue-700 dark:bg-blue-950/50 dark:text-blue-300'">
                      {{ server.enabled === false ? '已停用' : (server.lastStatus || '可用') }}
                    </span>
                  </div>

                  <div class="mt-3 line-clamp-2 break-all text-xs text-gray-500 dark:text-gray-400">
                    {{ server.baseUrl }}
                  </div>

                  <div class="mt-4 flex flex-wrap gap-2">
                    <span
                      v-for="tag in capabilityTags(server).slice(0, 4)"
                      :key="tag"
                      class="rounded-md bg-gray-100 px-2 py-1 text-[11px] text-gray-600 dark:bg-gray-900 dark:text-gray-300"
                    >
                      {{ tag }}
                    </span>
                    <span v-if="!capabilityTags(server).length" class="rounded-md bg-amber-50 px-2 py-1 text-[11px] text-amber-700 dark:bg-amber-950/40 dark:text-amber-300">
                      未声明 capability
                    </span>
                  </div>

                  <div class="mt-auto flex flex-wrap items-center justify-end gap-2 pt-5">
                    <button
                      v-if="server.installed"
                      type="button"
                      class="rounded-lg border border-gray-300 px-3 py-2 text-xs font-medium text-gray-700 hover:border-gray-400 disabled:opacity-50 dark:border-gray-700 dark:text-gray-200"
                      :disabled="isConnecting === server.id || server.enabled === false"
                      @click="connectServer(server)"
                    >
                      {{ isConnecting === server.id ? '连接中...' : '测试连接' }}
                    </button>
                    <button
                      v-if="server.installed"
                      type="button"
                      class="rounded-lg border border-red-200 px-3 py-2 text-xs font-medium text-red-600 hover:bg-red-50 disabled:opacity-50 dark:border-red-900 dark:text-red-300 dark:hover:bg-red-950/40"
                      :disabled="updatingServerId === server.id"
                      @click="removeInstalledServer(server)"
                    >
                      {{ updatingServerId === server.id ? '处理中...' : '移除' }}
                    </button>
                    <button
                      v-else
                      type="button"
                      class="rounded-lg bg-gray-900 px-3 py-2 text-xs font-medium text-white transition hover:bg-gray-800 disabled:opacity-50 dark:bg-white dark:text-gray-950"
                      :disabled="updatingServerId === server.id || server.enabled === false"
                      @click="installServer(server)"
                    >
                      {{ updatingServerId === server.id ? '添加中...' : '添加' }}
                    </button>
                  </div>
                </article>
              </div>
            </section>
          </section>
        </template>

        <template v-else>
          <section class="grid gap-5 xl:grid-cols-[0.95fr_1.05fr]">
            <form class="rounded-lg border border-gray-200 bg-gray-50/70 p-5 dark:border-gray-800 dark:bg-gray-900/40" @submit.prevent="saveServer">
              <div class="mb-4 flex items-center justify-between">
                <div class="text-sm font-semibold">{{ draft.id ? '编辑连接' : '新增连接' }}</div>
                <button type="button" class="text-xs text-gray-500 hover:text-gray-900 dark:hover:text-white" @click="draft = createDraft()">
                  清空
                </button>
              </div>

              <div class="grid gap-4 md:grid-cols-2">
                <label class="block">
                  <span class="mb-1.5 block text-xs font-medium text-gray-600 dark:text-gray-300">名称</span>
                  <input v-model="draft.name" class="w-full rounded-lg bg-white px-3 py-2 text-sm outline-none ring-1 ring-gray-200 focus:ring-2 focus:ring-blue-500 dark:bg-gray-950 dark:ring-gray-800" placeholder="Web Search MCP" />
                </label>

                <label class="block">
                  <span class="mb-1.5 block text-xs font-medium text-gray-600 dark:text-gray-300">超时秒数</span>
                  <input v-model.number="draft.timeoutSeconds" type="number" min="3" max="300" class="w-full rounded-lg bg-white px-3 py-2 text-sm outline-none ring-1 ring-gray-200 focus:ring-2 focus:ring-blue-500 dark:bg-gray-950 dark:ring-gray-800" />
                </label>

                <label class="block md:col-span-2">
                  <span class="mb-1.5 block text-xs font-medium text-gray-600 dark:text-gray-300">MCP HTTP Endpoint</span>
                  <input v-model="draft.baseUrl" class="w-full rounded-lg bg-white px-3 py-2 text-sm outline-none ring-1 ring-gray-200 focus:ring-2 focus:ring-blue-500 dark:bg-gray-950 dark:ring-gray-800" placeholder="https://example.com/mcp" />
                </label>

                <label class="block">
                  <span class="mb-1.5 block text-xs font-medium text-gray-600 dark:text-gray-300">鉴权</span>
                  <select v-model="draft.authType" class="w-full rounded-lg bg-white px-3 py-2 text-sm outline-none ring-1 ring-gray-200 focus:ring-2 focus:ring-blue-500 dark:bg-gray-950 dark:ring-gray-800">
                    <option value="none">None</option>
                    <option value="bearer">Bearer Token</option>
                  </select>
                </label>

                <label class="flex items-end gap-2 rounded-lg px-1 pb-2 text-sm text-gray-700 dark:text-gray-200">
                  <input v-model="draft.enabled" type="checkbox" class="h-4 w-4 rounded border-gray-300 text-blue-600 focus:ring-blue-500" />
                  启用此连接
                </label>

                <label v-if="draft.authType === 'bearer'" class="block md:col-span-2">
                  <span class="mb-1.5 block text-xs font-medium text-gray-600 dark:text-gray-300">Bearer Token</span>
                  <input v-model="draft.bearerToken" type="password" class="w-full rounded-lg bg-white px-3 py-2 text-sm outline-none ring-1 ring-gray-200 focus:ring-2 focus:ring-blue-500 dark:bg-gray-950 dark:ring-gray-800" placeholder="mcp_..." />
                </label>

                <label class="block md:col-span-2">
                  <span class="mb-1.5 block text-xs font-medium text-gray-600 dark:text-gray-300">自定义 Headers JSON</span>
                  <textarea v-model="draft.headersText" rows="4" class="w-full resize-y rounded-lg bg-white px-3 py-2 font-mono text-xs outline-none ring-1 ring-gray-200 focus:ring-2 focus:ring-blue-500 dark:bg-gray-950 dark:ring-gray-800" />
                </label>
                <label class="block md:col-span-2">
                  <span class="mb-1.5 block text-xs font-medium text-gray-600 dark:text-gray-300">工具能力元数据 JSON</span>
                  <textarea
                    v-model="draft.toolMetadataText"
                    rows="6"
                    class="w-full resize-y rounded-lg bg-white px-3 py-2 font-mono text-xs outline-none ring-1 ring-gray-200 focus:ring-2 focus:ring-blue-500 dark:bg-gray-950 dark:ring-gray-800"
                  />
                </label>
              </div>

              <div class="mt-5 flex justify-end">
                <button type="submit" class="rounded-lg bg-black px-4 py-2 text-sm font-medium text-white transition hover:bg-gray-900 disabled:opacity-60 dark:bg-white dark:text-black" :disabled="isSaving">
                  {{ isSaving ? '保存中...' : '保存连接' }}
                </button>
              </div>
            </form>

            <div class="rounded-lg border border-gray-200 bg-white p-5 dark:border-gray-800 dark:bg-gray-950">
              <div class="mb-4 flex items-center justify-between">
                <div class="text-sm font-semibold">已定义连接</div>
                <div class="text-xs text-gray-500">{{ servers.length }} 个服务</div>
              </div>

              <div v-if="isLoading" class="py-8 text-center text-sm text-gray-500">正在加载 MCP 连接...</div>
              <div v-else-if="!servers.length" class="rounded-lg border border-dashed border-gray-200 p-8 text-center text-sm text-gray-500 dark:border-gray-800">
                还没有 MCP 服务，先在左侧新增一个连接。
              </div>
              <div v-else class="space-y-3">
                <article v-for="server in servers" :key="server.id" class="rounded-lg border border-gray-200 p-4 dark:border-gray-800">
                  <div class="flex flex-col gap-3 md:flex-row md:items-start md:justify-between">
                    <div class="min-w-0">
                      <div class="flex flex-wrap items-center gap-2">
                        <h2 class="truncate text-sm font-semibold">{{ server.name }}</h2>
                        <span class="rounded-md px-2 py-0.5 text-[11px]" :class="server.enabled ? 'bg-emerald-100 text-emerald-700 dark:bg-emerald-950 dark:text-emerald-300' : 'bg-gray-100 text-gray-500 dark:bg-gray-900'">
                          {{ server.enabled ? 'Enabled' : 'Disabled' }}
                        </span>
                        <span class="rounded-md bg-gray-100 px-2 py-0.5 text-[11px] text-gray-600 dark:bg-gray-900 dark:text-gray-300">
                          {{ server.lastStatus || 'unknown' }}
                        </span>
                      </div>
                      <div class="mt-1 break-all text-xs text-gray-500 dark:text-gray-400">{{ server.baseUrl }}</div>
                      <div class="mt-2 text-xs text-gray-500 dark:text-gray-400">
                        最近连接：{{ formatTime(server.lastConnectedAt) }}
                        <span v-if="server.lastError" class="ml-2 text-red-500">{{ server.lastError }}</span>
                      </div>
                    </div>

                    <div class="flex flex-wrap gap-2">
                      <button type="button" class="rounded-lg border border-gray-300 px-3 py-1.5 text-xs font-medium hover:border-blue-500 hover:text-blue-600 disabled:opacity-50 dark:border-gray-700" :disabled="isConnecting === server.id || server.enabled === false" @click="connectServer(server)">
                        {{ isConnecting === server.id ? '连接中...' : '连接' }}
                      </button>
                      <button type="button" class="rounded-lg border border-gray-300 px-3 py-1.5 text-xs font-medium hover:border-gray-400 dark:border-gray-700" @click="editServer(server)">
                        编辑
                      </button>
                      <button type="button" class="rounded-lg border border-red-200 px-3 py-1.5 text-xs font-medium text-red-600 hover:bg-red-50 dark:border-red-900 dark:text-red-300 dark:hover:bg-red-950/40" @click="deleteServer(server)">
                        删除
                      </button>
                    </div>
                  </div>
                </article>
              </div>
            </div>
          </section>
        </template>

        <section class="grid gap-5 xl:grid-cols-[0.9fr_1.1fr]">
          <div class="rounded-lg border border-gray-200 bg-white p-5 dark:border-gray-800 dark:bg-gray-950">
            <div class="mb-4 flex items-center justify-between">
              <div class="text-sm font-semibold">工具调用</div>
              <div class="text-xs text-gray-500">{{ tools.length }} 个工具</div>
            </div>

            <div class="grid gap-4">
              <label class="block">
                <span class="mb-1.5 block text-xs font-medium text-gray-600 dark:text-gray-300">MCP 服务</span>
                <select v-model="selectedServerId" class="w-full rounded-lg bg-gray-50 px-3 py-2 text-sm outline-none ring-1 ring-gray-200 focus:ring-2 focus:ring-blue-500 dark:bg-gray-900 dark:ring-gray-800">
                  <option value="">请选择服务</option>
                  <option v-for="server in serverOptions" :key="server.id" :value="server.id">{{ server.name }}</option>
                </select>
              </label>

              <label class="block">
                <span class="mb-1.5 block text-xs font-medium text-gray-600 dark:text-gray-300">工具</span>
                <select v-model="selectedToolName" class="w-full rounded-lg bg-gray-50 px-3 py-2 text-sm outline-none ring-1 ring-gray-200 focus:ring-2 focus:ring-blue-500 dark:bg-gray-900 dark:ring-gray-800">
                  <option value="">请选择工具</option>
                  <option v-for="tool in toolOptions" :key="`${tool.serverId}:${tool.name}`" :value="tool.name">{{ tool.name }}</option>
                </select>
              </label>

              <div v-if="selectedTool" class="rounded-lg bg-gray-50 p-4 dark:bg-gray-900">
                <div class="text-sm font-medium">{{ selectedTool.name }}</div>
                <p class="mt-1 text-xs text-gray-500 dark:text-gray-400">{{ selectedTool.description || '暂无描述' }}</p>
                <div class="mt-3 flex flex-wrap gap-2 text-[11px]">
                  <span class="rounded-md bg-blue-100 px-2 py-0.5 text-blue-700 dark:bg-blue-950 dark:text-blue-300">
                    {{ selectedTool.capability || '未声明 capability' }}
                  </span>
                  <span class="rounded-md px-2 py-0.5" :class="selectedTool.autoInvoke === false ? 'bg-gray-100 text-gray-500 dark:bg-gray-800' : 'bg-emerald-100 text-emerald-700 dark:bg-emerald-950 dark:text-emerald-300'">
                    {{ selectedTool.autoInvoke === false ? 'manual only' : 'auto invoke' }}
                  </span>
                  <span v-if="selectedTool.requires?.length" class="rounded-md bg-amber-100 px-2 py-0.5 text-amber-700 dark:bg-amber-950 dark:text-amber-300">
                    requires: {{ selectedTool.requires.join(', ') }}
                  </span>
                  <span v-if="selectedTool.acceptsTaskIds" class="rounded-md bg-violet-100 px-2 py-0.5 text-violet-700 dark:bg-violet-950 dark:text-violet-300">
                    accepts task ids
                  </span>
                </div>
                <pre v-if="selectedTool.task && Object.keys(selectedTool.task).length" class="mt-3 max-h-40 overflow-auto rounded-lg bg-white p-3 text-xs dark:bg-gray-950">{{ JSON.stringify(selectedTool.task, null, 2) }}</pre>
                <pre class="mt-3 max-h-64 overflow-auto rounded-lg bg-white p-3 text-xs dark:bg-gray-950">{{ JSON.stringify(selectedTool.inputSchema || {}, null, 2) }}</pre>
              </div>

              <label class="block">
                <span class="mb-1.5 block text-xs font-medium text-gray-600 dark:text-gray-300">调用参数 JSON</span>
                <textarea v-model="argsText" rows="8" class="w-full resize-y rounded-lg bg-gray-50 px-3 py-2 font-mono text-xs outline-none ring-1 ring-gray-200 focus:ring-2 focus:ring-blue-500 dark:bg-gray-900 dark:ring-gray-800" />
              </label>

              <button type="button" class="rounded-lg bg-black px-4 py-2 text-sm font-medium text-white transition hover:bg-gray-900 disabled:opacity-60 dark:bg-white dark:text-black" :disabled="isCalling || !selectedServerId || !selectedToolName" @click="callTool">
                {{ isCalling ? '调用中...' : '调用工具' }}
              </button>
            </div>
          </div>

          <div class="rounded-lg border border-gray-200 bg-white p-5 dark:border-gray-800 dark:bg-gray-950">
            <div class="mb-4 text-sm font-semibold">调用结果</div>
            <pre class="min-h-96 overflow-auto rounded-lg bg-gray-950 p-4 text-xs text-gray-100">{{ resultText || '工具调用结果会显示在这里。' }}</pre>
          </div>
        </section>
      </div>
    </main>
  </div>
</template>
