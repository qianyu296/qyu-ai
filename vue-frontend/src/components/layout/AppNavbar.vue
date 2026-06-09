<script setup lang="ts">
import { authApi } from '@/api/auth'
import UserAvatar from '@/components/common/UserAvatar.vue'
import { useAuthStore } from '@/stores/auth'
import { useBrandingStore } from '@/stores/branding'
import { useUiStore } from '@/stores/ui'
import { computed, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'

const authStore = useAuthStore()
const brandingStore = useBrandingStore()
const uiStore = useUiStore()
const router = useRouter()
const route = useRoute()

const isLoggingOut = ref(false)
const displayName = computed(() => authStore.user?.name || authStore.user?.email || 'User')
const pageTitle = computed(() => {
  if (route.name === 'Home') {
    return 'New Chat'
  }

  if (route.name === 'Chat') {
    return 'Chat'
  }

  if (route.path.startsWith('/workspace/')) {
    return 'Workspace'
  }

  if (route.path.startsWith('/admin/')) {
    return 'Admin'
  }

  if (route.path.startsWith('/settings')) {
    return 'Settings'
  }

  return brandingStore.appName
})

async function handleSignOut() {
  isLoggingOut.value = true

  try {
    await authApi.signOut().catch(() => undefined)
    authStore.clearAuth()
    await router.push('/')
  } finally {
    isLoggingOut.value = false
  }
}

async function handleNewChat() {
  await router.push('/')
}
</script>

<template>
  <header
    class="sticky top-0 z-20 flex h-14 items-center gap-3 border-b border-gray-200/80 bg-white/90 px-4 backdrop-blur dark:border-gray-800/80 dark:bg-gray-900/90"
  >
    <button
      class="inline-flex h-9 w-9 items-center justify-center rounded-xl text-gray-600 hover:bg-gray-100 dark:text-gray-300 dark:hover:bg-gray-800"
      @click="uiStore.toggleSidebar()"
    >
      ☰
    </button>

    <div class="min-w-0 flex-1 px-1">
      <div class="truncate text-sm font-medium text-gray-900 dark:text-gray-50">
        {{ pageTitle }}
      </div>
      <div class="truncate text-xs text-gray-500 dark:text-gray-400">
        {{ brandingStore.appName }}
      </div>
    </div>

    <button
      class="rounded-xl bg-gray-900 px-3 py-2 text-sm font-medium text-white hover:bg-gray-800 dark:bg-white dark:text-gray-900 dark:hover:bg-gray-100"
      @click="handleNewChat"
    >
      New Chat
    </button>

    <div class="flex items-center gap-3 rounded-2xl border border-gray-200 px-2 py-1.5 dark:border-gray-700">
      <UserAvatar
        :src="authStore.user?.profile_image_url ?? null"
        :name="authStore.user?.name"
        size="sm"
      />
      <div class="hidden text-right sm:block">
        <div class="max-w-32 truncate text-sm font-medium text-gray-900 dark:text-gray-100">
          {{ displayName }}
        </div>
        <div class="text-xs text-gray-500 dark:text-gray-400">
          {{ authStore.user?.role ?? 'user' }}
        </div>
      </div>
      <button
        :disabled="isLoggingOut"
        class="rounded-lg px-2 py-1 text-xs text-gray-600 hover:bg-gray-100 dark:text-gray-300 dark:hover:bg-gray-800"
        @click="handleSignOut"
      >
        {{ isLoggingOut ? '退出中...' : '退出' }}
      </button>
    </div>
  </header>
</template>
