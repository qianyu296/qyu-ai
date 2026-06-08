<script setup lang="ts">
import { getFileContentUrl } from '@/api/client'
import type { ChatFile } from '@/types'
import { computed } from 'vue'

const props = defineProps<{
  files: ChatFile[]
  isRemoving?: boolean
}>()

const emit = defineEmits<{
  remove: [fileId: string]
}>()

function formatSize(size: number) {
  if (size < 1024) {
    return `${size} B`
  }

  if (size < 1024 * 1024) {
    return `${(size / 1024).toFixed(1)} KB`
  }

  return `${(size / (1024 * 1024)).toFixed(1)} MB`
}

const visibleFiles = computed(() => props.files.filter((file) => !!file.id))
</script>

<template>
  <div
    v-if="visibleFiles.length"
    class="border-b border-gray-200 bg-white/90 px-4 py-3 backdrop-blur dark:border-gray-800 dark:bg-gray-950/90 sm:px-6"
  >
    <div class="mx-auto flex w-full max-w-4xl flex-wrap gap-3">
      <a
        v-for="file in visibleFiles"
        :key="file.id"
        :href="getFileContentUrl(file.id)"
        target="_blank"
        rel="noreferrer"
        class="group flex min-w-0 items-center gap-3 rounded-2xl border border-gray-200 bg-gray-50 px-4 py-3 text-sm hover:border-blue-400 hover:bg-blue-50 dark:border-gray-700 dark:bg-gray-900 dark:hover:border-blue-500 dark:hover:bg-blue-950/20"
      >
        <span class="inline-flex h-10 w-10 items-center justify-center rounded-xl bg-blue-100 text-blue-700 dark:bg-blue-900/40 dark:text-blue-300">
          {{ file.content_type?.startsWith('image/') ? 'IMG' : 'FILE' }}
        </span>
        <span class="min-w-0 flex-1">
          <span class="block truncate font-medium text-gray-900 dark:text-gray-100">
            {{ file.filename }}
          </span>
          <span class="block text-xs text-gray-500 dark:text-gray-400">
            {{ formatSize(file.size) }}
          </span>
        </span>
        <button
          type="button"
          class="rounded-full px-2 py-1 text-xs text-gray-400 hover:text-red-600 disabled:cursor-not-allowed disabled:opacity-60 dark:hover:text-red-300"
          :disabled="isRemoving"
          @click.prevent="emit('remove', file.id)"
        >
          删除
        </button>
      </a>
    </div>
  </div>
</template>
