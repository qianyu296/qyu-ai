import type { SessionUser } from '@/types'
import { canAccessAdmin as canAccessAdminByUser, hasPermission as userHasPermission, hasRole as userHasRole } from '@/utils/permissions'
import { defineStore } from 'pinia'
import { computed, ref } from 'vue'

const SESSION_USER_KEY = 'sessionUser'

export const useAuthStore = defineStore('auth', () => {
  const user = ref<SessionUser | null>(null)
  const token = ref<string | null>(null)
  const isAuthenticated = computed(() => !!token.value && !!user.value)

  function hasRole(role: string) {
    return userHasRole(user.value, role)
  }

  function hasPermission(permission: string) {
    return userHasPermission(user.value, permission)
  }

  const isAdmin = computed(() => hasRole('admin'))
  const canAccessAdmin = computed(() => canAccessAdminByUser(user.value))
  const canUseChat = computed(() => isAuthenticated.value && !canAccessAdmin.value)

  function setAuth(newToken: string, newUser: SessionUser) {
    token.value = newToken
    user.value = newUser
    localStorage.setItem('token', newToken)
    localStorage.setItem(SESSION_USER_KEY, JSON.stringify(newUser))
  }

  function clearAuth() {
    token.value = null
    user.value = null
    localStorage.removeItem('token')
    localStorage.removeItem(SESSION_USER_KEY)
  }

  function restoreAuth() {
    const saved = localStorage.getItem('token')
    const savedUser = localStorage.getItem(SESSION_USER_KEY)
    if (saved) {
      token.value = saved
    }

    if (savedUser) {
      try {
        user.value = JSON.parse(savedUser) as SessionUser
      } catch {
        localStorage.removeItem(SESSION_USER_KEY)
      }
    }
  }

  function updateProfile(updates: Partial<SessionUser>) {
    if (user.value) {
      Object.assign(user.value, updates)
      localStorage.setItem(SESSION_USER_KEY, JSON.stringify(user.value))
    }
  }

  return {
    user,
    token,
    isAuthenticated,
    isAdmin,
    hasRole,
    hasPermission,
    canAccessAdmin,
    canUseChat,
    setAuth,
    clearAuth,
    restoreAuth,
    updateProfile,
  }
})
