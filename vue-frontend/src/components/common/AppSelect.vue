<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, useTemplateRef, watch, type CSSProperties } from 'vue'

type SelectValue = string | number

interface SelectOption {
  label: string
  value: SelectValue
}

const modelValue = defineModel<SelectValue | null>({
  default: null,
})

const props = withDefaults(defineProps<{
  options: SelectOption[]
  placeholder?: string
  disabled?: boolean
  size?: 'sm' | 'md'
  tone?: 'default' | 'ghost'
}>(), {
  placeholder: '请选择',
  disabled: false,
  size: 'md',
  tone: 'default',
})

const open = ref(false)
const panelStyle = ref<CSSProperties>({})
const triggerRef = useTemplateRef<HTMLButtonElement>('triggerRef')
const panelRef = useTemplateRef<HTMLDivElement>('panelRef')

const selectedOption = computed(() => (
  props.options.find((item) => item.value === modelValue.value) ?? null
))

const triggerClass = computed(() => {
  const sizeClass = props.size === 'sm'
    ? 'min-h-9 rounded-xl px-3 py-2 text-sm'
    : 'min-h-11 rounded-2xl px-4 py-3 text-sm'

  const toneClass = props.tone === 'ghost'
    ? 'border-transparent bg-transparent hover:bg-gray-100 dark:hover:bg-gray-800'
    : 'border border-gray-300 bg-white dark:border-gray-700 dark:bg-gray-900'

  return `${sizeClass} ${toneClass}`
})

function updatePanelPosition() {
  const rect = triggerRef.value?.getBoundingClientRect()
  if (!rect) {
    return
  }

  const width = Math.max(rect.width, 180)
  const gap = 8
  const availableBelow = window.innerHeight - rect.bottom - gap - 8
  const availableAbove = rect.top - gap - 8
  const preferredHeight = 280
  const openUp = availableBelow < 220 && availableAbove > availableBelow
  const maxHeight = Math.max(180, Math.min(preferredHeight, openUp ? availableAbove : availableBelow))

  panelStyle.value = {
    width: `${width}px`,
    left: `${Math.min(Math.max(8, rect.left), window.innerWidth - width - 8)}px`,
    top: openUp ? `${Math.max(8, rect.top - gap - maxHeight)}px` : `${rect.bottom + gap}px`,
    maxHeight: `${maxHeight}px`,
  }
}

function closePanel() {
  open.value = false
}

function togglePanel() {
  if (props.disabled) {
    return
  }

  open.value = !open.value
}

function selectOption(option: SelectOption) {
  modelValue.value = option.value
  closePanel()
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
    return
  }

  await nextTick()
  updatePanelPosition()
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
      :disabled="props.disabled"
      class="flex w-full items-center justify-between gap-3 text-left text-gray-900 outline-none transition focus:ring-2 focus:ring-blue-500/20 disabled:cursor-not-allowed disabled:opacity-60 dark:text-gray-100"
      :class="triggerClass"
      @click="togglePanel"
    >
      <span class="min-w-0 truncate">
        {{ selectedOption?.label ?? props.placeholder }}
      </span>
      <svg viewBox="0 0 20 20" fill="none" stroke="currentColor" stroke-width="2" class="h-4 w-4 shrink-0 text-gray-400 transition" :class="open ? 'rotate-180' : ''">
        <path d="m4 7 6 6 6-6" stroke-linecap="round" stroke-linejoin="round" />
      </svg>
    </button>

    <Teleport to="body">
      <div
        v-if="open"
        ref="panelRef"
        :style="panelStyle"
        class="fixed z-[110] overflow-hidden rounded-2xl border border-gray-200 bg-white shadow-[0_18px_50px_rgba(15,23,42,0.18)] ring-1 ring-black/5 dark:border-gray-800 dark:bg-gray-900 dark:ring-white/10"
      >
        <div class="overflow-y-auto p-2" :style="{ maxHeight: panelStyle.maxHeight }">
          <button
            v-for="option in props.options"
            :key="String(option.value)"
            type="button"
            class="flex w-full items-center justify-between gap-3 rounded-xl px-3 py-2 text-left text-sm transition hover:bg-gray-100 dark:hover:bg-gray-800"
            :class="option.value === modelValue ? 'bg-gray-100 dark:bg-gray-800' : ''"
            @click="selectOption(option)"
          >
            <span class="min-w-0 truncate text-gray-900 dark:text-gray-100">
              {{ option.label }}
            </span>
            <svg
              v-if="option.value === modelValue"
              viewBox="0 0 20 20"
              fill="none"
              stroke="currentColor"
              stroke-width="2.2"
              class="h-4 w-4 shrink-0 text-blue-600 dark:text-blue-300"
            >
              <path stroke-linecap="round" stroke-linejoin="round" d="m4.5 10 3.5 3.5 7-7" />
            </svg>
          </button>
        </div>
      </div>
    </Teleport>
  </div>
</template>
