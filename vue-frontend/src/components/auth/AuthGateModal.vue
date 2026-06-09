<script setup lang="ts">
import type { ApiError, SessionUser, SignInResponse } from '@/types'
import { authApi } from '@/api/auth'
import { useAuthGateStore } from '@/stores/authGate'
import { useAuthStore } from '@/stores/auth'
import { useBrandingStore } from '@/stores/branding'
import { computed, nextTick, onBeforeUnmount, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { toast } from 'vue-sonner'

const authGate = useAuthGateStore()
const authStore = useAuthStore()
const brandingStore = useBrandingStore()
const { t } = useI18n()

const isRegisterMode = ref(false)
const isLoading = ref(false)
const errorMsg = ref('')
const email = ref('')
const password = ref('')
const name = ref('')
const confirmPassword = ref('')
const verificationCode = ref('')
const isSendingCode = ref(false)
const codeCooldown = ref(0)
const emailInputRef = ref<HTMLInputElement | null>(null)
let cooldownTimer: number | null = null

const title = computed(() => authGate.title || (isRegisterMode.value ? t('auth.registerTitle') : t('auth.modal.title')))
const subtitle = computed(() => {
  const value = authGate.description || (isRegisterMode.value ? t('auth.registerSubtitle') : t('auth.modal.description'))
  return value.replaceAll('QYU.AI', brandingStore.appName)
})
const primaryLabel = computed(() => {
  if (isLoading.value) {
    return isRegisterMode.value ? t('auth.registering') : t('auth.signingIn')
  }

  return isRegisterMode.value ? t('auth.register') : t('auth.modal.continue')
})

function getErrorMessage(error: unknown) {
  if (typeof error === 'object' && error !== null && 'detail' in error) {
    const detail = (error as ApiError).detail
    return Array.isArray(detail) ? detail.map((item) => item.msg).join(', ') : detail
  }

  if (error instanceof Error) {
    return error.message
  }

  return t('common.actionFailed')
}

function toFallbackSession(response: SignInResponse): SessionUser {
  const now = Date.now()

  return {
    id: response.id,
    name: response.name,
    email: response.email,
    role: (response.role as SessionUser['role']) || 'user',
    permissions: {},
    profile_image_url: response.profile_image_url,
    created_at: now,
    updated_at: now,
  }
}

function resetFormFeedback() {
  errorMsg.value = ''
}

function closeModal() {
  if (isLoading.value) {
    return
  }

  authGate.close()
}

function toggleMode() {
  isRegisterMode.value = !isRegisterMode.value
  resetFormFeedback()
  password.value = ''
  confirmPassword.value = ''
  verificationCode.value = ''
}

function startCodeCooldown(seconds = 60) {
  codeCooldown.value = seconds
  if (cooldownTimer !== null) {
    window.clearInterval(cooldownTimer)
  }
  cooldownTimer = window.setInterval(() => {
    codeCooldown.value = Math.max(0, codeCooldown.value - 1)
    if (codeCooldown.value === 0 && cooldownTimer !== null) {
      window.clearInterval(cooldownTimer)
      cooldownTimer = null
    }
  }, 1000)
}

async function handleSendVerificationCode() {
  resetFormFeedback()

  const targetEmail = email.value.trim()
  if (!targetEmail) {
    errorMsg.value = t('auth.errors.emailRequired')
    return
  }

  isSendingCode.value = true
  try {
    await authApi.sendEmailVerificationCode(targetEmail)
    toast.success('验证码已发送，请检查邮箱')
    startCodeCooldown()
  } catch (error) {
    errorMsg.value = getErrorMessage(error)
  } finally {
    isSendingCode.value = false
  }
}

async function finishSignIn(response: SignInResponse) {
  let session: SessionUser
  try {
    session = await authApi.getSession()
  } catch {
    session = toFallbackSession(response)
  }

  authStore.setAuth(response.token, session)
  authGate.complete()
}

async function handleSignIn() {
  resetFormFeedback()

  if (!email.value.trim()) {
    errorMsg.value = t('auth.errors.emailRequired')
    return
  }

  if (!password.value) {
    errorMsg.value = t('auth.errors.passwordRequired')
    return
  }

  isLoading.value = true

  try {
    const response = await authApi.signIn({
      email: email.value.trim(),
      password: password.value,
    })
    await finishSignIn(response)
  } catch (error) {
    errorMsg.value = getErrorMessage(error)
    password.value = ''
  } finally {
    isLoading.value = false
  }
}

async function handleSignUp() {
  resetFormFeedback()

  if (!name.value.trim()) {
    errorMsg.value = t('auth.errors.nameRequired')
    return
  }

  if (!email.value.trim()) {
    errorMsg.value = t('auth.errors.emailRequired')
    return
  }

  if (!password.value) {
    errorMsg.value = t('auth.errors.passwordRequired')
    return
  }

  if (password.value !== confirmPassword.value) {
    errorMsg.value = t('auth.errors.passwordMismatch')
    return
  }

  if (!verificationCode.value.trim()) {
    errorMsg.value = '请输入邮箱验证码'
    return
  }

  isLoading.value = true

  try {
    const response = await authApi.signUp({
      name: name.value.trim(),
      email: email.value.trim(),
      password: password.value,
      verification_code: verificationCode.value.trim(),
    })

    toast.success(t('auth.messages.registerSuccess'))
    await finishSignIn(response)
  } catch (error) {
    errorMsg.value = getErrorMessage(error)
  } finally {
    isLoading.value = false
  }
}

async function handleSubmit() {
  if (isRegisterMode.value) {
    await handleSignUp()
    return
  }

  await handleSignIn()
}

watch(
  () => authGate.isOpen,
  async (open) => {
    if (!open) {
      errorMsg.value = ''
      password.value = ''
      confirmPassword.value = ''
      verificationCode.value = ''
      return
    }

    await nextTick()
    emailInputRef.value?.focus()
  }
)

onBeforeUnmount(() => {
  if (cooldownTimer !== null) {
    window.clearInterval(cooldownTimer)
  }
})
</script>

<template>
  <Teleport to="body">
    <Transition
      enter-active-class="transition duration-200 ease-out"
      enter-from-class="opacity-0"
      enter-to-class="opacity-100"
      leave-active-class="transition duration-150 ease-in"
      leave-from-class="opacity-100"
      leave-to-class="opacity-0"
    >
      <div
        v-if="authGate.isOpen"
        class="fixed inset-0 z-[130] flex items-center justify-center bg-white/82 px-4 backdrop-blur-md dark:bg-gray-950/82"
      >
        <Transition
          enter-active-class="transition duration-200 ease-out"
          enter-from-class="translate-y-2 scale-[0.98] opacity-0"
          enter-to-class="translate-y-0 scale-100 opacity-100"
          leave-active-class="transition duration-150 ease-in"
          leave-from-class="translate-y-0 scale-100 opacity-100"
          leave-to-class="translate-y-2 scale-[0.98] opacity-0"
        >
          <section
            class="relative w-full max-w-[30rem] rounded-[2rem] border border-gray-200/80 bg-white px-7 py-8 text-center shadow-[0_28px_90px_rgba(15,23,42,0.18)] dark:border-gray-800 dark:bg-gray-950"
            role="dialog"
            aria-modal="true"
            :aria-label="title"
          >
            <button
              type="button"
              class="absolute right-4 top-4 rounded-full p-2 text-gray-500 transition hover:bg-gray-100 hover:text-gray-900 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-blue-500/25 dark:text-gray-400 dark:hover:bg-gray-900 dark:hover:text-gray-100"
              :aria-label="t('common.close')"
              @click="closeModal"
            >
              <svg viewBox="0 0 20 20" fill="none" class="h-5 w-5" stroke="currentColor" stroke-width="1.9">
                <path d="m5 5 10 10M15 5 5 15" stroke-linecap="round" />
              </svg>
            </button>

            <img
              :src="brandingStore.appLogoDisplayUrl"
              :alt="brandingStore.appName"
              class="mx-auto mb-6 h-14 w-14 rounded-2xl shadow-[0_14px_40px_rgba(37,99,235,0.25)]"
            />

            <h2 class="text-3xl font-semibold tracking-tight text-gray-950 dark:text-gray-50">
              {{ title }}
            </h2>
            <p class="mx-auto mt-3 max-w-sm text-sm leading-6 text-gray-600 dark:text-gray-400">
              {{ subtitle }}
            </p>

            <form class="mt-7 space-y-3 text-left" @submit.prevent="handleSubmit">
              <label v-if="isRegisterMode" class="block">
                <span class="sr-only">{{ t('auth.placeholders.name') }}</span>
                <input
                  v-model="name"
                  type="text"
                  autocomplete="name"
                  class="h-14 w-full rounded-full border border-gray-300 bg-white px-5 text-base text-gray-950 outline-none placeholder:text-gray-500 transition hover:border-gray-400 focus:border-gray-900 focus:ring-2 focus:ring-gray-900/10 dark:border-gray-700 dark:bg-gray-950 dark:text-gray-50 dark:placeholder:text-gray-400 dark:hover:border-gray-600 dark:focus:border-gray-200 dark:focus:ring-white/10"
                  :placeholder="t('auth.placeholders.name')"
                />
              </label>

              <label class="block">
                <span class="sr-only">{{ t('auth.placeholders.email') }}</span>
                <input
                  ref="emailInputRef"
                  v-model="email"
                  type="email"
                  autocomplete="email"
                  class="h-14 w-full rounded-full border border-gray-300 bg-white px-5 text-base text-gray-950 outline-none placeholder:text-gray-500 transition hover:border-gray-400 focus:border-gray-900 focus:ring-2 focus:ring-gray-900/10 dark:border-gray-700 dark:bg-gray-950 dark:text-gray-50 dark:placeholder:text-gray-400 dark:hover:border-gray-600 dark:focus:border-gray-200 dark:focus:ring-white/10"
                  :placeholder="t('auth.placeholders.email')"
                />
              </label>

              <div v-if="isRegisterMode" class="flex gap-2">
                <label class="min-w-0 flex-1">
                  <span class="sr-only">邮箱验证码</span>
                  <input
                    v-model="verificationCode"
                    type="text"
                    inputmode="numeric"
                    autocomplete="one-time-code"
                    maxlength="6"
                    class="h-14 w-full rounded-full border border-gray-300 bg-white px-5 text-base text-gray-950 outline-none placeholder:text-gray-500 transition hover:border-gray-400 focus:border-gray-900 focus:ring-2 focus:ring-gray-900/10 dark:border-gray-700 dark:bg-gray-950 dark:text-gray-50 dark:placeholder:text-gray-400 dark:hover:border-gray-600 dark:focus:border-gray-200 dark:focus:ring-white/10"
                    placeholder="邮箱验证码"
                  />
                </label>
                <button
                  type="button"
                  class="h-14 shrink-0 rounded-full border border-gray-300 bg-white px-4 text-sm font-semibold text-gray-900 transition hover:border-gray-900 disabled:cursor-not-allowed disabled:opacity-60 dark:border-gray-700 dark:bg-gray-950 dark:text-gray-100 dark:hover:border-gray-300"
                  :disabled="isSendingCode || codeCooldown > 0 || isLoading"
                  @click="handleSendVerificationCode"
                >
                  <span v-if="isSendingCode">发送中</span>
                  <span v-else-if="codeCooldown > 0">{{ codeCooldown }}s</span>
                  <span v-else>获取验证码</span>
                </button>
              </div>

              <label class="block">
                <span class="sr-only">{{ t('auth.placeholders.password') }}</span>
                <input
                  v-model="password"
                  type="password"
                  :autocomplete="isRegisterMode ? 'new-password' : 'current-password'"
                  class="h-14 w-full rounded-full border border-gray-300 bg-white px-5 text-base text-gray-950 outline-none placeholder:text-gray-500 transition hover:border-gray-400 focus:border-gray-900 focus:ring-2 focus:ring-gray-900/10 dark:border-gray-700 dark:bg-gray-950 dark:text-gray-50 dark:placeholder:text-gray-400 dark:hover:border-gray-600 dark:focus:border-gray-200 dark:focus:ring-white/10"
                  :placeholder="t('auth.placeholders.password')"
                />
              </label>

              <label v-if="isRegisterMode" class="block">
                <span class="sr-only">{{ t('auth.placeholders.confirmPassword') }}</span>
                <input
                  v-model="confirmPassword"
                  type="password"
                  autocomplete="new-password"
                  class="h-14 w-full rounded-full border border-gray-300 bg-white px-5 text-base text-gray-950 outline-none placeholder:text-gray-500 transition hover:border-gray-400 focus:border-gray-900 focus:ring-2 focus:ring-gray-900/10 dark:border-gray-700 dark:bg-gray-950 dark:text-gray-50 dark:placeholder:text-gray-400 dark:hover:border-gray-600 dark:focus:border-gray-200 dark:focus:ring-white/10"
                  :placeholder="t('auth.placeholders.confirmPassword')"
                />
              </label>

              <p v-if="errorMsg" class="rounded-2xl bg-red-50 px-4 py-3 text-sm text-red-600 dark:bg-red-950/40 dark:text-red-300">
                {{ errorMsg }}
              </p>

              <button
                type="submit"
                :disabled="isLoading"
                class="flex h-14 w-full items-center justify-center rounded-full bg-gray-950 px-5 text-base font-semibold text-white transition hover:bg-gray-800 disabled:cursor-not-allowed disabled:opacity-60 dark:bg-white dark:text-gray-950 dark:hover:bg-gray-100"
              >
                <span v-if="isLoading" class="mr-2 h-4 w-4 animate-spin rounded-full border-2 border-white/40 border-t-white dark:border-gray-950/30 dark:border-t-gray-950"></span>
                {{ primaryLabel }}
              </button>
            </form>

            <div class="mt-5 text-sm text-gray-600 dark:text-gray-400">
              <span>{{ isRegisterMode ? t('auth.haveAccount') : t('auth.noAccount') }}</span>
              <button
                type="button"
                class="ml-2 font-semibold text-gray-950 underline underline-offset-4 transition hover:text-blue-600 dark:text-gray-100 dark:hover:text-blue-300"
                @click="toggleMode"
              >
                {{ isRegisterMode ? t('auth.goSignIn') : t('auth.goRegister') }}
              </button>
            </div>

            <div class="mt-9 text-xs text-gray-400 dark:text-gray-500">
              {{ brandingStore.appName }}
            </div>
          </section>
        </Transition>
      </div>
    </Transition>
  </Teleport>
</template>
