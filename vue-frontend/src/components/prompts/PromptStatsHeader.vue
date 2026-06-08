<script setup lang="ts">
import type { Prompt } from '@/types'
import { computed } from 'vue'
import { useI18n } from 'vue-i18n'

const props = defineProps<{
  prompts: Prompt[]
}>()

const { t } = useI18n()

const activeCount = computed(() => props.prompts.filter((p) => p.is_active).length)
const inactiveCount = computed(() => Math.max(0, props.prompts.length - activeCount.value))
</script>

<template>
  <section class="overflow-hidden rounded-[28px] border border-gray-200 bg-white shadow-sm dark:border-gray-800 dark:bg-gray-950">
    <div class="flex flex-col gap-5 border-b border-gray-100 px-5 py-5 dark:border-gray-850 md:flex-row md:items-start md:justify-between">
      <div class="min-w-0">
        <div class="inline-flex items-center gap-2 rounded-full border border-blue-100 bg-blue-50 px-3 py-1 text-xs font-medium text-blue-700 dark:border-blue-900/70 dark:bg-blue-950/40 dark:text-blue-200">
          <span class="h-1.5 w-1.5 rounded-full bg-blue-500"></span>
          {{ t('prompts.registryLabel') }}
        </div>
        <div class="mt-3 flex flex-wrap items-end gap-x-3 gap-y-1">
          <h1 class="text-2xl font-semibold tracking-tight text-gray-950 dark:text-gray-50">{{ t('prompts.title') }}</h1>
          <span class="pb-1 text-sm text-gray-500 dark:text-gray-400">
            {{ t('prompts.totalCount', { count: prompts.length }) }}
          </span>
        </div>
        <p class="mt-2 max-w-2xl text-sm leading-6 text-gray-500 dark:text-gray-400">
          {{ t('prompts.workspaceDescription') }}
        </p>
      </div>
    </div>

    <div class="grid gap-3 border-b border-gray-100 px-5 py-4 dark:border-gray-850 md:grid-cols-3">
      <div class="rounded-2xl border border-gray-100 bg-gray-50/80 px-4 py-3 dark:border-gray-800 dark:bg-gray-900/60">
        <div class="text-xs font-medium uppercase tracking-wide text-gray-500 dark:text-gray-400">{{ t('prompts.fields.name') }}</div>
        <div class="mt-1 flex items-end gap-2">
          <span class="text-2xl font-semibold text-gray-950 dark:text-gray-50">{{ prompts.length }}</span>
          <span class="pb-1 text-xs text-gray-500 dark:text-gray-400">total</span>
        </div>
      </div>
      <div class="rounded-2xl border border-gray-100 bg-gray-50/80 px-4 py-3 dark:border-gray-800 dark:bg-gray-900/60">
        <div class="text-xs font-medium uppercase tracking-wide text-gray-500 dark:text-gray-400">{{ t('common.enabled') }}</div>
        <div class="mt-1 flex items-end gap-2">
          <span class="text-2xl font-semibold text-gray-950 dark:text-gray-50">{{ activeCount }}</span>
          <span class="pb-1 text-xs text-emerald-600 dark:text-emerald-300">{{ t('common.enabled') }}</span>
        </div>
      </div>
      <div class="rounded-2xl border border-gray-100 bg-gray-50/80 px-4 py-3 dark:border-gray-800 dark:bg-gray-900/60">
        <div class="text-xs font-medium uppercase tracking-wide text-gray-500 dark:text-gray-400">{{ t('common.disabled') }}</div>
        <div class="mt-1 flex items-end gap-2">
          <span class="text-2xl font-semibold text-gray-950 dark:text-gray-50">{{ inactiveCount }}</span>
          <span class="pb-1 text-xs text-gray-500 dark:text-gray-400">{{ t('common.disabled') }}</span>
        </div>
      </div>
    </div>
  </section>
</template>
