<script setup lang="ts">
import type {
  ApiError,
  MembershipAuditLog,
  MembershipOrder,
  MembershipPlan,
  MembershipPlanUpdatePayload,
  MembershipUserItem,
} from '@/types'
import { membershipApi } from '@/api/membership'
import { modelApi } from '@/api/models'
import AdminTopNav from '@/components/layout/AdminTopNav.vue'
import AppSelect from '@/components/common/AppSelect.vue'
import { useModelStore } from '@/stores/model'
import { computed, onMounted, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { toast } from 'vue-sonner'

type AdminMembershipTab = 'plans' | 'users' | 'orders' | 'audit'

interface PlanEditor {
  code: string
  name: string
  status: string
  chatEnabled: boolean
  imageGenerationEnabled: boolean
  knowledgeEnabled: boolean
  knowledgeDocumentLimit: number
  dailyImageLimit: number
  allowedModelIdsText: string
  reason: string
}

interface UserEditor {
  userId: string
  planCode: string
  status: string
  startsAt: string
  expiresAt: string
  benefitOverridesText: string
  reason: string
}

const { locale } = useI18n()
const modelStore = useModelStore()

const activeTab = ref<AdminMembershipTab>('plans')
const plans = ref<MembershipPlan[]>([])
const users = ref<MembershipUserItem[]>([])
const orders = ref<MembershipOrder[]>([])
const auditLogs = ref<MembershipAuditLog[]>([])
const planEditors = ref<PlanEditor[]>([])
const selectedUser = ref<MembershipUserItem | null>(null)
const userEditor = ref<UserEditor>(createEmptyUserEditor())
const userSearch = ref('')
const loadError = ref('')
const isLoading = ref(true)
const isSavingPlans = ref(false)
const isSavingUser = ref(false)
const isSearchingUsers = ref(false)

const tabs: Array<{ id: AdminMembershipTab; label: string }> = [
  { id: 'plans', label: '等级权益' },
  { id: 'users', label: '用户会员' },
  { id: 'orders', label: '订单预留' },
  { id: 'audit', label: '审计日志' },
]

const planOptions = computed(() => plans.value.map((plan) => ({
  label: `${plan.name} (${plan.code})`,
  value: plan.code,
})))

const statusOptions = [
  { label: '启用', value: 'active' },
  { label: '停用', value: 'disabled' },
  { label: '过期', value: 'expired' },
]

const activeModelOptions = computed(() => modelStore.activeModels.map((model) => ({
  id: model.id,
  name: model.name,
})))

function createEmptyUserEditor(): UserEditor {
  return {
    userId: '',
    planCode: 'normal',
    status: 'active',
    startsAt: '',
    expiresAt: '',
    benefitOverridesText: '{}',
    reason: '',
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

function toPlanEditor(plan: MembershipPlan): PlanEditor {
  const benefits = plan.benefits ?? {
    chatEnabled: true,
    imageGenerationEnabled: false,
    knowledgeEnabled: false,
    knowledgeDocumentLimit: 0,
    dailyImageLimit: 0,
    allowedModelIds: [],
    extraBenefits: {},
  }

  return {
    code: plan.code,
    name: plan.name,
    status: plan.status,
    chatEnabled: benefits.chatEnabled,
    imageGenerationEnabled: benefits.imageGenerationEnabled,
    knowledgeEnabled: benefits.knowledgeEnabled,
    knowledgeDocumentLimit: benefits.knowledgeDocumentLimit,
    dailyImageLimit: benefits.dailyImageLimit,
    allowedModelIdsText: (benefits.allowedModelIds ?? []).join('\n'),
    reason: '',
  }
}

function parseModelIds(value: string) {
  return value
    .split(/[\n,，]/)
    .map((item) => item.trim())
    .filter(Boolean)
}

function toPlanPayload(editor: PlanEditor): MembershipPlanUpdatePayload {
  return {
    code: editor.code,
    name: editor.name.trim(),
    status: editor.status,
    chatEnabled: editor.chatEnabled,
    imageGenerationEnabled: editor.imageGenerationEnabled,
    knowledgeEnabled: editor.knowledgeEnabled,
    knowledgeDocumentLimit: Number(editor.knowledgeDocumentLimit),
    dailyImageLimit: Number(editor.dailyImageLimit),
    allowedModelIds: parseModelIds(editor.allowedModelIdsText),
    extraBenefits: {},
    reason: editor.reason.trim() || '后台调整会员等级权益',
  }
}

function toPlanFromEditor(editor: PlanEditor, fallback?: MembershipPlan): MembershipPlan {
  return {
    code: editor.code,
    name: editor.name.trim() || fallback?.name || editor.code,
    status: editor.status || fallback?.status || 'active',
    benefits: {
      chatEnabled: editor.chatEnabled,
      imageGenerationEnabled: editor.imageGenerationEnabled,
      knowledgeEnabled: editor.knowledgeEnabled,
      knowledgeDocumentLimit: Number(editor.knowledgeDocumentLimit),
      dailyImageLimit: Number(editor.dailyImageLimit),
      allowedModelIds: parseModelIds(editor.allowedModelIdsText),
      extraBenefits: fallback?.benefits?.extraBenefits ?? {},
    },
    createdAt: fallback?.createdAt ?? null,
    updatedAt: Date.now(),
  }
}

function formatDateTime(value?: number | null) {
  if (!value) {
    return '—'
  }

  return new Intl.DateTimeFormat(locale.value === 'zh-CN' ? 'zh-CN' : 'en-US', {
    year: 'numeric',
    month: '2-digit',
    day: '2-digit',
    hour: '2-digit',
    minute: '2-digit',
  }).format(new Date(value))
}

function toDateTimeInput(value?: number | null) {
  if (!value) {
    return ''
  }
  const date = new Date(value)
  const timezoneOffset = date.getTimezoneOffset() * 60000
  return new Date(date.getTime() - timezoneOffset).toISOString().slice(0, 16)
}

function fromDateTimeInput(value: string) {
  return value ? new Date(value).getTime() : null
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

function getUserDailyImageLimit(user: MembershipUserItem) {
  return user.effectiveBenefits?.dailyImageLimit ?? null
}

function formatJson(value: unknown) {
  if (!value || (typeof value === 'object' && Object.keys(value as Record<string, unknown>).length === 0)) {
    return '{}'
  }
  return JSON.stringify(value, null, 2)
}

function openUserEditor(user: MembershipUserItem) {
  selectedUser.value = user
  userEditor.value = {
    userId: user.userId,
    planCode: user.planCode,
    status: user.membershipStatus || 'active',
    startsAt: toDateTimeInput(user.startsAt),
    expiresAt: toDateTimeInput(user.expiresAt),
    benefitOverridesText: formatJson(user.benefitOverrides),
    reason: '',
  }
}

async function loadModels() {
  try {
    const response = await modelApi.getModels()
    modelStore.setModels(response.data ?? [])
  } catch {
    modelStore.setModels([])
  }
}

async function loadAll() {
  isLoading.value = true
  loadError.value = ''
  try {
    const [planList, userList, orderList, auditList] = await Promise.all([
      membershipApi.listPlans(),
      membershipApi.listUsers(),
      membershipApi.listOrders(),
      membershipApi.listAuditLogs(),
      loadModels(),
    ])
    plans.value = planList
    users.value = userList
    orders.value = orderList
    auditLogs.value = auditList
    planEditors.value = planList.map(toPlanEditor)
    if (userList.length && !selectedUser.value) {
      openUserEditor(userList[0])
    }
  } catch (error) {
    loadError.value = getErrorMessage(error)
  } finally {
    isLoading.value = false
  }
}

async function savePlans() {
  if (isSavingPlans.value) {
    return
  }

  isSavingPlans.value = true
  try {
    const previousPlans = [...plans.value]
    const submittedEditors = planEditors.value.map((editor) => ({ ...editor }))
    const submittedPlans = submittedEditors.map((editor) => (
      toPlanFromEditor(editor, previousPlans.find((plan) => plan.code === editor.code))
    ))
    plans.value = submittedPlans
    planEditors.value = submittedPlans.map(toPlanEditor)

    const updated = await membershipApi.updatePlans(submittedEditors.map(toPlanPayload))
    const merged = submittedPlans.map((submitted) => {
      const fresh = updated.find((plan) => plan.code === submitted.code)
      return fresh?.benefits ? fresh : submitted
    })
    plans.value = merged
    planEditors.value = merged.map(toPlanEditor)
    toast.success('会员权益配置已保存')
  } catch (error) {
    toast.error(getErrorMessage(error))
  } finally {
    isSavingPlans.value = false
  }
}

async function searchUsers() {
  isSearchingUsers.value = true
  try {
    users.value = await membershipApi.listUsers({
      query: userSearch.value.trim() || undefined,
    })
    if (users.value.length) {
      openUserEditor(users.value[0])
    } else {
      selectedUser.value = null
      userEditor.value = createEmptyUserEditor()
    }
  } catch (error) {
    toast.error(getErrorMessage(error))
  } finally {
    isSearchingUsers.value = false
  }
}

async function saveUserMembership() {
  if (isSavingUser.value) {
    return
  }

  const targetUserId = userEditor.value.userId || selectedUser.value?.userId || ''
  if (!targetUserId) {
    toast.error('请先选择需要调整会员的用户')
    return
  }

  let overrides: Record<string, unknown> = {}
  try {
    overrides = userEditor.value.benefitOverridesText.trim()
      ? JSON.parse(userEditor.value.benefitOverridesText)
      : {}
  } catch {
    toast.error('用户级权益覆盖必须是合法 JSON')
    return
  }

  isSavingUser.value = true
  try {
    const updated = await membershipApi.updateUser(targetUserId, {
      planCode: userEditor.value.planCode,
      status: userEditor.value.status,
      startsAt: fromDateTimeInput(userEditor.value.startsAt),
      expiresAt: fromDateTimeInput(userEditor.value.expiresAt),
      benefitOverrides: overrides,
      reason: userEditor.value.reason.trim() || '后台调整用户会员',
    })
    const index = users.value.findIndex((item) => item.userId === updated.userId)
    if (index >= 0) {
      users.value[index] = updated
    }
    openUserEditor(updated)
    auditLogs.value = await membershipApi.listAuditLogs()
    toast.success('用户会员已更新')
  } catch (error) {
    toast.error(getErrorMessage(error))
  } finally {
    isSavingUser.value = false
  }
}

onMounted(() => {
  void loadAll()
})
</script>

<template>
  <div class="flex h-full w-full flex-col bg-gray-50 dark:bg-gray-950">
    <AdminTopNav />

    <main class="mx-auto flex h-full w-full max-w-7xl flex-col gap-4 px-4 py-4 lg:px-6">
      <section class="rounded-xl border border-gray-200 bg-white shadow-sm dark:border-gray-800 dark:bg-gray-900">
        <div class="flex flex-col gap-3 border-b border-gray-200 px-4 py-4 dark:border-gray-800 lg:flex-row lg:items-start lg:justify-between">
          <div>
            <div class="text-xs font-semibold uppercase tracking-[0.14em] text-gray-400 dark:text-gray-500">Membership Admin</div>
            <h1 class="mt-2 text-2xl font-semibold text-gray-900 dark:text-gray-100">会员管理</h1>
            <p class="mt-2 max-w-2xl text-sm leading-6 text-gray-500 dark:text-gray-400">
              配置三档会员权益、调整用户会员期限，并查看订单预留和审计记录。
            </p>
          </div>
          <button
            type="button"
            class="rounded-lg border border-gray-300 px-3.5 py-2 text-sm font-medium text-gray-700 transition hover:border-gray-400 hover:bg-gray-50 disabled:cursor-not-allowed disabled:opacity-60 dark:border-gray-700 dark:text-gray-200 dark:hover:bg-gray-800"
            :disabled="isLoading"
            @click="loadAll"
          >
            {{ isLoading ? '刷新中...' : '刷新' }}
          </button>
        </div>

        <div class="flex gap-1 overflow-x-auto border-b border-gray-200 px-4 py-2 dark:border-gray-800">
          <button
            v-for="tab in tabs"
            :key="tab.id"
            type="button"
            class="rounded-lg px-3 py-2 text-sm font-medium transition"
            :class="activeTab === tab.id
              ? 'bg-gray-900 text-white dark:bg-white dark:text-gray-950'
              : 'text-gray-500 hover:bg-gray-100 hover:text-gray-900 dark:text-gray-400 dark:hover:bg-gray-800 dark:hover:text-gray-100'"
            @click="activeTab = tab.id"
          >
            {{ tab.label }}
          </button>
        </div>
      </section>

      <div v-if="loadError" class="rounded-xl border border-red-200 bg-red-50 px-4 py-3 text-sm text-red-700 dark:border-red-900/50 dark:bg-red-950/30 dark:text-red-300">
        {{ loadError }}
      </div>

      <div v-if="isLoading && !plans.length" class="rounded-xl border border-gray-200 bg-white px-4 py-8 text-center text-sm text-gray-500 dark:border-gray-800 dark:bg-gray-900 dark:text-gray-400">
        正在加载会员数据...
      </div>

      <section v-else-if="activeTab === 'plans'" class="rounded-xl border border-gray-200 bg-white shadow-sm dark:border-gray-800 dark:bg-gray-900">
        <div class="flex flex-col gap-3 border-b border-gray-200 px-4 py-4 dark:border-gray-800 lg:flex-row lg:items-center lg:justify-between">
          <div>
            <h2 class="text-base font-semibold text-gray-900 dark:text-gray-100">等级权益配置</h2>
            <p class="mt-1 text-sm text-gray-500 dark:text-gray-400">模型白名单为空表示开放全部已启用模型，文档上限 -1 表示不限。</p>
          </div>
          <button
            type="button"
            class="rounded-lg bg-slate-900 px-4 py-2 text-sm font-medium text-white transition hover:bg-slate-800 disabled:cursor-not-allowed disabled:opacity-60 dark:bg-white dark:text-slate-900 dark:hover:bg-gray-100"
            :disabled="isSavingPlans"
            @click="savePlans"
          >
            {{ isSavingPlans ? '保存中...' : '保存全部配置' }}
          </button>
        </div>

        <div class="grid gap-4 p-4 xl:grid-cols-3">
          <article
            v-for="editor in planEditors"
            :key="editor.code"
            class="rounded-xl border border-gray-200 bg-gray-50 p-4 dark:border-gray-800 dark:bg-gray-950/50"
          >
            <div class="flex items-start justify-between gap-3">
              <div>
                <div class="font-mono text-xs uppercase tracking-[0.12em] text-gray-400">{{ editor.code }}</div>
                <input
                  v-model="editor.name"
                  class="mt-2 w-full rounded-lg border border-gray-300 bg-white px-3 py-2 text-base font-semibold text-gray-900 outline-none focus:border-blue-500 focus:ring-2 focus:ring-blue-500/15 dark:border-gray-700 dark:bg-gray-900 dark:text-gray-100"
                />
              </div>
              <div class="w-28">
                <AppSelect v-model="editor.status" :options="statusOptions" size="sm" />
              </div>
            </div>

            <div class="mt-4 grid gap-3">
              <label class="flex items-center justify-between rounded-lg border border-gray-200 bg-white px-3 py-2 text-sm dark:border-gray-800 dark:bg-gray-900">
                <span class="text-gray-700 dark:text-gray-200">模型对话</span>
                <input v-model="editor.chatEnabled" type="checkbox" class="h-4 w-4 accent-blue-600" />
              </label>
              <label class="flex items-center justify-between rounded-lg border border-gray-200 bg-white px-3 py-2 text-sm dark:border-gray-800 dark:bg-gray-900">
                <span class="text-gray-700 dark:text-gray-200">图像生成</span>
                <input v-model="editor.imageGenerationEnabled" type="checkbox" class="h-4 w-4 accent-blue-600" />
              </label>
              <label class="flex items-center justify-between rounded-lg border border-gray-200 bg-white px-3 py-2 text-sm dark:border-gray-800 dark:bg-gray-900">
                <span class="text-gray-700 dark:text-gray-200">知识库</span>
                <input v-model="editor.knowledgeEnabled" type="checkbox" class="h-4 w-4 accent-blue-600" />
              </label>
            </div>

            <div class="mt-4 grid gap-3 sm:grid-cols-2">
              <label class="block">
                <span class="mb-1 block text-xs font-medium text-gray-500 dark:text-gray-400">知识库文档上限</span>
                <input
                  v-model.number="editor.knowledgeDocumentLimit"
                  type="number"
                  min="-1"
                  class="w-full rounded-lg border border-gray-300 bg-white px-3 py-2 text-sm text-gray-900 outline-none focus:border-blue-500 focus:ring-2 focus:ring-blue-500/15 dark:border-gray-700 dark:bg-gray-900 dark:text-gray-100"
                />
              </label>
              <label class="block">
                <span class="mb-1 block text-xs font-medium text-gray-500 dark:text-gray-400">每日图像次数</span>
                <input
                  v-model.number="editor.dailyImageLimit"
                  type="number"
                  min="-1"
                  class="w-full rounded-lg border border-gray-300 bg-white px-3 py-2 text-sm text-gray-900 outline-none focus:border-blue-500 focus:ring-2 focus:ring-blue-500/15 dark:border-gray-700 dark:bg-gray-900 dark:text-gray-100"
                />
              </label>
            </div>

            <label class="mt-4 block">
              <span class="mb-1 block text-xs font-medium text-gray-500 dark:text-gray-400">模型白名单</span>
              <textarea
                v-model="editor.allowedModelIdsText"
                rows="5"
                class="w-full resize-y rounded-lg border border-gray-300 bg-white px-3 py-2 font-mono text-xs text-gray-900 outline-none focus:border-blue-500 focus:ring-2 focus:ring-blue-500/15 dark:border-gray-700 dark:bg-gray-900 dark:text-gray-100"
                placeholder="每行一个模型 ID，留空表示全部模型"
              ></textarea>
            </label>

            <div v-if="activeModelOptions.length" class="mt-2 flex flex-wrap gap-1.5">
              <button
                v-for="model in activeModelOptions.slice(0, 8)"
                :key="`${editor.code}-${model.id}`"
                type="button"
                class="rounded-md border border-gray-200 bg-white px-2 py-1 text-[11px] text-gray-500 transition hover:border-blue-400 hover:text-blue-600 dark:border-gray-800 dark:bg-gray-900 dark:text-gray-400"
                @click="editor.allowedModelIdsText = `${editor.allowedModelIdsText ? `${editor.allowedModelIdsText}\n` : ''}${model.id}`"
              >
                {{ model.name }}
              </button>
            </div>

            <label class="mt-4 block">
              <span class="mb-1 block text-xs font-medium text-gray-500 dark:text-gray-400">变更原因</span>
              <input
                v-model="editor.reason"
                class="w-full rounded-lg border border-gray-300 bg-white px-3 py-2 text-sm text-gray-900 outline-none focus:border-blue-500 focus:ring-2 focus:ring-blue-500/15 dark:border-gray-700 dark:bg-gray-900 dark:text-gray-100"
                placeholder="写入审计日志"
              />
            </label>
          </article>
        </div>
      </section>

      <section v-else-if="activeTab === 'users'" class="grid min-h-0 gap-4 xl:grid-cols-[minmax(0,1fr)_25rem]">
        <div class="rounded-xl border border-gray-200 bg-white shadow-sm dark:border-gray-800 dark:bg-gray-900">
          <div class="border-b border-gray-200 px-4 py-4 dark:border-gray-800">
            <form class="flex flex-col gap-3 sm:flex-row" @submit.prevent="searchUsers">
              <input
                v-model="userSearch"
                type="search"
                class="min-w-0 flex-1 rounded-lg border border-gray-300 bg-white px-3.5 py-2.5 text-sm text-gray-900 outline-none focus:border-blue-500 focus:ring-2 focus:ring-blue-500/15 dark:border-gray-700 dark:bg-gray-950 dark:text-gray-100"
                placeholder="搜索用户名或邮箱"
              />
              <button
                type="submit"
                class="rounded-lg bg-slate-900 px-4 py-2.5 text-sm font-medium text-white transition hover:bg-slate-800 disabled:cursor-not-allowed disabled:opacity-60 dark:bg-white dark:text-slate-900 dark:hover:bg-gray-100"
                :disabled="isSearchingUsers"
              >
                {{ isSearchingUsers ? '搜索中...' : '搜索' }}
              </button>
            </form>
          </div>

          <div class="overflow-x-auto">
            <table class="min-w-full divide-y divide-gray-200 text-sm dark:divide-gray-800">
              <thead class="bg-gray-50 text-left text-xs font-semibold uppercase tracking-[0.12em] text-gray-500 dark:bg-gray-950/70 dark:text-gray-400">
                <tr>
                  <th class="px-4 py-3">用户</th>
                  <th class="px-4 py-3">会员</th>
                  <th class="px-4 py-3">期限</th>
                  <th class="px-4 py-3">今日图像</th>
                  <th class="px-4 py-3">操作</th>
                </tr>
              </thead>
              <tbody class="divide-y divide-gray-200 dark:divide-gray-800">
                <tr v-if="!users.length">
                  <td colspan="5" class="px-4 py-8 text-center text-gray-500 dark:text-gray-400">暂无用户会员数据</td>
                </tr>
                <tr
                  v-for="user in users"
                  :key="user.userId"
                  :class="selectedUser?.userId === user.userId ? 'bg-blue-50/70 dark:bg-blue-950/20' : 'hover:bg-gray-50 dark:hover:bg-gray-950/40'"
                >
                  <td class="px-4 py-3">
                    <div class="font-medium text-gray-900 dark:text-gray-100">{{ user.name || user.email }}</div>
                    <div class="mt-1 text-xs text-gray-500 dark:text-gray-400">{{ user.email }}</div>
                  </td>
                  <td class="px-4 py-3">
                    <div class="font-medium text-gray-900 dark:text-gray-100">{{ user.planName }}</div>
                    <div class="mt-1 text-xs" :class="user.expired ? 'text-red-500' : 'text-gray-500 dark:text-gray-400'">
                      {{ user.expired ? '已过期' : user.membershipStatus }}
                    </div>
                  </td>
                  <td class="px-4 py-3 text-gray-600 dark:text-gray-300">{{ formatDateTime(user.expiresAt) }}</td>
                  <td class="px-4 py-3 text-gray-600 dark:text-gray-300">
                    {{ user.imageUsedToday ?? 0 }} / {{ formatLimit(getUserDailyImageLimit(user), '次') }}
                  </td>
                  <td class="px-4 py-3">
                    <button
                      type="button"
                      class="rounded-lg border border-gray-300 px-3 py-1.5 text-xs font-medium text-gray-700 transition hover:border-blue-500 hover:text-blue-600 dark:border-gray-700 dark:text-gray-200"
                      @click="openUserEditor(user)"
                    >
                      调整
                    </button>
                  </td>
                </tr>
              </tbody>
            </table>
          </div>
        </div>

        <aside class="rounded-xl border border-gray-200 bg-white p-4 shadow-sm dark:border-gray-800 dark:bg-gray-900">
          <h2 class="text-base font-semibold text-gray-900 dark:text-gray-100">会员调整</h2>
          <p class="mt-1 text-sm text-gray-500 dark:text-gray-400">保存后会写入会员审计日志。</p>

          <div v-if="!selectedUser" class="mt-6 rounded-lg bg-gray-50 px-4 py-6 text-center text-sm text-gray-500 dark:bg-gray-950 dark:text-gray-400">
            请选择用户
          </div>

          <form v-else class="mt-4 space-y-4" @submit.prevent="saveUserMembership">
            <div class="rounded-lg border border-gray-200 bg-gray-50 px-3 py-2 dark:border-gray-800 dark:bg-gray-950/60">
              <div class="font-medium text-gray-900 dark:text-gray-100">{{ selectedUser.name || selectedUser.email }}</div>
              <div class="mt-1 text-xs text-gray-500 dark:text-gray-400">{{ selectedUser.email }}</div>
            </div>

            <label class="block">
              <span class="mb-1 block text-xs font-medium text-gray-500 dark:text-gray-400">会员等级</span>
              <AppSelect v-model="userEditor.planCode" :options="planOptions" />
            </label>

            <label class="block">
              <span class="mb-1 block text-xs font-medium text-gray-500 dark:text-gray-400">状态</span>
              <AppSelect v-model="userEditor.status" :options="statusOptions" />
            </label>

            <label class="block">
              <span class="mb-1 block text-xs font-medium text-gray-500 dark:text-gray-400">开始时间</span>
              <input
                v-model="userEditor.startsAt"
                type="datetime-local"
                class="w-full rounded-lg border border-gray-300 bg-white px-3 py-2 text-sm text-gray-900 outline-none focus:border-blue-500 focus:ring-2 focus:ring-blue-500/15 dark:border-gray-700 dark:bg-gray-950 dark:text-gray-100"
              />
            </label>

            <label class="block">
              <span class="mb-1 block text-xs font-medium text-gray-500 dark:text-gray-400">到期时间</span>
              <input
                v-model="userEditor.expiresAt"
                type="datetime-local"
                class="w-full rounded-lg border border-gray-300 bg-white px-3 py-2 text-sm text-gray-900 outline-none focus:border-blue-500 focus:ring-2 focus:ring-blue-500/15 dark:border-gray-700 dark:bg-gray-950 dark:text-gray-100"
              />
            </label>

            <label class="block">
              <span class="mb-1 block text-xs font-medium text-gray-500 dark:text-gray-400">用户级权益覆盖 JSON</span>
              <textarea
                v-model="userEditor.benefitOverridesText"
                rows="7"
                class="w-full resize-y rounded-lg border border-gray-300 bg-white px-3 py-2 font-mono text-xs text-gray-900 outline-none focus:border-blue-500 focus:ring-2 focus:ring-blue-500/15 dark:border-gray-700 dark:bg-gray-950 dark:text-gray-100"
              ></textarea>
            </label>

            <label class="block">
              <span class="mb-1 block text-xs font-medium text-gray-500 dark:text-gray-400">变更原因</span>
              <input
                v-model="userEditor.reason"
                class="w-full rounded-lg border border-gray-300 bg-white px-3 py-2 text-sm text-gray-900 outline-none focus:border-blue-500 focus:ring-2 focus:ring-blue-500/15 dark:border-gray-700 dark:bg-gray-950 dark:text-gray-100"
                placeholder="写入审计日志"
              />
            </label>

            <button
              type="button"
              class="w-full rounded-lg bg-slate-900 px-4 py-2.5 text-sm font-medium text-white transition hover:bg-slate-800 disabled:cursor-not-allowed disabled:opacity-60 dark:bg-white dark:text-slate-900 dark:hover:bg-gray-100"
              :disabled="isSavingUser"
              @click="saveUserMembership"
            >
              {{ isSavingUser ? '保存中...' : '保存用户会员' }}
            </button>
          </form>
        </aside>
      </section>

      <section v-else-if="activeTab === 'orders'" class="rounded-xl border border-gray-200 bg-white shadow-sm dark:border-gray-800 dark:bg-gray-900">
        <div class="border-b border-gray-200 px-4 py-4 dark:border-gray-800">
          <h2 class="text-base font-semibold text-gray-900 dark:text-gray-100">订单预留</h2>
          <p class="mt-1 text-sm text-gray-500 dark:text-gray-400">本期只保存订单结构，不接真实支付流程。</p>
        </div>
        <div class="overflow-x-auto">
          <table class="min-w-full divide-y divide-gray-200 text-sm dark:divide-gray-800">
            <thead class="bg-gray-50 text-left text-xs font-semibold uppercase tracking-[0.12em] text-gray-500 dark:bg-gray-950/70 dark:text-gray-400">
              <tr>
                <th class="px-4 py-3">订单</th>
                <th class="px-4 py-3">用户</th>
                <th class="px-4 py-3">等级</th>
                <th class="px-4 py-3">金额</th>
                <th class="px-4 py-3">状态</th>
                <th class="px-4 py-3">创建时间</th>
              </tr>
            </thead>
            <tbody class="divide-y divide-gray-200 dark:divide-gray-800">
              <tr v-if="!orders.length">
                <td colspan="6" class="px-4 py-8 text-center text-gray-500 dark:text-gray-400">暂无订单数据</td>
              </tr>
              <tr v-for="order in orders" :key="order.id">
                <td class="px-4 py-3 font-mono text-xs text-gray-500">{{ order.id }}</td>
                <td class="px-4 py-3 text-gray-700 dark:text-gray-200">{{ order.userId }}</td>
                <td class="px-4 py-3 text-gray-700 dark:text-gray-200">{{ order.planCode }}</td>
                <td class="px-4 py-3 text-gray-700 dark:text-gray-200">{{ order.amount }} {{ order.currency }}</td>
                <td class="px-4 py-3 text-gray-700 dark:text-gray-200">{{ order.status }}</td>
                <td class="px-4 py-3 text-gray-500">{{ formatDateTime(order.createdAt) }}</td>
              </tr>
            </tbody>
          </table>
        </div>
      </section>

      <section v-else class="rounded-xl border border-gray-200 bg-white shadow-sm dark:border-gray-800 dark:bg-gray-900">
        <div class="border-b border-gray-200 px-4 py-4 dark:border-gray-800">
          <h2 class="text-base font-semibold text-gray-900 dark:text-gray-100">审计日志</h2>
          <p class="mt-1 text-sm text-gray-500 dark:text-gray-400">记录会员配置与用户会员调整的操作者、动作、原因和来源信息。</p>
        </div>
        <div class="divide-y divide-gray-200 dark:divide-gray-800">
          <div v-if="!auditLogs.length" class="px-4 py-8 text-center text-sm text-gray-500 dark:text-gray-400">暂无审计日志</div>
          <article v-for="log in auditLogs" :key="log.id" class="px-4 py-4">
            <div class="flex flex-col gap-2 lg:flex-row lg:items-start lg:justify-between">
              <div>
                <div class="font-medium text-gray-900 dark:text-gray-100">{{ log.action }}</div>
                <div class="mt-1 text-xs text-gray-500 dark:text-gray-400">
                  {{ log.actorEmail || log.actorUserId }} 调整 {{ log.targetType }} / {{ log.targetId }}
                </div>
              </div>
              <div class="text-xs text-gray-500 dark:text-gray-400">{{ formatDateTime(log.createdAt) }}</div>
            </div>
            <div class="mt-2 text-sm text-gray-600 dark:text-gray-300">原因：{{ log.reason || '—' }}</div>
            <div class="mt-2 text-xs text-gray-400 dark:text-gray-500">{{ log.ipAddress || '—' }} · {{ log.userAgent || '—' }}</div>
          </article>
        </div>
      </section>
    </main>
  </div>
</template>
