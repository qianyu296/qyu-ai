<script setup lang="ts">
import packageJson from '../../../package.json'
import { authApi } from '@/api/auth'
import { userApi } from '@/api/users'
import AppSelect from '@/components/common/AppSelect.vue'
import { useRedirectNavigation } from '@/composables/useRedirectNavigation'
import { useAuthStore } from '@/stores/auth'
import { type Theme, useUiStore } from '@/stores/ui'
import type { ApiError, User, UserSettings } from '@/types'
import { computed, onMounted, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { toast } from 'vue-sonner'

interface SettingsTab {
  id: string
  label: string
  keywords: string[]
  implemented: boolean
}

const props = defineProps<{
  tab?: string
}>()

const authStore = useAuthStore()
const uiStore = useUiStore()
const { route, router, redirectTarget, closeToRedirect, pushWithCurrentRedirect, replaceWithCurrentRedirect } = useRedirectNavigation('/')
const { t, locale } = useI18n()

const settingsTabs: SettingsTab[] = [
  { id: 'general', label: 'General', keywords: ['theme', 'language', 'notifications', 'system'], implemented: true },
  { id: 'interface', label: 'Interface', keywords: ['chat', 'bubble', 'title', 'widescreen', 'ui'], implemented: true },
  { id: 'connections', label: 'Connections', keywords: ['connections', 'models', 'apis'], implemented: false },
  { id: 'tools', label: 'Integrations', keywords: ['integrations', 'tools', 'terminal'], implemented: false },
  { id: 'webhooks', label: 'Webhooks', keywords: ['webhook', 'notifications', 'automation'], implemented: false },
  { id: 'personalization', label: 'Personalization', keywords: ['memory', 'follow-up', 'suggestions'], implemented: true },
  { id: 'audio', label: 'Audio', keywords: ['speech', 'tts', 'stt', 'voice'], implemented: true },
  { id: 'data_controls', label: 'Data Controls', keywords: ['import', 'export', 'archive', 'delete'], implemented: false },
  { id: 'account', label: 'Account', keywords: ['profile', 'api', 'security'], implemented: true },
  { id: 'about', label: 'About', keywords: ['version', 'updates', 'github'], implemented: true },
]

const languageOptions = [
  { label: 'English', value: 'en-US' },
  { label: '简体中文', value: 'zh-CN' },
]

const themeOptions = computed(() => [
  { label: t('settings.themes.system'), value: 'system' },
  { label: t('settings.themes.dark'), value: 'dark' },
  { label: t('settings.themes.oledDark'), value: 'oled-dark' },
  { label: t('settings.themes.light'), value: 'light' },
])

const localeSelectOptions = computed(() => (
  languageOptions.map((language) => ({
    label: language.label,
    value: language.value,
  }))
))

const isLoading = ref(true)
const isSaving = ref(false)
const loadError = ref('')
const search = ref('')
const showUpcomingSettings = ref(false)
const userInfo = ref<User | null>(null)
const settingsSnapshot = ref<UserSettings>(normalizeSettings())
const avatarInputRef = ref<HTMLInputElement | null>(null)
const isReadingAvatar = ref(false)

const profileForm = ref({
  name: '',
  email: '',
  profile_image_url: '',
})

const selectedTheme = ref<Theme>('system')
const selectedLocale = ref('zh-CN')
const notificationEnabled = ref(false)
const systemPrompt = ref('')

const highContrastMode = ref(false)
const showChatTitleInTab = ref(true)
const showUsername = ref(false)
const chatBubble = ref(true)
const temporaryChatByDefault = ref(false)
const widescreenMode = ref(false)
const autoFollowUps = ref(true)
const autoTags = ref(true)
const notificationSound = ref(true)
const userLocation = ref(false)

const memory = ref(false)
const insertSuggestionPrompt = ref(false)
const keepFollowUpPrompts = ref(false)

const responseAutoPlayback = ref(false)
const speechAutoSend = ref(false)
const playbackRate = ref(1)

const apiKey = ref('')
const passwordForm = ref({
  password: '',
  new_password: '',
})
const isUpdatingPassword = ref(false)
const isRefreshingApiKey = ref(false)
const isSigningOut = ref(false)
const avatarAcceptedTypes = ['image/png', 'image/jpeg', 'image/gif', 'image/webp']
const avatarMaxSize = 5 * 1024 * 1024

function normalizeSettings(payload?: UserSettings | null): UserSettings {
  return {
    ui: payload?.ui && typeof payload.ui === 'object' ? payload.ui : {},
    models: payload?.models && typeof payload.models === 'object' ? payload.models : {},
    options: payload?.options && typeof payload.options === 'object' ? payload.options : {},
    ...(payload ?? {}),
  }
}

function getErrorMessage(error: unknown) {
  if (typeof error === 'object' && error !== null && 'detail' in error) {
    const detail = (error as ApiError).detail
    return Array.isArray(detail) ? detail.map((item) => item.msg).join('，') : detail
  }

  if (error instanceof Error) {
    return error.message
  }

  return '操作失败，请重试'
}

function getUiSettings() {
  return settingsSnapshot.value.ui as Record<string, unknown>
}

function getBooleanSetting(key: string, fallback: boolean) {
  const value = getUiSettings()[key]
  return typeof value === 'boolean' ? value : fallback
}

function getStringSetting(key: string, fallback = '') {
  const value = getUiSettings()[key]
  return typeof value === 'string' ? value : fallback
}

function getObjectSetting(key: string) {
  const value = getUiSettings()[key]
  if (!value || typeof value !== 'object' || Array.isArray(value)) {
    return {}
  }

  return value as Record<string, unknown>
}

function tabMatchesSearch(tab: SettingsTab, keyword: string) {
  return (
    t(`settings.tabs.${tab.id}`).toLowerCase().includes(keyword)
    || tab.keywords.some((item) => item.includes(keyword))
  )
}

const filteredImplementedTabs = computed(() => {
  const keyword = search.value.trim().toLowerCase()
  const implementedTabs = settingsTabs.filter((tab) => tab.implemented)
  if (!keyword) {
    return implementedTabs
  }

  return implementedTabs.filter((tab) => tabMatchesSearch(tab, keyword))
})

const filteredUpcomingTabs = computed(() => {
  const keyword = search.value.trim().toLowerCase()
  const upcomingTabs = settingsTabs.filter((tab) => !tab.implemented)
  if (!keyword) {
    return upcomingTabs
  }

  return upcomingTabs.filter((tab) => tabMatchesSearch(tab, keyword))
})

const activeTab = computed(() => {
  return settingsTabs.find((tab) => tab.id === props.tab) ?? settingsTabs[0]
})
const isUpcomingSettingsOpen = computed(() => {
  return showUpcomingSettings.value || !activeTab.value.implemented || Boolean(search.value.trim())
})
const roleLabel = computed(() => {
  if (userInfo.value?.role === 'admin') {
    return t('settings.roles.admin')
  }

  if (userInfo.value?.role === 'pending') {
    return t('settings.roles.pending')
  }

  return t('settings.roles.user')
})

function isActiveTab(tabId: string) {
  return activeTab.value.id === tabId
}

function getTabButtonClass(tabId: string) {
  return isActiveTab(tabId)
    ? 'bg-gray-200 text-gray-900 dark:bg-gray-800 dark:text-gray-100'
    : 'text-gray-400 hover:text-gray-700 dark:text-gray-600 dark:hover:text-white'
}

function toggleUpcomingSettings() {
  showUpcomingSettings.value = !showUpcomingSettings.value
}

function getPlaybackRateValue() {
  const audio = getObjectSetting('audio')
  const tts = audio.tts
  if (!tts || typeof tts !== 'object' || Array.isArray(tts)) {
    return 1
  }

  const rate = (tts as Record<string, unknown>).playbackRate
  return typeof rate === 'number' ? rate : 1
}

function syncFormFromSettings() {
  const user = userInfo.value
  profileForm.value = {
    name: user?.name ?? '',
    email: user?.email ?? '',
    profile_image_url: user?.profile_image_url ?? '',
  }

  selectedTheme.value = uiStore.theme
  selectedLocale.value = uiStore.locale
  notificationEnabled.value = getBooleanSetting('notificationEnabled', false)
  systemPrompt.value = getStringSetting('system')

  highContrastMode.value = getBooleanSetting('highContrastMode', false)
  showChatTitleInTab.value = getBooleanSetting('showChatTitleInTab', true)
  showUsername.value = getBooleanSetting('showUsername', false)
  chatBubble.value = getBooleanSetting('chatBubble', true)
  temporaryChatByDefault.value = getBooleanSetting('temporaryChatByDefault', false)
  widescreenMode.value = getBooleanSetting('widescreenMode', false)
  autoFollowUps.value = getBooleanSetting('autoFollowUps', true)
  autoTags.value = getBooleanSetting('autoTags', true)
  notificationSound.value = getBooleanSetting('notificationSound', true)
  userLocation.value = getBooleanSetting('userLocation', false)

  memory.value = getBooleanSetting('memory', false)
  insertSuggestionPrompt.value = getBooleanSetting('insertSuggestionPrompt', false)
  keepFollowUpPrompts.value = getBooleanSetting('keepFollowUpPrompts', false)

  responseAutoPlayback.value = getBooleanSetting('responseAutoPlayback', false)
  speechAutoSend.value = getBooleanSetting('speechAutoSend', false)
  playbackRate.value = getPlaybackRateValue()
}

async function loadSettings() {
  isLoading.value = true
  loadError.value = ''

  try {
    const [settingsResponse, userResponse, apiKeyResponse] = await Promise.all([
      userApi.getSettings(),
      userApi.getUserInfo(),
      authApi.getApiKey().catch(() => ({ api_key: '' })),
    ])

    settingsSnapshot.value = normalizeSettings(settingsResponse)
    userInfo.value = userResponse
    apiKey.value = apiKeyResponse.api_key
    syncFormFromSettings()
  } catch (error) {
    loadError.value = getErrorMessage(error)
  } finally {
    isLoading.value = false
  }
}

async function saveUiSettings(patch: Record<string, unknown>) {
  isSaving.value = true

  try {
    const nextSettings = normalizeSettings({
      ...settingsSnapshot.value,
      ui: {
        ...getUiSettings(),
        ...patch,
      },
    })

    await userApi.updateSettings(nextSettings)
    settingsSnapshot.value = nextSettings
    toast.success(t('settings.messages.saved'))
    return true
  } catch (error) {
    toast.error(getErrorMessage(error))
    return false
  } finally {
    isSaving.value = false
  }
}

async function saveGeneralSettings() {
  if (notificationEnabled.value && typeof Notification !== 'undefined' && Notification.permission === 'default') {
    const permission = await Notification.requestPermission()
    if (permission !== 'granted') {
      notificationEnabled.value = false
      toast.error(t('settings.messages.notificationPermissionDenied'))
      return
    }
  }

  uiStore.setTheme(selectedTheme.value)
  uiStore.setLocale(selectedLocale.value)
  locale.value = selectedLocale.value

  await saveUiSettings({
    notificationEnabled: notificationEnabled.value,
    system: systemPrompt.value.trim() || undefined,
  })
}

async function saveInterfaceSettings() {
  await saveUiSettings({
    highContrastMode: highContrastMode.value,
    showChatTitleInTab: showChatTitleInTab.value,
    showUsername: showUsername.value,
    chatBubble: chatBubble.value,
    temporaryChatByDefault: temporaryChatByDefault.value,
    widescreenMode: widescreenMode.value,
    autoFollowUps: autoFollowUps.value,
    autoTags: autoTags.value,
    notificationSound: notificationSound.value,
    userLocation: userLocation.value,
  })
}

async function savePersonalizationSettings() {
  await saveUiSettings({
    memory: memory.value,
    insertSuggestionPrompt: insertSuggestionPrompt.value,
    keepFollowUpPrompts: keepFollowUpPrompts.value,
  })
}

async function saveAudioSettings() {
  const currentAudio = getObjectSetting('audio')
  const currentTts = currentAudio.tts && typeof currentAudio.tts === 'object' && !Array.isArray(currentAudio.tts)
    ? currentAudio.tts as Record<string, unknown>
    : {}

  await saveUiSettings({
    responseAutoPlayback: responseAutoPlayback.value,
    speechAutoSend: speechAutoSend.value,
    audio: {
      ...currentAudio,
      tts: {
        ...currentTts,
        playbackRate: playbackRate.value,
      },
    },
  })
}

function openAvatarPicker() {
  avatarInputRef.value?.click()
}

function removeAvatar() {
  profileForm.value.profile_image_url = ''
  if (avatarInputRef.value) {
    avatarInputRef.value.value = ''
  }
}

function handleAvatarFileChange(event: Event) {
  const input = event.target as HTMLInputElement
  const file = input.files?.[0]

  if (!file) {
    return
  }

  if (!avatarAcceptedTypes.includes(file.type)) {
    toast.error(t('settings.account.avatarInvalidType'))
    input.value = ''
    return
  }

  if (file.size > avatarMaxSize) {
    toast.error(t('settings.account.avatarTooLarge'))
    input.value = ''
    return
  }

  isReadingAvatar.value = true
  const reader = new FileReader()
  reader.onload = () => {
    if (typeof reader.result === 'string') {
      profileForm.value.profile_image_url = reader.result
    }
    isReadingAvatar.value = false
    input.value = ''
  }
  reader.onerror = () => {
    toast.error(t('common.actionFailed'))
    isReadingAvatar.value = false
    input.value = ''
  }
  reader.readAsDataURL(file)
}

async function saveAccountSettings() {
  isSaving.value = true

  try {
    await authApi.updateProfile({
      name: profileForm.value.name.trim(),
      profile_image_url: profileForm.value.profile_image_url.trim() || undefined,
    })

    authStore.updateProfile({
      name: profileForm.value.name.trim(),
      profile_image_url: profileForm.value.profile_image_url.trim() || null,
    })

    if (userInfo.value) {
      userInfo.value.name = profileForm.value.name.trim()
      userInfo.value.profile_image_url = profileForm.value.profile_image_url.trim() || null
    }

    toast.success(t('settings.messages.saved'))
  } catch (error) {
    toast.error(getErrorMessage(error))
  } finally {
    isSaving.value = false
  }
}

async function refreshApiKey(createIfMissing = false) {
  isRefreshingApiKey.value = true

  try {
    const response = createIfMissing
      ? await authApi.createApiKey()
      : await authApi.getApiKey()
    apiKey.value = response.api_key
    toast.success(createIfMissing ? t('settings.messages.apiKeyCreated') : t('settings.messages.apiKeyRefreshed'))
  } catch (error) {
    toast.error(getErrorMessage(error))
  } finally {
    isRefreshingApiKey.value = false
  }
}

async function deleteApiKey() {
  isRefreshingApiKey.value = true

  try {
    await authApi.deleteApiKey()
    apiKey.value = ''
    toast.success(t('settings.messages.apiKeyDeleted'))
  } catch (error) {
    toast.error(getErrorMessage(error))
  } finally {
    isRefreshingApiKey.value = false
  }
}

async function updatePassword() {
  if (!passwordForm.value.password.trim() || !passwordForm.value.new_password.trim()) {
    toast.error(t('settings.messages.passwordRequired'))
    return
  }

  isUpdatingPassword.value = true

  try {
    await authApi.updatePassword({
      password: passwordForm.value.password,
      new_password: passwordForm.value.new_password,
    })
    passwordForm.value.password = ''
    passwordForm.value.new_password = ''
    toast.success(t('settings.messages.passwordUpdated'))
  } catch (error) {
    toast.error(getErrorMessage(error))
  } finally {
    isUpdatingPassword.value = false
  }
}

async function signOut() {
  isSigningOut.value = true

  try {
    await authApi.signOut()
  } catch {
    // Clear local session even if the backend session is already invalid.
  } finally {
    authStore.clearAuth()
    toast.success(t('settings.messages.signedOut'))
    isSigningOut.value = false
    await router.push('/')
  }
}

async function goToTab(tabId: string) {
  await pushWithCurrentRedirect(`/settings/${tabId}`)
}

async function closeSettings() {
  await closeToRedirect()
}

watch(
  () => props.tab,
  async (tab) => {
    if (!tab || !settingsTabs.some((item) => item.id === tab)) {
      await replaceWithCurrentRedirect('/settings/general')
    }
  },
  { immediate: true },
)

onMounted(() => {
  void loadSettings()
})
</script>

<template>
  <div class="mx-auto flex h-full w-full items-start justify-center px-3 py-4 md:px-6 md:py-6">
    <div class="w-full max-w-6xl rounded-[28px] border border-gray-200/80 bg-white text-sm text-gray-700 shadow-[0_24px_70px_-32px_rgba(15,23,42,0.28)] dark:border-gray-800 dark:bg-gray-900 dark:text-gray-100">
      <div class="mx-1">
        <div class="flex justify-between px-4 pb-1 pt-4 text-gray-700 dark:text-gray-300 md:px-[18px] md:pb-2.5">
          <div class="flex items-center gap-2">
            <button
              type="button"
              class="self-center rounded-lg p-1 text-gray-500 transition hover:bg-gray-100 hover:text-gray-800 dark:text-gray-400 dark:hover:bg-gray-800 dark:hover:text-gray-100"
              :aria-label="t('common.back')"
              @click="closeSettings"
            >
              <svg viewBox="0 0 20 20" fill="none" class="h-5 w-5" stroke="currentColor" stroke-width="1.9">
                <path d="M12.5 4.5 7 10l5.5 5.5" stroke-linecap="round" stroke-linejoin="round" />
              </svg>
            </button>
            <div class="self-center text-lg font-medium">{{ t('settings.title') }}</div>
          </div>

          <button
            type="button"
            class="self-center rounded-lg p-1 text-gray-500 transition hover:bg-gray-100 hover:text-gray-800 dark:text-gray-400 dark:hover:bg-gray-800 dark:hover:text-gray-100"
            :aria-label="t('settings.close')"
            @click="closeSettings"
          >
            <svg viewBox="0 0 20 20" fill="none" class="h-5 w-5" stroke="currentColor" stroke-width="1.9">
              <path d="m5 5 10 10M15 5 5 15" stroke-linecap="round" />
            </svg>
          </button>
        </div>

        <div v-if="isLoading" class="px-4 pb-5 pt-4 md:px-5">
          <div class="rounded-2xl bg-gray-50 px-4 py-10 text-center text-sm text-gray-500 dark:bg-gray-850 dark:text-gray-400">
            {{ t('settings.loading') }}
          </div>
        </div>

        <div v-else-if="loadError" class="px-4 pb-5 pt-4 md:px-5">
          <div class="rounded-2xl bg-red-50 px-4 py-4 text-sm text-red-600 dark:bg-red-950/40 dark:text-red-300">
            {{ loadError }}
          </div>
        </div>

        <div v-else class="flex flex-col pb-4 pt-1 md:flex-row">
          <div
            class="tabs mb-1 flex flex-1 flex-row gap-2.5 overflow-x-auto px-3 text-left text-sm md:mb-0 md:min-h-[min(42rem,calc(100dvh-10rem))] md:w-52 md:flex-none md:flex-col md:gap-1 md:pr-4 md:pl-3"
            role="tablist"
          >
            <div class="hidden w-full gap-2 rounded-full bg-gray-100/80 px-2.5 py-1 backdrop-blur-2xl dark:bg-gray-800/80 md:flex">
              <svg viewBox="0 0 20 20" fill="none" class="mt-0.5 h-3.5 w-3.5 shrink-0 text-gray-400" stroke="currentColor" stroke-width="1.8">
                <path d="m17 17-3.5-3.5M8.75 14.5a5.75 5.75 0 1 1 0-11.5 5.75 5.75 0 0 1 0 11.5Z" stroke-linecap="round" stroke-linejoin="round" />
              </svg>
              <input
                v-model="search"
                class="w-full bg-transparent text-sm text-gray-900 outline-none placeholder:text-gray-500 dark:text-gray-100 dark:placeholder:text-gray-400"
                :placeholder="t('settings.search')"
              />
            </div>

            <button
              v-for="tab in filteredImplementedTabs"
              :key="tab.id"
              type="button"
              role="tab"
              class="flex min-w-fit flex-1 rounded-xl px-2.5 py-2 text-left transition md:flex-none"
              :class="getTabButtonClass(tab.id)"
              :aria-selected="isActiveTab(tab.id)"
              @click="goToTab(tab.id)"
            >
              <div class="mr-2 self-center">
                <svg v-if="tab.id === 'general'" viewBox="0 0 24 24" fill="none" class="h-[18px] w-[18px]" stroke="currentColor" stroke-width="1.8">
                  <path d="M10.5 6h9m-9 12h9M4.5 6h1.5m-1.5 12h1.5M9 3.75v4.5m0 7.5v4.5m6-12v4.5m0 3v4.5" stroke-linecap="round" stroke-linejoin="round" />
                </svg>
                <svg v-else-if="tab.id === 'interface'" viewBox="0 0 24 24" fill="none" class="h-[18px] w-[18px]" stroke="currentColor" stroke-width="1.8">
                  <path d="M5.25 6.75h13.5M5.25 12h13.5M5.25 17.25h8.25" stroke-linecap="round" />
                </svg>
                <svg v-else-if="tab.id === 'connections'" viewBox="0 0 24 24" fill="none" class="h-[18px] w-[18px]" stroke="currentColor" stroke-width="1.8">
                  <path d="M10.5 13.5 13.5 10.5m-5.25 6.75 1.5 1.5a3 3 0 0 0 4.243 0l4.257-4.257a3 3 0 0 0 0-4.243l-1.5-1.5m-9 0-1.5-1.5a3 3 0 0 0-4.243 0L3.75 10.5a3 3 0 0 0 0 4.243l1.5 1.5" stroke-linecap="round" stroke-linejoin="round" />
                </svg>
                <svg v-else-if="tab.id === 'tools'" viewBox="0 0 24 24" fill="none" class="h-[18px] w-[18px]" stroke="currentColor" stroke-width="1.8">
                  <path d="M14.25 6.75 17.25 3.75M15.75 3.75h1.5v1.5M6.75 20.25l-3-3 6.75-6.75 3 3-6.75 6.75ZM13.5 7.5l3 3" stroke-linecap="round" stroke-linejoin="round" />
                </svg>
                <svg v-else-if="tab.id === 'personalization'" viewBox="0 0 24 24" fill="none" class="h-[18px] w-[18px]" stroke="currentColor" stroke-width="1.8">
                  <path d="M12 12a3.75 3.75 0 1 0 0-7.5 3.75 3.75 0 0 0 0 7.5ZM5.25 19.5a6.75 6.75 0 0 1 13.5 0" stroke-linecap="round" stroke-linejoin="round" />
                </svg>
                <svg v-else-if="tab.id === 'audio'" viewBox="0 0 24 24" fill="none" class="h-[18px] w-[18px]" stroke="currentColor" stroke-width="1.8">
                  <path d="M5.25 9.75v4.5h3.75l4.5 3.75v-12L9 9.75H5.25ZM17.25 9.75a3.75 3.75 0 0 1 0 4.5" stroke-linecap="round" stroke-linejoin="round" />
                </svg>
                <svg v-else-if="tab.id === 'data_controls'" viewBox="0 0 24 24" fill="none" class="h-[18px] w-[18px]" stroke="currentColor" stroke-width="1.8">
                  <path d="M6.75 4.5h10.5A2.25 2.25 0 0 1 19.5 6.75v10.5A2.25 2.25 0 0 1 17.25 19.5H6.75A2.25 2.25 0 0 1 4.5 17.25V6.75A2.25 2.25 0 0 1 6.75 4.5Z" stroke-linecap="round" stroke-linejoin="round" />
                  <path d="M8.25 9h7.5M8.25 12.75h7.5M8.25 16.5h4.5" stroke-linecap="round" />
                </svg>
                <svg v-else-if="tab.id === 'account'" viewBox="0 0 24 24" fill="none" class="h-[18px] w-[18px]" stroke="currentColor" stroke-width="1.8">
                  <path d="M12 12a3.75 3.75 0 1 0 0-7.5 3.75 3.75 0 0 0 0 7.5ZM4.5 20.25a7.5 7.5 0 0 1 15 0" stroke-linecap="round" stroke-linejoin="round" />
                </svg>
                <svg v-else viewBox="0 0 24 24" fill="none" class="h-[18px] w-[18px]" stroke="currentColor" stroke-width="1.8">
                  <path d="M12 8.25h.008v.008H12V8.25ZM12 15.75h.008v.008H12v-.008ZM12 12h.008v.008H12V12ZM12 21a9 9 0 1 0 0-18 9 9 0 0 0 0 18Z" stroke-linecap="round" stroke-linejoin="round" />
                </svg>
              </div>
              <div class="self-center whitespace-nowrap">{{ t(`settings.tabs.${tab.id}`) }}</div>
            </button>

            <div v-if="filteredUpcomingTabs.length" class="min-w-fit flex-1 md:flex-none">
              <button
                type="button"
                class="flex w-full items-center justify-between rounded-xl px-2.5 py-2 text-left text-gray-500 transition hover:bg-gray-100 hover:text-gray-800 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-blue-500/20 dark:text-gray-500 dark:hover:bg-gray-900 dark:hover:text-gray-200 dark:focus-visible:ring-blue-400/25"
                :aria-expanded="isUpcomingSettingsOpen"
                @click="toggleUpcomingSettings"
              >
                <span class="flex min-w-0 items-center gap-2">
                  <svg viewBox="0 0 24 24" fill="none" class="h-[18px] w-[18px] shrink-0" stroke="currentColor" stroke-width="1.8">
                    <path d="M12 6.75v5.25l3.25 2M21 12a9 9 0 1 1-18 0 9 9 0 0 1 18 0Z" stroke-linecap="round" stroke-linejoin="round" />
                  </svg>
                  <span class="truncate">{{ t('settings.upcoming.title') }}</span>
                </span>
                <svg
                  viewBox="0 0 20 20"
                  fill="none"
                  class="h-4 w-4 shrink-0 transition-transform"
                  :class="isUpcomingSettingsOpen ? 'rotate-180' : ''"
                  stroke="currentColor"
                  stroke-width="1.8"
                >
                  <path d="m5.5 8 4.5 4.5L14.5 8" stroke-linecap="round" stroke-linejoin="round" />
                </svg>
              </button>

              <div
                v-if="isUpcomingSettingsOpen"
                class="mt-1 space-y-1 rounded-2xl border border-dashed border-gray-200 bg-gray-50/70 p-1 dark:border-gray-800 dark:bg-gray-950/70"
              >
                <button
                  v-for="tab in filteredUpcomingTabs"
                  :key="tab.id"
                  type="button"
                  role="tab"
                  class="flex w-full items-center gap-2 rounded-xl px-2.5 py-2 text-left text-gray-500 transition hover:bg-white hover:text-gray-800 dark:text-gray-500 dark:hover:bg-gray-900 dark:hover:text-gray-200"
                  :class="isActiveTab(tab.id) ? 'bg-white text-gray-900 shadow-sm dark:bg-gray-900 dark:text-gray-100' : ''"
                  :aria-selected="isActiveTab(tab.id)"
                  @click="goToTab(tab.id)"
                >
                  <span class="h-1.5 w-1.5 rounded-full bg-gray-300 dark:bg-gray-700"></span>
                  <span class="min-w-0 flex-1 truncate">{{ t(`settings.tabs.${tab.id}`) }}</span>
                  <span class="rounded-full bg-gray-200 px-2 py-0.5 text-[10px] font-medium uppercase tracking-wide text-gray-600 dark:bg-gray-800 dark:text-gray-400">
                    {{ t('common.wip') }}
                  </span>
                </button>
              </div>
            </div>

            <button
              v-if="authStore.canAccessAdmin"
              type="button"
              class="mt-0 rounded-xl px-2.5 py-2 text-left text-gray-400 transition hover:text-gray-700 dark:text-gray-600 dark:hover:text-white md:mt-auto"
              @click="router.push('/admin/settings/general')"
            >
              <div class="flex">
                <svg viewBox="0 0 24 24" fill="none" class="mr-2 h-[18px] w-[18px]" stroke="currentColor" stroke-width="1.8">
                  <path d="M9 12 11.25 14.25 15 9.75M12 21a9 9 0 1 0 0-18 9 9 0 0 0 0 18Z" stroke-linecap="round" stroke-linejoin="round" />
                </svg>
                <div class="self-center whitespace-nowrap">{{ t('settings.adminSettings') }}</div>
              </div>
            </button>
          </div>

          <div class="max-h-[min(42rem,calc(100dvh-10rem))] flex-1 overflow-y-auto px-3.5 md:pl-0 md:pr-[18px]">
            <template v-if="activeTab.id === 'general'">
              <div class="flex h-full flex-col justify-between text-sm">
                <div class="space-y-4">
                  <div class="mb-1 text-sm font-medium">{{ t('settings.general.sectionTitle') }}</div>

                  <div class="flex w-full justify-between">
                    <div class="self-center text-xs font-medium">{{ t('settings.general.theme') }}</div>
                    <div class="w-40">
                      <AppSelect v-model="selectedTheme" :options="themeOptions" size="sm" tone="ghost" />
                    </div>
                  </div>

                  <div class="flex w-full justify-between">
                    <div class="self-center text-xs font-medium">{{ t('settings.general.language') }}</div>
                    <div class="w-40">
                      <AppSelect v-model="selectedLocale" :options="localeSelectOptions" size="sm" tone="ghost" />
                    </div>
                  </div>

                  <div class="flex w-full justify-between">
                    <div class="self-center text-xs font-medium">{{ t('settings.general.responseNotifications') }}</div>
                    <label class="flex cursor-pointer items-center gap-2 p-1 text-xs">
                      <input v-model="notificationEnabled" type="checkbox" class="h-4 w-4 rounded border-gray-300" />
                    </label>
                  </div>

                  <div class="space-y-2 pt-1">
                    <div class="text-xs font-medium">{{ t('settings.general.systemPrompt') }}</div>
                    <textarea
                      v-model="systemPrompt"
                      rows="7"
                      class="w-full rounded-2xl border border-gray-300 bg-transparent px-4 py-3 text-sm outline-none placeholder:text-gray-500 transition hover:border-gray-400 focus:border-blue-500 focus:ring-2 focus:ring-blue-500/20 dark:border-gray-700 dark:placeholder:text-gray-400 dark:hover:border-gray-600 dark:focus:border-blue-400 dark:focus:ring-blue-400/20"
                      :placeholder="t('settings.general.systemPromptPlaceholder')"
                    ></textarea>
                  </div>
                </div>

                <div class="pt-5">
                  <button
                    type="button"
                    class="rounded-xl bg-gray-900 px-4 py-2 text-sm font-medium text-white transition hover:bg-gray-800 disabled:cursor-not-allowed disabled:opacity-60 dark:bg-white dark:text-gray-900 dark:hover:bg-gray-100"
                    :disabled="isSaving"
                    @click="saveGeneralSettings"
                  >
                    {{ isSaving ? t('settings.saving') : t('settings.save') }}
                  </button>
                </div>
              </div>
            </template>

            <template v-else-if="activeTab.id === 'interface'">
              <div class="flex h-full flex-col justify-between text-sm">
                <div class="space-y-3">
                  <div class="mb-2 text-sm font-medium">{{ t('settings.interface.sectionTitle') }}</div>

                  <div class="flex w-full justify-between py-0.5">
                    <div class="self-center text-xs">{{ t('settings.interface.highContrastMode') }}</div>
                    <input v-model="highContrastMode" type="checkbox" class="mt-1 h-4 w-4 rounded border-gray-300" />
                  </div>
                  <div class="flex w-full justify-between py-0.5">
                    <div class="self-center text-xs">{{ t('settings.interface.showChatTitleInTab') }}</div>
                    <input v-model="showChatTitleInTab" type="checkbox" class="mt-1 h-4 w-4 rounded border-gray-300" />
                  </div>
                  <div class="flex w-full justify-between py-0.5">
                    <div class="self-center text-xs">{{ t('settings.interface.showUsername') }}</div>
                    <input v-model="showUsername" type="checkbox" class="mt-1 h-4 w-4 rounded border-gray-300" />
                  </div>
                  <div class="flex w-full justify-between py-0.5">
                    <div class="self-center text-xs">{{ t('settings.interface.chatBubble') }}</div>
                    <input v-model="chatBubble" type="checkbox" class="mt-1 h-4 w-4 rounded border-gray-300" />
                  </div>
                  <div class="flex w-full justify-between py-0.5">
                    <div class="self-center text-xs">{{ t('settings.interface.temporaryChatByDefault') }}</div>
                    <input v-model="temporaryChatByDefault" type="checkbox" class="mt-1 h-4 w-4 rounded border-gray-300" />
                  </div>
                  <div class="flex w-full justify-between py-0.5">
                    <div class="self-center text-xs">{{ t('settings.interface.widescreenMode') }}</div>
                    <input v-model="widescreenMode" type="checkbox" class="mt-1 h-4 w-4 rounded border-gray-300" />
                  </div>
                  <div class="flex w-full justify-between py-0.5">
                    <div class="self-center text-xs">{{ t('settings.interface.autoFollowUps') }}</div>
                    <input v-model="autoFollowUps" type="checkbox" class="mt-1 h-4 w-4 rounded border-gray-300" />
                  </div>
                  <div class="flex w-full justify-between py-0.5">
                    <div class="self-center text-xs">{{ t('settings.interface.autoTags') }}</div>
                    <input v-model="autoTags" type="checkbox" class="mt-1 h-4 w-4 rounded border-gray-300" />
                  </div>
                  <div class="flex w-full justify-between py-0.5">
                    <div class="self-center text-xs">{{ t('settings.interface.notificationSound') }}</div>
                    <input v-model="notificationSound" type="checkbox" class="mt-1 h-4 w-4 rounded border-gray-300" />
                  </div>
                  <div class="flex w-full justify-between py-0.5">
                    <div class="self-center text-xs">{{ t('settings.interface.userLocation') }}</div>
                    <input v-model="userLocation" type="checkbox" class="mt-1 h-4 w-4 rounded border-gray-300" />
                  </div>
                </div>

                <div class="pt-5">
                  <button
                    type="button"
                    class="rounded-xl bg-gray-900 px-4 py-2 text-sm font-medium text-white transition hover:bg-gray-800 disabled:cursor-not-allowed disabled:opacity-60 dark:bg-white dark:text-gray-900 dark:hover:bg-gray-100"
                    :disabled="isSaving"
                    @click="saveInterfaceSettings"
                  >
                    {{ isSaving ? t('settings.saving') : t('settings.save') }}
                  </button>
                </div>
              </div>
            </template>

            <template v-else-if="activeTab.id === 'personalization'">
              <div class="flex h-full flex-col justify-between text-sm">
                <div class="space-y-3">
                  <div>
                    <div class="text-base font-medium">{{ t('settings.personalization.title') }}</div>
                    <div class="mt-0.5 text-xs text-gray-500 dark:text-gray-400">
                      {{ t('settings.personalization.description') }}
                    </div>
                  </div>

                  <div class="flex w-full justify-between py-0.5">
                    <div class="self-center text-xs">{{ t('settings.personalization.memory') }}</div>
                    <input v-model="memory" type="checkbox" class="mt-1 h-4 w-4 rounded border-gray-300" />
                  </div>
                  <div class="flex w-full justify-between py-0.5">
                    <div class="self-center text-xs">{{ t('settings.personalization.insertSuggestionPrompt') }}</div>
                    <input v-model="insertSuggestionPrompt" type="checkbox" class="mt-1 h-4 w-4 rounded border-gray-300" />
                  </div>
                  <div class="flex w-full justify-between py-0.5">
                    <div class="self-center text-xs">{{ t('settings.personalization.keepFollowUpPrompts') }}</div>
                    <input v-model="keepFollowUpPrompts" type="checkbox" class="mt-1 h-4 w-4 rounded border-gray-300" />
                  </div>
                </div>

                <div class="pt-5">
                  <button
                    type="button"
                    class="rounded-xl bg-gray-900 px-4 py-2 text-sm font-medium text-white transition hover:bg-gray-800 disabled:cursor-not-allowed disabled:opacity-60 dark:bg-white dark:text-gray-900 dark:hover:bg-gray-100"
                    :disabled="isSaving"
                    @click="savePersonalizationSettings"
                  >
                    {{ isSaving ? t('settings.saving') : t('settings.save') }}
                  </button>
                </div>
              </div>
            </template>

            <template v-else-if="activeTab.id === 'audio'">
              <div class="flex h-full flex-col justify-between text-sm">
                <div class="space-y-4">
                  <div class="mb-1 text-sm font-medium">{{ t('settings.audio.title') }}</div>

                  <div class="flex w-full justify-between py-0.5">
                    <div class="self-center text-xs">{{ t('settings.audio.responseAutoPlayback') }}</div>
                    <input v-model="responseAutoPlayback" type="checkbox" class="mt-1 h-4 w-4 rounded border-gray-300" />
                  </div>
                  <div class="flex w-full justify-between py-0.5">
                    <div class="self-center text-xs">{{ t('settings.audio.speechAutoSend') }}</div>
                    <input v-model="speechAutoSend" type="checkbox" class="mt-1 h-4 w-4 rounded border-gray-300" />
                  </div>

                  <div class="flex w-full justify-between py-0.5">
                    <div class="self-center text-xs">{{ t('settings.audio.playbackRate') }}</div>
                    <div class="flex items-center gap-2">
                      <input
                        v-model.number="playbackRate"
                        type="range"
                        min="0.5"
                        max="2"
                        step="0.1"
                        class="w-28"
                      />
                      <span class="w-10 text-right text-xs">{{ playbackRate.toFixed(1) }}x</span>
                    </div>
                  </div>
                </div>

                <div class="pt-5">
                  <button
                    type="button"
                    class="rounded-xl bg-gray-900 px-4 py-2 text-sm font-medium text-white transition hover:bg-gray-800 disabled:cursor-not-allowed disabled:opacity-60 dark:bg-white dark:text-gray-900 dark:hover:bg-gray-100"
                    :disabled="isSaving"
                    @click="saveAudioSettings"
                  >
                    {{ isSaving ? t('settings.saving') : t('settings.save') }}
                  </button>
                </div>
              </div>
            </template>

            <template v-else-if="activeTab.id === 'account'">
              <div class="flex h-full flex-col justify-between text-sm">
                <div class="space-y-4">
                  <div>
                    <div class="text-base font-medium">{{ t('settings.account.title') }}</div>
                    <div class="mt-0.5 text-xs text-gray-500 dark:text-gray-400">
                      {{ t('settings.account.description') }}
                    </div>
                  </div>

                  <div class="flex items-start justify-between gap-4 rounded-2xl border border-gray-200/70 px-4 py-4 dark:border-gray-800">
                    <div class="flex min-w-0 items-center gap-3">
                      <div class="flex h-14 w-14 items-center justify-center overflow-hidden rounded-full bg-gray-200 text-base font-medium text-gray-700 dark:bg-gray-800 dark:text-gray-200">
                        <img
                          v-if="profileForm.profile_image_url"
                          :src="profileForm.profile_image_url"
                          :alt="t('settings.account.avatarAlt')"
                          class="h-full w-full object-cover"
                        />
                        <span v-else>{{ (profileForm.name || t('settings.account.userFallback')).slice(0, 1).toUpperCase() }}</span>
                      </div>
                      <div class="min-w-0">
                        <div class="truncate text-sm font-medium text-gray-900 dark:text-gray-100">
                          {{ profileForm.name || t('settings.account.userFallback') }}
                        </div>
                        <div class="truncate text-xs text-gray-500 dark:text-gray-400">
                          {{ profileForm.email }}
                        </div>
                      </div>
                    </div>

                    <span class="rounded-full bg-gray-100 px-3 py-1 text-xs font-medium text-gray-700 dark:bg-gray-800 dark:text-gray-200">
                      {{ roleLabel }}
                    </span>
                  </div>

                  <div class="space-y-3">
                    <label class="block">
                      <div class="mb-1 text-xs font-medium">{{ t('settings.account.name') }}</div>
                      <input
                        v-model="profileForm.name"
                        type="text"
                        class="w-full rounded-2xl border border-gray-300 bg-transparent px-4 py-3 text-sm outline-none placeholder:text-gray-500 transition hover:border-gray-400 focus:border-blue-500 focus:ring-2 focus:ring-blue-500/20 dark:border-gray-700 dark:placeholder:text-gray-400 dark:hover:border-gray-600 dark:focus:border-blue-400 dark:focus:ring-blue-400/20"
                        :placeholder="t('settings.account.namePlaceholder')"
                      />
                    </label>

                    <label class="block">
                      <div class="mb-1 text-xs font-medium">{{ t('settings.account.email') }}</div>
                      <input
                        v-model="profileForm.email"
                        type="email"
                        disabled
                        class="w-full rounded-2xl border border-gray-200 bg-gray-50 px-4 py-3 text-sm text-gray-500 dark:border-gray-800 dark:bg-gray-900 dark:text-gray-400"
                      />
                    </label>

                    <div class="rounded-2xl border border-gray-200/70 bg-gray-50/60 px-4 py-4 dark:border-gray-800 dark:bg-gray-950/40">
                      <div class="mb-3 text-xs font-medium">{{ t('settings.account.profileImageUrl') }}</div>
                      <div class="flex flex-col gap-3 sm:flex-row sm:items-center sm:justify-between">
                        <div class="flex min-w-0 items-center gap-3">
                          <div class="flex h-12 w-12 shrink-0 items-center justify-center overflow-hidden rounded-full bg-white text-sm font-medium text-gray-700 ring-1 ring-gray-200 dark:bg-gray-900 dark:text-gray-200 dark:ring-gray-800">
                            <img
                              v-if="profileForm.profile_image_url"
                              :src="profileForm.profile_image_url"
                              :alt="t('settings.account.avatarAlt')"
                              class="h-full w-full object-cover"
                            />
                            <span v-else>{{ (profileForm.name || t('settings.account.userFallback')).slice(0, 1).toUpperCase() }}</span>
                          </div>
                          <div class="min-w-0">
                            <div class="text-sm font-medium text-gray-900 dark:text-gray-100">
                              {{ t('settings.account.uploadAvatar') }}
                            </div>
                            <div class="mt-0.5 text-xs text-gray-500 dark:text-gray-400">
                              {{ t('settings.account.avatarUploadHint') }}
                            </div>
                          </div>
                        </div>

                        <div class="flex flex-wrap gap-2">
                          <input
                            ref="avatarInputRef"
                            type="file"
                            accept="image/png,image/jpeg,image/gif,image/webp"
                            class="sr-only"
                            @change="handleAvatarFileChange"
                          />
                          <button
                            type="button"
                            class="rounded-xl border border-gray-200 bg-white px-3 py-2 text-sm font-medium text-gray-800 transition hover:border-gray-300 hover:bg-gray-50 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-blue-500/25 disabled:cursor-not-allowed disabled:opacity-60 dark:border-gray-700 dark:bg-gray-900 dark:text-gray-100 dark:hover:bg-gray-800"
                            :disabled="isReadingAvatar || isSaving"
                            @click="openAvatarPicker"
                          >
                            {{ isReadingAvatar ? t('settings.processing') : t('settings.account.uploadAvatar') }}
                          </button>
                          <button
                            v-if="profileForm.profile_image_url"
                            type="button"
                            class="rounded-xl border border-gray-200 px-3 py-2 text-sm text-gray-600 transition hover:bg-gray-50 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-blue-500/25 disabled:cursor-not-allowed disabled:opacity-60 dark:border-gray-700 dark:text-gray-300 dark:hover:bg-gray-800"
                            :disabled="isReadingAvatar || isSaving"
                            @click="removeAvatar"
                          >
                            {{ t('settings.account.removeAvatar') }}
                          </button>
                        </div>
                      </div>
                    </div>
                  </div>

                  <div class="rounded-2xl border border-gray-200/70 px-4 py-4 dark:border-gray-800">
                    <div class="mb-3 text-xs font-medium">{{ t('settings.account.apiKey') }}</div>
                    <div class="flex flex-col gap-3 md:flex-row md:items-center">
                      <input
                        :value="apiKey || t('settings.account.noApiKey')"
                        type="text"
                        readonly
                        class="min-w-0 flex-1 rounded-2xl border border-gray-200 bg-gray-50 px-4 py-3 text-sm text-gray-500 dark:border-gray-800 dark:bg-gray-900 dark:text-gray-300"
                      />
                      <div class="flex gap-2">
                        <button
                          type="button"
                          class="rounded-xl border border-gray-200 px-3 py-2 text-sm transition hover:bg-gray-50 disabled:cursor-not-allowed disabled:opacity-60 dark:border-gray-700 dark:hover:bg-gray-800"
                          :disabled="isRefreshingApiKey"
                          @click="refreshApiKey(!apiKey)"
                        >
                          {{ isRefreshingApiKey ? t('settings.processing') : (apiKey ? t('settings.account.refresh') : t('settings.account.create')) }}
                        </button>
                        <button
                          type="button"
                          class="rounded-xl border border-red-200 px-3 py-2 text-sm text-red-600 transition hover:bg-red-50 disabled:cursor-not-allowed disabled:opacity-60 dark:border-red-900/70 dark:text-red-300 dark:hover:bg-red-950/40"
                          :disabled="isRefreshingApiKey || !apiKey"
                          @click="deleteApiKey"
                        >
                          {{ t('settings.account.delete') }}
                        </button>
                      </div>
                    </div>
                  </div>

                  <div class="rounded-2xl border border-gray-200/70 px-4 py-4 dark:border-gray-800">
                    <div class="mb-3 text-xs font-medium">{{ t('settings.account.updatePassword') }}</div>
                    <div class="grid gap-3 md:grid-cols-2">
                      <input
                        v-model="passwordForm.password"
                        type="password"
                        class="w-full rounded-2xl border border-gray-300 bg-transparent px-4 py-3 text-sm outline-none placeholder:text-gray-500 transition hover:border-gray-400 focus:border-blue-500 focus:ring-2 focus:ring-blue-500/20 dark:border-gray-700 dark:placeholder:text-gray-400 dark:hover:border-gray-600 dark:focus:border-blue-400 dark:focus:ring-blue-400/20"
                        :placeholder="t('settings.account.currentPassword')"
                      />
                      <input
                        v-model="passwordForm.new_password"
                        type="password"
                        class="w-full rounded-2xl border border-gray-300 bg-transparent px-4 py-3 text-sm outline-none placeholder:text-gray-500 transition hover:border-gray-400 focus:border-blue-500 focus:ring-2 focus:ring-blue-500/20 dark:border-gray-700 dark:placeholder:text-gray-400 dark:hover:border-gray-600 dark:focus:border-blue-400 dark:focus:ring-blue-400/20"
                        :placeholder="t('settings.account.newPassword')"
                      />
                    </div>
                    <div class="mt-3">
                      <button
                        type="button"
                        class="rounded-xl border border-gray-200 px-4 py-2 text-sm transition hover:bg-gray-50 disabled:cursor-not-allowed disabled:opacity-60 dark:border-gray-700 dark:hover:bg-gray-800"
                        :disabled="isUpdatingPassword"
                        @click="updatePassword"
                      >
                        {{ isUpdatingPassword ? t('settings.updating') : t('settings.account.updatePassword') }}
                      </button>
                    </div>
                  </div>
                </div>

                <div class="flex flex-wrap items-center justify-between gap-3 pt-5">
                  <button
                    type="button"
                    class="rounded-xl border border-red-200 px-4 py-2 text-sm font-medium text-red-600 transition hover:bg-red-50 disabled:cursor-not-allowed disabled:opacity-60 dark:border-red-900/70 dark:text-red-300 dark:hover:bg-red-950/40"
                    :disabled="isSigningOut"
                    @click="signOut"
                  >
                    {{ isSigningOut ? t('settings.processing') : t('settings.account.signOut') }}
                  </button>

                  <button
                    type="button"
                    class="rounded-xl bg-gray-900 px-4 py-2 text-sm font-medium text-white transition hover:bg-gray-800 disabled:cursor-not-allowed disabled:opacity-60 dark:bg-white dark:text-gray-900 dark:hover:bg-gray-100"
                    :disabled="isSaving"
                    @click="saveAccountSettings"
                  >
                    {{ isSaving ? t('settings.saving') : t('settings.save') }}
                  </button>
                </div>
              </div>
            </template>

            <template v-else-if="activeTab.id === 'about'">
              <div class="space-y-4 pb-4 text-sm">
                <div>
                  <div class="mb-2.5 flex items-center gap-2 text-sm font-medium">
                    <div>{{ t('settings.about.versionTitle') }}</div>
                  </div>

                  <div class="flex items-center justify-between">
                    <div class="flex flex-col text-xs text-gray-700 dark:text-gray-200">
                      <div>v{{ packageJson.version }}</div>
                      <a
                        href="https://github.com/open-webui/open-webui"
                        target="_blank"
                        class="mt-2 text-gray-500 underline dark:text-gray-400"
                      >
                        {{ t('settings.about.githubRepository') }}
                      </a>
                    </div>
                  </div>
                </div>

                <hr class="border-gray-100 dark:border-gray-800" />

                <div class="text-xs text-gray-500 dark:text-gray-400">
                  {{ t('settings.about.frontendPackage') }}:
                  <span class="font-medium text-gray-700 dark:text-gray-200">{{ packageJson.name }}</span>
                </div>

                <div class="text-xs text-gray-500 dark:text-gray-400">
                  {{ t('settings.about.description') }}
                </div>

                <div class="text-xs text-gray-400 dark:text-gray-500">
                  Copyright (c) {{ new Date().getFullYear() }}
                  <span class="font-medium text-gray-500 dark:text-gray-400">QYU.AI</span>
                </div>
              </div>
            </template>

            <template v-else>
              <div class="flex h-full flex-col justify-between text-sm">
                <div class="space-y-3">
                  <div>
                    <div class="text-base font-medium">{{ t(`settings.tabs.${activeTab.id}`) }}</div>
                    <div class="mt-0.5 text-xs text-gray-500 dark:text-gray-400">
                      {{ t('settings.placeholder.description') }}
                    </div>
                  </div>

                  <div class="rounded-2xl border border-dashed border-gray-200 bg-gray-50 px-4 py-4 text-sm text-gray-600 dark:border-gray-800 dark:bg-gray-900 dark:text-gray-300">
                    <div class="font-medium">{{ t('settings.placeholder.notImplemented', { tab: t(`settings.tabs.${activeTab.id}`) }) }}</div>
                    <div class="mt-2 text-xs text-gray-500 dark:text-gray-400">
                      {{ t('settings.placeholder.keepStructure') }}
                    </div>
                  </div>

                  <button
                    v-if="activeTab.id === 'connections' && authStore.canAccessAdmin"
                    type="button"
                    class="w-fit rounded-xl border border-gray-200 px-4 py-2 text-sm transition hover:bg-gray-50 dark:border-gray-700 dark:hover:bg-gray-800"
                    @click="pushWithCurrentRedirect('/admin/settings/models')"
                  >
                    {{ t('settings.placeholder.goToModels') }}
                  </button>

                  <button
                    v-else-if="activeTab.id === 'tools' && authStore.canAccessAdmin"
                    type="button"
                    class="w-fit rounded-xl border border-gray-200 px-4 py-2 text-sm transition hover:bg-gray-50 dark:border-gray-700 dark:hover:bg-gray-800"
                    @click="pushWithCurrentRedirect('/admin/settings/general')"
                  >
                    {{ t('settings.placeholder.goToAdminSettings') }}
                  </button>
                </div>

                <div class="pt-5">
                  <button
                    type="button"
                    class="rounded-xl bg-gray-900 px-4 py-2 text-sm font-medium text-white opacity-50 dark:bg-white dark:text-gray-900"
                    disabled
                  >
                    {{ t('settings.save') }}
                  </button>
                </div>
              </div>
            </template>
          </div>
        </div>
      </div>
    </div>
  </div>
</template>

<style scoped>
.tabs::-webkit-scrollbar {
  display: none;
}

.tabs {
  -ms-overflow-style: none;
  scrollbar-width: none;
}
</style>
