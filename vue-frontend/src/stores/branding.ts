import { systemApi } from '@/api/system'
import { defineStore } from 'pinia'
import { computed, ref } from 'vue'

const DEFAULT_APP_NAME = 'QYU.AI'
const DEFAULT_APP_LOGO_URL = '/static/qyu-mark.svg'
const DEFAULT_FAVICON_URL = '/static/favicon.png'
const DEFAULT_USER_AVATAR_URL = '/static/qyu-user-avatar.svg'
const DEFAULT_MODEL_AVATAR_URL = '/static/favicon.png'

function normalizeText(value: unknown, fallback: string) {
  return typeof value === 'string' && value.trim() ? value.trim() : fallback
}

function normalizeDefaultUserAvatar(value: unknown) {
  const normalized = normalizeText(value, DEFAULT_USER_AVATAR_URL)
  return normalized === '/static/favicon.png' ? DEFAULT_USER_AVATAR_URL : normalized
}

function withCacheVersion(url: string, version: number) {
  if (!url || url.startsWith('data:') || url.startsWith('blob:')) {
    return url
  }

  const separator = url.includes('?') ? '&' : '?'
  return `${url}${separator}brand_v=${version}`
}

function getIconType(url: string) {
  const dataUrlType = url.match(/^data:([^;,]+)/i)?.[1]
  if (dataUrlType) {
    return dataUrlType
  }

  const cleanUrl = url.split('?')[0].toLowerCase()
  if (cleanUrl.endsWith('.svg')) {
    return 'image/svg+xml'
  }
  if (cleanUrl.endsWith('.ico')) {
    return 'image/x-icon'
  }
  if (cleanUrl.endsWith('.webp')) {
    return 'image/webp'
  }
  if (cleanUrl.endsWith('.jpg') || cleanUrl.endsWith('.jpeg')) {
    return 'image/jpeg'
  }
  if (cleanUrl.endsWith('.png')) {
    return 'image/png'
  }
  return ''
}

function appendIconLink(rel: string, url: string) {
  const link = document.createElement('link')
  const type = getIconType(url)
  link.rel = rel
  link.href = url
  if (type) {
    link.type = type
  }
  document.head.appendChild(link)
}

function setFavicon(url: string) {
  if (!url) {
    return
  }

  document
    .querySelectorAll<HTMLLinkElement>('link[rel~="icon"], link[rel="apple-touch-icon"]')
    .forEach((link) => link.remove())

  appendIconLink('icon', url)
  appendIconLink('shortcut icon', url)
  appendIconLink('apple-touch-icon', url)
}

export const useBrandingStore = defineStore('branding', () => {
  const appName = ref(DEFAULT_APP_NAME)
  const appLogoUrl = ref(DEFAULT_APP_LOGO_URL)
  const faviconUrl = ref(DEFAULT_FAVICON_URL)
  const defaultUserAvatarUrl = ref(DEFAULT_USER_AVATAR_URL)
  const defaultModelAvatarUrl = ref(DEFAULT_MODEL_AVATAR_URL)
  const assetVersion = ref(Date.now())
  const isLoaded = ref(false)

  const brandInitial = computed(() => appName.value.trim().charAt(0).toUpperCase() || 'Q')
  const appLogoDisplayUrl = computed(() => withCacheVersion(appLogoUrl.value, assetVersion.value))
  const faviconDisplayUrl = computed(() => withCacheVersion(faviconUrl.value, assetVersion.value))
  const defaultUserAvatarDisplayUrl = computed(() => withCacheVersion(defaultUserAvatarUrl.value, assetVersion.value))
  const defaultModelAvatarDisplayUrl = computed(() => withCacheVersion(defaultModelAvatarUrl.value, assetVersion.value))

  function applyDocumentBranding() {
    document.title = appName.value
    setFavicon(faviconDisplayUrl.value)
  }

  async function loadConfig() {
    const config = await systemApi.getConfig()
    const branding = config.branding ?? {}
    appName.value = normalizeText(branding.app_name ?? branding.appName ?? config.name, DEFAULT_APP_NAME)
    appLogoUrl.value = normalizeText(branding.app_logo_url ?? branding.appLogoUrl, DEFAULT_APP_LOGO_URL)
    faviconUrl.value = normalizeText(branding.favicon_url ?? branding.faviconUrl, DEFAULT_FAVICON_URL)
    defaultUserAvatarUrl.value = normalizeDefaultUserAvatar(branding.default_user_avatar_url ?? branding.defaultUserAvatarUrl)
    defaultModelAvatarUrl.value = normalizeText(branding.default_model_avatar_url ?? branding.defaultModelAvatarUrl, DEFAULT_MODEL_AVATAR_URL)
    assetVersion.value = Date.now()
    isLoaded.value = true
    applyDocumentBranding()
    return config
  }

  function applyAdminConfig(config: {
    APP_NAME?: string
    APP_LOGO_URL?: string
    APP_FAVICON_URL?: string
    DEFAULT_USER_AVATAR_URL?: string
    DEFAULT_MODEL_AVATAR_URL?: string
  }) {
    appName.value = normalizeText(config.APP_NAME, DEFAULT_APP_NAME)
    appLogoUrl.value = normalizeText(config.APP_LOGO_URL, DEFAULT_APP_LOGO_URL)
    faviconUrl.value = normalizeText(config.APP_FAVICON_URL, DEFAULT_FAVICON_URL)
    defaultUserAvatarUrl.value = normalizeDefaultUserAvatar(config.DEFAULT_USER_AVATAR_URL)
    defaultModelAvatarUrl.value = normalizeText(config.DEFAULT_MODEL_AVATAR_URL, DEFAULT_MODEL_AVATAR_URL)
    assetVersion.value = Date.now()
    applyDocumentBranding()
  }

  return {
    appName,
    appLogoUrl,
    faviconUrl,
    defaultUserAvatarUrl,
    defaultModelAvatarUrl,
    appLogoDisplayUrl,
    faviconDisplayUrl,
    defaultUserAvatarDisplayUrl,
    defaultModelAvatarDisplayUrl,
    isLoaded,
    brandInitial,
    loadConfig,
    applyAdminConfig,
  }
})
