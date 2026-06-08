<script setup lang="ts">
import { knowledgeApi } from '@/api/knowledge'
import type { KnowledgeBase } from '@/types'
import { computed, nextTick, onBeforeUnmount, onMounted, ref, useTemplateRef, watch, type CSSProperties } from 'vue'

const modelValue = defineModel<string[]>({
  default: [],
})

const emit = defineEmits<{
  opened: []
}>()

const open = ref(false)
const isLoading = ref(false)
const searchQuery = ref('')
const knowledgeOptions = ref<KnowledgeBase[]>([])
const panelStyle = ref<CSSProperties>({})
const triggerRef = useTemplateRef<HTMLButtonElement>('triggerRef')
const panelRef = useTemplateRef<HTMLDivElement>('panelRef')
const searchInputRef = useTemplateRef<HTMLInputElement>('searchInputRef')

function normalizeKnowledgeList(payload: KnowledgeBase[] | { items: KnowledgeBase[] }) {
  return Array.isArray(payload) ? payload : payload.items ?? []
}

const selectedCount = computed(() => modelValue.value.length)
const selectedLabel = computed(() => {
  if (!selectedCount.value) {
    return '未绑定知识库'
  }

  const names = knowledgeOptions.value
    .filter((item) => modelValue.value.includes(item.id))
    .map((item) => item.name)

  if (!names.length) {
    return `已绑定 ${selectedCount.value} 个知识库`
  }

  return names.length === 1 ? names[0] : `${names[0]} +${names.length - 1}`
})

const filteredOptions = computed(() => {
  const keyword = searchQuery.value.trim().toLowerCase()
  if (!keyword) {
    return knowledgeOptions.value
  }

  return knowledgeOptions.value.filter((item) => {
    return [item.name, item.description, item.id]
      .filter(Boolean)
      .join(' ')
      .toLowerCase()
      .includes(keyword)
  })
})

async function loadKnowledgeOptions() {
  if (isLoading.value) {
    return
  }

  isLoading.value = true
  try {
    const response = await knowledgeApi.list()
    knowledgeOptions.value = normalizeKnowledgeList(response)
  } catch {
    knowledgeOptions.value = []
  } finally {
    isLoading.value = false
  }
}

function toggleOpen() {
  if (!open.value) {
    emit('opened')
    void loadKnowledgeOptions()
  }
  open.value = !open.value
}

function closePanel() {
  open.value = false
}

function updatePanelPosition() {
  const rect = triggerRef.value?.getBoundingClientRect()
  if (!rect) {
    return
  }

  const width = Math.min(420, window.innerWidth - 16)
  const left = Math.min(Math.max(8, rect.left), window.innerWidth - width - 8)
  const gap = 8
  const preferredHeight = 360
  const spaceBelow = window.innerHeight - rect.bottom - gap - 8
  const maxHeight = Math.max(220, Math.min(preferredHeight, spaceBelow))

  panelStyle.value = {
    top: `${rect.bottom + gap}px`,
    left: `${left}px`,
    width: `${width}px`,
    maxHeight: `${maxHeight}px`,
  }
}

function handlePointerDown(event: MouseEvent) {
  const target = event.target as Node | null
  if (!target) {
    return
  }

  if (triggerRef.value?.contains(target) || panelRef.value?.contains(target)) {
    return
  }

  closePanel()
}

function handleEscape(event: KeyboardEvent) {
  if (event.key === 'Escape') {
    closePanel()
  }
}

function toggleKnowledge(id: string) {
  if (modelValue.value.includes(id)) {
    modelValue.value = modelValue.value.filter((item) => item !== id)
    return
  }

  modelValue.value = [...modelValue.value, id]
}

function clearSelection() {
  modelValue.value = []
}

watch(open, async (value) => {
  if (!value) {
    searchQuery.value = ''
    return
  }

  updatePanelPosition()
  await nextTick()
  searchInputRef.value?.focus()
})

onMounted(() => {
  window.addEventListener('pointerdown', handlePointerDown)
  window.addEventListener('resize', updatePanelPosition)
  window.addEventListener('scroll', updatePanelPosition, true)
  window.addEventListener('keydown', handleEscape)
})

onBeforeUnmount(() => {
  window.removeEventListener('pointerdown', handlePointerDown)
  window.removeEventListener('resize', updatePanelPosition)
  window.removeEventListener('scroll', updatePanelPosition, true)
  window.removeEventListener('keydown', handleEscape)
})
</script>

<template>
  <div class="relative">
    <button
      ref="triggerRef"
      type="button"
      class="group inline-flex max-w-full items-center gap-2 rounded-xl border border-gray-200 bg-white px-3 py-1.5 text-sm text-gray-700 transition hover:border-gray-300 hover:bg-gray-50 dark:border-gray-800 dark:bg-gray-950 dark:text-gray-200 dark:hover:border-gray-700 dark:hover:bg-gray-900"
      @click="toggleOpen"
    >
      <span class="flex h-5 w-5 items-center justify-center rounded-full bg-emerald-50 text-emerald-600 dark:bg-emerald-950/40 dark:text-emerald-300">
        <svg viewBox="0 0 20 20" fill="none" stroke="currentColor" stroke-width="1.8" class="h-3.5 w-3.5">
          <path d="M3.75 5.75h12.5M3.75 10h12.5M3.75 14.25h8.5" stroke-linecap="round" />
        </svg>
      </span>
      <span class="max-w-[12rem] truncate">{{ selectedLabel }}</span>
      <span
        v-if="selectedCount"
        class="rounded-full bg-emerald-100 px-1.5 py-0.5 text-[11px] font-medium text-emerald-700 dark:bg-emerald-950/50 dark:text-emerald-300"
      >
        {{ selectedCount }}
      </span>
      <svg viewBox="0 0 20 20" fill="none" stroke="currentColor" stroke-width="2" class="h-3.5 w-3.5 text-gray-400 transition" :class="open ? 'rotate-180' : ''">
        <path d="m4 7 6 6 6-6" stroke-linecap="round" stroke-linejoin="round" />
      </svg>
    </button>

    <Teleport to="body">
      <div
        v-if="open"
        ref="panelRef"
        :style="panelStyle"
        class="fixed z-50 flex max-w-[calc(100vw-16px)] flex-col overflow-hidden rounded-2xl bg-white shadow-[0_18px_50px_rgba(15,23,42,0.18)] ring-1 ring-black/5 dark:bg-gray-900 dark:ring-white/10"
      >
        <div class="border-b border-gray-100 px-4 py-3 dark:border-gray-800">
          <div class="flex items-center justify-between gap-3">
            <div>
              <div class="text-sm font-medium text-gray-900 dark:text-gray-100">会话知识库</div>
              <div class="mt-0.5 text-xs text-gray-500 dark:text-gray-400">当前会话会把检索结果注入上下文。</div>
            </div>
            <button
              v-if="selectedCount"
              type="button"
              class="rounded-full border border-gray-200 px-3 py-1 text-xs text-gray-600 hover:bg-gray-50 dark:border-gray-700 dark:text-gray-300 dark:hover:bg-gray-800"
              @click="clearSelection"
            >
              清空
            </button>
          </div>

          <div class="mt-3 flex items-center gap-2 rounded-xl bg-gray-50 px-3 py-2 dark:bg-gray-800/70">
            <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" class="h-4 w-4 text-gray-400">
              <path stroke-linecap="round" stroke-linejoin="round" d="m21 21-5.197-5.197m0 0A7.5 7.5 0 1 0 5.196 5.196a7.5 7.5 0 0 0 10.607 10.607Z" />
            </svg>
            <input
              ref="searchInputRef"
              v-model="searchQuery"
              type="text"
              class="w-full bg-transparent text-sm outline-none placeholder:text-gray-400 dark:text-gray-100"
              placeholder="搜索知识库"
            />
          </div>
        </div>

        <div v-if="isLoading" class="px-4 py-6 text-sm text-gray-500 dark:text-gray-400">
          正在加载知识库...
        </div>

        <div v-else-if="filteredOptions.length" class="min-h-0 flex-1 overflow-y-auto p-2">
          <button
            v-for="item in filteredOptions"
            :key="item.id"
            type="button"
            class="flex w-full items-start gap-3 rounded-xl px-3 py-3 text-left transition hover:bg-gray-100 dark:hover:bg-gray-800"
            :class="modelValue.includes(item.id) ? 'bg-emerald-50 dark:bg-emerald-950/20' : ''"
            @click="toggleKnowledge(item.id)"
          >
            <span
              class="mt-0.5 flex h-5 w-5 shrink-0 items-center justify-center rounded-md border"
              :class="modelValue.includes(item.id)
                ? 'border-emerald-300 bg-emerald-500 text-white dark:border-emerald-700'
                : 'border-gray-300 bg-white text-transparent dark:border-gray-700 dark:bg-gray-900'"
            >
              <svg viewBox="0 0 20 20" fill="none" stroke="currentColor" stroke-width="2.4" class="h-3 w-3">
                <path stroke-linecap="round" stroke-linejoin="round" d="m4.5 10 3.5 3.5 7-7" />
              </svg>
            </span>

            <div class="min-w-0 flex-1">
              <div class="truncate text-sm font-medium text-gray-900 dark:text-gray-100">
                {{ item.name }}
              </div>
              <div class="mt-0.5 line-clamp-2 text-xs text-gray-500 dark:text-gray-400">
                {{ item.description || item.id }}
              </div>
            </div>
          </button>
        </div>

        <div v-else class="px-4 py-6 text-sm text-gray-500 dark:text-gray-400">
          没有可选知识库
        </div>
      </div>
    </Teleport>
  </div>
</template>
