<script setup lang="ts">
import type { Prompt } from '@/types'
import { computed, ref } from 'vue'
import { useI18n } from 'vue-i18n'

const props = defineProps<{
  prompts: Prompt[]
  isLoading: boolean
  loadError: string
  selectedId: string
  isCreateMode: boolean
  currentPage: number
  totalPages: number
  hasNextPage: boolean
}>()

const emit = defineEmits<{
  refresh: []
  create: []
  select: [id: string]
  preview: [id: string]
  toggle: [prompt: Prompt]
  copy: [prompt: Prompt]
  delete: [prompt: Prompt]
  prevPage: []
  nextPage: []
}>()

const { t } = useI18n()
const searchQuery = ref('')

const filteredPrompts = computed(() => {
  const keyword = searchQuery.value.trim().toLowerCase()
  if (!keyword) {
    return props.prompts
  }

  return props.prompts.filter((prompt) => {
    return [prompt.name, prompt.command, prompt.content].some((value) =>
      value.toLowerCase().includes(keyword)
    )
  })
})

function formatTimestamp(timestamp?: number) {
  if (!timestamp) {
    return '—'
  }

  return new Intl.DateTimeFormat('zh-CN', {
    month: '2-digit',
    day: '2-digit',
    hour: '2-digit',
    minute: '2-digit',
  }).format(timestamp)
}

function contentSnippet(prompt: Prompt) {
  return prompt.content.replace(/\s+/g, ' ').trim().slice(0, 50)
}
</script>

<template>
  <section class="min-w-0 overflow-hidden rounded-[28px] border border-gray-200 bg-white shadow-sm dark:border-gray-800 dark:bg-gray-950">
    <!-- Search & Actions -->
    <div class="grid gap-3 border-b border-gray-100 px-5 py-4 dark:border-gray-850 lg:grid-cols-[minmax(0,1fr)_auto] lg:items-center">
      <div class="flex min-h-11 items-center rounded-2xl border border-gray-200 bg-gray-50 px-3.5 transition focus-within:border-blue-300 focus-within:bg-white focus-within:ring-4 focus-within:ring-blue-500/10 dark:border-gray-800 dark:bg-gray-900 dark:focus-within:border-blue-700 dark:focus-within:bg-gray-950">
        <div class="mr-3 self-center text-gray-400">
          <svg viewBox="0 0 20 20" fill="none" class="h-3.5 w-3.5" stroke="currentColor" stroke-width="1.75">
            <circle cx="9" cy="9" r="5.5" />
            <path d="m13.5 13.5 4 4" stroke-linecap="round" />
          </svg>
        </div>
        <input
          v-model="searchQuery"
          class="w-full bg-transparent py-1 text-sm text-gray-900 outline-none placeholder:text-gray-400 dark:text-gray-100"
          :placeholder="t('prompts.searchPlaceholder')"
        />
        <button
          v-if="searchQuery"
          type="button"
          class="rounded-full p-1 text-gray-400 transition hover:bg-gray-100 dark:hover:bg-gray-800"
          aria-label="clear search"
          @click="searchQuery = ''"
        >
          <svg viewBox="0 0 20 20" fill="none" class="h-3 w-3" stroke="currentColor" stroke-width="2">
            <path d="M5 5l10 10M15 5 5 15" stroke-linecap="round" />
          </svg>
        </button>
      </div>

      <div class="flex items-center gap-2">
        <button
          type="button"
          class="inline-flex min-h-10 items-center justify-center gap-2 rounded-2xl border border-gray-200 bg-white px-4 text-sm font-medium text-gray-700 shadow-sm transition hover:border-gray-300 hover:bg-gray-50 focus:outline-none focus:ring-2 focus:ring-blue-500/20 dark:border-gray-800 dark:bg-gray-900 dark:text-gray-100 dark:hover:bg-gray-850"
          @click="emit('refresh')"
        >
          <svg viewBox="0 0 20 20" fill="none" stroke="currentColor" stroke-width="1.8" class="h-4 w-4">
            <path d="M16.25 10a6.25 6.25 0 1 1-1.83-4.42M16.25 4.25v4h-4" stroke-linecap="round" stroke-linejoin="round" />
          </svg>
          {{ filteredPrompts.length }} / {{ prompts.length }}
        </button>
        <button
          type="button"
          class="inline-flex min-h-10 items-center justify-center gap-2 rounded-2xl bg-blue-600 px-4 text-sm font-semibold text-white shadow-sm shadow-blue-600/20 transition hover:bg-blue-500 focus:outline-none focus:ring-2 focus:ring-blue-500/30 dark:bg-blue-500 dark:hover:bg-blue-400"
          @click="emit('create')"
        >
          <svg v-if="!isCreateMode" viewBox="0 0 20 20" fill="none" stroke="currentColor" stroke-width="1.9" class="h-4 w-4">
            <path d="M10 4.25v11.5M4.25 10h11.5" stroke-linecap="round" />
          </svg>
          {{ isCreateMode ? t('common.collapse') : t('prompts.newPrompt') }}
        </button>
      </div>
    </div>

    <!-- Loading -->
    <div v-if="isLoading" class="divide-y divide-gray-100 dark:divide-gray-850">
      <div
        v-for="index in 5"
        :key="index"
        class="flex items-center gap-6 px-5 py-4 animate-pulse"
      >
        <div class="h-4 w-32 rounded bg-gray-200 dark:bg-gray-800"></div>
        <div class="h-4 w-20 rounded bg-gray-200 dark:bg-gray-800"></div>
        <div class="h-4 w-16 rounded bg-gray-200 dark:bg-gray-800"></div>
        <div class="h-4 w-24 rounded bg-gray-200 dark:bg-gray-800"></div>
        <div class="ml-auto h-4 w-28 rounded bg-gray-200 dark:bg-gray-800"></div>
      </div>
    </div>

    <!-- Error -->
    <div
      v-else-if="loadError"
      class="px-5 py-4 text-sm text-red-600 dark:text-red-300"
    >
      {{ loadError }}
    </div>

    <!-- Empty -->
    <div
      v-else-if="!filteredPrompts.length"
      class="flex flex-col items-center justify-center py-16 text-center"
    >
      <div class="mb-4 flex h-12 w-12 items-center justify-center rounded-2xl border border-gray-200 bg-gray-50 text-gray-400 dark:border-gray-800 dark:bg-gray-900">
        <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" class="h-6 w-6">
          <path d="M7 7.5h10M7 12h7M7 16.5h5" stroke-linecap="round" />
          <rect x="4" y="4" width="16" height="16" rx="3.5" />
        </svg>
      </div>
      <div class="text-lg font-medium text-gray-900 dark:text-gray-100">
        {{ t('prompts.emptyTitle') }}
      </div>
      <div class="mt-1 text-xs text-gray-500 dark:text-gray-400">
        {{ t('prompts.emptyDescription') }}
      </div>
    </div>

    <!-- Table -->
    <div v-else>
      <!-- Table Header -->
      <div class="hidden border-b border-gray-100 bg-gray-50/70 px-5 py-3 text-xs font-medium uppercase tracking-wide text-gray-500 dark:border-gray-850 dark:bg-gray-900/60 dark:text-gray-400 lg:grid" style="grid-template-columns: minmax(0, 2fr) 120px 100px 140px minmax(0, 2.5fr) 180px; gap: 16px;">
        <div>{{ t('prompts.fields.name') }}</div>
        <div>{{ t('prompts.fields.command') }}</div>
        <div>{{ t('models.columns.status') }}</div>
        <div>Updated</div>
        <div>Content</div>
        <div class="text-right">{{ t('models.columns.actions') }}</div>
      </div>

      <!-- Rows -->
      <div class="divide-y divide-gray-100 dark:divide-gray-850">
        <article
          v-for="prompt in filteredPrompts"
          :key="prompt.id"
          class="group grid items-center gap-x-4 px-5 py-3.5 transition hover:bg-blue-50/30 dark:hover:bg-blue-950/10"
          style="grid-template-columns: minmax(0, 2fr) 120px 100px 140px minmax(0, 2.5fr) 180px;"
        >
          <!-- Name -->
          <div class="min-w-0 overflow-hidden">
            <h3 class="truncate text-[15px] font-semibold text-gray-950 dark:text-gray-100">
              {{ prompt.name }}
            </h3>
          </div>

          <!-- Command -->
          <div class="min-w-0 overflow-hidden">
            <span class="inline-flex max-w-full items-center rounded-full bg-gray-100 px-2.5 py-1 text-xs font-medium text-gray-700 dark:bg-gray-900 dark:text-gray-300">
              <span class="truncate">/{{ prompt.command }}</span>
            </span>
          </div>

          <!-- Status -->
          <div>
            <button
              type="button"
              class="inline-flex min-h-[36px] shrink-0 items-center gap-1.5 rounded-full px-3 py-1 text-xs font-medium transition focus:outline-none focus:ring-2 focus:ring-blue-500/20"
              :class="prompt.is_active
                ? 'bg-emerald-50 text-emerald-700 ring-1 ring-emerald-100 hover:bg-emerald-100 dark:bg-emerald-950/40 dark:text-emerald-300 dark:ring-emerald-900/60 dark:hover:bg-emerald-950/60'
                : 'bg-gray-100 text-gray-600 ring-1 ring-gray-200 hover:bg-gray-200 dark:bg-gray-900 dark:text-gray-300 dark:ring-gray-800 dark:hover:bg-gray-850'"
              @click.stop="emit('toggle', prompt)"
            >
              <span
                class="h-1.5 w-1.5 rounded-full"
                :class="prompt.is_active ? 'bg-emerald-500' : 'bg-gray-400'"
              ></span>
              {{ prompt.is_active ? t('common.enabled') : t('common.disabled') }}
            </button>
          </div>

          <!-- Updated -->
          <div class="overflow-hidden text-xs text-gray-500 dark:text-gray-400">
            <span class="truncate">{{ formatTimestamp(prompt.updated_at) }}</span>
          </div>

          <!-- Content Preview -->
          <div class="min-w-0 overflow-hidden">
            <button
              type="button"
              class="block w-full cursor-pointer truncate text-left text-xs text-blue-600 transition hover:underline dark:text-blue-300"
              @click.stop="emit('preview', prompt.id)"
            >
              {{ contentSnippet(prompt) }}{{ prompt.content.length > 50 ? '…' : '' }}
            </button>
          </div>

          <!-- Actions -->
          <div class="flex justify-end gap-1.5">
            <button
              type="button"
              class="inline-flex min-h-[36px] items-center gap-1.5 rounded-xl border border-gray-200 bg-white px-3 py-1.5 text-xs font-medium text-gray-600 shadow-sm transition hover:border-blue-200 hover:bg-blue-50 hover:text-blue-700 focus:outline-none focus:ring-2 focus:ring-blue-500/20 dark:border-gray-800 dark:bg-gray-900 dark:text-gray-300 dark:hover:border-blue-900 dark:hover:bg-blue-950/30 dark:hover:text-blue-300"
              @click.stop="emit('preview', prompt.id)"
            >
              <svg viewBox="0 0 20 20" fill="none" stroke="currentColor" stroke-width="1.8" class="h-3.5 w-3.5">
                <path d="M2.75 10s2.5-4.25 7.25-4.25S17.25 10 17.25 10 14.75 14.25 10 14.25 2.75 10 2.75 10Z" stroke-linecap="round" stroke-linejoin="round" />
                <circle cx="10" cy="10" r="1.75" />
              </svg>
              {{ t('models.viewAction') }}
            </button>
            <button
              type="button"
              class="inline-flex min-h-[36px] items-center gap-1.5 rounded-xl border border-gray-200 bg-white px-3 py-1.5 text-xs font-medium text-gray-600 shadow-sm transition hover:border-blue-200 hover:bg-blue-50 hover:text-blue-700 focus:outline-none focus:ring-2 focus:ring-blue-500/20 dark:border-gray-800 dark:bg-gray-900 dark:text-gray-300 dark:hover:border-blue-900 dark:hover:bg-blue-950/30 dark:hover:text-blue-300"
              @click.stop="emit('select', prompt.id)"
            >
              <svg viewBox="0 0 20 20" fill="none" stroke="currentColor" stroke-width="1.8" class="h-3.5 w-3.5">
                <path d="M12.25 3.75l4 4M4.75 15.25l.5-3.5 3.5.5L18.25 2.75a1.06 1.06 0 0 0-1.5-1.5L7.25 10.75l.5 3.5Z" stroke-linecap="round" stroke-linejoin="round" />
              </svg>
              {{ t('common.edit') }}
            </button>
            <button
              type="button"
              class="inline-flex min-h-[36px] items-center gap-1.5 rounded-xl border border-transparent px-3 py-1.5 text-xs font-medium text-red-500 transition hover:border-red-100 hover:bg-red-50 hover:text-red-600 focus:outline-none focus:ring-2 focus:ring-red-500/20 dark:hover:border-red-950 dark:hover:bg-red-950/30"
              @click.stop="emit('delete', prompt)"
            >
              <svg viewBox="0 0 20 20" fill="none" stroke="currentColor" stroke-width="1.8" class="h-3.5 w-3.5">
                <path d="M7.25 3.75h5.5M4.75 6.25h10.5M8.25 8.75v5M11.75 8.75v5M6 6.25l.6 9.05a1.5 1.5 0 0 0 1.5 1.4h3.8a1.5 1.5 0 0 0 1.5-1.4l.6-9.05" stroke-linecap="round" stroke-linejoin="round" />
              </svg>
              {{ t('common.delete') }}
            </button>
          </div>
        </article>
      </div>

      <!-- Pagination Footer -->
      <div class="flex items-center justify-between border-t border-gray-100 bg-gray-50/70 px-5 py-4 text-sm text-gray-500 dark:border-gray-850 dark:bg-gray-900/60 dark:text-gray-400">
        <div>{{ t('common.pageSummary', { currentPage, totalPages: hasNextPage ? '…' : totalPages }) }}</div>
        <div class="flex gap-2">
          <button
            type="button"
            class="rounded-xl border border-gray-200 px-3 py-1.5 transition hover:bg-gray-50 disabled:cursor-not-allowed disabled:border-gray-100 disabled:bg-gray-50 disabled:text-gray-300 dark:border-gray-800 dark:hover:bg-gray-850 dark:disabled:border-gray-850 dark:disabled:bg-gray-950 dark:disabled:text-gray-700"
            :disabled="currentPage <= 1"
            @click="emit('prevPage')"
          >
            {{ t('common.previousPage') }}
          </button>
          <button
            type="button"
            class="rounded-xl border border-gray-200 px-3 py-1.5 transition hover:bg-gray-50 disabled:cursor-not-allowed disabled:border-gray-100 disabled:bg-gray-50 disabled:text-gray-300 dark:border-gray-800 dark:hover:bg-gray-850 dark:disabled:border-gray-850 dark:disabled:bg-gray-950 dark:disabled:text-gray-700"
            :disabled="!hasNextPage"
            @click="emit('nextPage')"
          >
            {{ t('common.nextPage') }}
          </button>
        </div>
      </div>
    </div>
  </section>
</template>
