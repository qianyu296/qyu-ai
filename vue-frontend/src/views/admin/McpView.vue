<script setup lang="ts">
import { mcpApi, type McpServerItem, type McpToolItem } from '@/api/mcp'
import AdminTopNav from '@/components/layout/AdminTopNav.vue'
import type { ApiError } from '@/types'
import { computed, onMounted, ref } from 'vue'
import { toast } from 'vue-sonner'

type ServerDraft = Partial<McpServerItem> & {
  headersText: string
}

withDefaults(defineProps<{
  embedded?: boolean
}>(), {
  embedded: false,
})

const servers = ref<McpServerItem[]>([])
const tools = ref<McpToolItem[]>([])
const selectedServerId = ref('')
const selectedToolName = ref('')
const argsText = ref('{}')
const resultText = ref('')
const isLoading = ref(true)
const isSaving = ref(false)
const isConnecting = ref('')
const isRefreshingTools = ref(false)
const isCalling = ref(false)
const draft = ref<ServerDraft>(createDraft())

const selectedTool = computed(() => tools.value.find((tool) => (
  tool.serverId === selectedServerId.value && tool.name === selectedToolName.value
)))

const serverOptions = computed(() => servers.value.filter((server) => server.enabled !== false))
const toolOptions = computed(() => tools.value.filter((tool) => tool.serverId === selectedServerId.value))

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

async function loadServers() {
  isLoading.value = true
  try {
    servers.value = await mcpApi.listServers()
    if (!selectedServerId.value && servers.value.length) {
      selectedServerId.value = servers.value[0].id
    }
  } catch (error) {
    toast.error(getErrorMessage(error))
  } finally {
    isLoading.value = false
  }
}

async function refreshTools() {
  isRefreshingTools.value = true
  try {
    tools.value = await mcpApi.listTools(true)
    if (!selectedToolName.value && toolOptions.value.length) {
      selectedToolName.value = toolOptions.value[0].name
    }
    toast.success(`已发现 ${tools.value.length} 个 MCP 工具`)
  } catch (error) {
    toast.error(getErrorMessage(error))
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
      selectedServerId.value = servers.value[0]?.id ?? ''
    }
    toast.success('MCP 连接已删除')
  } catch (error) {
    toast.error(getErrorMessage(error))
  }
}

async function connectServer(server: McpServerItem) {
  isConnecting.value = server.id
  try {
    const response = await mcpApi.connect(server.id)
    if (response.success) {
      tools.value = [
        ...tools.value.filter((tool) => tool.serverId !== server.id),
        ...response.tools,
      ]
      selectedServerId.value = server.id
      if (response.tools.length) {
        selectedToolName.value = response.tools[0].name
      }
      toast.success(`连接成功，发现 ${response.toolCount} 个工具`)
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
    const response = await mcpApi.callTool(selectedServerId.value, selectedToolName.value, args)
    resultText.value = JSON.stringify(response.result, null, 2)
    toast.success(response.message || '工具调用成功')
  } catch (error) {
    toast.error(getErrorMessage(error))
  } finally {
    isCalling.value = false
  }
}

function formatTime(timestamp?: number) {
  if (!timestamp) {
    return '-'
  }
  return new Date(timestamp * 1000).toLocaleString()
}

onMounted(async () => {
  await loadServers()
  await refreshTools().catch(() => undefined)
})
</script>

<template>
  <div
    class="flex h-full min-h-0 flex-col text-gray-900 dark:text-gray-100"
    :class="embedded ? '' : 'bg-white dark:bg-gray-950'"
  >
    <AdminTopNav v-if="!embedded" />

    <main class="min-h-0 flex-1 overflow-y-auto" :class="embedded ? '' : 'px-4 py-5 lg:px-8'">
      <div class="mx-auto flex max-w-7xl flex-col gap-5" :class="embedded ? '' : ''">
        <header class="flex flex-col gap-3 sm:flex-row sm:items-end sm:justify-between">
          <div>
            <h1 class="text-xl font-semibold">MCP 工具连接</h1>
            <p class="mt-1 text-sm text-gray-500 dark:text-gray-400">
              管理外部 Streamable HTTP MCP 服务，发现工具并发起工具调用。
            </p>
          </div>
          <button
            type="button"
            class="rounded-full border border-gray-300 px-4 py-2 text-sm font-medium transition hover:border-gray-400 dark:border-gray-700"
            :disabled="isRefreshingTools"
            @click="refreshTools"
          >
            {{ isRefreshingTools ? '刷新中...' : '刷新工具' }}
          </button>
        </header>

        <section class="grid gap-5 xl:grid-cols-[0.95fr_1.05fr]">
          <form class="rounded-2xl border border-gray-200 bg-gray-50/70 p-5 dark:border-gray-800 dark:bg-gray-900/40" @submit.prevent="saveServer">
            <div class="mb-4 flex items-center justify-between">
              <div class="text-sm font-semibold">{{ draft.id ? '编辑连接' : '新增连接' }}</div>
              <button type="button" class="text-xs text-gray-500 hover:text-gray-900 dark:hover:text-white" @click="draft = createDraft()">
                清空
              </button>
            </div>

            <div class="grid gap-4 md:grid-cols-2">
              <label class="block">
                <span class="mb-1.5 block text-xs font-medium text-gray-600 dark:text-gray-300">名称</span>
                <input v-model="draft.name" class="w-full rounded-xl bg-white px-3 py-2 text-sm outline-none ring-1 ring-gray-200 focus:ring-2 focus:ring-blue-500 dark:bg-gray-950 dark:ring-gray-800" placeholder="Filesystem MCP" />
              </label>

              <label class="block">
                <span class="mb-1.5 block text-xs font-medium text-gray-600 dark:text-gray-300">超时秒数</span>
                <input v-model.number="draft.timeoutSeconds" type="number" min="3" max="300" class="w-full rounded-xl bg-white px-3 py-2 text-sm outline-none ring-1 ring-gray-200 focus:ring-2 focus:ring-blue-500 dark:bg-gray-950 dark:ring-gray-800" />
              </label>

              <label class="block md:col-span-2">
                <span class="mb-1.5 block text-xs font-medium text-gray-600 dark:text-gray-300">MCP HTTP Endpoint</span>
                <input v-model="draft.baseUrl" class="w-full rounded-xl bg-white px-3 py-2 text-sm outline-none ring-1 ring-gray-200 focus:ring-2 focus:ring-blue-500 dark:bg-gray-950 dark:ring-gray-800" placeholder="https://example.com/mcp" />
              </label>

              <label class="block">
                <span class="mb-1.5 block text-xs font-medium text-gray-600 dark:text-gray-300">鉴权</span>
                <select v-model="draft.authType" class="w-full rounded-xl bg-white px-3 py-2 text-sm outline-none ring-1 ring-gray-200 focus:ring-2 focus:ring-blue-500 dark:bg-gray-950 dark:ring-gray-800">
                  <option value="none">None</option>
                  <option value="bearer">Bearer Token</option>
                </select>
              </label>

              <label class="flex items-end gap-2 rounded-xl px-1 pb-2 text-sm text-gray-700 dark:text-gray-200">
                <input v-model="draft.enabled" type="checkbox" class="h-4 w-4 rounded border-gray-300 text-blue-600 focus:ring-blue-500" />
                启用此连接
              </label>

              <label v-if="draft.authType === 'bearer'" class="block md:col-span-2">
                <span class="mb-1.5 block text-xs font-medium text-gray-600 dark:text-gray-300">Bearer Token</span>
                <input v-model="draft.bearerToken" type="password" class="w-full rounded-xl bg-white px-3 py-2 text-sm outline-none ring-1 ring-gray-200 focus:ring-2 focus:ring-blue-500 dark:bg-gray-950 dark:ring-gray-800" placeholder="mcp_..." />
              </label>

              <label class="block md:col-span-2">
                <span class="mb-1.5 block text-xs font-medium text-gray-600 dark:text-gray-300">自定义 Headers JSON</span>
                <textarea v-model="draft.headersText" rows="4" class="w-full resize-y rounded-xl bg-white px-3 py-2 font-mono text-xs outline-none ring-1 ring-gray-200 focus:ring-2 focus:ring-blue-500 dark:bg-gray-950 dark:ring-gray-800" />
              </label>
            </div>

            <div class="mt-5 flex justify-end">
              <button type="submit" class="rounded-full bg-black px-4 py-2 text-sm font-medium text-white transition hover:bg-gray-900 disabled:opacity-60 dark:bg-white dark:text-black" :disabled="isSaving">
                {{ isSaving ? '保存中...' : '保存连接' }}
              </button>
            </div>
          </form>

          <div class="rounded-2xl border border-gray-200 bg-white p-5 dark:border-gray-800 dark:bg-gray-950">
            <div class="mb-4 flex items-center justify-between">
              <div class="text-sm font-semibold">已定义连接</div>
              <div class="text-xs text-gray-500">{{ servers.length }} 个服务</div>
            </div>

            <div v-if="isLoading" class="py-8 text-center text-sm text-gray-500">正在加载 MCP 连接...</div>
            <div v-else-if="!servers.length" class="rounded-2xl border border-dashed border-gray-200 p-8 text-center text-sm text-gray-500 dark:border-gray-800">
              还没有 MCP 服务，先在左侧新增一个连接。
            </div>
            <div v-else class="space-y-3">
              <article v-for="server in servers" :key="server.id" class="rounded-2xl border border-gray-200 p-4 dark:border-gray-800">
                <div class="flex flex-col gap-3 md:flex-row md:items-start md:justify-between">
                  <div class="min-w-0">
                    <div class="flex flex-wrap items-center gap-2">
                      <h2 class="truncate text-sm font-semibold">{{ server.name }}</h2>
                      <span class="rounded-full px-2 py-0.5 text-[11px]" :class="server.enabled ? 'bg-emerald-100 text-emerald-700 dark:bg-emerald-950 dark:text-emerald-300' : 'bg-gray-100 text-gray-500 dark:bg-gray-900'">
                        {{ server.enabled ? 'Enabled' : 'Disabled' }}
                      </span>
                      <span class="rounded-full bg-gray-100 px-2 py-0.5 text-[11px] text-gray-600 dark:bg-gray-900 dark:text-gray-300">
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
                    <button type="button" class="rounded-full border border-gray-300 px-3 py-1.5 text-xs font-medium hover:border-blue-500 hover:text-blue-600 dark:border-gray-700" :disabled="isConnecting === server.id" @click="connectServer(server)">
                      {{ isConnecting === server.id ? '连接中...' : '连接' }}
                    </button>
                    <button type="button" class="rounded-full border border-gray-300 px-3 py-1.5 text-xs font-medium hover:border-gray-400 dark:border-gray-700" @click="editServer(server)">
                      编辑
                    </button>
                    <button type="button" class="rounded-full border border-red-200 px-3 py-1.5 text-xs font-medium text-red-600 hover:bg-red-50 dark:border-red-900 dark:text-red-300 dark:hover:bg-red-950/40" @click="deleteServer(server)">
                      删除
                    </button>
                  </div>
                </div>
              </article>
            </div>
          </div>
        </section>

        <section class="grid gap-5 xl:grid-cols-[0.9fr_1.1fr]">
          <div class="rounded-2xl border border-gray-200 bg-white p-5 dark:border-gray-800 dark:bg-gray-950">
            <div class="mb-4 flex items-center justify-between">
              <div class="text-sm font-semibold">工具调用</div>
              <div class="text-xs text-gray-500">{{ tools.length }} 个工具</div>
            </div>

            <div class="grid gap-4">
              <label class="block">
                <span class="mb-1.5 block text-xs font-medium text-gray-600 dark:text-gray-300">MCP 服务</span>
                <select v-model="selectedServerId" class="w-full rounded-xl bg-gray-50 px-3 py-2 text-sm outline-none ring-1 ring-gray-200 focus:ring-2 focus:ring-blue-500 dark:bg-gray-900 dark:ring-gray-800">
                  <option value="">请选择服务</option>
                  <option v-for="server in serverOptions" :key="server.id" :value="server.id">{{ server.name }}</option>
                </select>
              </label>

              <label class="block">
                <span class="mb-1.5 block text-xs font-medium text-gray-600 dark:text-gray-300">工具</span>
                <select v-model="selectedToolName" class="w-full rounded-xl bg-gray-50 px-3 py-2 text-sm outline-none ring-1 ring-gray-200 focus:ring-2 focus:ring-blue-500 dark:bg-gray-900 dark:ring-gray-800">
                  <option value="">请选择工具</option>
                  <option v-for="tool in toolOptions" :key="`${tool.serverId}:${tool.name}`" :value="tool.name">{{ tool.name }}</option>
                </select>
              </label>

              <div v-if="selectedTool" class="rounded-2xl bg-gray-50 p-4 dark:bg-gray-900">
                <div class="text-sm font-medium">{{ selectedTool.name }}</div>
                <p class="mt-1 text-xs text-gray-500 dark:text-gray-400">{{ selectedTool.description || '暂无描述' }}</p>
                <pre class="mt-3 max-h-64 overflow-auto rounded-xl bg-white p-3 text-xs dark:bg-gray-950">{{ JSON.stringify(selectedTool.inputSchema || {}, null, 2) }}</pre>
              </div>

              <label class="block">
                <span class="mb-1.5 block text-xs font-medium text-gray-600 dark:text-gray-300">调用参数 JSON</span>
                <textarea v-model="argsText" rows="8" class="w-full resize-y rounded-xl bg-gray-50 px-3 py-2 font-mono text-xs outline-none ring-1 ring-gray-200 focus:ring-2 focus:ring-blue-500 dark:bg-gray-900 dark:ring-gray-800" />
              </label>

              <button type="button" class="rounded-full bg-black px-4 py-2 text-sm font-medium text-white transition hover:bg-gray-900 disabled:opacity-60 dark:bg-white dark:text-black" :disabled="isCalling" @click="callTool">
                {{ isCalling ? '调用中...' : '调用工具' }}
              </button>
            </div>
          </div>

          <div class="rounded-2xl border border-gray-200 bg-white p-5 dark:border-gray-800 dark:bg-gray-950">
            <div class="mb-4 text-sm font-semibold">调用结果</div>
            <pre class="min-h-96 overflow-auto rounded-2xl bg-gray-950 p-4 text-xs text-gray-100">{{ resultText || '工具调用结果会显示在这里。' }}</pre>
          </div>
        </section>
      </div>
    </main>
  </div>
</template>
