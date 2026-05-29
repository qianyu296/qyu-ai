<script setup lang="ts">
import type { ChatListItem } from '@/types'
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { useI18n } from 'vue-i18n'

const props = defineProps<{
  chat: ChatListItem
  active: boolean
}>()

const emit = defineEmits<{
  navigate: []
  pin: []
  archive: []
  delete: []
}>()
const { t } = useI18n()

const showMenu = ref(false)

function normalizeTimestamp(timestamp?: number | null) {
  if (!timestamp || !Number.isFinite(timestamp) || timestamp <= 0) {
    return null
  }

  return timestamp < 1_000_000_000_000 ? timestamp * 1000 : timestamp
}

const timeLabel = computed(() => {
  const timestamp = normalizeTimestamp(props.chat.updated_at) ?? normalizeTimestamp(props.chat.created_at)
  if (!timestamp) {
    return ''
  }

  const diff = Math.max(0, Date.now() - timestamp)
  const minutes = Math.floor(diff / 60000)
  const hours = Math.floor(minutes / 60)
  const days = Math.floor(hours / 24)

  if (days > 0) {
    return `${days}d`
  }

  if (hours > 0) {
    return `${hours}h`
  }

  if (minutes > 0) {
    return `${minutes}m`
  }

  return '1m'
})

function toggleMenu() {
  showMenu.value = !showMenu.value
}

function closeMenu() {
  showMenu.value = false
}

function handlePointerDown(event: MouseEvent) {
  const target = event.target as HTMLElement | null
  if (!target) {
    return
  }

  if (target.closest('[data-chat-row-menu]')) {
    return
  }

  closeMenu()
}

onMounted(() => {
  window.addEventListener('pointerdown', handlePointerDown)
})

onBeforeUnmount(() => {
  window.removeEventListener('pointerdown', handlePointerDown)
})
</script>

<template>
  <div class="group relative">
    <button
      type="button"
      class="w-full rounded-xl px-[11px] py-[7px] text-left transition focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-blue-500/25 dark:focus-visible:ring-blue-400/30"
      :class="active
        ? 'bg-gray-100 dark:bg-gray-900'
        : 'hover:bg-gray-100 dark:hover:bg-gray-950'"
      @click="emit('navigate')"
    >
      <div class="flex min-w-0 items-center">
        <div
          dir="auto"
          class="min-w-0 flex-1 truncate text-sm"
          :class="active ? 'font-medium text-gray-950 dark:text-gray-50' : 'font-medium text-gray-800 dark:text-gray-200'"
        >
          {{ chat.title || t('chatRow.untitled') }}
        </div>
        <div v-if="timeLabel" class="pl-2 text-[10px] font-medium text-gray-500 transition group-hover:opacity-0 dark:text-gray-400">
          {{ timeLabel }}
        </div>
      </div>
    </button>

    <div
      class="pointer-events-none absolute inset-y-0 right-0 flex items-center bg-gradient-to-l pl-8 pr-1.5"
      :class="active ? 'from-gray-100 dark:from-gray-900' : 'from-gray-100 dark:from-gray-950'"
    >
      <div data-chat-row-menu class="pointer-events-auto relative">
        <button
          type="button"
          class="invisible rounded-md p-1 text-gray-500 transition hover:bg-white/80 hover:text-gray-900 group-hover:visible dark:text-gray-400 dark:hover:bg-gray-800 dark:hover:text-gray-100"
          :class="showMenu ? 'visible bg-white/80 dark:bg-gray-800' : ''"
          :title="t('chatRow.menu')"
          @click.stop="toggleMenu"
        >
          <svg viewBox="0 0 16 16" fill="currentColor" class="h-4 w-4">
            <path d="M2 8a1.5 1.5 0 1 1 3 0 1.5 1.5 0 0 1-3 0ZM6.5 8a1.5 1.5 0 1 1 3 0 1.5 1.5 0 0 1-3 0ZM12.5 6.5a1.5 1.5 0 1 0 0 3 1.5 1.5 0 0 0 0-3Z" />
          </svg>
        </button>

        <div
          v-if="showMenu"
          class="absolute right-0 top-8 z-20 w-32 rounded-xl border border-gray-200 bg-white p-1 shadow-lg dark:border-gray-800 dark:bg-gray-900"
        >
          <button
            type="button"
            class="flex w-full items-center gap-2 rounded-lg px-2.5 py-2 text-left text-xs text-gray-700 transition hover:bg-gray-100 dark:text-gray-200 dark:hover:bg-gray-800"
            @click.stop="emit('pin'); closeMenu()"
          >
            <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.1" class="h-3.5 w-3.5">
              <path stroke-linecap="round" stroke-linejoin="round" d="m15 4.5 4.5 4.5-3 1.5v3.75l1.5 1.5v.75h-5.25V21l-1.5-1.5L9.75 21v-4.5H4.5v-.75l1.5-1.5V10.5l-3-1.5L7.5 4.5H15Z" />
            </svg>
            <span>{{ chat.pinned ? t('chatRow.unpin') : t('chatRow.pin') }}</span>
          </button>
          <button
            type="button"
            class="flex w-full items-center gap-2 rounded-lg px-2.5 py-2 text-left text-xs text-gray-700 transition hover:bg-gray-100 dark:text-gray-200 dark:hover:bg-gray-800"
            @click.stop="emit('archive'); closeMenu()"
          >
            <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.1" class="h-3.5 w-3.5">
              <path stroke-linecap="round" stroke-linejoin="round" d="M3.75 7.5h16.5M4.5 7.5h15v10.125A2.625 2.625 0 0 1 16.875 20.25h-9.75A2.625 2.625 0 0 1 4.5 17.625V7.5Z" />
              <path stroke-linecap="round" stroke-linejoin="round" d="M9 11.25h6" />
              <path stroke-linecap="round" stroke-linejoin="round" d="M5.625 3.75h12.75A1.875 1.875 0 0 1 20.25 5.625V7.5H3.75V5.625A1.875 1.875 0 0 1 5.625 3.75Z" />
            </svg>
            <span>{{ t('chatRow.archive') }}</span>
          </button>
          <button
            type="button"
            class="flex w-full items-center gap-2 rounded-lg px-2.5 py-2 text-left text-xs text-red-600 transition hover:bg-red-50 dark:text-red-300 dark:hover:bg-red-950/30"
            @click.stop="emit('delete'); closeMenu()"
          >
            <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" class="h-3.5 w-3.5">
              <path stroke-linecap="round" stroke-linejoin="round" d="m14.74 9-.346 9m-4.788 0L9.26 9m9.968-3.21c.342.052.682.107 1.022.166M19.228 5.79 18.16 19.673a2.25 2.25 0 0 1-2.244 2.077H8.084A2.25 2.25 0 0 1 5.84 19.673L4.772 5.79m14.456 0a48.108 48.108 0 0 0-3.478-.397m-12 .562c.34-.059.68-.114 1.022-.165m0 0a48.11 48.11 0 0 1 3.478-.397m7.5 0v-.916c0-1.18-.91-2.164-2.09-2.201a51.964 51.964 0 0 0-3.32 0c-1.18.037-2.09 1.022-2.09 2.201v.916m7.5 0a48.667 48.667 0 0 0-7.5 0" />
            </svg>
            <span>{{ t('chatRow.delete') }}</span>
          </button>
        </div>
      </div>
    </div>
  </div>
</template>
