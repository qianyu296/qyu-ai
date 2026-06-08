<script setup lang="ts">
import { mcpApi, type McpServerItem } from '@/api/mcp'
import type { ApiError } from '@/types'
import { computed, onMounted, ref } from 'vue'
import { toast } from 'vue-sonner'

type MarketFilter = 'all' | 'installed' | 'native' | 'developer' | 'search' | 'data' | 'content' | 'enterprise' | 'life' | 'uncategorized'

interface FilterItem {
  id: MarketFilter
  label: string
  count: number
}

const servers = ref<McpServerItem[]>([])
const searchText = ref('')
const activeFilter = ref<MarketFilter>('all')
const isLoading = ref(true)
const isRefreshing = ref(false)
const updatingServerId = ref('')
const connectingServerId = ref('')

const visibleServers = computed(() => servers.value.filter((server) => server.enabled !== false || server.installed))
const installedCount = computed(() => visibleServers.value.filter((server) => server.installed).length)

const filterItems = computed<FilterItem[]>(() => {
  const items: Array<{ id: MarketFilter; label: string; predicate: (server: McpServerItem) => boolean }> = [
    { id: 'all', label: '全部', predicate: () => true },
    { id: 'installed', label: '我的开通', predicate: (server) => Boolean(server.installed) },
    { id: 'native', label: '云原生', predicate: (server) => categoryKey(server) === 'native' },
    { id: 'developer', label: '开发者工具', predicate: (server) => categoryKey(server) === 'developer' },
    { id: 'search', label: '搜索工具', predicate: (server) => categoryKey(server) === 'search' },
    { id: 'data', label: '数据查询', predicate: (server) => categoryKey(server) === 'data' },
    { id: 'content', label: '内容生成', predicate: (server) => categoryKey(server) === 'content' },
    { id: 'enterprise', label: '企业服务', predicate: (server) => categoryKey(server) === 'enterprise' },
    { id: 'life', label: '生活服务', predicate: (server) => categoryKey(server) === 'life' },
    { id: 'uncategorized', label: '未分类', predicate: (server) => categoryKey(server) === 'uncategorized' },
  ]

  return items
    .map((item) => ({
      id: item.id,
      label: item.label,
      count: visibleServers.value.filter(item.predicate).length,
    }))
    .filter((item) => item.id === 'all' || item.id === 'installed' || item.count > 0)
})

const filteredServers = computed(() => {
  const keyword = searchText.value.trim().toLowerCase()
  return visibleServers.value.filter((server) => {
    const filter = filterItems.value.find((item) => item.id === activeFilter.value)
    if (filter?.id === 'installed' && !server.installed) {
      return false
    }
    if (filter && filter.id !== 'all' && filter.id !== 'installed' && categoryKey(server) !== filter.id) {
      return false
    }
    if (!keyword) {
      return true
    }
    return marketSearchText(server).includes(keyword)
  })
})

const heroStats = computed(() => [
  { label: '可用 MCP', value: String(visibleServers.value.length).padStart(2, '0') },
  { label: '我的开通', value: String(installedCount.value).padStart(2, '0') },
  { label: '能力声明', value: String(visibleServers.value.reduce((count, server) => count + capabilityTags(server).length, 0)).padStart(2, '0') },
])

function getErrorMessage(error: unknown) {
  if (typeof error === 'object' && error !== null && 'detail' in error) {
    const detail = (error as ApiError).detail
    return Array.isArray(detail) ? detail.map((item) => item.msg).join('，') : detail
  }
  return error instanceof Error ? error.message : '操作失败'
}

async function loadServers(showToast = false) {
  isRefreshing.value = true
  try {
    servers.value = await mcpApi.listMarketplaceServers()
    if (showToast) {
      toast.success('工具广场已刷新')
    }
  } catch (error) {
    toast.error(getErrorMessage(error))
  } finally {
    isLoading.value = false
    isRefreshing.value = false
  }
}

async function connectServer(server: McpServerItem) {
  if (server.enabled === false) {
    toast.error('该 MCP 已被管理员停用，暂时无法开通')
    return
  }
  updatingServerId.value = server.id
  try {
    await mcpApi.saveMyServer({ id: server.id, enabled: true })
    await loadServers(false)
    toast.success(`已连接 ${server.name}`)
  } catch (error) {
    toast.error(getErrorMessage(error))
  } finally {
    updatingServerId.value = ''
  }
}

async function disconnectServer(server: McpServerItem) {
  updatingServerId.value = server.id
  try {
    await mcpApi.deleteMyServer(server.id)
    await loadServers(false)
    toast.success(`已移除 ${server.name}`)
  } catch (error) {
    toast.error(getErrorMessage(error))
  } finally {
    updatingServerId.value = ''
  }
}

async function testConnection(server: McpServerItem) {
  if (server.enabled === false) {
    toast.error('该 MCP 已被管理员停用，暂时无法测试')
    return
  }
  connectingServerId.value = server.id
  try {
    const response = await mcpApi.connectMyServer(server.id)
    if (response.success) {
      toast.success(`连接正常，发现 ${response.toolCount} 个工具`)
      return
    }
    toast.error(response.message)
  } catch (error) {
    toast.error(getErrorMessage(error))
  } finally {
    connectingServerId.value = ''
  }
}

function marketSearchText(server: McpServerItem) {
  return [
    server.name,
    server.baseUrl,
    categoryLabel(server),
    server.lastStatus,
    ...capabilityTags(server),
  ].join(' ').toLowerCase()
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

function categoryKey(server: McpServerItem): MarketFilter {
  const metadataCategory = explicitCategory(server).toLowerCase()
  if (metadataCategory.includes('云') || metadataCategory.includes('native')) {
    return 'native'
  }
  if (metadataCategory.includes('开发') || metadataCategory.includes('代码') || metadataCategory.includes('developer')) {
    return 'developer'
  }
  if (metadataCategory.includes('搜索') || metadataCategory.includes('search') || metadataCategory.includes('联网')) {
    return 'search'
  }
  if (metadataCategory.includes('数据') || metadataCategory.includes('金融') || metadataCategory.includes('query')) {
    return 'data'
  }
  if (metadataCategory.includes('内容') || metadataCategory.includes('图像') || metadataCategory.includes('视频') || metadataCategory.includes('生成')) {
    return 'content'
  }
  if (metadataCategory.includes('企业') || metadataCategory.includes('enterprise')) {
    return 'enterprise'
  }
  if (metadataCategory.includes('生活') || metadataCategory.includes('天气') || metadataCategory.includes('life')) {
    return 'life'
  }

  const capabilities = capabilityTags(server).join(' ')
  if (capabilities.includes('web') || capabilities.includes('search')) {
    return 'search'
  }
  if (capabilities.includes('image') || capabilities.includes('video') || capabilities.includes('generation')) {
    return 'content'
  }
  if (capabilities.includes('data') || capabilities.includes('finance')) {
    return 'data'
  }
  if (capabilities.includes('code') || capabilities.includes('terminal')) {
    return 'developer'
  }
  return 'uncategorized'
}

function categoryLabel(server: McpServerItem) {
  const key = categoryKey(server)
  return filterItems.value.find((item) => item.id === key)?.label ?? '未分类'
}

function explicitCategory(server: McpServerItem) {
  for (const item of server.toolMetadata ?? []) {
    const metadata = item.metadata
    if (metadata && typeof metadata.category === 'string' && metadata.category.trim()) {
      return metadata.category.trim()
    }
    const withCategory = item as { category?: unknown }
    if (typeof withCategory.category === 'string' && withCategory.category.trim()) {
      return withCategory.category.trim()
    }
  }
  return ''
}

function description(server: McpServerItem) {
  for (const item of server.toolMetadata ?? []) {
    const metadata = item.metadata
    if (metadata && typeof metadata.description === 'string' && metadata.description.trim()) {
      return metadata.description.trim()
    }
  }
  if (capabilityTags(server).length) {
    return `提供 ${capabilityTags(server).slice(0, 3).join('、')} 等能力，连接后模型可在聊天中自动调用。`
  }
  return '管理员发布的 MCP 服务。连接后会加入你的个人工具列表。'
}

function toolCount(server: McpServerItem) {
  return server.toolMetadata?.length ?? 0
}

function iconTone(server: McpServerItem) {
  const key = categoryKey(server)
  if (key === 'search') {
    return 'from-sky-400 via-cyan-400 to-blue-500'
  }
  if (key === 'content') {
    return 'from-violet-500 via-blue-500 to-cyan-400'
  }
  if (key === 'data') {
    return 'from-amber-400 via-orange-500 to-rose-500'
  }
  if (key === 'developer') {
    return 'from-emerald-400 via-teal-500 to-slate-700'
  }
  if (key === 'enterprise') {
    return 'from-indigo-500 via-blue-500 to-slate-700'
  }
  return 'from-slate-400 via-blue-500 to-violet-500'
}

function logoInitial(server: McpServerItem) {
  return (server.name || 'M').trim().slice(0, 1).toUpperCase()
}

function statusLabel(server: McpServerItem) {
  if (server.enabled === false) {
    return '已停用'
  }
  if (server.installed) {
    return '已开通'
  }
  return '可连接'
}

function statusClass(server: McpServerItem) {
  if (server.enabled === false) {
    return 'bg-slate-100 text-slate-500 ring-slate-200/80'
  }
  if (server.installed) {
    return 'bg-emerald-50 text-emerald-700 ring-emerald-200/80'
  }
  return 'bg-indigo-50 text-indigo-700 ring-indigo-200/80'
}

onMounted(() => {
  void loadServers(false)
})
</script>

<template>
  <div class="min-h-full bg-[#f7f8fc] text-slate-900 dark:bg-slate-950 dark:text-slate-100">
    <div class="mx-auto flex min-h-full w-full max-w-[1800px] flex-col px-3 py-4 md:px-5">
      <section class="rounded-[2rem] bg-white/80 p-1.5 ring-1 ring-slate-200/80 dark:bg-slate-900/80 dark:ring-slate-800">
        <div class="overflow-hidden rounded-[calc(2rem-0.375rem)] bg-white shadow-[0_28px_80px_-48px_rgba(71,85,105,0.45)] dark:bg-slate-950">
          <header class="flex flex-col gap-4 border-b border-slate-100 px-5 py-5 dark:border-slate-900 lg:flex-row lg:items-center lg:justify-between lg:px-7">
            <div class="min-w-0">
              <div class="mb-2 flex items-center gap-2 text-[11px] font-semibold uppercase tracking-[0.22em] text-indigo-500">
                <span class="h-1.5 w-1.5 rounded-full bg-indigo-500"></span>
                MCP Market
              </div>
              <div class="flex flex-wrap items-end gap-3">
                <h1 class="text-2xl font-semibold tracking-tight text-slate-950 dark:text-white md:text-3xl">工具广场</h1>
                <span class="mb-1 rounded-full bg-slate-100 px-3 py-1 text-xs font-medium text-slate-500 dark:bg-slate-900 dark:text-slate-400">
                  管理员发布 · 用户自选连接
                </span>
              </div>
            </div>

            <div class="flex flex-col gap-3 sm:flex-row sm:items-center">
              <div class="grid grid-cols-3 gap-2 rounded-2xl bg-slate-50 p-1 ring-1 ring-slate-100 dark:bg-slate-900 dark:ring-slate-800">
                <div v-for="stat in heroStats" :key="stat.label" class="min-w-20 rounded-xl bg-white px-3 py-2 text-center dark:bg-slate-950">
                  <div class="text-base font-semibold text-slate-950 dark:text-white">{{ stat.value }}</div>
                  <div class="mt-0.5 text-[10px] text-slate-400">{{ stat.label }}</div>
                </div>
              </div>
              <button
                type="button"
                class="group inline-flex items-center justify-center gap-3 rounded-full bg-slate-950 py-2 pl-5 pr-2 text-sm font-medium text-white transition-all duration-500 ease-[cubic-bezier(0.32,0.72,0,1)] hover:bg-indigo-600 active:scale-[0.98] dark:bg-white dark:text-slate-950 dark:hover:bg-indigo-200"
                :disabled="isRefreshing"
                @click="loadServers(true)"
              >
                {{ isRefreshing ? '刷新中' : '刷新市场' }}
                <span class="grid h-8 w-8 place-items-center rounded-full bg-white/12 transition-transform duration-500 ease-[cubic-bezier(0.32,0.72,0,1)] group-hover:translate-x-0.5 group-hover:-translate-y-0.5 dark:bg-slate-950/10">
                  <svg viewBox="0 0 24 24" fill="none" class="h-4 w-4" stroke="currentColor" stroke-width="1.5">
                    <path d="M20 12a8 8 0 0 1-14.75 4.25M4 12A8 8 0 0 1 18.75 7.75" stroke-linecap="round" stroke-linejoin="round" />
                    <path d="M18.5 4.75v3.5h-3.5M5.5 20.25v-3.5h3.5" stroke-linecap="round" stroke-linejoin="round" />
                  </svg>
                </span>
              </button>
            </div>
          </header>

          <div class="grid min-h-[calc(100dvh-9rem)] grid-cols-1 lg:grid-cols-[250px_1fr]">
            <aside class="border-b border-slate-100 bg-slate-50/70 px-5 py-5 dark:border-slate-900 dark:bg-slate-950 lg:border-b-0 lg:border-r lg:px-6">
              <section class="space-y-4">
                <div>
                  <div class="text-sm font-semibold text-slate-950 dark:text-white">热门推荐</div>
                  <div class="mt-3 grid grid-cols-2 gap-2 lg:grid-cols-1">
                    <button
                      type="button"
                      class="flex items-center gap-2 rounded-xl bg-white px-3 py-2 text-left text-sm text-slate-700 ring-1 ring-slate-200/70 transition-all duration-500 ease-[cubic-bezier(0.32,0.72,0,1)] hover:-translate-y-0.5 hover:text-slate-950 dark:bg-slate-900 dark:text-slate-300 dark:ring-slate-800 dark:hover:text-white"
                    >
                      <svg viewBox="0 0 24 24" fill="none" class="h-4 w-4 text-indigo-500" stroke="currentColor" stroke-width="1.5">
                        <path d="M12 4.75 13.65 9l4.6.25-3.55 2.9 1.2 4.45L12 14.15 8.1 16.6l1.2-4.45-3.55-2.9L10.35 9 12 4.75Z" stroke-linecap="round" stroke-linejoin="round" />
                      </svg>
                      最新上架
                    </button>
                    <button
                      type="button"
                      class="flex items-center gap-2 rounded-xl bg-white px-3 py-2 text-left text-sm text-slate-700 ring-1 ring-slate-200/70 transition-all duration-500 ease-[cubic-bezier(0.32,0.72,0,1)] hover:-translate-y-0.5 hover:text-slate-950 dark:bg-slate-900 dark:text-slate-300 dark:ring-slate-800 dark:hover:text-white"
                    >
                      <svg viewBox="0 0 24 24" fill="none" class="h-4 w-4 text-indigo-500" stroke="currentColor" stroke-width="1.5">
                        <path d="M7.25 19.25v-6.5M12 19.25V4.75M16.75 19.25v-9.5" stroke-linecap="round" />
                      </svg>
                      最多使用
                    </button>
                  </div>
                </div>

                <div class="pt-3">
                  <div class="mb-3 text-sm font-semibold text-slate-950 dark:text-white">分类</div>
                  <div class="space-y-2">
                    <button
                      v-for="item in filterItems"
                      :key="item.id"
                      type="button"
                      class="flex w-full items-center justify-between rounded-xl px-3 py-2.5 text-left text-sm transition-all duration-500 ease-[cubic-bezier(0.32,0.72,0,1)]"
                      :class="activeFilter === item.id
                        ? 'bg-white text-indigo-700 ring-1 ring-indigo-200 shadow-[0_18px_45px_-32px_rgba(79,70,229,0.65)] dark:bg-slate-900 dark:text-indigo-300 dark:ring-indigo-900/70'
                        : 'text-slate-600 hover:bg-white hover:text-slate-950 dark:text-slate-400 dark:hover:bg-slate-900 dark:hover:text-white'"
                      @click="activeFilter = item.id"
                    >
                      <span class="flex min-w-0 items-center gap-2">
                        <span class="grid h-6 w-6 shrink-0 place-items-center rounded-lg bg-slate-100 text-slate-500 dark:bg-slate-800 dark:text-slate-400">
                          <svg viewBox="0 0 24 24" fill="none" class="h-3.5 w-3.5" stroke="currentColor" stroke-width="1.5">
                            <path d="M5.25 5.25h6.5v6.5h-6.5v-6.5ZM12.25 12.25h6.5v6.5h-6.5v-6.5ZM14.25 5.25h4.5v4.5h-4.5v-4.5ZM5.25 14.25h4.5v4.5h-4.5v-4.5Z" stroke-linejoin="round" />
                          </svg>
                        </span>
                        <span class="truncate">{{ item.label }}</span>
                      </span>
                      <span class="text-xs text-slate-400">{{ item.count }}</span>
                    </button>
                  </div>
                </div>
              </section>
            </aside>

            <main class="min-w-0 px-5 py-5 lg:px-6">
              <div class="mb-5 flex flex-col gap-3 xl:flex-row xl:items-center xl:justify-between">
                <div class="flex items-center gap-3">
                  <div class="text-sm font-semibold text-slate-950 dark:text-white">
                    {{ filterItems.find((item) => item.id === activeFilter)?.label || '全部' }}
                    <span class="ml-1 font-normal text-slate-400">{{ filteredServers.length }}</span>
                  </div>
                </div>
                <div class="flex flex-col gap-3 sm:flex-row sm:items-center">
                  <label class="flex w-full items-center gap-2 rounded-xl bg-white px-4 py-2.5 ring-1 ring-slate-200 transition-all duration-500 ease-[cubic-bezier(0.32,0.72,0,1)] focus-within:ring-2 focus-within:ring-indigo-200 dark:bg-slate-900 dark:ring-slate-800 sm:w-80">
                    <svg viewBox="0 0 24 24" fill="none" class="h-4 w-4 text-slate-400" stroke="currentColor" stroke-width="1.5">
                      <path d="m20 20-4.25-4.25M10.75 18.25a7.5 7.5 0 1 1 0-15 7.5 7.5 0 0 1 0 15Z" stroke-linecap="round" stroke-linejoin="round" />
                    </svg>
                    <input
                      v-model="searchText"
                      class="w-full bg-transparent text-sm text-slate-900 outline-none placeholder:text-slate-400 dark:text-white"
                      placeholder="请输入，支持模糊搜索"
                    />
                  </label>
                  <button
                    type="button"
                    class="flex items-center justify-center gap-2 rounded-xl bg-white px-4 py-2.5 text-sm text-slate-700 ring-1 ring-slate-200 transition-all duration-500 ease-[cubic-bezier(0.32,0.72,0,1)] hover:-translate-y-0.5 hover:text-slate-950 dark:bg-slate-900 dark:text-slate-300 dark:ring-slate-800 dark:hover:text-white"
                    @click="activeFilter = 'all'; searchText = ''"
                  >
                    全部
                    <svg viewBox="0 0 24 24" fill="none" class="h-4 w-4" stroke="currentColor" stroke-width="1.5">
                      <path d="m7 10 5 5 5-5" stroke-linecap="round" stroke-linejoin="round" />
                    </svg>
                  </button>
                </div>
              </div>

              <div v-if="isLoading" class="grid gap-5 xl:grid-cols-2 2xl:grid-cols-3">
                <div v-for="item in 9" :key="item" class="h-48 rounded-2xl bg-white p-5 ring-1 ring-slate-200/80 dark:bg-slate-900 dark:ring-slate-800">
                  <div class="h-10 w-10 animate-pulse rounded-xl bg-slate-100 dark:bg-slate-800"></div>
                  <div class="mt-6 h-4 w-2/3 animate-pulse rounded bg-slate-100 dark:bg-slate-800"></div>
                  <div class="mt-4 h-3 w-full animate-pulse rounded bg-slate-100 dark:bg-slate-800"></div>
                  <div class="mt-2 h-3 w-5/6 animate-pulse rounded bg-slate-100 dark:bg-slate-800"></div>
                </div>
              </div>

              <div v-else-if="!filteredServers.length" class="rounded-[1.75rem] bg-white p-1.5 ring-1 ring-slate-200/80 dark:bg-slate-900 dark:ring-slate-800">
                <div class="rounded-[calc(1.75rem-0.375rem)] px-8 py-16 text-center">
                  <div class="mx-auto grid h-12 w-12 place-items-center rounded-2xl bg-slate-100 text-slate-400 dark:bg-slate-800">
                    <svg viewBox="0 0 24 24" fill="none" class="h-6 w-6" stroke="currentColor" stroke-width="1.4">
                      <path d="M5.25 5.25h13.5v13.5H5.25V5.25ZM8.5 8.5h7M8.5 12h7M8.5 15.5h4" stroke-linecap="round" stroke-linejoin="round" />
                    </svg>
                  </div>
                  <div class="mt-4 text-sm font-semibold text-slate-950 dark:text-white">暂无符合条件的 MCP</div>
                  <div class="mt-1 text-sm text-slate-500">换一个分类或关键词试试。</div>
                </div>
              </div>

              <div v-else class="grid gap-5 xl:grid-cols-2 2xl:grid-cols-3">
                <article
                  v-for="(server, index) in filteredServers"
                  :key="server.id"
                  class="group rounded-[1.45rem] bg-slate-100/80 p-1 ring-1 ring-slate-200/80 transition-all duration-700 ease-[cubic-bezier(0.32,0.72,0,1)] hover:-translate-y-1 hover:bg-indigo-100/60 hover:ring-indigo-200 dark:bg-slate-900 dark:ring-slate-800 dark:hover:bg-slate-800"
                  :style="{ transitionDelay: `${Math.min(index, 8) * 35}ms` }"
                >
                  <div class="flex min-h-52 flex-col rounded-[calc(1.45rem-0.25rem)] bg-white p-5 shadow-[inset_0_1px_1px_rgba(255,255,255,0.85)] dark:bg-slate-950 dark:shadow-[inset_0_1px_1px_rgba(255,255,255,0.08)]">
                    <div class="flex items-start justify-between gap-4">
                      <div class="flex min-w-0 items-center gap-4">
                        <div class="grid h-11 w-11 shrink-0 place-items-center rounded-2xl bg-gradient-to-br text-base font-semibold text-white shadow-[0_18px_45px_-26px_rgba(79,70,229,0.85)]" :class="iconTone(server)">
                          {{ logoInitial(server) }}
                        </div>
                        <div class="min-w-0">
                          <h2 class="truncate text-base font-semibold text-slate-950 dark:text-white">{{ server.name }}</h2>
                          <div class="mt-1 text-xs text-slate-400">{{ categoryLabel(server) }}</div>
                        </div>
                      </div>
                      <span class="shrink-0 rounded-full px-2.5 py-1 text-[11px] font-medium ring-1" :class="statusClass(server)">
                        {{ statusLabel(server) }}
                      </span>
                    </div>

                    <p class="mt-5 line-clamp-3 min-h-[3.9rem] text-sm leading-6 text-slate-500 dark:text-slate-400">
                      {{ description(server) }}
                    </p>

                    <div class="mt-4 flex flex-wrap gap-2">
                      <span
                        v-for="tag in capabilityTags(server).slice(0, 2)"
                        :key="tag"
                        class="rounded-lg bg-slate-100 px-2 py-1 text-[11px] font-medium text-slate-500 dark:bg-slate-900 dark:text-slate-400"
                      >
                        {{ tag }}
                      </span>
                      <span v-if="!capabilityTags(server).length" class="rounded-lg bg-amber-50 px-2 py-1 text-[11px] font-medium text-amber-600 dark:bg-amber-950/40 dark:text-amber-300">
                        未声明 capability
                      </span>
                    </div>

                    <div class="mt-auto flex items-center justify-between gap-3 pt-5">
                      <div class="flex items-center gap-4 text-xs text-slate-400">
                        <span class="flex items-center gap-1.5">
                          <svg viewBox="0 0 24 24" fill="none" class="h-4 w-4" stroke="currentColor" stroke-width="1.4">
                            <path d="M8.25 18.75v-1.5a3.75 3.75 0 0 1 7.5 0v1.5M15 8.25a3 3 0 1 1-6 0 3 3 0 0 1 6 0Z" stroke-linecap="round" stroke-linejoin="round" />
                          </svg>
                          {{ server.installed ? '已开通' : '未开通' }}
                        </span>
                        <span class="flex items-center gap-1.5">
                          <svg viewBox="0 0 24 24" fill="none" class="h-4 w-4" stroke="currentColor" stroke-width="1.4">
                            <path d="M5.25 6.75h13.5v10.5H5.25V6.75ZM8.5 10h7M8.5 14h4" stroke-linecap="round" stroke-linejoin="round" />
                          </svg>
                          {{ toolCount(server) }}
                        </span>
                      </div>

                      <div class="flex shrink-0 items-center gap-2">
                        <button
                          v-if="server.installed"
                          type="button"
                          class="rounded-full px-3 py-2 text-xs font-medium text-slate-500 transition-all duration-500 ease-[cubic-bezier(0.32,0.72,0,1)] hover:bg-slate-100 hover:text-slate-950 disabled:opacity-50 dark:hover:bg-slate-900 dark:hover:text-white"
                          :disabled="connectingServerId === server.id || server.enabled === false"
                          @click="testConnection(server)"
                        >
                          {{ connectingServerId === server.id ? '测试中' : '测试' }}
                        </button>
                        <button
                          v-if="server.installed"
                          type="button"
                          class="group/button inline-flex items-center gap-2 rounded-full bg-slate-100 py-1.5 pl-4 pr-1.5 text-xs font-medium text-slate-700 transition-all duration-500 ease-[cubic-bezier(0.32,0.72,0,1)] hover:bg-red-50 hover:text-red-600 active:scale-[0.98] dark:bg-slate-900 dark:text-slate-200 dark:hover:bg-red-950/40 dark:hover:text-red-300"
                          :disabled="updatingServerId === server.id"
                          @click="disconnectServer(server)"
                        >
                          {{ updatingServerId === server.id ? '处理中' : '移除' }}
                          <span class="grid h-7 w-7 place-items-center rounded-full bg-white text-current transition-transform duration-500 ease-[cubic-bezier(0.32,0.72,0,1)] group-hover/button:translate-x-0.5 dark:bg-slate-950">
                            <svg viewBox="0 0 24 24" fill="none" class="h-3.5 w-3.5" stroke="currentColor" stroke-width="1.5">
                              <path d="M7 12h10" stroke-linecap="round" />
                            </svg>
                          </span>
                        </button>
                        <button
                          v-else
                          type="button"
                          class="group/button inline-flex items-center gap-2 rounded-full bg-indigo-600 py-1.5 pl-4 pr-1.5 text-xs font-medium text-white transition-all duration-500 ease-[cubic-bezier(0.32,0.72,0,1)] hover:bg-slate-950 active:scale-[0.98] disabled:opacity-50"
                          :disabled="updatingServerId === server.id || server.enabled === false"
                          @click="connectServer(server)"
                        >
                          {{ updatingServerId === server.id ? '连接中' : '连接' }}
                          <span class="grid h-7 w-7 place-items-center rounded-full bg-white/15 transition-transform duration-500 ease-[cubic-bezier(0.32,0.72,0,1)] group-hover/button:translate-x-0.5 group-hover/button:-translate-y-0.5">
                            <svg viewBox="0 0 24 24" fill="none" class="h-3.5 w-3.5" stroke="currentColor" stroke-width="1.5">
                              <path d="M12 5v14M5 12h14" stroke-linecap="round" />
                            </svg>
                          </span>
                        </button>
                      </div>
                    </div>
                  </div>
                </article>
              </div>
            </main>
          </div>
        </div>
      </section>
    </div>
  </div>
</template>
