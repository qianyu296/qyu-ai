<script setup lang="ts">
import type { ChatFolder } from '@/types'

defineProps<{
  folder: ChatFolder
}>()
</script>

<template>
  <div class="rounded-xl border border-gray-200 px-3 py-2 text-sm text-gray-600 dark:border-gray-800 dark:text-gray-300">
    {{ folder.name }}
  </div>
</template>

