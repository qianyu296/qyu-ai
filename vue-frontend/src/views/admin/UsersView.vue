<script setup lang="ts">
import { getUserAvatarUrl } from '@/api/client'
import { systemApi } from '@/api/system'
import { userApi } from '@/api/users'
import AppSelect from '@/components/common/AppSelect.vue'
import UserAvatar from '@/components/common/UserAvatar.vue'
import AdminTopNav from '@/components/layout/AdminTopNav.vue'
import { useDialog } from '@/composables/useDialog'
import { useRedirectNavigation } from '@/composables/useRedirectNavigation'
import { useAuthStore } from '@/stores/auth'
import { PERMISSIONS, type PermissionKey } from '@/utils/permissions'
import type {
  AdminUserCreatePayload,
  AdminUserDetail,
  AdminUserListItem,
  AdminUserUpdatePayload,
  ApiError,
  PaginatedResponse,
  UserGroup,
} from '@/types'
import { computed, onMounted, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { toast } from 'vue-sonner'

const PAGE_SIZE = 50

type AdminTab = 'overview' | 'groups'
type RoleFilter = 'all' | AdminUserListItem['role']
type StatusFilter = 'all' | AdminUserListItem['status']
type SortField = 'updated_at' | 'created_at' | 'name' | 'email'
type SortDirection = 'asc' | 'desc'
type PanelMode = 'detail' | 'create'

interface UserEditorForm {
  name: string
  email: string
  password: string
  role: AdminUserListItem['role']
  status: AdminUserListItem['status']
  permissions: Record<string, boolean>
}

const authStore = useAuthStore()
const { confirm } = useDialog()
const { route, router, replaceWithCurrentRedirect } = useRedirectNavigation('/')
const { t, locale } = useI18n()

const users = ref<AdminUserListItem[]>([])
const groups = ref<UserGroup[]>([])
const selectedUserId = ref('')
const selectedUserDetail = ref<AdminUserDetail | null>(null)
const isEditorOpen = ref(false)
const panelMode = ref<PanelMode>('detail')

const searchQuery = ref('')
const searchDraft = ref('')
const roleFilter = ref<RoleFilter>('all')
const statusFilter = ref<StatusFilter>('all')
const sortField = ref<SortField>('updated_at')
const sortDirection = ref<SortDirection>('desc')
const currentPage = ref(1)
const hasNextPage = ref(false)

const isLoadingList = ref(false)
const isLoadingDetail = ref(false)
const isSaving = ref(false)
const isRefreshing = ref(false)
const listError = ref('')
const detailError = ref('')
const deletingUserId = ref('')

const editorForm = ref<UserEditorForm>(createEmptyEditor())
const tabs: Array<{ id: AdminTab; label: string }> = [
  { id: 'overview', label: 'adminUsers.tabs.overview' },
  { id: 'groups', label: 'adminUsers.tabs.groups' },
]
const permissionOptions: Array<{
  key: PermissionKey
  label: string
  description: string
}> = [
  {
    key: PERMISSIONS.ADMIN_ACCESS,
    label: '管理后台访问',
    description: '允许访问管理设置、用户管理和需要 admin:access 的管理接口。',
  },
]

function createEmptyEditor(): UserEditorForm {
  return {
    name: '',
    email: '',
    password: '',
    role: 'user',
    status: 'active',
    permissions: {
      [PERMISSIONS.ADMIN_ACCESS]: false,
    },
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

  return t('common.actionFailed')
}

function normalizeResponse(
  response: PaginatedResponse<AdminUserListItem> | AdminUserListItem[],
) {
  if (Array.isArray(response)) {
    return response
  }

  return response.items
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
  }).format(value)
}

function fillEditor(detail: AdminUserDetail) {
  editorForm.value = {
    name: detail.name,
    email: detail.email,
    password: '',
    role: detail.role,
    status: detail.status,
    permissions: normalizeEditorPermissions(detail.permissions),
  }
}

function normalizeEditorPermissions(permissions?: Record<string, unknown> | null): Record<string, boolean> {
  const permissionList = permissions?.permissions

  return {
    [PERMISSIONS.ADMIN_ACCESS]: permissions?.[PERMISSIONS.ADMIN_ACCESS] === true
      || (Array.isArray(permissionList) && permissionList.some((item) => String(item).toLowerCase() === PERMISSIONS.ADMIN_ACCESS)),
  }
}

function buildPermissionsPayload() {
  return Object.fromEntries(
    permissionOptions.map((permission) => [permission.key, editorForm.value.permissions[permission.key]])
  )
}

function getAvatarSrc(userId: string) {
  return getUserAvatarUrl(userId)
}

function getRoleLabel(role: AdminUserListItem['role']) {
  if (role === 'admin') {
    return t('settings.roles.admin')
  }

  if (role === 'pending') {
    return t('settings.roles.pending')
  }

  return t('settings.roles.user')
}

function getStatusLabel(status: AdminUserListItem['status']) {
  return status === 'active'
    ? t('adminUsers.status.active')
    : t('adminUsers.status.disabled')
}

function getStatusClass(status: AdminUserListItem['status']) {
  return status === 'active'
    ? 'bg-emerald-50 text-emerald-700 ring-1 ring-emerald-100 dark:bg-emerald-950/40 dark:text-emerald-300 dark:ring-emerald-900/40'
    : 'bg-amber-50 text-amber-700 ring-1 ring-amber-100 dark:bg-amber-950/40 dark:text-amber-300 dark:ring-amber-900/40'
}

const selectedTab = computed<AdminTab>(() => {
  const value = String(route.params.tab ?? 'overview') as AdminTab
  return tabs.some((tab) => tab.id === value) ? value : 'overview'
})

const roleOptions = computed(() => [
  { label: t('adminUsers.filters.roleAll'), value: 'all' },
  { label: t('settings.roles.user'), value: 'user' },
  { label: t('settings.roles.admin'), value: 'admin' },
  { label: t('settings.roles.pending'), value: 'pending' },
])

const statusOptions = computed(() => [
  { label: t('adminUsers.filters.statusAll'), value: 'all' },
  { label: t('adminUsers.status.active'), value: 'active' },
  { label: t('adminUsers.status.disabled'), value: 'disabled' },
])

const sortFieldOptions = computed(() => [
  { label: t('adminUsers.sort.updatedAt'), value: 'updated_at' },
  { label: t('adminUsers.sort.createdAt'), value: 'created_at' },
  { label: t('adminUsers.sort.name'), value: 'name' },
  { label: t('adminUsers.sort.email'), value: 'email' },
])

const sortDirectionOptions = computed(() => [
  { label: t('adminUsers.sort.desc'), value: 'desc' },
  { label: t('adminUsers.sort.asc'), value: 'asc' },
])

const currentPageStats = computed(() => ({
  total: users.value.length,
  admins: users.value.filter((user) => user.role === 'admin').length,
  pending: users.value.filter((user) => user.role === 'pending').length,
  disabled: users.value.filter((user) => user.status === 'disabled').length,
}))

const isCreateMode = computed(() => panelMode.value === 'create')
const canResetFilters = computed(() => (
  !!searchQuery.value
  || roleFilter.value !== 'all'
  || statusFilter.value !== 'all'
  || sortField.value !== 'updated_at'
  || sortDirection.value !== 'desc'
))

async function loadUsers(preferredUserId = selectedUserId.value) {
  isLoadingList.value = true
  listError.value = ''

  try {
    const response = await userApi.list({
      page: currentPage.value,
      query: searchQuery.value.trim() || undefined,
      role: roleFilter.value === 'all' ? undefined : roleFilter.value,
      status: statusFilter.value === 'all' ? undefined : statusFilter.value,
      order_by: sortField.value,
      direction: sortDirection.value,
    })

    const items = normalizeResponse(response)
    users.value = items
    hasNextPage.value = items.length >= PAGE_SIZE

    if (preferredUserId && items.some((user) => user.id === preferredUserId)) {
      selectedUserId.value = preferredUserId
    } else if (!items.some((user) => user.id === selectedUserId.value)) {
      selectedUserId.value = ''
    }
  } catch (error) {
    listError.value = getErrorMessage(error)
    users.value = []
    hasNextPage.value = false
  } finally {
    isLoadingList.value = false
  }
}

async function loadUserDetail(userId: string) {
  if (!userId) {
    selectedUserDetail.value = null
    detailError.value = ''
    return
  }

  isLoadingDetail.value = true
  detailError.value = ''

  try {
    const detail = await userApi.getById(userId)
    selectedUserDetail.value = detail
    fillEditor(detail)
  } catch (error) {
    selectedUserDetail.value = null
    detailError.value = getErrorMessage(error)
  } finally {
    isLoadingDetail.value = false
  }
}

async function loadGroups() {
  try {
    groups.value = await systemApi.listGroups()
  } catch {
    groups.value = []
  }
}

function openCreatePanel() {
  isEditorOpen.value = true
  panelMode.value = 'create'
  selectedUserId.value = ''
  selectedUserDetail.value = null
  detailError.value = ''
  editorForm.value = createEmptyEditor()
}

async function openEditModal(userId: string) {
  if (!userId) {
    return
  }

  isEditorOpen.value = true
  panelMode.value = 'detail'
  selectedUserId.value = userId
  await loadUserDetail(userId)
}

function closeEditorModal() {
  isEditorOpen.value = false
  selectedUserDetail.value = null
  detailError.value = ''
}

async function refreshList() {
  isRefreshing.value = true
  await loadUsers(selectedUserId.value)
  isRefreshing.value = false
}

async function applyFilters() {
  currentPage.value = 1
  searchQuery.value = searchDraft.value.trim()
  await loadUsers()
}

async function resetFilters() {
  searchDraft.value = ''
  searchQuery.value = ''
  roleFilter.value = 'all'
  statusFilter.value = 'all'
  sortField.value = 'updated_at'
  sortDirection.value = 'desc'
  currentPage.value = 1
  await loadUsers()
}

async function changePage(nextPage: number) {
  if (nextPage < 1 || nextPage === currentPage.value) {
    return
  }

  if (nextPage > currentPage.value && !hasNextPage.value) {
    return
  }

  currentPage.value = nextPage
  await loadUsers()
}

async function handleToggleStatus(user: AdminUserListItem) {
  const nextStatus = user.status === 'active' ? 'disabled' : 'active'

  try {
    await userApi.updateById(user.id, { status: nextStatus })
    toast.success(t('adminUsers.messages.statusUpdated'))
    await loadUsers(user.id)
    if (isEditorOpen.value && selectedUserId.value === user.id && panelMode.value === 'detail') {
      await loadUserDetail(user.id)
    }
  } catch (error) {
    toast.error(getErrorMessage(error))
  }
}

async function handleDeleteUser(user: AdminUserListItem) {
  const confirmed = await confirm({
    title: t('adminUsers.delete.title'),
    description: t('adminUsers.delete.description', { name: user.name }),
    confirmLabel: t('common.delete'),
    cancelLabel: t('common.cancel'),
    tone: 'danger',
  })
  if (!confirmed) {
    return
  }

  deletingUserId.value = user.id
  try {
    await userApi.delete(user.id)
    toast.success(t('adminUsers.messages.deleted'))
    if (selectedUserId.value === user.id) {
      closeEditorModal()
      editorForm.value = createEmptyEditor()
      selectedUserId.value = ''
    }
    await loadUsers(selectedUserId.value)
  } catch (error) {
    toast.error(getErrorMessage(error))
  } finally {
    deletingUserId.value = ''
  }
}

async function handleSave() {
  if (!editorForm.value.name.trim() || !editorForm.value.email.trim()) {
    toast.error(t('adminUsers.messages.requiredFields'))
    return
  }

  isSaving.value = true

  try {
    if (isCreateMode.value) {
      if (!editorForm.value.password.trim()) {
        throw new Error(t('adminUsers.messages.passwordRequired'))
      }

      const payload: AdminUserCreatePayload = {
        name: editorForm.value.name.trim(),
        email: editorForm.value.email.trim(),
        password: editorForm.value.password,
        role: editorForm.value.role,
        status: editorForm.value.status,
        permissions: buildPermissionsPayload(),
      }

      const created = await userApi.createByAdmin(payload)
      toast.success(t('adminUsers.messages.created'))
      selectedUserId.value = created.id
      await loadUsers(created.id)
      closeEditorModal()
      editorForm.value = createEmptyEditor()
      return
    }

    if (!selectedUserId.value) {
      throw new Error(t('adminUsers.messages.userNotSelected'))
    }

    const payload: AdminUserUpdatePayload = {
      name: editorForm.value.name.trim(),
      email: editorForm.value.email.trim(),
      role: editorForm.value.role,
      status: editorForm.value.status,
      permissions: buildPermissionsPayload(),
    }

    if (editorForm.value.password.trim()) {
      payload.password = editorForm.value.password
    }

    await userApi.updateById(selectedUserId.value, payload)
    toast.success(t('adminUsers.messages.saved'))
    await loadUsers(selectedUserId.value)
    closeEditorModal()
  } catch (error) {
    toast.error(getErrorMessage(error))
  } finally {
    isSaving.value = false
  }
}

onMounted(() => {
  if (!authStore.canAccessAdmin) {
    void router.replace('/')
    return
  }

  searchDraft.value = searchQuery.value
  void Promise.all([loadUsers(), loadGroups()])
})

watch(
  () => route.params.tab,
  (tab) => {
    const normalized = String(tab ?? 'overview')
    if (!tabs.some((item) => item.id === normalized)) {
      void replaceWithCurrentRedirect('/admin/users/overview')
    }
  },
  { immediate: true },
)

watch(
  () => [roleFilter.value, statusFilter.value, sortField.value, sortDirection.value],
  () => {
    currentPage.value = 1
    void loadUsers()
  },
)
</script>

<template>
  <div class="flex h-full w-full flex-col bg-gray-50 dark:bg-gray-950">
    <AdminTopNav />

    <main class="mx-auto flex h-full w-full max-w-7xl flex-col gap-4 px-4 py-4 lg:px-6">
      <!-- Tab Selector -->
      <div class="flex gap-1 overflow-x-auto scrollbar-none rounded-lg bg-gray-100 p-1 dark:bg-gray-800">
        <button
          v-for="tab in tabs"
          :key="tab.id"
          type="button"
          class="min-w-fit rounded-md px-3 py-1.5 text-sm font-medium transition"
          :class="selectedTab === tab.id
            ? 'bg-white text-gray-900 shadow-sm dark:bg-gray-700 dark:text-gray-100'
            : 'text-gray-500 hover:text-gray-700 dark:text-gray-400 dark:hover:text-gray-200'"
          @click="replaceWithCurrentRedirect(`/admin/users/${tab.id}`)"
        >
          {{ t(tab.label) }}
        </button>
      </div>

      <div class="min-h-0 flex-1">
        <template v-if="selectedTab === 'overview'">
          <div class="flex flex-col gap-4">
            <!-- Header Section -->
            <section class="rounded-xl border border-gray-200 bg-white shadow-sm dark:border-gray-800 dark:bg-gray-900">
              <div class="flex flex-col gap-3 border-b border-gray-200 px-4 py-4 dark:border-gray-800 lg:flex-row lg:items-start lg:justify-between">
                <div>
                  <div class="text-xs font-semibold uppercase tracking-[0.14em] text-gray-400 dark:text-gray-500">
                    {{ t('adminUsers.eyebrow') }}
                  </div>
                  <h1 class="mt-2 text-2xl font-semibold text-gray-900 dark:text-gray-100">{{ t('adminUsers.title') }}</h1>
                  <p class="mt-2 max-w-2xl text-sm leading-6 text-gray-500 dark:text-gray-400">
                    {{ t('adminUsers.description') }}
                  </p>
                </div>

                <div class="flex flex-wrap items-center gap-3">
                  <button
                    type="button"
                    class="rounded-lg border border-gray-300 px-3.5 py-2 text-sm font-medium text-gray-700 transition hover:border-gray-400 hover:bg-gray-50 dark:border-gray-700 dark:text-gray-200 dark:hover:bg-gray-800"
                    :disabled="isRefreshing"
                    @click="refreshList"
                  >
                    {{ isRefreshing ? t('adminUsers.actions.refreshing') : t('adminUsers.actions.refresh') }}
                  </button>
                  <button
                    type="button"
                    class="rounded-lg bg-slate-900 px-4 py-2 text-sm font-medium text-white transition hover:bg-slate-800 dark:bg-white dark:text-slate-900 dark:hover:bg-gray-100"
                    @click="openCreatePanel"
                  >
                    {{ t('adminUsers.actions.create') }}
                  </button>
                </div>
              </div>

              <!-- Stats Grid -->
              <div class="grid gap-3 border-b border-gray-200 px-4 py-3 dark:border-gray-800 sm:grid-cols-2 xl:grid-cols-4">
                <div class="rounded-lg border border-gray-200 bg-gray-50 px-3.5 py-3 dark:border-gray-800 dark:bg-gray-950/60">
                  <div class="text-xs uppercase tracking-[0.12em] text-gray-400 dark:text-gray-500">{{ t('adminUsers.stats.visibleUsers') }}</div>
                  <div class="mt-2 text-2xl font-semibold text-gray-900 dark:text-gray-100">{{ currentPageStats.total }}</div>
                </div>
                <div class="rounded-lg border border-gray-200 bg-gray-50 px-3.5 py-3 dark:border-gray-800 dark:bg-gray-950/60">
                  <div class="text-xs uppercase tracking-[0.12em] text-gray-400 dark:text-gray-500">{{ t('adminUsers.stats.admins') }}</div>
                  <div class="mt-2 text-2xl font-semibold text-gray-900 dark:text-gray-100">{{ currentPageStats.admins }}</div>
                </div>
                <div class="rounded-lg border border-gray-200 bg-gray-50 px-3.5 py-3 dark:border-gray-800 dark:bg-gray-950/60">
                  <div class="text-xs uppercase tracking-[0.12em] text-gray-400 dark:text-gray-500">{{ t('adminUsers.stats.pending') }}</div>
                  <div class="mt-2 text-2xl font-semibold text-gray-900 dark:text-gray-100">{{ currentPageStats.pending }}</div>
                </div>
                <div class="rounded-lg border border-gray-200 bg-gray-50 px-3.5 py-3 dark:border-gray-800 dark:bg-gray-950/60">
                  <div class="text-xs uppercase tracking-[0.12em] text-gray-400 dark:text-gray-500">{{ t('adminUsers.stats.disabled') }}</div>
                  <div class="mt-2 text-2xl font-semibold text-gray-900 dark:text-gray-100">{{ currentPageStats.disabled }}</div>
                </div>
              </div>

              <!-- Filter Toolbar -->
              <div class="px-4 py-4">
                <form class="grid gap-4 xl:grid-cols-[minmax(0,1.5fr)_repeat(4,minmax(0,1fr))_auto]" @submit.prevent="applyFilters">
                  <label class="block">
                    <div class="mb-1.5 text-xs font-medium uppercase tracking-[0.12em] text-gray-400 dark:text-gray-500">
                      {{ t('adminUsers.filters.search') }}
                    </div>
                    <input
                      v-model="searchDraft"
                      type="search"
                      :placeholder="t('adminUsers.searchPlaceholder')"
                      class="h-10 w-full rounded-lg border border-gray-300 bg-white px-3.5 text-sm text-gray-900 outline-none transition focus:border-blue-500 focus:ring-2 focus:ring-blue-500/15 dark:border-gray-700 dark:bg-gray-950 dark:text-gray-100"
                    />
                  </label>

                  <label class="block">
                    <div class="mb-1.5 text-xs font-medium uppercase tracking-[0.12em] text-gray-400 dark:text-gray-500">
                      {{ t('adminUsers.filters.role') }}
                    </div>
                    <AppSelect v-model="roleFilter" :options="roleOptions" />
                  </label>

                  <label class="block">
                    <div class="mb-1.5 text-xs font-medium uppercase tracking-[0.12em] text-gray-400 dark:text-gray-500">
                      {{ t('adminUsers.filters.status') }}
                    </div>
                    <AppSelect v-model="statusFilter" :options="statusOptions" />
                  </label>

                  <label class="block">
                    <div class="mb-1.5 text-xs font-medium uppercase tracking-[0.12em] text-gray-400 dark:text-gray-500">
                      {{ t('adminUsers.filters.sortBy') }}
                    </div>
                    <AppSelect v-model="sortField" :options="sortFieldOptions" />
                  </label>

                  <label class="block">
                    <div class="mb-1.5 text-xs font-medium uppercase tracking-[0.12em] text-gray-400 dark:text-gray-500">
                      {{ t('adminUsers.filters.direction') }}
                    </div>
                    <AppSelect v-model="sortDirection" :options="sortDirectionOptions" />
                  </label>

                  <div class="flex items-end gap-2 xl:justify-end">
                    <button
                      type="submit"
                      class="h-10 rounded-lg bg-slate-900 px-4 text-sm font-medium text-white transition hover:bg-slate-800 dark:bg-white dark:text-slate-900 dark:hover:bg-gray-100"
                    >
                      {{ t('common.search') }}
                    </button>
                    <button
                      type="button"
                      class="h-10 rounded-lg border border-gray-300 px-4 text-sm font-medium text-gray-700 transition hover:border-gray-400 hover:bg-gray-50 disabled:opacity-60 dark:border-gray-700 dark:text-gray-200 dark:hover:bg-gray-800"
                      :disabled="!canResetFilters"
                      @click="resetFilters"
                    >
                      {{ t('adminUsers.actions.resetFilters') }}
                    </button>
                  </div>
                </form>
              </div>
            </section>

            <!-- User List Table -->
            <section class="rounded-xl border border-gray-200 bg-white shadow-sm dark:border-gray-800 dark:bg-gray-900">
              <div class="flex items-center justify-between border-b border-gray-200 px-4 py-3 dark:border-gray-800 text-sm text-gray-500 dark:text-gray-400">
                <span>{{ t('adminUsers.summary', { count: users.length, currentPage }) }}</span>
                <div class="flex items-center gap-2">
                  <button
                    type="button"
                    class="rounded-lg border border-gray-300 px-3 py-1.5 text-xs font-medium text-gray-700 transition hover:border-gray-400 hover:bg-gray-50 disabled:opacity-60 dark:border-gray-700 dark:text-gray-200 dark:hover:bg-gray-800"
                    :disabled="currentPage <= 1"
                    @click="changePage(currentPage - 1)"
                  >
                    {{ t('common.previousPage') }}
                  </button>
                  <span>{{ t('common.pageSummary', { currentPage, totalPages: hasNextPage ? '…' : currentPage }) }}</span>
                  <button
                    type="button"
                    class="rounded-lg border border-gray-300 px-3 py-1.5 text-xs font-medium text-gray-700 transition hover:border-gray-400 hover:bg-gray-50 disabled:opacity-60 dark:border-gray-700 dark:text-gray-200 dark:hover:bg-gray-800"
                    :disabled="!hasNextPage"
                    @click="changePage(currentPage + 1)"
                  >
                    {{ t('common.nextPage') }}
                  </button>
                </div>
              </div>

              <div v-if="isLoadingList" class="px-4 py-12 text-center text-sm text-gray-500 dark:text-gray-400">
                {{ t('adminUsers.loading') }}
              </div>

              <div v-else-if="listError" class="m-4 rounded-lg border border-red-200 bg-red-50 px-4 py-3 text-sm text-red-700 dark:border-red-900/50 dark:bg-red-950/30 dark:text-red-300">
                {{ listError }}
              </div>

              <div v-else-if="!users.length" class="px-4 py-12 text-center text-sm text-gray-500 dark:text-gray-400">
                {{ t('adminUsers.emptyUsers') }}
              </div>

              <div v-else class="overflow-x-auto">
                <table class="min-w-full divide-y divide-gray-200 text-sm dark:divide-gray-800 text-left">
                  <thead class="bg-gray-50 text-xs font-semibold uppercase tracking-[0.12em] text-gray-500 dark:bg-gray-950/70 dark:text-gray-400">
                    <tr>
                      <th class="px-4 py-3">{{ t('adminUsers.columns.user') }}</th>
                      <th class="px-4 py-3">{{ t('adminUsers.columns.role') }}</th>
                      <th class="px-4 py-3">{{ t('adminUsers.columns.status') }}</th>
                      <th class="px-4 py-3">{{ t('adminUsers.columns.lastActive') }}</th>
                      <th class="hidden px-4 py-3 2xl:table-cell">{{ t('adminUsers.columns.updatedAt') }}</th>
                      <th class="px-4 py-3 text-right">操作</th>
                    </tr>
                  </thead>
                  <tbody class="divide-y divide-gray-200 dark:divide-gray-800">
                    <tr
                      v-for="user in users"
                      :key="user.id"
                      class="hover:bg-gray-50 dark:hover:bg-gray-950/40"
                    >
                      <td class="px-4 py-4">
                        <div class="flex items-center gap-3">
                          <UserAvatar :src="getAvatarSrc(user.id)" :name="user.name" size="md" />
                          <div class="min-w-0">
                            <div class="truncate font-medium text-gray-900 dark:text-gray-100">{{ user.name }}</div>
                            <div class="truncate text-xs text-gray-500 dark:text-gray-400">{{ user.email }}</div>
                          </div>
                        </div>
                      </td>
                      <td class="px-4 py-4 text-gray-700 dark:text-gray-300">
                        {{ getRoleLabel(user.role) }}
                      </td>
                      <td class="px-4 py-4">
                        <span class="inline-flex rounded-full border px-2.5 py-1 text-xs font-medium" :class="getStatusClass(user.status)">
                          {{ getStatusLabel(user.status) }}
                        </span>
                      </td>
                      <td class="px-4 py-4 text-gray-500 dark:text-gray-400">
                        {{ formatDateTime(user.last_login_at) }}
                      </td>
                      <td class="hidden px-4 py-4 text-gray-500 dark:text-gray-400 2xl:table-cell">
                        {{ formatDateTime(user.updated_at) }}
                      </td>
                      <td class="px-4 py-4 text-right">
                        <div class="flex items-center justify-end gap-2">
                          <button
                            type="button"
                            class="rounded-lg border border-gray-300 px-3 py-1.5 text-xs font-medium text-gray-700 transition hover:border-gray-500 dark:border-gray-700 dark:text-gray-200"
                            @click="openEditModal(user.id)"
                          >
                            编辑
                          </button>
                          <button
                            type="button"
                            class="rounded-lg border border-gray-300 px-3 py-1.5 text-xs font-medium text-gray-700 transition hover:border-gray-500 dark:border-gray-700 dark:text-gray-200"
                            @click="handleToggleStatus(user)"
                          >
                            {{ user.status === 'active' ? t('adminUsers.disable') : t('adminUsers.enable') }}
                          </button>
                          <button
                            type="button"
                            class="rounded-lg border border-red-200 px-3 py-1.5 text-xs font-medium text-red-600 transition hover:border-red-50 dark:border-red-900/60 dark:text-red-400"
                            :disabled="deletingUserId === user.id"
                            @click="handleDeleteUser(user)"
                          >
                            删除
                          </button>
                        </div>
                      </td>
                    </tr>
                  </tbody>
                </table>
              </div>
            </section>
          </div>
        </template>

        <template v-else>
          <section class="rounded-xl border border-gray-200 bg-white shadow-sm dark:border-gray-800 dark:bg-gray-900">
            <div class="border-b border-gray-200 px-4 py-4 dark:border-gray-800">
              <h1 class="text-2xl font-semibold text-gray-900 dark:text-gray-100">{{ t('adminUsers.groupsTitle') }}</h1>
              <p class="mt-2 max-w-2xl text-sm leading-6 text-gray-500 dark:text-gray-400">
                {{ t('adminUsers.groupsDescription') }}
              </p>
            </div>

            <div v-if="!groups.length" class="px-4 py-12 text-center text-sm text-gray-500 dark:text-gray-400">
              {{ t('adminUsers.emptyGroups') }}
            </div>

            <div v-else class="grid gap-4 p-4 lg:grid-cols-2">
              <article
                v-for="group in groups"
                :key="group.id"
                class="rounded-xl border border-gray-200 bg-gray-50 p-4 dark:border-gray-800 dark:bg-gray-950/60"
              >
                <div class="flex items-start justify-between gap-3">
                  <div>
                    <div class="text-sm font-semibold text-gray-900 dark:text-gray-100">{{ group.name }}</div>
                    <div class="mt-1 font-mono text-[11px] text-gray-400 dark:text-gray-500 uppercase">{{ group.id }}</div>
                  </div>
                  <div class="rounded-md border border-gray-200 bg-white px-2.5 py-1 text-[11px] font-bold uppercase text-gray-500 dark:border-gray-700 dark:bg-gray-900 dark:text-gray-400">
                    {{ Object.keys(group.permissions ?? {}).length }} PERMS
                  </div>
                </div>
                <p class="mt-4 text-sm leading-6 text-gray-600 dark:text-gray-300">
                  {{ group.description || t('common.noDescription') }}
                </p>
              </article>
            </div>
          </section>
        </template>
      </div>
    </main>

    <!-- User Editor Modal -->
    <Teleport to="body">
      <div
        v-if="isEditorOpen"
        class="fixed inset-0 z-50 flex items-center justify-center bg-gray-950/40 px-4 py-6 backdrop-blur-sm"
        @click.self="closeEditorModal"
      >
        <div class="w-full max-w-2xl overflow-hidden rounded-xl border border-gray-200 bg-white shadow-2xl dark:border-gray-800 dark:bg-gray-900">
          <header class="flex items-center justify-between border-b border-gray-200 px-6 py-4 dark:border-gray-800">
            <div>
              <h2 class="text-lg font-semibold text-gray-900 dark:text-gray-100">
                {{ isCreateMode ? t('adminUsers.panel.createTitle') : t('adminUsers.panel.detailTitle') }}
              </h2>
              <p class="mt-0.5 text-sm text-gray-500 dark:text-gray-400">
                {{ isCreateMode ? t('adminUsers.panel.createDescription') : t('adminUsers.panel.detailDescription') }}
              </p>
            </div>
            <button
              type="button"
              class="rounded-md p-1 text-gray-400 transition hover:bg-gray-100 hover:text-gray-600 dark:hover:bg-gray-800 dark:hover:text-gray-300"
              @click="closeEditorModal"
            >
              <svg viewBox="0 0 20 20" fill="none" stroke="currentColor" stroke-width="2.5" class="h-5 w-5">
                <path d="M5 5l10 10M15 5 5 15" stroke-linecap="round" />
              </svg>
            </button>
          </header>

          <div class="overflow-y-auto px-6 py-5 max-h-[75vh]">
            <div v-if="isLoadingDetail && !isCreateMode" class="py-12 text-center text-sm text-gray-500 dark:text-gray-400">
              {{ t('adminUsers.messages.loadingDetail') }}
            </div>

            <div v-else-if="detailError && !isCreateMode" class="rounded-lg border border-red-200 bg-red-50 px-4 py-3 text-sm text-red-700 dark:border-red-900/50 dark:bg-red-950/30 dark:text-red-300">
              {{ detailError }}
            </div>

            <div v-else class="space-y-6">
              <div class="flex items-center justify-between gap-4 rounded-lg border border-gray-200 bg-gray-50 p-4 dark:border-gray-800 dark:bg-gray-950/60">
                <div class="flex min-w-0 items-center gap-4">
                  <UserAvatar
                    :src="isCreateMode ? null : getAvatarSrc(selectedUserDetail?.id ?? '')"
                    :name="editorForm.name || '?'"
                    size="lg"
                  />
                  <div class="min-w-0">
                    <div class="truncate text-base font-semibold text-gray-900 dark:text-gray-100">
                      {{ editorForm.name || '新用户' }}
                    </div>
                    <div class="truncate font-mono text-[11px] text-gray-400 dark:text-gray-500 uppercase">
                      {{ isCreateMode ? 'NEW_USER_DRAFT' : selectedUserDetail?.id }}
                    </div>
                  </div>
                </div>
                <span class="inline-flex rounded-full border px-2.5 py-1 text-xs font-medium" :class="getStatusClass(editorForm.status)">
                  {{ getStatusLabel(editorForm.status) }}
                </span>
              </div>

              <div class="grid gap-4 sm:grid-cols-2">
                <label class="block">
                  <span class="mb-1.5 block text-xs font-medium text-gray-500 dark:text-gray-400">{{ t('common.name') }}</span>
                  <input
                    v-model="editorForm.name"
                    type="text"
                    class="w-full rounded-lg border border-gray-300 bg-white px-3 py-2 text-sm text-gray-900 outline-none focus:border-blue-500 focus:ring-2 focus:ring-blue-500/15 dark:border-gray-700 dark:bg-gray-950 dark:text-gray-100"
                  />
                </label>

                <label class="block">
                  <span class="mb-1.5 block text-xs font-medium text-gray-500 dark:text-gray-400">{{ t('settings.account.email') }}</span>
                  <input
                    v-model="editorForm.email"
                    type="email"
                    class="w-full rounded-lg border border-gray-300 bg-white px-3 py-2 text-sm text-gray-900 outline-none focus:border-blue-500 focus:ring-2 focus:ring-blue-500/15 dark:border-gray-700 dark:bg-gray-950 dark:text-gray-100"
                  />
                </label>

                <label class="block">
                  <span class="mb-1.5 block text-xs font-medium text-gray-500 dark:text-gray-400">{{ t('adminUsers.fields.role') }}</span>
                  <AppSelect v-model="editorForm.role" :options="roleOptions.slice(1)" />
                </label>

                <label class="block">
                  <span class="mb-1.5 block text-xs font-medium text-gray-500 dark:text-gray-400">{{ t('adminUsers.fields.status') }}</span>
                  <AppSelect v-model="editorForm.status" :options="statusOptions.slice(1)" />
                </label>

                <label class="block sm:col-span-2">
                  <span class="mb-1.5 block text-xs font-medium text-gray-500 dark:text-gray-400">{{ t('adminUsers.fields.password') }}</span>
                  <input
                    v-model="editorForm.password"
                    type="password"
                    :placeholder="isCreateMode ? t('adminUsers.fields.passwordPlaceholderCreate') : t('adminUsers.fields.passwordPlaceholderEdit')"
                    class="w-full rounded-lg border border-gray-300 bg-white px-3 py-2 text-sm text-gray-900 outline-none focus:border-blue-500 focus:ring-2 focus:ring-blue-500/15 dark:border-gray-700 dark:bg-gray-950 dark:text-gray-100"
                  />
                </label>

                <section class="sm:col-span-2">
                  <h3 class="mb-3 text-xs font-semibold uppercase tracking-wide text-gray-400">权限配置</h3>
                  <div class="space-y-2">
                    <label
                      v-for="permission in permissionOptions"
                      :key="permission.key"
                      class="flex cursor-pointer items-start gap-3 rounded-lg border border-gray-200 p-3 transition hover:bg-gray-50 dark:border-gray-800 dark:hover:bg-gray-950/60"
                      :class="editorForm.role === 'admin' ? 'opacity-60 cursor-not-allowed' : ''"
                    >
                      <input
                        type="checkbox"
                        class="mt-1 h-4 w-4 accent-blue-600 rounded border-gray-300"
                        :checked="editorForm.role === 'admin' || editorForm.permissions[permission.key]"
                        :disabled="editorForm.role === 'admin'"
                        @change="editorForm.permissions[permission.key] = ($event.target as HTMLInputElement).checked"
                      />
                      <div class="min-w-0 flex-1">
                        <div class="text-sm font-semibold text-gray-900 dark:text-gray-100">{{ permission.label }}</div>
                        <div class="mt-0.5 text-xs text-gray-500 dark:text-gray-400">{{ permission.description }}</div>
                        <div class="mt-1 font-mono text-[10px] text-gray-400 uppercase tracking-tighter">{{ permission.key }}</div>
                      </div>
                    </label>
                  </div>
                </section>
              </div>
            </div>
          </div>

          <footer class="flex items-center justify-end gap-3 border-t border-gray-200 px-6 py-4 dark:border-gray-800">
            <button
              type="button"
              class="rounded-lg border border-gray-300 px-4 py-2 text-sm font-medium text-gray-700 transition hover:bg-gray-50 dark:border-gray-700 dark:text-gray-200"
              @click="closeEditorModal"
            >
              {{ t('common.cancel') }}
            </button>
            <button
              type="button"
              class="rounded-lg bg-slate-900 px-6 py-2 text-sm font-medium text-white transition hover:bg-slate-800 disabled:opacity-60 dark:bg-white dark:text-slate-900 dark:hover:bg-gray-100"
              :disabled="isSaving"
              @click="handleSave"
            >
              {{ isSaving ? t('common.saving') : (isCreateMode ? t('adminUsers.actions.createUser') : t('common.saveChanges')) }}
            </button>
          </footer>
        </div>
      </div>
    </Teleport>
  </div>
</template>
