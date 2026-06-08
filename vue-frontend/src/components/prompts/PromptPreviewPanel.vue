<script setup lang="ts">
import type { Prompt } from '@/types'
import { onMounted, onUnmounted, ref } from 'vue'
import { useI18n } from 'vue-i18n'

const props = defineProps<{
  prompt: Prompt
}>()

const emit = defineEmits<{
  close: []
  edit: [id: string]
  copy: [prompt: Prompt]
}>()

const { t } = useI18n()
const copiedId = ref<string | null>(null)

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

function handleCopy(prompt: Prompt) {
  emit('copy', prompt)
  copiedId.value = prompt.id
  window.setTimeout(() => {
    if (copiedId.value === prompt.id) {
      copiedId.value = null
    }
  }, 2000)
}

function handleKeydown(event: KeyboardEvent) {
  if (event.key === 'Escape') {
    emit('close')
  }
}

onMounted(() => {
  document.addEventListener('keydown', handleKeydown)
})

onUnmounted(() => {
  document.removeEventListener('keydown', handleKeydown)
})
</script>

<template>
  <Teleport to="body">
    <div class="fixed inset-0 z-50 flex items-center justify-center p-4">
      <!-- Backdrop -->
      <div
        class="absolute inset-0 bg-black/40 backdrop-blur-sm"
        @click="emit('close')"
      ></div>

      <!-- Modal -->
      <div class="relative z-10 w-full max-w-2xl overflow-hidden rounded-3xl border border-gray-200 bg-white shadow-2xl dark:border-gray-800 dark:bg-gray-950">
        <!-- Header -->
        <div class="flex items-start justify-between gap-4 border-b border-gray-100 px-6 py-5 dark:border-gray-850">
          <div class="min-w-0">
            <div class="text-xs font-medium uppercase tracking-[0.18em] text-gray-400 dark:text-gray-500">
              {{ t('prompts.previewLabel') }}
            </div>
            <h2 class="mt-2 text-lg font-semibold text-gray-950 dark:text-gray-100">
              {{ prompt.name }}
            </h2>
          </div>
          <button
            type="button"
            class="inline-flex h-9 w-9 shrink-0 cursor-pointer items-center justify-center rounded-xl border border-gray-200 text-gray-400 transition hover:border-gray-300 hover:bg-gray-50 focus:outline-none focus:ring-2 focus:ring-blue-500/20 dark:border-gray-800 dark:text-gray-500 dark:hover:bg-gray-850"
            aria-label="close"
            @click="emit('close')"
          >
            <svg viewBox="0 0 20 20" fill="none" class="h-4 w-4" stroke="currentColor" stroke-width="1.8">
              <path d="M5 5l10 10M15 5 5 15" stroke-linecap="round" />
            </svg>
          </button>
        </div>

        <!-- Body -->
        <div class="max-h-[70vh] overflow-y-auto px-6 py-5">
          <div class="space-y-5">
            <!-- Tags -->
            <div class="flex items-center gap-2">
              <div class="inline-flex items-center rounded-full bg-gray-100 px-2.5 py-1 text-xs font-medium text-gray-600 dark:bg-gray-800 dark:text-gray-300">
                /{{ prompt.command }}
              </div>
              <div
                class="inline-flex items-center gap-1.5 rounded-full px-2.5 py-1 text-xs font-medium"
                :class="prompt.is_active
                  ? 'bg-emerald-50 text-emerald-700 dark:bg-emerald-950/40 dark:text-emerald-300'
                  : 'bg-gray-100 text-gray-600 dark:bg-gray-800 dark:text-gray-300'"
              >
                <span
                  class="h-1.5 w-1.5 rounded-full"
                  :class="prompt.is_active ? 'bg-emerald-500' : 'bg-gray-400'"
                ></span>
                {{ prompt.is_active ? t('common.enabled') : t('common.disabled') }}
              </div>
            </div>

            <!-- Timestamps -->
            <div class="grid grid-cols-2 gap-3">
              <div class="rounded-2xl border border-gray-100 bg-gray-50/80 px-3 py-3 text-xs dark:border-gray-800 dark:bg-gray-900/60">
                <div class="uppercase tracking-[0.14em] text-gray-400 dark:text-gray-500">Created</div>
                <div class="mt-1 font-medium text-gray-900 dark:text-gray-100">
                  {{ formatTimestamp(prompt.created_at) }}
                </div>
              </div>
              <div class="rounded-2xl border border-gray-100 bg-gray-50/80 px-3 py-3 text-xs dark:border-gray-800 dark:bg-gray-900/60">
                <div class="uppercase tracking-[0.14em] text-gray-400 dark:text-gray-500">Updated</div>
                <div class="mt-1 font-medium text-gray-900 dark:text-gray-100">
                  {{ formatTimestamp(prompt.updated_at) }}
                </div>
              </div>
            </div>

            <!-- Content -->
            <div class="rounded-2xl border border-gray-100 bg-gray-50/60 p-5 dark:border-gray-800 dark:bg-gray-900/40">
              <div class="text-xs font-medium uppercase tracking-[0.16em] text-gray-400 dark:text-gray-500">
                Content
              </div>
              <div class="mt-3 whitespace-pre-wrap text-sm leading-7 text-gray-700 dark:text-gray-200">
                {{ prompt.content }}
              </div>
            </div>
          </div>
        </div>

        <!-- Footer -->
        <div class="flex justify-end gap-2 border-t border-gray-100 px-6 py-4 dark:border-gray-850">
          <button
            type="button"
            class="inline-flex min-h-10 items-center justify-center gap-2 rounded-2xl border border-gray-200 bg-white px-4 text-sm font-medium text-gray-700 shadow-sm transition hover:border-gray-300 hover:bg-gray-50 focus:outline-none focus:ring-2 focus:ring-blue-500/20 dark:border-gray-800 dark:bg-gray-900 dark:text-gray-100 dark:hover:bg-gray-850"
            @click="handleCopy(prompt)"
          >
            {{ copiedId === prompt.id ? t('prompts.copied') : t('common.copy') }}
          </button>
          <button
            type="button"
            class="inline-flex min-h-10 items-center justify-center gap-2 rounded-2xl bg-blue-600 px-4 py-2 text-sm font-semibold text-white shadow-sm shadow-blue-600/20 transition hover:bg-blue-500 focus:outline-none focus:ring-2 focus:ring-blue-500/30 dark:bg-blue-500 dark:hover:bg-blue-400"
            @click="emit('edit', prompt.id)"
          >
            {{ t('common.edit') }}
          </button>
        </div>
      </div>
    </div>
  </Teleport>
</template>
