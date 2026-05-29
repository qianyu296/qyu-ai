<script setup lang="ts">
import { useRedirectNavigation } from '@/composables/useRedirectNavigation'
import { useAuthStore } from '@/stores/auth'
import { useUiStore } from '@/stores/ui'
import { computed } from 'vue'
import { useI18n } from 'vue-i18n'

const authStore = useAuthStore()
const uiStore = useUiStore()
const { route, closeToRedirect, pushWithCurrentRedirect } = useRedirectNavigation('/')
const { t } = useI18n()

const items = computed(() => {
  const base = [
    { label: t('workspaceNav.knowledge'), to: '/workspace/knowledge' },
    { label: t('workspaceNav.prompts'), to: '/workspace/prompts' },
  ]

  if (authStore.isAdmin) {
    base.unshift(
      { label: t('workspaceNav.models'), to: '/workspace/models' },
    )

    base.push(
      { label: t('workspaceNav.skills'), to: '/workspace/skills', disabled: true },
      { label: t('workspaceNav.tools'), to: '/workspace/tools', disabled: true },
    )
  }

  return base
})

function isActive(path: string) {
  return route.path.startsWith(path)
}

async function navigate(path: string, disabled?: boolean) {
  if (disabled) {
    return
  }

  await pushWithCurrentRedirect(path)
}
</script>

<template>
  <nav class="px-2.5 pt-1.5 backdrop-blur-xl select-none">
    <div class="flex items-center gap-1">
      <button
        class="flex flex-none rounded-lg p-1.5 text-gray-600 transition hover:bg-gray-100 dark:text-gray-400 dark:hover:bg-gray-850 md:hidden"
        :aria-label="t('workspaceNav.toggleSidebar')"
        @click="uiStore.toggleSidebar()"
      >
        <svg viewBox="0 0 20 20" fill="none" class="h-5 w-5" stroke="currentColor" stroke-width="1.75">
          <path d="M3 5.75h14M3 10h14M3 14.25h14" stroke-linecap="round" />
        </svg>
      </button>

      <button
        type="button"
        class="flex flex-none rounded-lg p-1.5 text-gray-600 transition hover:bg-gray-100 dark:text-gray-400 dark:hover:bg-gray-850"
        :aria-label="t('common.back')"
        @click="closeToRedirect"
      >
        <svg viewBox="0 0 20 20" fill="none" class="h-5 w-5" stroke="currentColor" stroke-width="1.75">
          <path d="M12.5 4.5 7 10l5.5 5.5" stroke-linecap="round" stroke-linejoin="round" />
        </svg>
      </button>

      <div class="flex gap-1 overflow-x-auto scrollbar-none rounded-full bg-transparent py-1 text-center text-sm font-medium">
        <button
          v-for="item in items"
          :key="item.to"
          type="button"
          class="min-w-fit p-1.5 transition select-none"
          :class="isActive(item.to)
            ? 'text-gray-900 dark:text-white'
            : item.disabled
              ? 'cursor-not-allowed text-gray-300 dark:text-gray-600'
              : 'text-gray-300 hover:text-gray-700 dark:text-gray-600 dark:hover:text-white'"
          @click="navigate(item.to, item.disabled)"
        >
          {{ item.label }}
        </button>
      </div>
    </div>
  </nav>
</template>
