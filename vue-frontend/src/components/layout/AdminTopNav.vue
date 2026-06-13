<script setup lang="ts">
import { useRedirectNavigation } from '@/composables/useRedirectNavigation'
import { useUiStore } from '@/stores/ui'
import { useI18n } from 'vue-i18n'

const uiStore = useUiStore()
const { route, closeToRedirect, pushWithCurrentRedirect } = useRedirectNavigation('/')
const { t } = useI18n()

const items = [
  { labelKey: 'adminNav.modelMarket', to: '/admin/models' },
  { labelKey: 'adminNav.channels', to: '/admin/channels' },
  { labelKey: 'adminNav.membership', to: '/admin/membership' },
  { labelKey: 'adminNav.mcpManagement', to: '/admin/mcp' },
  { labelKey: 'adminNav.users', to: '/admin/users/overview' },
  { labelKey: 'adminNav.analytics', to: '/admin/analytics', disabled: true },
  { labelKey: 'adminNav.evaluations', to: '/admin/evaluations', disabled: true },
  { labelKey: 'adminNav.functions', to: '/admin/functions', disabled: true },
  { labelKey: 'adminNav.settings', to: '/admin/settings/general' },
]

function isActive(path: string) {
  return route.path.startsWith(path.replace(/\/general$|\/overview$/, ''))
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
        :aria-label="t('adminNav.toggleSidebar')"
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

      <div class="flex gap-1 overflow-x-auto scrollbar-none rounded-full bg-transparent pt-1 text-center text-sm font-medium">
        <button
          v-for="item in items"
          :key="item.to"
          type="button"
          class="min-w-fit rounded-lg px-3 py-1.5 transition select-none"
          :class="isActive(item.to)
            ? 'bg-gray-900 text-white dark:bg-white dark:text-gray-950 shadow-sm'
            : item.disabled
              ? 'cursor-not-allowed text-gray-300 dark:text-gray-600'
              : 'text-gray-500 hover:bg-gray-100 hover:text-gray-900 dark:text-gray-400 dark:hover:bg-gray-800 dark:hover:text-gray-100'"
          @click="navigate(item.to, item.disabled)"
        >
          {{ t(item.labelKey) }}
        </button>
      </div>
    </div>
  </nav>
</template>

<style scoped>
.scrollbar-none::-webkit-scrollbar {
  display: none;
}
.scrollbar-none {
  -ms-overflow-style: none;
  scrollbar-width: none;
}
</style>
