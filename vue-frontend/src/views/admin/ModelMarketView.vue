<script setup lang="ts">
import AdminTopNav from '@/components/layout/AdminTopNav.vue'
import { useRedirectNavigation } from '@/composables/useRedirectNavigation'
import { useAuthStore } from '@/stores/auth'
import ModelsView from '@/views/workspace/ModelsView.vue'
import { onMounted } from 'vue'

const authStore = useAuthStore()
const { router } = useRedirectNavigation('/')

onMounted(() => {
  if (!authStore.canAccessAdmin) {
    void router.replace('/')
  }
})
</script>

<template>
  <div class="flex h-full w-full flex-col">
    <AdminTopNav />

    <main class="mx-auto flex h-full w-full max-w-7xl flex-col px-4 py-4 lg:px-6">
      <div class="mb-4">
        <h1 class="text-2xl font-semibold text-gray-900 dark:text-gray-100">模型广场</h1>
        <p class="mt-1 text-sm text-gray-500 dark:text-gray-400">
          从渠道商拉取远端模型，选择需要开放的模型加入系统模型池，并维护同名模型的供应商权重。
        </p>
      </div>

      <ModelsView class="h-full" embedded readonly />
    </main>
  </div>
</template>
