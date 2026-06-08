<script setup lang="ts">
import AppSidebar from '@/components/layout/AppSidebar.vue'
import { useUiStore } from '@/stores/ui'
import { RouterView } from 'vue-router'

const uiStore = useUiStore()
</script>

<template>
  <div class="flex h-screen max-h-[100dvh] bg-white text-gray-900 dark:bg-gray-900 dark:text-gray-50">
    <Transition
      enter-active-class="transition-opacity duration-200"
      enter-from-class="opacity-0"
      enter-to-class="opacity-100"
      leave-active-class="transition-opacity duration-200"
      leave-from-class="opacity-100"
      leave-to-class="opacity-0"
    >
      <button
        v-if="uiStore.isSidebarVisible && !uiStore.sidebarCollapsed"
        class="fixed inset-0 z-30 bg-black/20 backdrop-blur-[1px] md:hidden"
        aria-label="Close sidebar"
        @click="uiStore.toggleSidebar()"
      ></button>
    </Transition>

    <AppSidebar />

    <div class="flex min-w-0 flex-1 flex-col overflow-hidden">
      <main class="flex-1 overflow-auto bg-white dark:bg-gray-900">
        <RouterView />
      </main>
    </div>
  </div>
</template>
