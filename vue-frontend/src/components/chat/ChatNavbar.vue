<script setup lang="ts">
import { useRedirectNavigation } from '@/composables/useRedirectNavigation'
import { useUiStore } from '@/stores/ui'
import type { Model } from '@/types'
import { computed } from 'vue'
import { useI18n } from 'vue-i18n'
import KnowledgeSelector from './KnowledgeSelector.vue'
import ModelSelector from './ModelSelector.vue'

const model = defineModel<Model | null>('model', {
  default: null,
})

const knowledgeIds = defineModel<string[]>('knowledgeIds', {
  default: [],
})

const props = withDefaults(defineProps<{
  chatId?: string | null
  showModelSelector?: boolean
}>(), {
  chatId: null,
  showModelSelector: true,
})

const uiStore = useUiStore()
const { route, router } = useRedirectNavigation('/')
const { t } = useI18n()

const isHome = computed(() => route.name === 'Home')

async function handleNewChat() {
  await router.push('/')
}
</script>

<template>
  <nav
    class="sticky top-0 z-30 -mb-12 flex w-full flex-col items-center px-2.5 pb-1 pt-1"
    :class="props.chatId ? 'pt-0.5' : 'pt-1'"
  >
    <div class="relative flex w-full items-center gap-1">
      <div
        class="pointer-events-none absolute inset-0 -bottom-10 z-[-1] bg-linear-to-b from-white/90 via-white/50 via-40% to-transparent dark:from-gray-900/90 dark:via-gray-900/50 dark:to-transparent"
        :class="props.chatId ? 'visible' : 'invisible'"
      ></div>

      <button
        class="flex flex-none rounded-lg p-1.5 text-gray-600 transition hover:bg-gray-100 dark:text-gray-400 dark:hover:bg-gray-850 md:hidden"
        :aria-label="t('chatNavbar.toggleSidebar')"
        @click="uiStore.toggleSidebar()"
      >
        <svg viewBox="0 0 20 20" fill="none" class="h-5 w-5" stroke="currentColor" stroke-width="1.75">
          <path d="M3 5.75h14M3 10h14M3 14.25h14" stroke-linecap="round" />
        </svg>
      </button>

      <div class="flex min-w-0 flex-1 items-center overflow-hidden py-0.5" :class="uiStore.isSidebarVisible ? 'ml-1' : ''">
        <div class="flex min-w-0 flex-1 items-center gap-2">
          <div class="min-w-0 flex-1">
            <ModelSelector v-if="showModelSelector" v-model="model" />
          </div>
          <KnowledgeSelector
            v-if="props.chatId"
            v-model="knowledgeIds"
          />
        </div>
      </div>

      <div class="flex flex-none items-start gap-1 text-gray-600 dark:text-gray-400">
        <button
          v-if="!isHome || props.chatId"
          type="button"
          class="flex rounded-xl px-2 py-2 transition hover:bg-gray-50 dark:hover:bg-gray-850"
          :aria-label="t('chatNavbar.newChat')"
          @click="handleNewChat"
        >
          <svg viewBox="0 0 20 20" fill="none" class="h-[18px] w-[18px]" stroke="currentColor" stroke-width="1.75">
            <path d="M10 4v12M4 10h12" stroke-linecap="round" />
          </svg>
        </button>
      </div>
    </div>
  </nav>
</template>
