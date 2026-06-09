<script setup lang="ts">
import type { ApiError, ChatListItem, Model, SaveChatRequest } from '@/types'
import { authApi } from '@/api/auth'
import { chatApi, normalizeChatTitle } from '@/api/chats'
import ChatNavbar from '@/components/chat/ChatNavbar.vue'
import ModelSelector from '@/components/chat/ModelSelector.vue'
import { useAuthGateStore } from '@/stores/authGate'
import { useAuthStore } from '@/stores/auth'
import { useBrandingStore } from '@/stores/branding'
import { useChatStore } from '@/stores/chat'
import { useMembershipStore } from '@/stores/membership'
import { useModelStore } from '@/stores/model'
import { setPendingInitialMessage } from '@/utils/pendingInitialMessage'
import { computed, nextTick, onMounted, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { useRouter } from 'vue-router'
import { toast } from 'vue-sonner'

const authStore = useAuthStore()
const authGate = useAuthGateStore()
const brandingStore = useBrandingStore()
const chatStore = useChatStore()
const membershipStore = useMembershipStore()
const modelStore = useModelStore()
const router = useRouter()
const { t } = useI18n()

const inputText = ref('')
const selectedModel = ref<Model | null>(null)
const errorMsg = ref('')
const isSubmitting = ref(false)
const selectedModelIdx = ref(0)
const textareaRef = ref<HTMLTextAreaElement | null>(null)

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

const heroModels = computed(() => {
  if (selectedModel.value) {
    return [selectedModel.value]
  }

  const defaultModel = resolveDefaultUsableModel()
  return defaultModel ? [defaultModel] : []
})

const activeHeroModel = computed(() => heroModels.value[selectedModelIdx.value] ?? selectedModel.value ?? null)
const heroDescription = computed(() => {
  const model = activeHeroModel.value
  return String(model?.info?.meta?.description ?? model?.meta?.description ?? '').trim()
})
const suggestionPrompts = computed(() => {
  const model = activeHeroModel.value as Model & {
    info?: {
      meta?: {
        suggestion_prompts?: string[]
      }
    }
    meta?: {
      suggestion_prompts?: string[]
    }
  } | null

  return model?.info?.meta?.suggestion_prompts ?? model?.meta?.suggestion_prompts ?? []
})
const defaultInspirationPrompts = computed(() => [
  t('home.inspiration.compareModels'),
  t('home.inspiration.writePlan'),
  t('home.inspiration.polishCopy'),
])
const inspirationPrompts = computed(() => {
  const modelPrompts = suggestionPrompts.value.map((prompt) => prompt.trim()).filter(Boolean)
  const fallbackPrompts = defaultInspirationPrompts.value.filter((prompt) => !modelPrompts.includes(prompt))
  return [...modelPrompts, ...fallbackPrompts].slice(0, 3)
})
const canSubmit = computed(() => !!inputText.value.trim() && !isSubmitting.value)

function resolveDefaultUsableModel() {
  if (authStore.canAccessAdmin) {
    return modelStore.defaultModel
  }

  if (!membershipStore.isMeResolved) {
    return null
  }

  return modelStore.defaultAllowedModel(membershipStore.isModelAllowed) ?? null
}

function getModelAvatar(model: Model) {
  return model.meta?.profile_image_url || model.info?.meta?.profile_image_url || brandingStore.defaultModelAvatarDisplayUrl
}

function syncSelectedModel() {
  const nextModel = selectedModel.value && (authStore.canAccessAdmin || membershipStore.isModelAllowed(selectedModel.value.id))
    ? selectedModel.value
    : resolveDefaultUsableModel()

  if (nextModel?.id !== selectedModel.value?.id) {
    selectedModel.value = nextModel
  }
}

async function ensureMembershipLoaded() {
  if (!authStore.isAuthenticated || authStore.canAccessAdmin || membershipStore.isMeResolved) {
    return
  }

  await membershipStore.loadMe().catch(() => undefined)
}

function resizeTextarea() {
  const element = textareaRef.value
  if (!element) {
    return
  }

  element.style.height = 'auto'
  const maxHeight = 24 * 8 + 16
  element.style.height = `${Math.min(element.scrollHeight, maxHeight)}px`
}

async function loadModels() {
  if (!authStore.isAuthenticated) {
    return
  }

  modelStore.isLoading = true
  errorMsg.value = ''

  try {
    await Promise.all([
      modelStore.loadModels(),
      ensureMembershipLoaded(),
    ])
    syncSelectedModel()
  } catch (error) {
    errorMsg.value = `模型接口暂不可用：${getErrorMessage(error)}`
  } finally {
    modelStore.isLoading = false
  }
}

async function ensureReadyToStartChat() {
  if (!authStore.isAuthenticated) {
    return
  }

  errorMsg.value = ''
  await Promise.all([
    modelStore.loadModels(),
    ensureMembershipLoaded(),
  ])
  syncSelectedModel()
}

async function handleStartChat() {
  const content = inputText.value.trim()
  if (!content || isSubmitting.value) {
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

  try {
    await ensureReadyToStartChat()
  } catch (error) {
    errorMsg.value = `模型接口暂不可用：${getErrorMessage(error)}`
    return
  }

  const finalContent = content

  if (!selectedModel.value) {
    errorMsg.value = t('home.noModelAvailable')
    return
  }

  isSubmitting.value = true

  const payload: SaveChatRequest = {
    chat: {
      title: finalContent.slice(0, 48),
      models: selectedModel.value ? [selectedModel.value.id] : [],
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
      models: selectedModel.value ? [selectedModel.value.id] : [],
      updated_at: created.updated_at,
      created_at: created.updated_at,
      archived: false,
      pinned: false,
      share_id: null,
      folder_id: null,
      tags: [],
    }

    chatStore.prependChatList([listItem])
    setPendingInitialMessage(created.id, finalContent)
    inputText.value = ''
    await router.push(`/c/${created.id}`)
  } catch (error) {
    toast.error(getErrorMessage(error))
  } finally {
    isSubmitting.value = false
  }
}

watch(
  () => [modelStore.activeModels.map((model) => model.id).join('|'), membershipStore.isMeResolved, membershipStore.allowedModelIds.map((id) => id.trim().toLowerCase()).join('|')],
  () => {
    syncSelectedModel()
  },
  { immediate: true }
)

watch(
  () => selectedModel.value?.id,
  (modelId) => {
    if (!modelId) {
      selectedModelIdx.value = 0
      return
    }

    const index = heroModels.value.findIndex((model) => model.id === modelId)
    selectedModelIdx.value = index >= 0 ? index : 0
  },
  { immediate: true }
)

watch(inputText, () => {
  nextTick(resizeTextarea)
})

watch(
  () => authStore.isAuthenticated,
  (isAuthenticated) => {
    if (isAuthenticated) {
      void loadModels()
    }
  }
)

function applySuggestion(prompt: string) {
  inputText.value = prompt
}

onMounted(() => {
  if (!modelStore.models.length) {
    void loadModels()
  }
})
</script>

<template>
  <div class="flex min-h-full w-full flex-col">
    <ChatNavbar v-model:model="selectedModel" />

    <div class="home-welcome m-auto w-full max-w-6xl px-4 py-16 text-center sm:px-8 lg:px-20">
      <div class="flex w-full flex-col items-center">
        <div class="flex w-fit flex-row justify-center gap-3 px-5">
          <div class="flex shrink-0 justify-center">
            <div class="mb-0.5 flex -space-x-4">
              <button
                v-for="(model, index) in heroModels"
                :key="model.id"
                type="button"
                class="transition duration-300 ease-[cubic-bezier(0.32,0.72,0,1)]"
                :class="selectedModelIdx === index ? 'scale-100 opacity-100' : 'scale-[0.98] opacity-80'"
                @click="selectedModelIdx = index"
              >
                <img
                  :src="getModelAvatar(model)"
                  :alt="model.name"
                  class="h-10 w-10 rounded-full border border-slate-200 object-cover dark:border-white/10"
                />
              </button>
            </div>
          </div>

          <div class="home-headline flex items-center text-2xl font-semibold tracking-[-0.025em] text-slate-800 dark:text-slate-100 sm:text-3xl">
            {{ activeHeroModel?.name || t('home.greeting', { name: authStore.user?.name || t('common.user') }) }}
          </div>
        </div>

        <div class="mt-1 mb-2 flex">
          <div v-if="heroDescription" class="max-w-xl px-2 text-sm font-normal leading-6 text-slate-500 line-clamp-2 dark:text-slate-400">
            {{ heroDescription }}
          </div>
        </div>

        <div class="w-full py-3 md:max-w-3xl">
          <div class="rounded-xl border border-slate-200/80 bg-white px-2 py-2 text-left shadow-[0_28px_90px_rgba(31,41,55,0.09)] dark:border-white/10 dark:bg-slate-950">
            <div class="px-2 pt-1">
              <textarea
                ref="textareaRef"
                v-model="inputText"
                rows="1"
                class="max-h-52 min-h-14 w-full resize-none border-0 bg-transparent px-3 py-2 text-[15px] leading-7 text-slate-800 outline-none placeholder:text-slate-400 dark:text-slate-100 dark:placeholder:text-slate-500"
                :placeholder="t('home.placeholder')"
                @keydown.enter.exact.prevent="handleStartChat"
              ></textarea>
            </div>

            <div v-if="errorMsg" class="mx-3 mt-2 rounded-lg border border-amber-200/70 bg-amber-50 px-4 py-3 text-sm text-amber-700 dark:border-amber-500/20 dark:bg-amber-950/50 dark:text-amber-300">
              {{ errorMsg }}
            </div>

            <div class="flex items-end justify-between gap-3 px-2 pb-1 pt-2">
              <div class="flex min-w-0 flex-1 items-center gap-2">
                <div class="min-w-0">
                  <ModelSelector v-model="selectedModel" compact />
                </div>
                <span class="hidden text-xs text-gray-400 md:inline">
                  <template v-if="modelStore.isLoading">{{ t('home.loadingModels') }}</template>
                  <template v-else-if="selectedModel">{{ selectedModel.id }}</template>
                  <template v-else>{{ t('home.noModelAvailable') }}</template>
                </span>
              </div>

              <div class="flex shrink-0 items-center gap-2">
                <span class="hidden text-xs text-gray-400 md:inline">{{ t('home.enterToSend') }}</span>
                <button
                  type="button"
                  class="inline-flex h-10 w-10 items-center justify-center rounded-lg transition-all duration-300 ease-[cubic-bezier(0.32,0.72,0,1)] disabled:cursor-not-allowed disabled:bg-slate-200 disabled:text-white dark:disabled:bg-slate-700"
                  :class="canSubmit
                    ? 'bg-slate-800 text-white shadow-[0_14px_34px_rgba(31,41,55,0.20)] hover:-translate-y-0.5 hover:bg-slate-700 dark:bg-white dark:text-slate-900 dark:hover:bg-slate-100'
                    : 'bg-slate-200 text-white dark:bg-slate-700'"
                  :disabled="!canSubmit"
                  @click="handleStartChat"
                >
                  <svg v-if="isSubmitting" viewBox="0 0 24 24" fill="currentColor" class="h-5 w-5 animate-pulse">
                    <path fill-rule="evenodd" clip-rule="evenodd" d="M2.25 12c0-5.385 4.365-9.75 9.75-9.75s9.75 4.365 9.75 9.75-4.365 9.75-9.75 9.75S2.25 17.385 2.25 12Zm6-2.438c0-.724.588-1.312 1.313-1.312h4.874c.725 0 1.313.588 1.313 1.313v4.874c0 .725-.588 1.313-1.313 1.313H9.564a1.312 1.312 0 0 1-1.313-1.313V9.564Z" />
                  </svg>
                  <svg v-else viewBox="0 0 16 16" fill="currentColor" class="h-5 w-5">
                    <path fill-rule="evenodd" clip-rule="evenodd" d="M8 14a.75.75 0 0 1-.75-.75V4.56L4.03 7.78a.75.75 0 0 1-1.06-1.06l4.5-4.5a.75.75 0 0 1 1.06 0l4.5 4.5a.75.75 0 0 1-1.06 1.06L8.75 4.56v8.69A.75.75 0 0 1 8 14Z" />
                  </svg>
                </button>
              </div>
            </div>
          </div>
        </div>

        <div class="mx-auto mt-3 w-full max-w-3xl">
          <div class="mb-3 flex items-center justify-center text-[11px] font-semibold uppercase tracking-[0.18em] text-slate-400 dark:text-slate-500">
            <span>{{ t('home.suggested') }}</span>
          </div>
          <div class="grid gap-2 sm:grid-cols-3">
            <button
              v-for="(prompt, index) in inspirationPrompts"
              :key="prompt"
              type="button"
              class="group min-h-[88px] rounded-lg border border-slate-200/80 bg-white px-3.5 py-3 text-left text-sm text-slate-700 shadow-[0_18px_60px_rgba(31,41,55,0.045)] transition-all duration-300 ease-[cubic-bezier(0.32,0.72,0,1)] hover:-translate-y-0.5 hover:border-slate-300 hover:shadow-[0_26px_80px_rgba(31,41,55,0.08)] dark:border-white/10 dark:bg-slate-950 dark:text-slate-200 dark:hover:border-white/20"
              @click="applySuggestion(prompt)"
            >
              <span class="mb-2 inline-flex rounded bg-slate-100 px-1.5 py-0.5 font-mono text-[10px] text-slate-500 dark:bg-white/10 dark:text-slate-400">0{{ index + 1 }}</span>
              <span class="line-clamp-2 font-medium leading-5 tracking-[-0.01em] text-slate-700 dark:text-slate-200">{{ prompt }}</span>
              <span class="mt-2 line-clamp-1 text-xs font-normal text-slate-400 dark:text-slate-500">{{ t('home.promptLabel') }}</span>
            </button>
          </div>
        </div>
      </div>
    </div>
  </div>
</template>

<style scoped>
.home-welcome {
  animation: homeFadeUp 620ms cubic-bezier(0.32, 0.72, 0, 1) both;
}

.home-headline {
  text-shadow: 0 18px 58px rgb(31 41 55 / 0.16);
}

@keyframes homeFadeUp {
  from {
    opacity: 0;
    transform: translateY(14px);
  }

  to {
    opacity: 1;
    transform: translateY(0);
  }
}

@media (prefers-reduced-motion: reduce) {
  .home-welcome {
    animation: none;
  }
}
</style>
