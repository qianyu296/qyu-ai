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

    <main class="flex-1 overflow-hidden">
      <ModelsView class="h-full" embedded />
    </main>
  </div>
</template>
