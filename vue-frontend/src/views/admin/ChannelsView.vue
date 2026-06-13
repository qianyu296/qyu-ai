<script setup lang="ts">
import { modelApi } from '@/api/models'
import { openaiApi, type OpenAiUpstreamItem } from '@/api/openai'
import AdminTopNav from '@/components/layout/AdminTopNav.vue'
import { useDialog } from '@/composables/useDialog'
import { useRedirectNavigation } from '@/composables/useRedirectNavigation'
import { useAuthStore } from '@/stores/auth'
import type { ApiError, CreateModelAdminRequest, ModelAdminListItem } from '@/types'
import { computed, onMounted, ref } from 'vue'
import { toast } from 'vue-sonner'

const MODEL_PAGE_SIZE = 50

type JsonObject = Record<string, unknown>
type ChannelDraft = OpenAiUpstreamItem

interface ChannelModelCandidate {
  id: string
  routeId: string
  name: string
  provider: string
  description: string
  profileImageUrl: string
  rawMeta: JsonObject
  isAdded: boolean
}

const authStore = useAuthStore()
const { router } = useRedirectNavigation('/')
const { confirm } = useDialog()

const channels = ref<OpenAiUpstreamItem[]>([])
const defaultChannelId = ref('')
const channelDraft = ref<ChannelDraft | null>(null)
const editorMode = ref<'create' | 'edit'>('create')
const editingChannelId = ref('')
const isLoading = ref(true)
const isSaving = ref(false)
const loadError = ref('')
const existingModelIds = ref<Set<string>>(new Set())
const remoteModels = ref<ChannelModelCandidate[]>([])
const selectedRemoteModelIds = ref<string[]>([])
const isFetchingRemoteModels = ref(false)
const remoteFetchError = ref('')

const enabledChannelCount = computed(() => channels.value.filter((item) => item.enabled !== false).length)
const disabledChannelCount = computed(() => Math.max(channels.value.length - enabledChannelCount.value, 0))
const selectableRemoteModels = computed(() => remoteModels.value.filter((model) => !model.isAdded))
const selectedRemoteModels = computed(() => {
  const selectedIds = new Set(selectedRemoteModelIds.value)
  return remoteModels.value.filter((model) => selectedIds.has(model.id) && !model.isAdded)
})
const areAllRemoteModelsSelected = computed(() => {
  return selectableRemoteModels.value.length > 0
    && selectedRemoteModels.value.length === selectableRemoteModels.value.length
})
const isCreateEditor = computed(() => editorMode.value === 'create')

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

function normalizeChannels(items?: OpenAiUpstreamItem[] | null) {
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

function createChannelDraft(): ChannelDraft {
  return {
    id: `upstream_${Date.now()}`,
    name: '',
    baseUrl: '',
    apiKey: '',
    enabled: true,
  }
}

function resetRemoteModels() {
  remoteModels.value = []
  selectedRemoteModelIds.value = []
  remoteFetchError.value = ''
}

function deriveProvider(baseUrl: string, rawItem: JsonObject) {
  const ownedBy = rawItem.owned_by ?? rawItem.ownedBy
  if (typeof ownedBy === 'string' && ownedBy.trim()) {
    return ownedBy.trim()
  }
  try {
    const host = new URL(baseUrl).hostname.replace(/^api\./, '')
    return host.split('.')[0] || 'openai'
  } catch {
    return 'openai'
  }
}

function mapRemoteModelCandidate(rawItem: JsonObject, channel: OpenAiUpstreamItem): ChannelModelCandidate | null {
  const upstreamModelId = typeof rawItem.id === 'string' ? rawItem.id.trim() : ''
  if (!upstreamModelId) {
    return null
  }

  const meta = rawItem.meta && typeof rawItem.meta === 'object' && !Array.isArray(rawItem.meta)
    ? { ...(rawItem.meta as JsonObject) }
    : {}
  const name = typeof rawItem.name === 'string' && rawItem.name.trim() ? rawItem.name.trim() : upstreamModelId
  const description = typeof meta.description === 'string' ? meta.description : ''
  const profileImageUrl = typeof meta.profile_image_url === 'string' ? meta.profile_image_url : ''
  const routeId = `${channel.id}/${upstreamModelId}`

  return {
    id: upstreamModelId,
    routeId,
    name,
    provider: deriveProvider(channel.baseUrl, rawItem),
    description,
    profileImageUrl,
    rawMeta: meta,
    isAdded: existingModelIds.value.has(routeId),
  }
}

function refreshRemoteModelRouteState(channel: OpenAiUpstreamItem) {
  remoteModels.value = remoteModels.value.map((model) => {
    const routeId = `${channel.id}/${model.id}`
    return {
      ...model,
      routeId,
      isAdded: existingModelIds.value.has(routeId),
    }
  })
  selectedRemoteModelIds.value = selectedRemoteModelIds.value.filter((id) => {
    const model = remoteModels.value.find((item) => item.id === id)
    return model && !model.isAdded
  })
}

async function loadExistingModelIds() {
  const ids = new Set<string>()
  let page = 1
  while (page <= 20) {
    const list: ModelAdminListItem[] = await modelApi.list({ page })
    for (const model of list) {
      ids.add(model.id)
    }
    if (list.length < MODEL_PAGE_SIZE) {
      break
    }
    page += 1
  }
  existingModelIds.value = ids
}

async function loadChannels() {
  isLoading.value = true
  loadError.value = ''

  try {
    const [config] = await Promise.all([
      openaiApi.getConfig(),
      loadExistingModelIds(),
    ])
    channels.value = normalizeChannels(config.OPENAI_UPSTREAMS)
    defaultChannelId.value = config.OPENAI_DEFAULT_UPSTREAM_ID ?? channels.value[0]?.id ?? ''
    channelDraft.value = null
    editorMode.value = 'create'
    editingChannelId.value = ''
    resetRemoteModels()
  } catch (error) {
    channels.value = []
    defaultChannelId.value = ''
    loadError.value = getErrorMessage(error)
  } finally {
    isLoading.value = false
  }
}

async function saveChannelConfig(
  nextChannels = channels.value,
  nextDefaultChannelId = defaultChannelId.value,
  successMessage = '渠道商配置已保存',
) {
  const normalizedChannels = normalizeChannels(nextChannels)
  if (normalizedChannels.length !== nextChannels.length) {
    toast.error('请补全渠道商的 Base URL 和 API Key 后再保存')
    return false
  }

  isSaving.value = true
  try {
    const response = await openaiApi.updateConfig({
      ENABLE_OPENAI_API: normalizedChannels.length > 0,
      OPENAI_API_BASE_URLS: normalizedChannels.map((item) => item.baseUrl),
      OPENAI_API_KEYS: normalizedChannels.map((item) => item.apiKey),
      OPENAI_API_CONFIGS: {},
      OPENAI_UPSTREAMS: normalizedChannels,
      OPENAI_DEFAULT_UPSTREAM_ID: nextDefaultChannelId || normalizedChannels[0]?.id || '',
    })

    channels.value = normalizeChannels(response.OPENAI_UPSTREAMS)
    defaultChannelId.value = response.OPENAI_DEFAULT_UPSTREAM_ID ?? channels.value[0]?.id ?? ''
    toast.success(successMessage)
    return true
  } catch (error) {
    toast.error(getErrorMessage(error))
    return false
  } finally {
    isSaving.value = false
  }
}

function beginAddChannel() {
  editorMode.value = 'create'
  channelDraft.value = createChannelDraft()
  editingChannelId.value = ''
  resetRemoteModels()
}

function closeChannelEditor() {
  channelDraft.value = null
  editorMode.value = 'create'
  editingChannelId.value = ''
  resetRemoteModels()
}

async function fetchRemoteModelsForDraft() {
  if (!channelDraft.value) {
    return
  }

  const [normalized] = normalizeChannels([channelDraft.value])
  if (!normalized) {
    toast.error('请先填写完整的渠道商名称、Base URL 和 API Key')
    return
  }

  isFetchingRemoteModels.value = true
  remoteFetchError.value = ''
  remoteModels.value = []
  selectedRemoteModelIds.value = []

  try {
    await loadExistingModelIds()
    const payload = await openaiApi.previewModelsByUpstream(normalized)
    const data = Array.isArray(payload.data) ? payload.data : []
    remoteModels.value = data
      .filter((item): item is JsonObject => !!item && typeof item === 'object' && !Array.isArray(item))
      .map((item) => mapRemoteModelCandidate(item, normalized))
      .filter((item): item is ChannelModelCandidate => item !== null)

    if (!remoteModels.value.length) {
      remoteFetchError.value = '该渠道没有返回可添加的模型'
      return
    }

    toast.success(`已拉取 ${remoteModels.value.length} 个模型`)
  } catch (error) {
    remoteFetchError.value = getErrorMessage(error)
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

function buildCreatePayloadFromRemoteModel(channel: OpenAiUpstreamItem, model: ChannelModelCandidate): CreateModelAdminRequest {
  const meta: JsonObject = { ...model.rawMeta }
  const params: JsonObject = {
    endpoint: '/v1/chat/completions',
    upstream_id: channel.id,
    model: model.id,
    base_model_id: model.id,
    route_weight: 100,
    base_url: channel.baseUrl,
    api_key: channel.apiKey,
  }

  if (model.description) { meta.description = model.description }
  if (model.profileImageUrl) { meta.profile_image_url = model.profileImageUrl }

  return {
    id: `${channel.id}/${model.id}`,
    name: model.name,
    provider: model.provider || channel.name || 'openai',
    upstreamId: channel.id,
    baseModelId: model.id,
    description: model.description || null,
    profileImageUrl: model.profileImageUrl || null,
    meta,
    params,
    accessGrants: [],
    isActive: true,
  }
}

function resolveNextDefaultChannelId(nextChannels: OpenAiUpstreamItem[], fallbackDefaultId: string) {
  const activeChannels = nextChannels.filter((channel) => channel.enabled !== false)
  if (activeChannels.some((channel) => channel.id === fallbackDefaultId)) {
    return fallbackDefaultId
  }
  return activeChannels[0]?.id ?? ''
}

async function importSelectedModels(channel: OpenAiUpstreamItem) {
  if (!selectedRemoteModels.value.length) {
    return 0
  }

  const results = await Promise.allSettled(
    selectedRemoteModels.value.map((model) => modelApi.create(buildCreatePayloadFromRemoteModel(channel, model)))
  )
  const successCount = results.filter((result) => result.status === 'fulfilled').length
  const failedResult = results.find((result) => result.status === 'rejected')

  await loadExistingModelIds()
  refreshRemoteModelRouteState(channel)

  if (failedResult && failedResult.status === 'rejected') {
    toast.error(getErrorMessage(failedResult.reason))
  }
  return successCount
}

async function saveEditorChannel() {
  if (!channelDraft.value) {
    return
  }

  const [normalized] = normalizeChannels([channelDraft.value])
  if (!normalized) {
    toast.error('请填写完整的渠道商名称、Base URL 和 API Key')
    return
  }
  const createMode = isCreateEditor.value
  if (!createMode && normalized.id !== editingChannelId.value) {
    toast.error('渠道商 ID 已绑定模型路由，编辑时不能修改')
    return
  }
  const duplicatedChannel = channels.value.some((channel) => {
    return channel.id === normalized.id && (createMode || channel.id !== editingChannelId.value)
  })
  if (duplicatedChannel) {
    toast.error('渠道商 ID 已存在，请更换后再保存')
    return
  }
  refreshRemoteModelRouteState(normalized)
  const shouldImportModels = normalized.enabled !== false && selectedRemoteModels.value.length > 0

  const nextChannels = createMode
    ? [...channels.value, normalized]
    : channels.value.map((channel) => (channel.id === editingChannelId.value ? normalized : channel))
  const preferredDefaultChannelId = !createMode && defaultChannelId.value === editingChannelId.value
    ? normalized.id
    : defaultChannelId.value || normalized.id
  const nextDefaultChannelId = resolveNextDefaultChannelId(nextChannels, preferredDefaultChannelId)

  const saved = await saveChannelConfig(
    nextChannels,
    nextDefaultChannelId,
    shouldImportModels
      ? '渠道商已保存，正在添加模型'
      : createMode ? '渠道商已新增' : '渠道商已更新',
  )
  if (saved) {
    const importedCount = shouldImportModels ? await importSelectedModels(normalized) : 0
    if (importedCount > 0) {
      toast.success(`渠道商已保存，并添加 ${importedCount} 个模型`)
    } else if (selectedRemoteModels.value.length && normalized.enabled === false) {
      toast.info('渠道商已禁用，本次未添加所选模型')
    }
    closeChannelEditor()
  }
}

function beginEditChannel(id: string) {
  const target = channels.value.find((item) => item.id === id)
  if (!target) {
    return
  }

  editorMode.value = 'edit'
  editingChannelId.value = id
  channelDraft.value = {
    id: target.id,
    name: target.name,
    baseUrl: target.baseUrl,
    apiKey: target.apiKey,
    enabled: target.enabled !== false,
  }
  resetRemoteModels()
}

async function removeChannel(id: string) {
  const target = channels.value.find((item) => item.id === id)
  const confirmed = await confirm({
    title: '删除渠道商',
    description: `确认删除渠道商“${target?.name ?? id}”吗？删除后模型拉取、加权路由和 Embedding 选择将不能再使用这个渠道。`,
    confirmLabel: '确认删除',
    cancelLabel: '取消',
    tone: 'danger',
  })
  if (!confirmed) {
    return
  }

  const nextChannels = channels.value.filter((item) => item.id !== id)
  const nextDefaultChannelId = defaultChannelId.value === id
    ? nextChannels[0]?.id ?? ''
    : defaultChannelId.value
  const saved = await saveChannelConfig(nextChannels, nextDefaultChannelId, '渠道商已删除')
  if (saved && editingChannelId.value === id) {
    editingChannelId.value = ''
  }
}

async function setDefaultChannel(id: string) {
  await saveChannelConfig(channels.value, id, '默认渠道商已更新')
}

async function toggleChannelEnabled(item: OpenAiUpstreamItem) {
  const nextEnabled = item.enabled === false
  const nextChannels = channels.value.map((channel) => (
    channel.id === item.id
      ? { ...channel, enabled: nextEnabled }
      : channel
  ))
  const nextDefaultChannelId = resolveNextDefaultChannelId(nextChannels, defaultChannelId.value)
  await saveChannelConfig(nextChannels, nextDefaultChannelId, nextEnabled ? '渠道商已启用' : '渠道商已禁用')
}

onMounted(() => {
  if (!authStore.canAccessAdmin) {
    void router.replace('/')
    return
  }

  void loadChannels()
})
</script>

<template>
  <div class="flex h-full w-full flex-col bg-gray-50 dark:bg-gray-950">
    <AdminTopNav />

    <main class="mx-auto flex h-full w-full max-w-7xl flex-col gap-4 px-4 py-4 lg:px-6">
      <!-- Header Section -->
      <section class="rounded-xl border border-gray-200 bg-white shadow-sm dark:border-gray-800 dark:bg-gray-900">
        <div class="flex flex-col gap-3 border-b border-gray-200 px-4 py-4 dark:border-gray-800 lg:flex-row lg:items-start lg:justify-between">
          <div>
            <div class="text-xs font-semibold uppercase tracking-[0.14em] text-gray-400 dark:text-gray-500">Infrastructure Admin</div>
            <h1 class="mt-2 text-2xl font-semibold text-gray-900 dark:text-gray-100">渠道商管理</h1>
            <p class="mt-2 max-w-2xl text-sm leading-6 text-gray-500 dark:text-gray-400">
              高效维护 OpenAI 兼容供应商与默认渠道。新增渠道时支持即时拉取并自动化导入模型广场。
            </p>
          </div>
          <button
            type="button"
            class="rounded-lg bg-slate-900 px-4 py-2.5 text-sm font-medium text-white transition hover:bg-slate-800 disabled:cursor-not-allowed disabled:opacity-60 dark:bg-white dark:text-slate-900 dark:hover:bg-gray-100"
            :disabled="isSaving"
            @click="beginAddChannel"
          >
            新增渠道商
          </button>
        </div>
      </section>

      <!-- Stats Grid -->
      <section class="grid gap-4 md:grid-cols-3">
        <div class="rounded-xl border border-gray-200 bg-white p-4 shadow-sm dark:border-gray-800 dark:bg-gray-900">
          <div class="text-xs uppercase tracking-[0.12em] text-gray-400">渠道商总数</div>
          <div class="mt-2 text-2xl font-semibold text-gray-900 dark:text-gray-100">{{ channels.length }}</div>
        </div>
        <div class="rounded-xl border border-emerald-200 bg-emerald-50 p-4 shadow-sm dark:border-emerald-900/60 dark:bg-emerald-950/20">
          <div class="text-xs uppercase tracking-[0.12em] text-emerald-600 dark:text-emerald-300">已启用</div>
          <div class="mt-2 text-2xl font-semibold text-emerald-900 dark:text-emerald-100">{{ enabledChannelCount }}</div>
        </div>
        <div class="rounded-xl border border-slate-200 bg-slate-50 p-4 shadow-sm dark:border-slate-800 dark:bg-gray-900">
          <div class="text-xs uppercase tracking-[0.12em] text-slate-500 dark:text-slate-400">已禁用</div>
          <div class="mt-2 text-2xl font-semibold text-slate-900 dark:text-slate-100">{{ disabledChannelCount }}</div>
        </div>
      </section>

      <div v-if="loadError" class="rounded-xl border border-red-200 bg-red-50 px-4 py-3 text-sm text-red-700 dark:border-red-900/50 dark:bg-red-950/30 dark:text-red-300">
        {{ loadError }}
      </div>

      <div v-if="isLoading" class="rounded-xl border border-gray-200 bg-white px-4 py-8 text-center text-sm text-gray-500 dark:border-gray-800 dark:bg-gray-900 dark:text-gray-400">
        正在同步渠道数据...
      </div>

      <!-- Main Content Area -->
      <section v-else class="rounded-xl border border-gray-200 bg-white shadow-sm dark:border-gray-800 dark:bg-gray-900">
        <div class="border-b border-gray-200 px-4 py-3 dark:border-gray-800">
          <h2 class="text-base font-semibold text-gray-900 dark:text-gray-100">渠道商列表</h2>
        </div>

        <div v-if="!channels.length" class="px-4 py-12 text-center text-sm text-gray-500 dark:text-gray-400">
          尚未配置任何渠道商
        </div>

        <div v-else class="overflow-x-auto">
          <table class="min-w-full divide-y divide-gray-200 text-sm dark:divide-gray-800">
            <thead class="bg-gray-50 text-left text-xs font-semibold uppercase tracking-[0.12em] text-gray-500 dark:bg-gray-950/70 dark:text-gray-400">
              <tr>
                <th class="px-4 py-3">渠道名称</th>
                <th class="px-4 py-3">状态</th>
                <th class="px-4 py-3">Base URL</th>
                <th class="px-4 py-3">ID</th>
                <th class="px-4 py-3 text-right">操作</th>
              </tr>
            </thead>
            <tbody class="divide-y divide-gray-200 dark:divide-gray-800">
              <tr
                v-for="item in channels"
                :key="item.id"
                class="hover:bg-gray-50 dark:hover:bg-gray-950/40"
              >
                <td class="px-4 py-4">
                  <div class="flex items-center gap-2">
                    <span class="font-medium text-gray-900 dark:text-gray-100">{{ item.name }}</span>
                    <span
                      v-if="defaultChannelId === item.id"
                      class="rounded-full bg-blue-50 px-2 py-0.5 text-[10px] font-bold uppercase tracking-wider text-blue-600 dark:bg-blue-500/10 dark:text-blue-400"
                    >
                      Default
                    </span>
                  </div>
                </td>
                <td class="px-4 py-4">
                  <span
                    class="inline-flex rounded-full border px-2.5 py-1 text-xs font-medium"
                    :class="item.enabled !== false
                      ? 'border-emerald-200 bg-emerald-50 text-emerald-700 dark:border-emerald-900/60 dark:bg-emerald-950/30 dark:text-emerald-200'
                      : 'border-slate-200 bg-slate-100 text-slate-700 dark:border-slate-700 dark:bg-slate-800 dark:text-slate-200'"
                  >
                    {{ item.enabled !== false ? '已启用' : '已禁用' }}
                  </span>
                </td>
                <td class="px-4 py-4 font-mono text-xs text-gray-500 dark:text-gray-400">
                  {{ item.baseUrl }}
                </td>
                <td class="px-4 py-4 font-mono text-xs text-gray-400 dark:text-gray-600">
                  {{ item.id }}
                </td>
                <td class="px-4 py-4 text-right">
                  <div class="flex items-center justify-end gap-2">
                    <button
                      type="button"
                      class="rounded-lg border border-gray-300 px-3 py-1.5 text-xs font-medium text-gray-700 transition hover:border-blue-500 hover:text-blue-600 dark:border-gray-700 dark:text-gray-200"
                      :disabled="isSaving || defaultChannelId === item.id"
                      @click="setDefaultChannel(item.id)"
                    >
                      默认
                    </button>
                    <button
                      type="button"
                      class="rounded-lg border border-gray-300 px-3 py-1.5 text-xs font-medium transition disabled:opacity-30 dark:border-gray-700"
                      :class="item.enabled !== false
                        ? 'text-amber-600 hover:border-amber-500 hover:text-amber-600'
                        : 'text-emerald-600 hover:border-emerald-500 hover:text-emerald-600'"
                      :disabled="isSaving"
                      @click="toggleChannelEnabled(item)"
                    >
                      {{ item.enabled !== false ? '禁用' : '启用' }}
                    </button>
                    <button
                      type="button"
                      class="rounded-lg border border-gray-300 px-3 py-1.5 text-xs font-medium text-gray-700 transition hover:border-gray-500 dark:border-gray-700 dark:text-gray-200"
                      :disabled="isSaving"
                      @click="beginEditChannel(item.id)"
                    >
                      编辑
                    </button>
                    <button
                      type="button"
                      class="rounded-lg border border-red-200 px-3 py-1.5 text-xs font-medium text-red-600 transition hover:border-red-500 dark:border-red-900/60 dark:text-red-400"
                      :disabled="isSaving"
                      @click="removeChannel(item.id)"
                    >
                      删除
                    </button>
                  </div>
                </td>
              </tr>
            </tbody>
          </table>
        </div>
      </section>
    </main>

    <!-- Channel Editor Modal -->
    <Teleport to="body">
      <div
        v-if="channelDraft"
        class="fixed inset-0 z-50 flex items-center justify-center bg-gray-950/40 px-4 py-6 backdrop-blur-sm"
      >
        <section
          class="flex max-h-[92vh] w-full max-w-2xl flex-col overflow-hidden rounded-xl border border-gray-200 bg-white shadow-2xl dark:border-gray-800 dark:bg-gray-900"
          role="dialog"
          aria-modal="true"
        >
          <!-- Modal Header -->
          <header class="flex items-center justify-between border-b border-gray-200 px-6 py-4 dark:border-gray-800">
            <div>
              <h2 class="text-lg font-semibold text-gray-900 dark:text-gray-100">
                {{ isCreateEditor ? '新增渠道商' : '编辑渠道商' }}
              </h2>
              <p class="mt-0.5 text-sm text-gray-500 dark:text-gray-400">
                {{ isCreateEditor ? '自动化同步远端模型至模型广场' : '更新渠道连接信息与模型映射' }}
              </p>
            </div>
            <button
              type="button"
              class="rounded-md p-1 text-gray-400 transition hover:bg-gray-100 hover:text-gray-600 dark:hover:bg-gray-800 dark:hover:text-gray-300"
              @click="closeChannelEditor"
            >
              <svg viewBox="0 0 20 20" fill="none" stroke="currentColor" stroke-width="2.5" class="h-5 w-5">
                <path d="M5 5l10 10M15 5 5 15" stroke-linecap="round" />
              </svg>
            </button>
          </header>

          <!-- Modal Body -->
          <div class="overflow-y-auto px-6 py-5">
            <div class="grid gap-4">
              <div class="grid gap-4 sm:grid-cols-2">
                <label class="block">
                  <span class="mb-1.5 block text-sm font-medium text-gray-700 dark:text-gray-200">渠道商 ID</span>
                  <input
                    v-model="channelDraft.id"
                    type="text"
                    class="w-full rounded-lg border border-gray-300 bg-white px-3 py-2 text-sm text-gray-900 outline-none focus:border-blue-500 focus:ring-2 focus:ring-blue-500/15 disabled:bg-gray-100 disabled:text-gray-500 dark:border-gray-700 dark:bg-gray-950 dark:text-gray-100"
                    :disabled="!isCreateEditor"
                    placeholder="例如：openai-main"
                  />
                </label>

                <label class="block">
                  <span class="mb-1.5 block text-sm font-medium text-gray-700 dark:text-gray-200">渠道商名称</span>
                  <input
                    v-model="channelDraft.name"
                    type="text"
                    class="w-full rounded-lg border border-gray-300 bg-white px-3 py-2 text-sm text-gray-900 outline-none focus:border-blue-500 focus:ring-2 focus:ring-blue-500/15 dark:border-gray-700 dark:bg-gray-950 dark:text-gray-100"
                    placeholder="例如：官方 OpenAI"
                  />
                </label>
              </div>

              <label class="flex items-center gap-3 rounded-lg border border-gray-200 bg-gray-50 px-3 py-2.5 text-sm text-gray-700 dark:border-gray-800 dark:bg-gray-950/60 dark:text-gray-200">
                <input v-model="channelDraft.enabled" type="checkbox" class="h-4 w-4 accent-blue-600" />
                启用此渠道
              </label>

              <label class="block">
                <span class="mb-1.5 block text-sm font-medium text-gray-700 dark:text-gray-200">Base URL</span>
                <input
                  v-model="channelDraft.baseUrl"
                  type="text"
                  class="w-full rounded-lg border border-gray-300 bg-white px-3 py-2 text-sm text-gray-900 outline-none focus:border-blue-500 focus:ring-2 focus:ring-blue-500/15 dark:border-gray-700 dark:bg-gray-950 dark:text-gray-100"
                  placeholder="https://api.example.com/v1"
                />
              </label>

              <label class="block">
                <span class="mb-1.5 block text-sm font-medium text-gray-700 dark:text-gray-200">API Key</span>
                <input
                  v-model="channelDraft.apiKey"
                  type="password"
                  class="w-full rounded-lg border border-gray-300 bg-white px-3 py-2 text-sm text-gray-900 outline-none focus:border-blue-500 focus:ring-2 focus:ring-blue-500/15 dark:border-gray-700 dark:bg-gray-950 dark:text-gray-100"
                  placeholder="sk-..."
                />
              </label>

              <!-- Remote Models Section -->
              <div class="mt-2 space-y-3 rounded-lg border border-blue-100 bg-blue-50/40 p-4 dark:border-blue-900/40 dark:bg-blue-950/20">
                <div class="flex flex-col gap-3 sm:flex-row sm:items-start sm:justify-between">
                  <div>
                    <h3 class="text-sm font-semibold text-gray-900 dark:text-gray-100">可添加模型</h3>
                    <p class="mt-0.5 text-xs text-gray-500 dark:text-gray-400">从当前渠道即时拉取远端模型库</p>
                  </div>
                  <div class="flex gap-2">
                    <button
                      type="button"
                      class="rounded-lg border border-gray-300 bg-white px-3 py-1.5 text-xs font-medium text-gray-700 hover:bg-gray-50 disabled:opacity-30 dark:border-gray-700 dark:bg-gray-900 dark:text-gray-200"
                      :disabled="isFetchingRemoteModels"
                      @click="fetchRemoteModelsForDraft"
                    >
                      {{ isFetchingRemoteModels ? '拉取中...' : '拉取模型' }}
                    </button>
                    <button
                      v-if="remoteModels.length"
                      type="button"
                      class="rounded-lg border border-gray-300 bg-white px-3 py-1.5 text-xs font-medium text-gray-700 hover:bg-gray-50 disabled:opacity-30 dark:border-gray-700 dark:bg-gray-900 dark:text-gray-200"
                      :disabled="!selectableRemoteModels.length"
                      @click="toggleSelectAllRemoteModels"
                    >
                      {{ areAllRemoteModelsSelected ? '清空选择' : '全选可用' }}
                    </button>
                  </div>
                </div>

                <div v-if="remoteFetchError" class="rounded-md border border-red-200 bg-red-50 px-3 py-2 text-xs text-red-600 dark:border-red-900 dark:bg-red-950/40 dark:text-red-300">
                  {{ remoteFetchError }}
                </div>

                <div v-else-if="remoteModels.length" class="overflow-hidden rounded-lg border border-gray-200 bg-white dark:border-gray-800 dark:bg-gray-950">
                  <div class="max-h-60 divide-y divide-gray-100 overflow-y-auto dark:divide-gray-800">
                    <label
                      v-for="model in remoteModels"
                      :key="model.id"
                      class="flex cursor-pointer items-center gap-3 px-3 py-2 transition hover:bg-gray-50 dark:hover:bg-gray-900/50"
                      :class="model.isAdded ? 'opacity-50 grayscale cursor-not-allowed' : ''"
                    >
                      <input
                        :checked="selectedRemoteModelIds.includes(model.id)"
                        :disabled="model.isAdded"
                        type="checkbox"
                        class="h-4 w-4 accent-blue-600"
                        @change="toggleRemoteSelection(model.id)"
                      />
                      <div class="min-w-0 flex-1">
                        <div class="flex items-center gap-2">
                          <span class="truncate text-sm font-medium text-gray-900 dark:text-gray-100">{{ model.name }}</span>
                          <span v-if="model.isAdded" class="text-[10px] font-bold text-emerald-600 uppercase">已存在</span>
                        </div>
                        <div class="truncate font-mono text-[10px] text-gray-400">{{ model.routeId }}</div>
                      </div>
                      <span class="shrink-0 text-[10px] font-bold text-gray-400 uppercase">{{ model.provider }}</span>
                    </label>
                  </div>
                </div>
              </div>
            </div>
          </div>

          <!-- Modal Footer -->
          <footer class="flex items-center justify-end gap-3 border-t border-gray-200 px-6 py-4 dark:border-gray-800">
            <button
              type="button"
              class="rounded-lg border border-gray-300 px-4 py-2 text-sm font-medium text-gray-700 transition hover:bg-gray-50 dark:border-gray-700 dark:text-gray-200"
              @click="closeChannelEditor"
            >
              取消
            </button>
            <button
              type="button"
              class="rounded-lg bg-slate-900 px-6 py-2 text-sm font-medium text-white transition hover:bg-slate-800 disabled:opacity-50 dark:bg-white dark:text-slate-900 dark:hover:bg-gray-100"
              :disabled="isSaving"
              @click="saveEditorChannel"
            >
              {{ isSaving ? '保存中...' : (selectedRemoteModels.length && channelDraft.enabled !== false ? `同步并添加 ${selectedRemoteModels.length} 个模型` : '确认保存') }}
            </button>
          </footer>
        </section>
      </div>
    </Teleport>
  </div>
</template>

<style scoped>
.scrollbar-none::-webkit-scrollbar {
  display: none;
}
.scrollbar-none {
  -ms-overflow-style: none;
  scrollbar-width: none;
}
</style>
