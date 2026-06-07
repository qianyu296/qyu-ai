<script setup lang="ts">
import type { ApiError, ChatListItem, Model, SaveChatRequest } from '@/types'
import { authApi } from '@/api/auth'
import { getModelAvatarUrl } from '@/api/client'
import { chatApi, normalizeChatTitle } from '@/api/chats'
import ChatNavbar from '@/components/chat/ChatNavbar.vue'
import ModelSelector from '@/components/chat/ModelSelector.vue'
import { useAuthGateStore } from '@/stores/authGate'
import { useAuthStore } from '@/stores/auth'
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

    if (!modelStore.models.length) {
      await loadModels()
    }
  }

  if (!selectedModel.value) {
    syncSelectedModel()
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
    if (isAuthenticated && !modelStore.models.length) {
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

    <div class="m-auto w-full max-w-6xl px-4 py-24 text-center sm:px-8 lg:px-20">
      <div class="flex w-full flex-col items-center">
        <div class="flex w-fit flex-row justify-center gap-3 px-5">
          <div class="flex shrink-0 justify-center">
            <div class="mb-0.5 flex -space-x-4">
          <button
            v-for="(model, index) in heroModels"
            :key="model.id"
            type="button"
            class="transition"
            :class="selectedModelIdx === index ? 'scale-100 opacity-100' : 'scale-[0.98] opacity-80'"
            @click="selectedModelIdx = index"
          >
            <img
              :src="getModelAvatarUrl(model.id)"
              :alt="model.name"
                  class="h-10 w-10 rounded-full border border-gray-100 object-cover dark:border-gray-900"
            />
          </button>
        </div>
      </div>

          <div class="flex items-center text-3xl text-gray-800 dark:text-gray-100 sm:text-4xl">
            {{ activeHeroModel?.name || t('home.greeting', { name: authStore.user?.name || t('common.user') }) }}
          </div>
        </div>

        <div class="mt-1 mb-2 flex">
          <div v-if="heroDescription" class="max-w-xl px-2 text-sm font-normal text-gray-500 line-clamp-2 dark:text-gray-400">
            {{ heroDescription }}
          </div>
        </div>

        <div class="w-full py-3 md:max-w-3xl">
          <div class="rounded-[2rem] border border-gray-200 bg-white px-2 py-2 text-left shadow-[0_12px_40px_rgba(15,23,42,0.08)] dark:border-gray-800 dark:bg-gray-950">
            <div class="px-2 pt-1">
              <textarea
                ref="textareaRef"
                v-model="inputText"
                rows="1"
                class="max-h-52 min-h-14 w-full resize-none border-0 bg-transparent px-3 py-2 text-[15px] leading-7 outline-none placeholder:text-gray-500 dark:text-gray-100 dark:placeholder:text-gray-400"
                :placeholder="t('home.placeholder')"
                @keydown.enter.exact.prevent="handleStartChat"
              ></textarea>
            </div>

            <div v-if="errorMsg" class="mx-3 mt-2 rounded-2xl bg-amber-50 px-4 py-3 text-sm text-amber-700 dark:bg-amber-950/50 dark:text-amber-300">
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
                  class="inline-flex h-10 w-10 items-center justify-center rounded-full transition disabled:cursor-not-allowed disabled:bg-gray-200 disabled:text-white dark:disabled:bg-gray-700"
                  :class="canSubmit
                    ? 'bg-gray-900 text-white hover:bg-gray-800 dark:bg-white dark:text-gray-900 dark:hover:bg-gray-100'
                    : 'bg-gray-200 text-white dark:bg-gray-700'"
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

        <div v-if="suggestionPrompts.length" class="mx-auto mt-2 max-w-2xl">
          <div class="mx-5 mb-2 flex items-center gap-1 text-xs font-medium text-gray-600 dark:text-gray-400">
            <svg viewBox="0 0 24 24" fill="currentColor" class="h-4 w-4">
              <path d="M11.251 3.999a.75.75 0 0 1 1.498 0 6.75 6.75 0 0 0 5.126 6.553.75.75 0 0 1 0 1.446 6.75 6.75 0 0 0-5.126 6.553.75.75 0 0 1-1.498 0 6.75 6.75 0 0 0-5.126-6.553.75.75 0 0 1 0-1.446 6.75 6.75 0 0 0 5.126-6.553Z" />
            </svg>
            <span>{{ t('home.suggested') }}</span>
          </div>
          <div class="mx-5 grid gap-1">
            <button
              v-for="prompt in suggestionPrompts.slice(0, 4)"
              :key="prompt"
              type="button"
              class="flex flex-col rounded-xl bg-transparent px-3 py-2 text-left text-sm text-gray-700 transition hover:bg-black/5 dark:text-gray-200 dark:hover:bg-white/5"
              @click="applySuggestion(prompt)"
            >
              <span class="line-clamp-1 font-medium">{{ prompt }}</span>
              <span class="line-clamp-1 text-xs font-normal text-gray-500 dark:text-gray-400">{{ t('home.promptLabel') }}</span>
            </button>
          </div>
        </div>
    </div>
    </div>
  </div>
</template>
