<script setup lang="ts">
import { authApi } from '@/api/auth'
import AuthGateModal from '@/components/auth/AuthGateModal.vue'
import AppDialogHost from '@/components/common/AppDialogHost.vue'
import { useAuthGateStore } from '@/stores/authGate'
import { useAuthStore } from '@/stores/auth'
import { onMounted, watch } from 'vue'
import { RouterView, useRoute, useRouter } from 'vue-router'
import { Toaster } from 'vue-sonner'

const authStore = useAuthStore()
const authGate = useAuthGateStore()
const route = useRoute()
const router = useRouter()

function removeSplashScreen() {
  const splash = document.getElementById('splash-screen')
  splash?.remove()
  document.documentElement.style.overflowY = ''
}

onMounted(async () => {
  authStore.restoreAuth()
  removeSplashScreen()

  if (!authStore.token) {
    return
  }

  try {
    const session = await authApi.getSession()
    authStore.setAuth(authStore.token, session)
  } catch {
    authStore.clearAuth()
  }
})

watch(
  () => route.query.signin,
  async (signin) => {
    if (signin !== '1' || authStore.isAuthenticated || authGate.isOpen) {
      return
    }

    const redirect = typeof route.query.redirect === 'string' && route.query.redirect.startsWith('/')
      ? route.query.redirect
      : null
    const signedIn = await authGate.requestSignIn()

    if (signedIn && redirect) {
      await router.replace(redirect)
      return
    }

    await router.replace('/')
  },
  { immediate: true }
)
</script>

<template>
  <RouterView />
  <AuthGateModal />
  <AppDialogHost />
  <Toaster position="top-right" rich-colors close-button />
</template>
