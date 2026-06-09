<script setup lang="ts">
import type { ApiError, MembershipPlan, MembershipUsage } from '@/types'
import { membershipApi } from '@/api/membership'
import { useMembershipStore } from '@/stores/membership'
import { computed, onMounted, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { toast } from 'vue-sonner'

const membershipStore = useMembershipStore()
const { locale } = useI18n()
const loadError = ref('')
const activationCodeInput = ref('')
const isRedeemingCode = ref(false)

const me = computed(() => membershipStore.me)
const currentBenefits = computed(() => me.value?.benefits ?? null)
const imageUsage = computed(() => (
  me.value?.usage.find((item) => item.usageType === 'image_generation') ?? null
))

const planRank: Record<string, number> = {
  normal: 1,
  vip: 2,
  svip: 3,
}

const sortedPlans = computed(() => [...(me.value?.plans ?? [])].sort((left, right) => (
  (planRank[left.code] ?? 99) - (planRank[right.code] ?? 99)
)))

function getErrorMessage(error: unknown) {
  if (typeof error === 'object' && error !== null && 'detail' in error) {
    const detail = (error as ApiError).detail
    return Array.isArray(detail) ? detail.map((item) => item.msg).join('，') : detail
  }

  if (error instanceof Error) {
    return error.message
  }

  return '会员信息加载失败'
}

function formatDate(value?: number | null) {
  if (!value) {
    return '长期有效'
  }

  return new Intl.DateTimeFormat(locale.value === 'zh-CN' ? 'zh-CN' : 'en-US', {
    year: 'numeric',
    month: '2-digit',
    day: '2-digit',
  }).format(new Date(value))
}

function formatLimit(value: number | null | undefined, unit: string) {
  if (value == null) {
    return '未配置'
  }
  if (value < 0) {
    return '不限'
  }
  return `${value} ${unit}`
}

function usageText(usage: MembershipUsage | null) {
  if (!usage) {
    return '0 / 0'
  }
  if (usage.limitCount < 0) {
    return `${usage.usedCount} / 不限`
  }
  return `${usage.usedCount} / ${usage.limitCount}`
}

function modelScope(plan: MembershipPlan) {
  const ids = plan.benefits.allowedModelIds ?? []
  return ids.length ? ids.join('、') : '全部已启用模型'
}

async function redeemActivationCode() {
  if (isRedeemingCode.value) {
    return
  }
  const code = activationCodeInput.value.trim()
  if (!code) {
    toast.error('请输入激活码')
    return
  }
  isRedeemingCode.value = true
  try {
    await membershipApi.redeemActivationCode(code)
    activationCodeInput.value = ''
    await membershipStore.loadMe(true)
    toast.success('激活成功，会员权益已更新')
  } catch (error) {
    toast.error(getErrorMessage(error))
  } finally {
    isRedeemingCode.value = false
  }
}

onMounted(() => {
  void membershipStore.loadMe(true)
    .then(() => {
      loadError.value = ''
    })
    .catch((error) => {
      loadError.value = getErrorMessage(error)
    })
})
</script>

<template>
  <main class="h-full overflow-y-auto bg-gray-50 dark:bg-gray-950">
    <div class="mx-auto flex w-full max-w-6xl flex-col gap-5 px-4 py-5 lg:px-6">
      <section class="rounded-xl border border-gray-200 bg-white p-5 shadow-sm dark:border-gray-800 dark:bg-gray-900">
        <div class="flex flex-col gap-4 lg:flex-row lg:items-start lg:justify-between">
          <div>
            <div class="text-xs font-semibold uppercase tracking-[0.14em] text-gray-400 dark:text-gray-500">Membership Center</div>
            <h1 class="mt-2 text-2xl font-semibold text-gray-900 dark:text-gray-100">会员中心</h1>
            <p class="mt-2 max-w-2xl text-sm leading-6 text-gray-500 dark:text-gray-400">
              查看当前会员等级、可用能力和今日权益消耗。
            </p>
          </div>
          <div class="rounded-lg border border-gray-200 bg-gray-50 px-4 py-3 text-sm dark:border-gray-800 dark:bg-gray-950/60">
            <div class="text-xs uppercase tracking-[0.12em] text-gray-400">当前会员</div>
            <div class="mt-1 text-xl font-semibold text-gray-900 dark:text-gray-100">{{ me?.planName ?? '加载中' }}</div>
            <div class="mt-1 text-xs text-gray-500 dark:text-gray-400">
              {{ me?.expired ? '已过期' : `有效期至 ${formatDate(me?.expiresAt)}` }}
            </div>
          </div>
        </div>
      </section>

      <section class="rounded-xl border border-gray-200 bg-white p-5 shadow-sm dark:border-gray-800 dark:bg-gray-900">
        <div class="grid gap-4 lg:grid-cols-[minmax(0,1fr)_minmax(20rem,28rem)] lg:items-end">
          <div>
            <div class="text-xs font-semibold uppercase tracking-[0.14em] text-emerald-600 dark:text-emerald-300">Activation Code</div>
            <h2 class="mt-2 text-xl font-semibold text-gray-900 dark:text-gray-100">激活码充值</h2>
            <p class="mt-2 max-w-2xl text-sm leading-6 text-gray-500 dark:text-gray-400">
              输入管理员发放的会员激活码，系统会校验状态、有效期和使用情况，通过后立即更新当前会员权益。
            </p>
          </div>
          <form class="flex flex-col gap-3 sm:flex-row" @submit.prevent="redeemActivationCode">
            <label class="min-w-0 flex-1">
              <span class="sr-only">激活码</span>
              <input
                v-model="activationCodeInput"
                class="h-12 w-full rounded-xl border border-gray-300 bg-gray-50 px-4 font-mono text-sm uppercase tracking-[0.08em] text-gray-900 outline-none transition focus:border-emerald-500 focus:bg-white focus:ring-2 focus:ring-emerald-500/15 dark:border-gray-700 dark:bg-gray-950 dark:text-gray-100 dark:focus:bg-gray-950"
                placeholder="输入激活码"
                autocomplete="one-time-code"
              />
            </label>
            <button
              type="submit"
              class="h-12 rounded-xl bg-emerald-600 px-5 text-sm font-semibold text-white transition hover:bg-emerald-500 disabled:cursor-not-allowed disabled:opacity-60 dark:bg-emerald-500 dark:text-emerald-950 dark:hover:bg-emerald-400"
              :disabled="isRedeemingCode"
            >
              {{ isRedeemingCode ? '激活中...' : '激活' }}
            </button>
          </form>
        </div>
      </section>

      <div v-if="membershipStore.isLoadingMe && !me" class="rounded-xl border border-gray-200 bg-white px-4 py-8 text-center text-sm text-gray-500 dark:border-gray-800 dark:bg-gray-900 dark:text-gray-400">
        正在加载会员信息...
      </div>

      <div v-else-if="loadError" class="rounded-xl border border-red-200 bg-red-50 px-4 py-3 text-sm text-red-700 dark:border-red-900/50 dark:bg-red-950/30 dark:text-red-300">
        {{ loadError }}
      </div>

      <template v-else>
        <section class="grid gap-3 md:grid-cols-2 xl:grid-cols-4">
          <div class="rounded-xl border border-gray-200 bg-white p-4 shadow-sm dark:border-gray-800 dark:bg-gray-900">
            <div class="text-xs uppercase tracking-[0.12em] text-gray-400">对话模型</div>
            <div class="mt-3 text-lg font-semibold text-gray-900 dark:text-gray-100">
              {{ currentBenefits?.chatEnabled ? '可用' : '不可用' }}
            </div>
            <p class="mt-2 text-xs leading-5 text-gray-500 dark:text-gray-400">
              {{ currentBenefits?.allowedModelIds?.length ? '仅可使用后台指定模型' : '可使用全部已启用模型' }}
            </p>
          </div>

          <div class="rounded-xl border border-gray-200 bg-white p-4 shadow-sm dark:border-gray-800 dark:bg-gray-900">
            <div class="text-xs uppercase tracking-[0.12em] text-gray-400">图像生成</div>
            <div class="mt-3 text-lg font-semibold text-gray-900 dark:text-gray-100">
              {{ currentBenefits?.imageGenerationEnabled ? '已开放' : '未开放' }}
            </div>
            <p class="mt-2 text-xs leading-5 text-gray-500 dark:text-gray-400">
              今日用量 {{ usageText(imageUsage) }}
            </p>
          </div>

          <div class="rounded-xl border border-gray-200 bg-white p-4 shadow-sm dark:border-gray-800 dark:bg-gray-900">
            <div class="text-xs uppercase tracking-[0.12em] text-gray-400">知识库</div>
            <div class="mt-3 text-lg font-semibold text-gray-900 dark:text-gray-100">
              {{ currentBenefits?.knowledgeEnabled ? '可体验' : '未开放' }}
            </div>
            <p class="mt-2 text-xs leading-5 text-gray-500 dark:text-gray-400">
              文档额度 {{ formatLimit(currentBenefits?.knowledgeDocumentLimit, '个') }}
            </p>
          </div>

          <div class="rounded-xl border border-gray-200 bg-white p-4 shadow-sm dark:border-gray-800 dark:bg-gray-900">
            <div class="text-xs uppercase tracking-[0.12em] text-gray-400">会员状态</div>
            <div class="mt-3 text-lg font-semibold text-gray-900 dark:text-gray-100">
              {{ me?.status ?? 'normal' }}
            </div>
            <p class="mt-2 text-xs leading-5 text-gray-500 dark:text-gray-400">
              开始时间 {{ formatDate(me?.startsAt) }}
            </p>
          </div>
        </section>

        <section class="rounded-xl border border-gray-200 bg-white shadow-sm dark:border-gray-800 dark:bg-gray-900">
          <div class="border-b border-gray-200 px-4 py-4 dark:border-gray-800">
            <h2 class="text-base font-semibold text-gray-900 dark:text-gray-100">会员权益对比</h2>
            <p class="mt-1 text-sm text-gray-500 dark:text-gray-400">后台可实时调整以下能力，本页会展示当前生效配置。</p>
          </div>

          <div class="overflow-x-auto">
            <table class="min-w-full divide-y divide-gray-200 text-sm dark:divide-gray-800">
              <thead class="bg-gray-50 text-left text-xs font-semibold uppercase tracking-[0.12em] text-gray-500 dark:bg-gray-950/70 dark:text-gray-400">
                <tr>
                  <th class="px-4 py-3">等级</th>
                  <th class="px-4 py-3">对话</th>
                  <th class="px-4 py-3">图像</th>
                  <th class="px-4 py-3">知识库文档</th>
                  <th class="px-4 py-3">每日图像</th>
                  <th class="px-4 py-3">模型范围</th>
                </tr>
              </thead>
              <tbody class="divide-y divide-gray-200 dark:divide-gray-800">
                <tr
                  v-for="plan in sortedPlans"
                  :key="plan.code"
                  :class="plan.code === me?.planCode ? 'bg-blue-50/70 dark:bg-blue-950/20' : ''"
                >
                  <td class="px-4 py-3">
                    <div class="font-medium text-gray-900 dark:text-gray-100">{{ plan.name }}</div>
                    <div class="mt-1 font-mono text-xs text-gray-400">{{ plan.code }}</div>
                  </td>
                  <td class="px-4 py-3 text-gray-600 dark:text-gray-300">{{ plan.benefits.chatEnabled ? '可用' : '禁用' }}</td>
                  <td class="px-4 py-3 text-gray-600 dark:text-gray-300">{{ plan.benefits.imageGenerationEnabled ? '可用' : '禁用' }}</td>
                  <td class="px-4 py-3 text-gray-600 dark:text-gray-300">{{ formatLimit(plan.benefits.knowledgeDocumentLimit, '个') }}</td>
                  <td class="px-4 py-3 text-gray-600 dark:text-gray-300">{{ formatLimit(plan.benefits.dailyImageLimit, '次') }}</td>
                  <td class="max-w-md px-4 py-3 text-gray-600 dark:text-gray-300">
                    <span class="line-clamp-2">{{ modelScope(plan) }}</span>
                  </td>
                </tr>
              </tbody>
            </table>
          </div>
        </section>
      </template>
    </div>
  </main>
</template>
