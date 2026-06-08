<script setup lang="ts">
import type { ApiError, ChatListItem, SaveChatRequest } from '@/types'
import { authApi } from '@/api/auth'
import { chatApi, normalizeChatTitle } from '@/api/chats'
import UserAvatar from '@/components/common/UserAvatar.vue'
import { isSidebarModulePath, useRedirectNavigation } from '@/composables/useRedirectNavigation'
import { useAuthStore } from '@/stores/auth'
import { useBrandingStore } from '@/stores/branding'
import { useChatStore } from '@/stores/chat'
import { useMembershipStore } from '@/stores/membership'
import { useUiStore } from '@/stores/ui'
import { computed, nextTick, onBeforeUnmount, onMounted, ref, useTemplateRef, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { toast } from 'vue-sonner'
import SidebarChatRow from './SidebarChatRow.vue'
import SidebarFolder from './SidebarFolder.vue'
import { useAuthGateStore } from '@/stores/authGate'

const authStore = useAuthStore()
const authGate = useAuthGateStore()
const brandingStore = useBrandingStore()
const chatStore = useChatStore()
const membershipStore = useMembershipStore()
const uiStore = useUiStore()
const { route, router, pushModuleEntry } = useRedirectNavigation('/')
const { t } = useI18n()

const searchQuery = ref('')
const showSearchInput = ref(false)
const isCreatingChat = ref(false)
const loadError = ref('')
const sidebarSearchRef = ref<HTMLInputElement | null>(null)
const accountMenuRef = useTemplateRef<HTMLDivElement>('accountMenuRef')
const isAccountMenuOpen = ref(false)
const isLoggingOut = ref(false)
const isRail = computed(() => uiStore.sidebarCollapsed)
const homePath = computed(() => authStore.canAccessAdmin ? '/admin/models' : '/')
const appName = computed(() => brandingStore.appName)
const displayName = computed(() => authStore.user?.name || authStore.user?.email || t('common.user'))
const membershipLevelLabel = computed(() => {
  if (!authStore.isAuthenticated) {
    return t('sidebar.membershipLevel.guest')
  }

  if (authStore.canAccessAdmin) {
    return t('settings.roles.admin')
  }

  if (membershipStore.isLoadingMe && !membershipStore.me) {
    return t('sidebar.membershipLevel.loading')
  }

  const planName = membershipStore.me?.planName?.trim()
    || t(`sidebar.membershipLevel.${membershipStore.me?.planCode || 'normal'}`)

  return membershipStore.me?.expired ? `${planName} · ${t('sidebar.membershipLevel.expired')}` : planName
})
const membershipMetaLabel = computed(() => {
  if (!authStore.isAuthenticated) {
    return t('auth.modal.signInHint')
  }

  if (authStore.canAccessAdmin) {
    return t('settings.roles.admin')
  }

  return membershipStore.me?.status === 'active'
    ? t('sidebar.membershipLevel.active')
    : membershipStore.me?.status || t('sidebar.membershipLevel.pending')
})

const navItems = computed(() => {
  if (authStore.canAccessAdmin) {
    return [
      { label: t('sidebar.modelMarket'), to: '/admin/models', icon: 'models' },
      { label: t('sidebar.channels'), to: '/admin/channels', icon: 'channels' },
      { label: t('sidebar.membership'), to: '/admin/membership', icon: 'membership' },
      { label: t('sidebar.mcpManagement'), to: '/admin/mcp', icon: 'tools' },
      { label: t('sidebar.adminSettings'), to: '/admin/settings/general', icon: 'admin-settings' },
      { label: t('sidebar.users'), to: '/admin/users/overview', icon: 'users' },
    ]
  }

  const items = [
    { label: t('sidebar.membership'), to: '/membership', icon: 'membership' },
    { label: t('sidebar.knowledge'), to: '/workspace/knowledge', icon: 'knowledge' },
    { label: t('sidebar.prompts'), to: '/workspace/prompts', icon: 'prompts' },
    { label: t('sidebar.tools'), to: '/tools', icon: 'tools' },
  ]

  return items
})

function getErrorMessage(error: unknown) {
  if (typeof error === 'object' && error !== null && 'detail' in error) {
    const detail = (error as ApiError).detail
    return Array.isArray(detail) ? detail.map((item) => item.msg).join('，') : detail
  }

  if (error instanceof Error) {
    return error.message
  }

  return t('common.actionFailed')
}

const filteredPinnedChats = computed(() => {
  const keyword = searchQuery.value.trim().toLowerCase()
  return chatStore.pinnedChats.filter((chat) => chat.title.toLowerCase().includes(keyword))
})

const filteredUnpinnedChats = computed(() => {
  const keyword = searchQuery.value.trim().toLowerCase()
  return chatStore.unpinnedChats.filter((chat) => chat.title.toLowerCase().includes(keyword))
})

async function loadChats() {
  if (!authStore.isAuthenticated || authStore.canAccessAdmin) {
    chatStore.setChatList([])
    return
  }

  chatStore.isLoadingList = true
  loadError.value = ''

  try {
    const list = await chatApi.list({
      page: 1,
      include_folders: true,
      include_pinned: true,
    })
    const sorted = [...list].sort((a, b) => b.updated_at - a.updated_at)
    chatStore.setChatList(sorted)
  } catch (error) {
    loadError.value = getErrorMessage(error)
    chatStore.setChatList([])
  } finally {
    chatStore.isLoadingList = false
  }
}

async function ensureMembershipLoaded() {
  if (!authStore.isAuthenticated || authStore.canAccessAdmin || membershipStore.isMeResolved) {
    return
  }

  await membershipStore.loadMe().catch(() => undefined)
}

async function createNewChat() {
  if (authStore.canAccessAdmin) {
    await router.push(homePath.value)
    return
  }

  if (!authStore.isAuthenticated) {
    const signedIn = await authGate.requestSignIn({
      title: t('auth.modal.title'),
      description: t('auth.modal.description'),
    })
    if (!signedIn) {
      return
    }
  }

  isCreatingChat.value = true

  const payload: SaveChatRequest = {
    chat: {
      title: t('sidebar.newChat'),
      models: [],
      system: '',
      params: {},
      history: {
        currentId: null,
        messages: {},
      },
      messages: [],
      tags: [],
      files: [],
      timestamp: Date.now(),
    },
    folder_id: null,
  }

  try {
    const created = await chatApi.create(payload)
    const listItem: ChatListItem = {
      id: created.id,
      title: normalizeChatTitle(created.title),
      user_id: authStore.user?.id ?? '',
      models: [],
      updated_at: created.updated_at,
      created_at: created.updated_at,
      archived: false,
      pinned: false,
      share_id: null,
      folder_id: null,
      tags: [],
    }

    chatStore.prependChatList([listItem])
    await router.push(`/c/${created.id}`)
  } catch (error) {
    toast.error(getErrorMessage(error))
  } finally {
    isCreatingChat.value = false
  }
}

async function navigateToChat(chatId: string) {
  if (authStore.canAccessAdmin) {
    await router.push(homePath.value)
    return
  }

  await router.push(`/c/${chatId}`)
}

async function navigateToPath(path: string) {
  if (isSidebarModulePath(path)) {
    if (!authStore.isAuthenticated) {
      const signedIn = await authGate.requestSignIn({
        title: t('auth.modal.title'),
        description: t('auth.modal.description'),
      })
      if (!signedIn) {
        return
      }
    }

    await pushModuleEntry(path)
    return
  }

  await router.push(path)
}

function isNavItemActive(path: string) {
  const normalized = path.replace(/\/general$|\/overview$/, '')
  return route.path === path || route.path.startsWith(`${path}/`) || route.path.startsWith(`${normalized}/`)
}

async function toggleSearchInput() {
  if (isRail.value) {
    uiStore.setSidebarCollapsed(false)
  }

  showSearchInput.value = !showSearchInput.value
  if (showSearchInput.value) {
    await nextTick()
    sidebarSearchRef.value?.focus()
  } else {
    searchQuery.value = ''
  }
}

function toggleDesktopSidebar() {
  uiStore.toggleSidebarCollapsed()
  if (!uiStore.sidebarCollapsed) {
    return
  }

  showSearchInput.value = false
  searchQuery.value = ''
}

function closeAccountMenu() {
  isAccountMenuOpen.value = false
}

function toggleAccountMenu() {
  isAccountMenuOpen.value = !isAccountMenuOpen.value
}

async function handleSignIn() {
  closeAccountMenu()
  await authGate.requestSignIn({
    title: t('auth.modal.title'),
    description: t('auth.modal.description'),
  })
}

async function goToAccountSettings() {
  closeAccountMenu()
  await navigateToPath('/settings/account')
}

async function handleSignOut() {
  if (isLoggingOut.value) {
    return
  }

  isLoggingOut.value = true

  try {
    await authApi.signOut().catch(() => undefined)
    authStore.clearAuth()
    closeAccountMenu()
    await router.push('/')
  } finally {
    isLoggingOut.value = false
  }
}

function handlePointerDown(event: MouseEvent) {
  const target = event.target as Node | null
  if (!target) {
    return
  }

  if (accountMenuRef.value?.contains(target)) {
    return
  }

  closeAccountMenu()
}

function handleEscape(event: KeyboardEvent) {
  if (event.key === 'Escape') {
    closeAccountMenu()
  }
}

async function handleDelete(chatId: string) {
  try {
    await chatApi.delete(chatId)
    chatStore.removeChatFromList(chatId)
    if (router.currentRoute.value.name === 'Chat' && router.currentRoute.value.params.chatId === chatId) {
      chatStore.setCurrentChat(null)
      await router.push('/')
    }
  } catch (error) {
    toast.error(getErrorMessage(error))
  }
}

async function handlePin(chatId: string) {
  try {
    await chatApi.pin(chatId)
    const target = chatStore.chatList.find((chat) => chat.id === chatId)
    chatStore.updateChatInList(chatId, { pinned: !target?.pinned })
  } catch (error) {
    toast.error(getErrorMessage(error))
  }
}

async function handleArchive(chatId: string) {
  try {
    await chatApi.archive(chatId)
    chatStore.updateChatInList(chatId, { archived: true })
  } catch (error) {
    toast.error(getErrorMessage(error))
  }
}

onMounted(() => {
  void loadChats()
  void ensureMembershipLoaded()
  window.addEventListener('pointerdown', handlePointerDown)
  window.addEventListener('keydown', handleEscape)
})

onBeforeUnmount(() => {
  window.removeEventListener('pointerdown', handlePointerDown)
  window.removeEventListener('keydown', handleEscape)
})

watch(
  () => authStore.isAuthenticated,
  (isAuthenticated) => {
    if (isAuthenticated && !authStore.canAccessAdmin) {
      void loadChats()
      void ensureMembershipLoaded()
      return
    }

    chatStore.setChatList([])
    membershipStore.clear()
  }
)

watch(
  () => authStore.canAccessAdmin,
  (canAccessAdmin) => {
    if (canAccessAdmin) {
      chatStore.setChatList([])
    }
  }
)
</script>

<template>
  <aside
    class="fixed inset-y-0 left-0 z-40 flex h-screen max-h-[100dvh] flex-col border-r border-gray-200 bg-white transition-[width,transform] duration-200 dark:border-gray-800 dark:bg-gray-950 md:static md:translate-x-0"
    :class="[
      'shadow-2xl shadow-black/10 md:shadow-none',
      isRail ? 'w-[260px] md:w-[64px]' : 'w-[260px]',
      route.meta.layout === 'none' ? '-translate-x-full' : '',
      uiStore.isSidebarVisible ? 'translate-x-0' : '-translate-x-full md:-translate-x-full',
    ]"
  >
    <div class="border-b border-gray-200 px-2 pb-3 pt-3 dark:border-gray-800">
      <div class="mb-2 flex items-center justify-between gap-2" :class="isRail ? 'md:flex-col md:justify-center' : ''">
        <button
          type="button"
          class="flex h-10 min-w-10 items-center justify-center rounded-2xl text-gray-900 transition hover:bg-gray-100 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-blue-500/25 dark:text-gray-100 dark:hover:bg-gray-900"
          :class="isRail ? 'gap-2 px-2.5 md:w-10 md:gap-0 md:px-0' : 'gap-2 px-2.5'"
          :aria-label="appName"
          :title="appName"
          @click="router.push(homePath)"
        >
          <img :src="brandingStore.appLogoDisplayUrl" :alt="appName" class="h-5 w-5 rounded-lg object-cover" />
          <span class="translate-y-[0.5px] truncate text-sm font-semibold tracking-tight" :class="isRail ? 'md:hidden' : ''">{{ appName }}</span>
        </button>

        <button
          type="button"
          class="hidden h-10 w-10 items-center justify-center rounded-full bg-gray-100 text-gray-700 transition hover:bg-gray-200 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-blue-500/25 dark:bg-gray-900 dark:text-gray-200 dark:hover:bg-gray-800 md:flex"
          :aria-label="isRail ? t('sidebar.openSidebar') : t('sidebar.closeSidebar')"
          :title="isRail ? t('sidebar.openSidebar') : t('sidebar.closeSidebar')"
          @click="toggleDesktopSidebar"
        >
          <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.9" class="h-[18px] w-[18px]">
            <path v-if="!isRail" stroke-linecap="round" stroke-linejoin="round" d="M14.25 5.25h3A2.25 2.25 0 0 1 19.5 7.5v9A2.25 2.25 0 0 1 17.25 18.75h-3M9.75 8.25 6 12l3.75 3.75M6 12h9" />
            <path v-else stroke-linecap="round" stroke-linejoin="round" d="M9.75 5.25h-3A2.25 2.25 0 0 0 4.5 7.5v9A2.25 2.25 0 0 0 6.75 18.75h3m4.5-10.5L18 12l-3.75 3.75M18 12H9" />
          </svg>
        </button>
      </div>

      <button
        v-if="!authStore.canAccessAdmin"
        class="group flex w-full items-center rounded-2xl text-left text-sm text-gray-800 transition hover:bg-gray-100 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-blue-500/25 dark:text-gray-200 dark:hover:bg-gray-900"
        :class="isRail ? 'h-10 gap-3 px-2.5 md:justify-center md:px-0' : 'gap-3 px-2.5 py-2'"
        :disabled="isCreatingChat"
        :title="isCreatingChat ? t('sidebar.creatingChat') : t('sidebar.newChat')"
        :aria-label="isCreatingChat ? t('sidebar.creatingChat') : t('sidebar.newChat')"
        @click="createNewChat"
      >
        <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" class="h-[18px] w-[18px] shrink-0">
          <path stroke-linecap="round" stroke-linejoin="round" d="M12 6v12m6-6H6" />
        </svg>
        <span class="flex-1 translate-y-[0.5px]" :class="isRail ? 'md:hidden' : ''">{{ isCreatingChat ? t('sidebar.creatingChat') : t('sidebar.newChat') }}</span>
      </button>

      <button
        v-if="!authStore.canAccessAdmin"
        class="group mt-0.5 flex w-full items-center rounded-2xl text-left text-sm text-gray-800 transition hover:bg-gray-100 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-blue-500/25 dark:text-gray-200 dark:hover:bg-gray-900"
        :class="isRail ? 'h-10 gap-3 px-2.5 md:justify-center md:px-0' : 'gap-3 px-2.5 py-2'"
        :title="t('sidebar.search')"
        :aria-label="t('sidebar.search')"
        @click="toggleSearchInput"
      >
        <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" class="h-[18px] w-[18px] shrink-0">
          <path stroke-linecap="round" stroke-linejoin="round" d="m21 21-5.197-5.197m0 0A7.5 7.5 0 1 0 5.196 5.196a7.5 7.5 0 0 0 10.607 10.607Z" />
        </svg>
        <span class="flex-1 translate-y-[0.5px]" :class="isRail ? 'md:hidden' : ''">{{ t('sidebar.search') }}</span>
      </button>

      <div v-if="showSearchInput && !authStore.canAccessAdmin" class="px-2.5 pb-1 pt-2" :class="isRail ? 'md:hidden' : ''">
        <input
          ref="sidebarSearchRef"
          v-model="searchQuery"
          class="w-full rounded-2xl bg-gray-100 px-4 py-2.5 text-sm text-gray-900 outline-none placeholder:text-gray-500 transition hover:bg-gray-50 focus:bg-white focus:ring-2 focus:ring-blue-500/20 dark:bg-gray-900 dark:text-gray-50 dark:placeholder:text-gray-400 dark:hover:bg-gray-900/80 dark:focus:bg-gray-950 dark:focus:ring-blue-400/25"
          :placeholder="t('sidebar.searchChats')"
        />
      </div>
    </div>

    <div class="border-b border-gray-200 px-2 py-3 dark:border-gray-800">
      <div class="space-y-0.5">
        <button
          v-for="item in navItems"
          :key="item.to"
          type="button"
          class="flex w-full items-center rounded-2xl text-sm transition focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-blue-500/25"
          :class="[
            isRail ? 'h-10 gap-3 px-2.5 md:justify-center md:px-0' : 'gap-3 px-2.5 py-2',
            isNavItemActive(item.to)
              ? 'bg-gray-100 text-gray-900 dark:bg-gray-900 dark:text-gray-100'
              : 'text-gray-700 hover:bg-gray-100 dark:text-gray-300 dark:hover:bg-gray-900',
          ]"
          :title="item.label"
          :aria-label="item.label"
          @click="navigateToPath(item.to)"
        >
          <svg
            v-if="item.icon === 'settings'"
            viewBox="0 0 24 24"
            fill="none"
            stroke="currentColor"
            stroke-width="2"
            class="h-[18px] w-[18px] shrink-0"
          >
            <path stroke-linecap="round" stroke-linejoin="round" d="M4.5 12a7.5 7.5 0 1 1 15 0 7.5 7.5 0 0 1-15 0Z" />
            <path stroke-linecap="round" stroke-linejoin="round" d="M12 9.75v4.5m2.25-2.25h-4.5" />
          </svg>
          <svg
            v-else-if="item.icon === 'models'"
            viewBox="0 0 24 24"
            fill="none"
            stroke="currentColor"
            stroke-width="2"
            class="h-[18px] w-[18px] shrink-0"
          >
            <path stroke-linecap="round" stroke-linejoin="round" d="M4.75 7.75 12 4l7.25 3.75L12 11.5 4.75 7.75Z" />
            <path stroke-linecap="round" stroke-linejoin="round" d="M4.75 12 12 15.75 19.25 12" />
            <path stroke-linecap="round" stroke-linejoin="round" d="M4.75 16.25 12 20l7.25-3.75" />
          </svg>
          <svg
            v-else-if="item.icon === 'channels'"
            viewBox="0 0 24 24"
            fill="none"
            stroke="currentColor"
            stroke-width="2"
            class="h-[18px] w-[18px] shrink-0"
          >
            <path stroke-linecap="round" stroke-linejoin="round" d="M6 7.5h12M6 16.5h12" />
            <path stroke-linecap="round" stroke-linejoin="round" d="M8.25 4.5h7.5A2.25 2.25 0 0 1 18 6.75v1.5a2.25 2.25 0 0 1-2.25 2.25h-7.5A2.25 2.25 0 0 1 6 8.25v-1.5A2.25 2.25 0 0 1 8.25 4.5ZM8.25 13.5h7.5A2.25 2.25 0 0 1 18 15.75v1.5a2.25 2.25 0 0 1-2.25 2.25h-7.5A2.25 2.25 0 0 1 6 17.25v-1.5A2.25 2.25 0 0 1 8.25 13.5Z" />
          </svg>
          <svg
            v-else-if="item.icon === 'knowledge'"
            viewBox="0 0 24 24"
            fill="none"
            stroke="currentColor"
            stroke-width="2"
            class="h-[18px] w-[18px] shrink-0"
          >
            <path stroke-linecap="round" stroke-linejoin="round" d="M6.75 5.25h10.5A2.25 2.25 0 0 1 19.5 7.5v11.25L16.125 17.25 12 18.75l-4.125-1.5L4.5 18.75V7.5a2.25 2.25 0 0 1 2.25-2.25Z" />
            <path stroke-linecap="round" stroke-linejoin="round" d="M8.25 9.75h7.5M8.25 13.5h5.25" />
          </svg>
          <svg
            v-else-if="item.icon === 'membership'"
            viewBox="0 0 24 24"
            fill="none"
            stroke="currentColor"
            stroke-width="2"
            class="h-[18px] w-[18px] shrink-0"
          >
            <path stroke-linecap="round" stroke-linejoin="round" d="M12 3.75 18.75 7.5v4.75c0 4.25-2.7 7.25-6.75 8-4.05-.75-6.75-3.75-6.75-8V7.5L12 3.75Z" />
            <path stroke-linecap="round" stroke-linejoin="round" d="m8.75 12.25 2.25 2.25 4.5-5" />
          </svg>
          <svg
            v-else-if="item.icon === 'prompts'"
            viewBox="0 0 24 24"
            fill="none"
            stroke="currentColor"
            stroke-width="2"
            class="h-[18px] w-[18px] shrink-0"
          >
            <path stroke-linecap="round" stroke-linejoin="round" d="M7.5 6.75h9m-9 5.25h9m-9 5.25h5.25" />
            <path stroke-linecap="round" stroke-linejoin="round" d="M5.25 4.5h13.5A2.25 2.25 0 0 1 21 6.75v10.5a2.25 2.25 0 0 1-2.25 2.25H5.25A2.25 2.25 0 0 1 3 17.25V6.75A2.25 2.25 0 0 1 5.25 4.5Z" />
          </svg>
          <svg
            v-else-if="item.icon === 'admin-settings'"
            viewBox="0 0 24 24"
            fill="none"
            stroke="currentColor"
            stroke-width="2"
            class="h-[18px] w-[18px] shrink-0"
          >
            <path stroke-linecap="round" stroke-linejoin="round" d="M10.5 6h9m-9 12h9M4.5 6h1.5m-1.5 12h1.5M9 3.75v4.5m0 7.5v4.5m6-12v4.5m0 3v4.5" />
          </svg>
          <svg
            v-else-if="item.icon === 'users'"
            viewBox="0 0 24 24"
            fill="none"
            stroke="currentColor"
            stroke-width="2"
            class="h-[18px] w-[18px] shrink-0"
          >
            <path stroke-linecap="round" stroke-linejoin="round" d="M15.75 6.75a3 3 0 1 1-6 0 3 3 0 0 1 6 0ZM4.5 19.125a7.5 7.5 0 0 1 15 0" />
          </svg>
          <svg
            v-else-if="item.icon === 'tools'"
            viewBox="0 0 24 24"
            fill="none"
            stroke="currentColor"
            stroke-width="2"
            class="h-[18px] w-[18px] shrink-0"
          >
            <path stroke-linecap="round" stroke-linejoin="round" d="M14.25 6.75 17.5 3.5a2.12 2.12 0 0 1 3 3l-3.25 3.25" />
            <path stroke-linecap="round" stroke-linejoin="round" d="m14.25 6.75 3 3L9.5 17.5H6.5v-3L14.25 6.75Z" />
            <path stroke-linecap="round" stroke-linejoin="round" d="M4.5 19.5h15" />
          </svg>
          <span class="translate-y-[0.5px]" :class="isRail ? 'md:hidden' : ''">{{ item.label }}</span>
        </button>
      </div>
    </div>

    <div v-if="!authStore.canAccessAdmin && chatStore.folderList.length" class="space-y-2 border-b border-gray-200 p-3 dark:border-gray-800" :class="isRail ? 'md:hidden' : ''">
      <SidebarFolder v-for="folder in chatStore.folderList" :key="folder.id" :folder="folder" />
    </div>

    <div v-if="!authStore.canAccessAdmin" class="flex-1 overflow-y-auto p-3" :class="isRail ? 'md:hidden' : ''">
      <div v-if="chatStore.isLoadingList" class="py-8 text-center text-sm text-gray-500 dark:text-gray-400">
        {{ t('sidebar.loadingChats') }}
      </div>

      <div v-else-if="loadError" class="space-y-3">
        <p class="rounded-2xl bg-amber-50 px-4 py-3 text-sm text-amber-700 dark:bg-amber-950/40 dark:text-amber-300">
          {{ t('sidebar.chatApiUnavailable') }}{{ loadError }}
        </p>
      </div>

      <div v-else-if="!filteredPinnedChats.length && !filteredUnpinnedChats.length" class="py-8 text-center text-sm text-gray-500 dark:text-gray-400">
        {{ t('sidebar.noChats') }}
      </div>

      <div v-else class="space-y-5">
        <section v-if="filteredPinnedChats.length" class="space-y-2">
          <h3 class="px-2 text-[11px] font-semibold uppercase tracking-[0.14em] text-gray-400">
            {{ t('sidebar.pinned') }}
          </h3>
          <div class="ml-3 border-l border-gray-100 pl-1 dark:border-gray-900">
            <SidebarChatRow
              v-for="chat in filteredPinnedChats"
              :key="chat.id"
              :chat="chat"
              :active="route.path === `/c/${chat.id}`"
              @navigate="navigateToChat(chat.id)"
              @pin="handlePin(chat.id)"
              @archive="handleArchive(chat.id)"
              @delete="handleDelete(chat.id)"
            />
          </div>
        </section>

        <section v-if="filteredUnpinnedChats.length" class="space-y-1">
          <h3 class="px-2 text-[11px] font-semibold uppercase tracking-[0.14em] text-gray-400">
            {{ t('sidebar.chats') }}
          </h3>
          <div class="space-y-0.5">
            <SidebarChatRow
              v-for="chat in filteredUnpinnedChats"
              :key="chat.id"
              :chat="chat"
              :active="route.path === `/c/${chat.id}`"
              @navigate="navigateToChat(chat.id)"
              @pin="handlePin(chat.id)"
              @archive="handleArchive(chat.id)"
              @delete="handleDelete(chat.id)"
            />
          </div>
        </section>
      </div>
    </div>

    <div v-if="isRail || authStore.canAccessAdmin" class="hidden flex-1 md:block"></div>

    <div
      ref="accountMenuRef"
      class="relative border-t border-gray-200/70 px-2.5 pb-3 pt-2 dark:border-white/10"
      :class="isRail ? 'md:border-t-0 md:px-0 md:py-0' : ''"
    >
      <div
        v-if="isAccountMenuOpen"
        class="account-menu-panel absolute bottom-[calc(100%+0.55rem)] left-3 z-40 w-[16.5rem] overflow-hidden rounded-lg border border-slate-200/80 bg-white p-2 shadow-[0_30px_100px_rgba(31,41,55,0.14)] transition-all duration-300 ease-[cubic-bezier(0.32,0.72,0,1)] dark:border-white/10 dark:bg-slate-950 md:left-3"
        :class="isRail ? 'md:bottom-3 md:left-[calc(100%+0.65rem)]' : ''"
      >
        <div class="flex items-center gap-3 rounded-md border border-slate-200/70 border-l-slate-700 bg-slate-50/70 px-2.5 py-2.5 dark:border-white/10 dark:border-l-slate-300 dark:bg-white/[0.035]">
          <UserAvatar
            :src="authStore.user?.profile_image_url ?? null"
            :name="authStore.user?.name || appName"
            size="md"
          />
          <div class="min-w-0 flex-1">
            <div class="truncate text-sm font-semibold tracking-[-0.015em] text-slate-800 dark:text-slate-100">
              {{ authStore.isAuthenticated ? displayName : appName }}
            </div>
            <div class="mt-0.5 truncate text-xs text-slate-500 dark:text-slate-400">
              {{ authStore.isAuthenticated ? authStore.user?.email || membershipLevelLabel : t('auth.modal.description') }}
            </div>
          </div>
          <div class="shrink-0 text-right">
            <div class="text-[10px] font-medium uppercase tracking-[0.14em] text-slate-400 dark:text-slate-500">
              {{ t('sidebar.membershipLevel.label') }}
            </div>
            <div class="mt-1 max-w-20 truncate rounded-md border border-slate-800 bg-slate-800 px-1.5 py-1 text-[10px] font-semibold uppercase tracking-[0.08em] text-white dark:border-white dark:bg-white dark:text-slate-900">
              {{ membershipLevelLabel }}
            </div>
          </div>
        </div>

        <div class="mt-2 grid gap-1">
          <button
            v-if="!authStore.isAuthenticated"
            type="button"
            class="group flex w-full cursor-pointer items-center gap-3 rounded-md px-2.5 py-2 text-left text-sm font-medium text-slate-800 transition-all duration-300 ease-[cubic-bezier(0.32,0.72,0,1)] hover:bg-slate-50 active:scale-[0.99] dark:text-slate-100 dark:hover:bg-white/[0.06]"
            @click="handleSignIn"
          >
            <span class="grid h-7 w-7 shrink-0 place-items-center rounded border border-slate-200/70 bg-white text-slate-500 transition-transform duration-300 ease-[cubic-bezier(0.32,0.72,0,1)] group-hover:translate-x-0.5 group-hover:-translate-y-0.5 dark:border-white/10 dark:bg-white/[0.06] dark:text-slate-300">
              <svg viewBox="0 0 24 24" fill="none" class="h-4 w-4" stroke="currentColor" stroke-width="1.7">
                <path stroke-linecap="round" stroke-linejoin="round" d="M15.75 9V5.25A2.25 2.25 0 0 0 13.5 3h-6A2.25 2.25 0 0 0 5.25 5.25v13.5A2.25 2.25 0 0 0 7.5 21h6a2.25 2.25 0 0 0 2.25-2.25V15" />
                <path stroke-linecap="round" stroke-linejoin="round" d="M12 8.25 18.75 12 12 15.75" />
                <path stroke-linecap="round" stroke-linejoin="round" d="M18.75 12H9" />
              </svg>
            </span>
            <span>{{ t('auth.signIn') }}</span>
          </button>

          <button
            v-if="authStore.isAuthenticated"
            type="button"
            class="group flex w-full cursor-pointer items-center gap-3 rounded-md px-2.5 py-2 text-left text-sm font-medium text-slate-700 transition-all duration-300 ease-[cubic-bezier(0.32,0.72,0,1)] hover:bg-slate-50 active:scale-[0.99] dark:text-slate-200 dark:hover:bg-white/[0.06]"
            @click="goToAccountSettings"
          >
            <span class="grid h-7 w-7 shrink-0 place-items-center rounded border border-slate-200/70 bg-white text-slate-500 transition-transform duration-300 ease-[cubic-bezier(0.32,0.72,0,1)] group-hover:translate-x-0.5 group-hover:-translate-y-0.5 dark:border-white/10 dark:bg-white/[0.06] dark:text-slate-300">
              <svg viewBox="0 0 24 24" fill="none" class="h-4 w-4" stroke="currentColor" stroke-width="1.7">
                <path stroke-linecap="round" stroke-linejoin="round" d="M12 15.75A3.75 3.75 0 1 0 12 8.25a3.75 3.75 0 0 0 0 7.5Z" />
                <path stroke-linecap="round" stroke-linejoin="round" d="M19.5 12a7.5 7.5 0 0 1-.148 1.485l2.045 1.592-2.1 3.637-2.476-.997a7.545 7.545 0 0 1-2.571 1.487L13.5 21.75h-3l-.75-2.546a7.545 7.545 0 0 1-2.571-1.487l-2.476.997-2.1-3.637 2.045-1.592A7.5 7.5 0 0 1 4.5 12c0-.507.05-1 .148-1.485L2.603 8.923l2.1-3.637 2.476.997A7.545 7.545 0 0 1 9.75 4.796L10.5 2.25h3l.75 2.546a7.545 7.545 0 0 1 2.571 1.487l2.476-.997 2.1 3.637-2.045 1.592c.098.485.148.978.148 1.485Z" />
              </svg>
            </span>
            <span class="flex-1">{{ t('sidebar.settings') }}</span>
            <svg viewBox="0 0 20 20" fill="none" class="h-3.5 w-3.5 text-slate-300 transition-transform duration-300 ease-[cubic-bezier(0.32,0.72,0,1)] group-hover:translate-x-0.5 dark:text-slate-600" stroke="currentColor" stroke-width="2">
              <path d="m7 4 6 6-6 6" stroke-linecap="round" stroke-linejoin="round" />
            </svg>
          </button>

          <button
            v-if="authStore.isAuthenticated"
            type="button"
            :disabled="isLoggingOut"
            class="group flex w-full cursor-pointer items-center gap-3 rounded-md px-2.5 py-2 text-left text-sm font-medium text-red-600 transition-all duration-300 ease-[cubic-bezier(0.32,0.72,0,1)] hover:bg-red-50 active:scale-[0.99] disabled:cursor-not-allowed disabled:opacity-60 dark:text-red-300 dark:hover:bg-red-500/10"
            @click="handleSignOut"
          >
            <span class="grid h-7 w-7 shrink-0 place-items-center rounded border border-red-100 bg-red-50 text-red-600 transition-transform duration-300 ease-[cubic-bezier(0.32,0.72,0,1)] group-hover:translate-x-0.5 group-hover:-translate-y-0.5 dark:border-red-400/15 dark:bg-red-500/10 dark:text-red-300">
              <svg viewBox="0 0 24 24" fill="none" class="h-4 w-4" stroke="currentColor" stroke-width="1.7">
                <path stroke-linecap="round" stroke-linejoin="round" d="M15.75 9V5.25A2.25 2.25 0 0 0 13.5 3h-6A2.25 2.25 0 0 0 5.25 5.25v13.5A2.25 2.25 0 0 0 7.5 21h6a2.25 2.25 0 0 0 2.25-2.25V15" />
                <path stroke-linecap="round" stroke-linejoin="round" d="M12 15.75 18.75 12 12 8.25" />
                <path stroke-linecap="round" stroke-linejoin="round" d="M18.75 12H9" />
              </svg>
            </span>
            <span>{{ isLoggingOut ? t('settings.processing') : t('settings.account.signOut') }}</span>
          </button>
        </div>
      </div>

      <button
        v-if="isRail"
        type="button"
        class="mb-3 hidden h-10 w-10 rounded-lg border border-slate-200/70 bg-white transition-all duration-300 ease-[cubic-bezier(0.32,0.72,0,1)] hover:-translate-y-0.5 hover:shadow-[0_14px_42px_rgba(31,41,55,0.10)] focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-blue-500/25 dark:border-white/10 dark:bg-white/[0.045] md:block"
        :aria-label="authStore.user?.name || t('common.user')"
        :title="authStore.user?.name || appName"
        :aria-expanded="isAccountMenuOpen"
        @click="toggleAccountMenu"
      >
        <UserAvatar
          :src="authStore.user?.profile_image_url ?? null"
          :name="authStore.user?.name || appName"
          size="sm"
        />
      </button>

      <button
        type="button"
        class="group flex w-full cursor-pointer items-center rounded-lg border border-slate-200/80 bg-white p-1.5 text-left shadow-[0_16px_55px_rgba(31,41,55,0.07)] transition-all duration-300 ease-[cubic-bezier(0.32,0.72,0,1)] hover:-translate-y-0.5 hover:border-slate-300 hover:shadow-[0_22px_72px_rgba(31,41,55,0.10)] focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-blue-500/25 active:scale-[0.99] dark:border-white/10 dark:bg-white/[0.045] dark:hover:border-white/20 dark:hover:bg-white/[0.07] dark:hover:shadow-none"
        :class="isRail ? 'md:hidden' : ''"
        :aria-expanded="isAccountMenuOpen"
        @click="toggleAccountMenu"
      >
        <UserAvatar
          :src="authStore.user?.profile_image_url ?? null"
          :name="authStore.user?.name || appName"
          size="sm"
        />
        <div class="ml-3 min-w-0 flex-1">
          <div class="truncate text-sm font-semibold tracking-[-0.015em] text-slate-800 dark:text-slate-100">
            {{ authStore.user?.name || appName }}
          </div>
          <div class="truncate text-xs text-slate-500 dark:text-slate-400">
            {{ authStore.user?.email ?? membershipMetaLabel }}
          </div>
        </div>
        <div class="ml-2 hidden max-w-20 shrink-0 truncate rounded border border-slate-200/70 bg-slate-50 px-1.5 py-1 text-[10px] font-semibold uppercase tracking-[0.08em] text-slate-600 dark:border-white/10 dark:bg-white/[0.06] dark:text-slate-300 sm:block">
          {{ membershipLevelLabel }}
        </div>
        <span class="ml-1 grid h-7 w-7 shrink-0 place-items-center rounded border border-slate-200/70 bg-slate-50 text-slate-400 transition-all duration-300 ease-[cubic-bezier(0.32,0.72,0,1)] group-hover:translate-x-0.5 group-hover:-translate-y-0.5 group-hover:text-slate-700 dark:border-white/10 dark:bg-white/[0.06] dark:text-slate-500 dark:group-hover:text-slate-200">
          <svg viewBox="0 0 20 20" fill="none" class="h-3.5 w-3.5 transition-transform duration-300 ease-[cubic-bezier(0.32,0.72,0,1)]" :class="isAccountMenuOpen ? 'rotate-180' : ''" stroke="currentColor" stroke-width="2">
            <path d="m5 8 5 5 5-5" stroke-linecap="round" stroke-linejoin="round" />
          </svg>
        </span>
      </button>
    </div>
  </aside>
</template>

<style scoped>
.account-menu-panel {
  animation: accountMenuFadeUp 220ms cubic-bezier(0.32, 0.72, 0, 1) both;
}

@keyframes accountMenuFadeUp {
  from {
    opacity: 0;
    transform: translateY(8px);
  }

  to {
    opacity: 1;
    transform: translateY(0);
  }
}

@media (prefers-reduced-motion: reduce) {
  .account-menu-panel {
    animation: none;
  }
}
</style>
