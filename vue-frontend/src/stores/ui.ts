import { defineStore } from 'pinia'
import { computed, ref } from 'vue'

export type Theme = 'system' | 'dark' | 'light' | 'oled-dark'

export const useUiStore = defineStore('ui', () => {
  const sidebarOpen = ref(true)
  const sidebarCollapsed = ref(localStorage.getItem('sidebarCollapsed') === 'true')
  const theme = ref<Theme>((localStorage.getItem('theme') as Theme) || 'system')
  const locale = ref(localStorage.getItem('locale') || 'zh-CN')
  const globalToast = ref<{ message: string; type: 'success' | 'error' | 'info' } | null>(null)

  const isSidebarVisible = computed(() => sidebarOpen.value)
  const isDarkMode = computed(() => {
    if (theme.value === 'system') {
      return window.matchMedia('(prefers-color-scheme: dark)').matches
    }

    return theme.value === 'dark' || theme.value === 'oled-dark'
  })

  function toggleSidebar() {
    sidebarOpen.value = !sidebarOpen.value
  }

  function setSidebarCollapsed(collapsed: boolean) {
    sidebarCollapsed.value = collapsed
    localStorage.setItem('sidebarCollapsed', String(collapsed))
  }

  function toggleSidebarCollapsed() {
    setSidebarCollapsed(!sidebarCollapsed.value)
  }

  function setTheme(nextTheme: Theme) {
    theme.value = nextTheme
    localStorage.setItem('theme', nextTheme)
    applyTheme(nextTheme)
  }

  function setLocale(nextLocale: string) {
    locale.value = nextLocale
    localStorage.setItem('locale', nextLocale)
  }

  function applyTheme(nextTheme: Theme) {
    const root = document.documentElement
    root.classList.remove('dark', 'light', 'oled-dark')

    if (nextTheme === 'system') {
      const prefersDark = window.matchMedia('(prefers-color-scheme: dark)').matches
      root.classList.add(prefersDark ? 'dark' : 'light')
    } else if (nextTheme === 'oled-dark') {
      root.classList.add('dark')
      root.style.setProperty('--color-gray-800', '#101010')
      root.style.setProperty('--color-gray-900', '#000000')
    } else {
      root.classList.add(nextTheme)
    }
  }

  function showToast(message: string, type: 'success' | 'error' | 'info' = 'info') {
    globalToast.value = { message, type }
    window.setTimeout(() => {
      globalToast.value = null
    }, 3000)
  }

  function watchSystemTheme() {
    window.matchMedia('(prefers-color-scheme: dark)').addEventListener('change', () => {
      if (theme.value === 'system') {
        applyTheme('system')
      }
    })
  }

  return {
    sidebarOpen,
    sidebarCollapsed,
    theme,
    locale,
    globalToast,
    isSidebarVisible,
    isDarkMode,
    toggleSidebar,
    setSidebarCollapsed,
    toggleSidebarCollapsed,
    setTheme,
    setLocale,
    applyTheme,
    showToast,
    watchSystemTheme,
  }
})
