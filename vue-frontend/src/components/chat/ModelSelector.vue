<script setup lang="ts">
import type { Model } from '@/types'
import { useAuthStore } from '@/stores/auth'
import { useBrandingStore } from '@/stores/branding'
import { useMembershipStore } from '@/stores/membership'
import { useModelStore } from '@/stores/model'
import { computed, nextTick, onBeforeUnmount, onMounted, ref, useTemplateRef, watch, type CSSProperties } from 'vue'

const emit = defineEmits<{
  opened: []
}>()

const modelValue = defineModel<Model | null>({
  default: null,
})

const props = withDefaults(defineProps<{
  compact?: boolean
}>(), {
  compact: false,
})

const modelStore = useModelStore()
const authStore = useAuthStore()
const brandingStore = useBrandingStore()
const membershipStore = useMembershipStore()
const open = ref(false)
const searchQuery = ref('')
const isRefreshing = ref(false)
const panelStyle = ref<CSSProperties>({})
const triggerRef = useTemplateRef<HTMLButtonElement>('triggerRef')
const panelRef = useTemplateRef<HTMLDivElement>('panelRef')
const searchInputRef = useTemplateRef<HTMLInputElement>('searchInputRef')

const currentModelName = computed(() => {
  return modelValue.value?.name ?? 'Select a model'
})

const availableModels = computed(() => {
  if (!authStore.isAuthenticated || authStore.canAccessAdmin) {
    return modelStore.activeModels
  }

  if (!membershipStore.isMeResolved) {
    return modelStore.activeModels
  }

  return modelStore.activeModels.filter((model) => membershipStore.isModelAllowed(model.id))
})

const hasSelectableModels = computed(() => availableModels.value.length > 0)

const sortedModels = computed(() => {
  return [...modelStore.activeModels].sort((left, right) => {
    const leftLocked = isLocked(left) ? 1 : 0
    const rightLocked = isLocked(right) ? 1 : 0
    return leftLocked - rightLocked
  })
})

const filteredModels = computed(() => {
  const keyword = searchQuery.value.trim().toLowerCase()
  if (!keyword) {
    return sortedModels.value
  }

  return sortedModels.value.filter((model) => {
    const haystack = [
      model.name,
      model.id,
      model.provider,
      model.owned_by,
      model.info?.meta?.description,
    ]
      .filter(Boolean)
      .join(' ')
      .toLowerCase()

    return haystack.includes(keyword)
  })
})

function getProviderLabel(model: Model) {
  return model.provider ?? model.owned_by ?? 'model'
}

function getModelSourceLabel(model: Model) {
  const provider = getProviderLabel(model)
  const source = model.connection_type === 'external' || model.external ? '上游渠道' : '本地配置'
  return `${source} · ${provider}`
}

function getModelAvatar(model: Model) {
  return model.meta?.profile_image_url || model.info?.meta?.profile_image_url || brandingStore.defaultModelAvatarDisplayUrl
}

function isLocked(model: Model) {
  return authStore.isAuthenticated
    && !authStore.canAccessAdmin
    && membershipStore.isMeResolved
    && !membershipStore.isModelAllowed(model.id)
}

async function refreshModels() {
  if (isRefreshing.value) {
    return
  }

  isRefreshing.value = true
  try {
    await modelStore.refreshModels()
  } catch {
    // Keep the last usable list if the backend is temporarily unavailable.
  } finally {
    if (modelValue.value && !modelStore.activeModels.some((model) => model.id === modelValue.value?.id)) {
      modelValue.value = availableModels.value[0] ?? null
    }
    isRefreshing.value = false
  }
}

async function toggleOpen() {
  if (!open.value) {
    await refreshModels()
  }

  if (!modelStore.activeModels.length) {
    return
  }

  if (!open.value) {
    emit('opened')
  }

  open.value = !open.value
}

function closePanel() {
  open.value = false
}

function select(model: Model) {
  if (isLocked(model)) {
    return
  }

  modelValue.value = model
  closePanel()
}

function updatePanelPosition() {
  const rect = triggerRef.value?.getBoundingClientRect()
  if (!rect) {
    return
  }

  const idealWidth = props.compact ? 320 : 360
  const width = Math.min(idealWidth, window.innerWidth - 16)
  const left = Math.min(Math.max(8, rect.left), window.innerWidth - width - 8)
  const preferredHeight = props.compact ? 292 : 320
  const gap = 6
  const spaceAbove = rect.top - gap - 8
  const spaceBelow = window.innerHeight - rect.bottom - gap - 8
  const openUp = props.compact && spaceAbove > Math.min(preferredHeight, spaceBelow)
  const maxHeight = Math.max(196, Math.min(preferredHeight, openUp ? spaceAbove : spaceBelow))
  const measuredHeight = panelRef.value
    ? Math.min(panelRef.value.scrollHeight || panelRef.value.offsetHeight, maxHeight)
    : maxHeight
  const top = openUp
    ? Math.max(8, rect.top - gap - measuredHeight)
    : rect.bottom + gap

  panelStyle.value = {
    top: `${top}px`,
    left: `${left}px`,
    width: `${width}px`,
    maxHeight: `${maxHeight}px`,
  }
}

function scrollSelectedIntoView() {
  nextTick(() => {
    const currentId = modelValue.value?.id
    if (!currentId || !panelRef.value) {
      return
    }

    const selected = panelRef.value.querySelector<HTMLElement>(`[data-model-id="${currentId}"]`)
    selected?.scrollIntoView({ block: 'nearest' })
  })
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

watch(open, async (value) => {
  if (!value) {
    searchQuery.value = ''
    return
  }

  updatePanelPosition()
  await nextTick()
  updatePanelPosition()
  searchInputRef.value?.focus()
  scrollSelectedIntoView()
})

watch(filteredModels, async () => {
  if (open.value) {
    await nextTick()
    updatePanelPosition()
    scrollSelectedIntoView()
  }
})

watch(availableModels, (models) => {
  if (!models.length) {
    modelValue.value = null
    closePanel()
    return
  }

  if (modelValue.value && !models.some((model) => model.id === modelValue.value?.id)) {
    modelValue.value = models[0]
  }
})

onMounted(() => {
  if (authStore.isAuthenticated && !authStore.canAccessAdmin) {
    void membershipStore.loadMe().catch(() => undefined)
  }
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
  <div class="relative w-full">
    <button
      ref="triggerRef"
      type="button"
      class="group flex items-center bg-transparent text-left text-gray-900 transition hover:text-black disabled:cursor-not-allowed disabled:opacity-60 dark:text-gray-100 dark:hover:text-white"
      :class="props.compact
        ? 'w-full justify-between gap-2 rounded-full px-3 py-2 text-sm hover:bg-gray-100 dark:hover:bg-gray-850'
        : 'inline-flex max-w-full justify-start gap-1.5 rounded-xl px-1.5 py-1 text-[17px] font-medium hover:bg-gray-50 dark:hover:bg-gray-850/70'"
      :disabled="!modelStore.activeModels.length"
      @click="toggleOpen"
    >
      <span class="min-w-0 truncate">
        {{ currentModelName }}
      </span>
      <span
        class="flex h-5 w-5 shrink-0 items-center justify-center text-gray-400 transition group-hover:text-gray-600 dark:text-gray-500 dark:group-hover:text-gray-300"
        :class="open ? 'rotate-180 text-gray-600 dark:text-gray-300' : ''"
      >
        <svg viewBox="0 0 20 20" fill="none" stroke="currentColor" stroke-width="2.2" class="h-3.5 w-3.5">
          <path d="m4 7 6 6 6-6" stroke-linecap="round" stroke-linejoin="round" />
        </svg>
      </span>
    </button>

    <Teleport to="body">
      <div
        v-if="open"
        ref="panelRef"
        :style="panelStyle"
        class="fixed z-50 flex max-w-[calc(100vw-16px)] flex-col overflow-hidden rounded-xl bg-white shadow-[0_14px_34px_rgba(15,23,42,0.16)] ring-1 ring-black/5 dark:bg-gray-900 dark:ring-white/10"
      >
        <div class="flex items-center gap-2 border-b border-gray-100 px-3 py-2 dark:border-gray-800">
          <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" class="h-3.5 w-3.5 text-gray-400">
            <path stroke-linecap="round" stroke-linejoin="round" d="m21 21-5.197-5.197m0 0A7.5 7.5 0 1 0 5.196 5.196a7.5 7.5 0 0 0 10.607 10.607Z" />
          </svg>
          <input
            ref="searchInputRef"
            v-model="searchQuery"
            type="text"
            class="w-full bg-transparent text-xs text-gray-900 caret-gray-900 outline-none placeholder:text-gray-400 dark:text-gray-100 dark:caret-gray-100"
            placeholder="Search a model"
          />
          <span v-if="isRefreshing" class="shrink-0 text-[10px] text-gray-400 dark:text-gray-500">
            刷新中
          </span>
        </div>

        <div v-if="filteredModels.length" class="min-h-0 flex-1 overflow-y-auto p-1.5">
          <button
            v-for="model in filteredModels"
            :key="model.id"
            :data-model-id="model.id"
            type="button"
            class="flex w-full items-center gap-2 rounded-lg px-2 py-1.5 text-left transition"
            :class="[
              model.id === modelValue?.id ? 'bg-gray-100 ring-1 ring-gray-200 dark:bg-gray-800 dark:ring-gray-700' : '',
              isLocked(model)
                ? 'cursor-not-allowed opacity-55'
                : 'hover:bg-gray-100 dark:hover:bg-gray-800',
            ]"
            :disabled="isLocked(model)"
            :title="isLocked(model) ? '当前会员不可使用该模型' : model.name"
            @click="select(model)"
          >
            <img
              :src="getModelAvatar(model)"
              :alt="model.name"
              class="h-[18px] w-[18px] shrink-0 rounded-full object-cover"
            />

            <div class="min-w-0 flex-1">
              <div class="truncate text-xs font-medium leading-5 text-gray-900 dark:text-gray-100">
                {{ model.name }}
              </div>
              <div class="flex min-w-0 items-center gap-1.5 text-[10px] leading-4 text-gray-500 dark:text-gray-400">
                <span class="truncate">{{ getModelSourceLabel(model) }}</span>
                <span class="h-1 w-1 shrink-0 rounded-full bg-gray-300 dark:bg-gray-600"></span>
                <span class="truncate font-mono text-gray-400 dark:text-gray-500">{{ model.id }}</span>
              </div>
            </div>

            <span
              v-if="isLocked(model)"
              class="inline-flex h-6 w-6 shrink-0 items-center justify-center rounded-full bg-gray-100 text-gray-500 ring-1 ring-gray-200 dark:bg-gray-800 dark:text-gray-400 dark:ring-gray-700"
              title="当前会员不可使用该模型"
              aria-label="当前会员不可使用该模型"
            >
              <svg viewBox="0 0 20 20" fill="none" stroke="currentColor" stroke-width="1.8" class="h-3.5 w-3.5">
                <path stroke-linecap="round" stroke-linejoin="round" d="M6.5 8V6.5a3.5 3.5 0 1 1 7 0V8" />
                <path stroke-linecap="round" stroke-linejoin="round" d="M5.5 8h9A1.5 1.5 0 0 1 16 9.5v5A1.5 1.5 0 0 1 14.5 16h-9A1.5 1.5 0 0 1 4 14.5v-5A1.5 1.5 0 0 1 5.5 8Z" />
              </svg>
            </span>

            <svg
              v-else-if="model.id === modelValue?.id"
              viewBox="0 0 20 20"
              fill="none"
              stroke="currentColor"
              stroke-width="2.4"
              class="h-3.5 w-3.5 shrink-0 text-gray-700 dark:text-gray-200"
            >
              <path stroke-linecap="round" stroke-linejoin="round" d="m4.5 10 3.5 3.5 7-7" />
            </svg>
          </button>
        </div>

        <div v-else class="px-3 py-6 text-center text-xs text-gray-500 dark:text-gray-400">
          No results found
        </div>
      </div>
    </Teleport>
  </div>
</template>
