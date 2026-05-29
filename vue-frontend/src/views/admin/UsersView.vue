<script setup lang="ts">
import { systemApi } from '@/api/system'
import AppSelect from '@/components/common/AppSelect.vue'
import AdminTopNav from '@/components/layout/AdminTopNav.vue'
import { useRedirectNavigation } from '@/composables/useRedirectNavigation'
import { userApi } from '@/api/users'
import type { ApiError, PaginatedResponse, User } from '@/types'
import { useAuthStore } from '@/stores/auth'
import { computed, onMounted, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { toast } from 'vue-sonner'

const authStore = useAuthStore()
const { route, router, pushWithCurrentRedirect, replaceWithCurrentRedirect } = useRedirectNavigation('/')
const { t } = useI18n()

const users = ref<User[]>([])
const groups = ref<Array<{ id: string; name: string; description?: string }>>([])
const roleDrafts = ref<Record<string, User['role']>>({})
const searchQuery = ref('')
const currentPage = ref(1)
const perPage = ref(20)
const total = ref(0)
const isLoading = ref(false)
const loadError = ref('')
const updatingIds = ref<Set<string>>(new Set())

const tabs = [
  { id: 'overview', label: 'adminUsers.tabs.overview' },
  { id: 'groups', label: 'adminUsers.tabs.groups' },
]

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

function normalizeResponse(response: PaginatedResponse<User> | User[]) {
  if (Array.isArray(response)) {
    return {
      items: response,
      total: response.length,
      page: 1,
      per_page: response.length || perPage.value,
    } satisfies PaginatedResponse<User>
  }

  return response
}

const totalPages = computed(() => Math.max(1, Math.ceil(total.value / Math.max(perPage.value, 1))))
const selectedTab = computed(() => {
  const value = String(route.params.tab ?? 'overview')
  return tabs.some((tab) => tab.id === value) ? value : 'overview'
})

const roleOptions = [
  { label: 'user', value: 'user' },
  { label: 'admin', value: 'admin' },
  { label: 'pending', value: 'pending' },
]

async function loadUsers() {
  isLoading.value = true
  loadError.value = ''

  try {
    const response = await userApi.list({
      page: currentPage.value,
      query: searchQuery.value.trim() || undefined,
    })

    const normalized = normalizeResponse(response as PaginatedResponse<User> | User[])
    users.value = normalized.items
    total.value = normalized.total
    perPage.value = normalized.per_page || perPage.value

    roleDrafts.value = Object.fromEntries(
      normalized.items.map((user) => [user.id, user.role])
    )
  } catch (error) {
    loadError.value = getErrorMessage(error)
    users.value = []
    total.value = 0
  } finally {
    isLoading.value = false
  }
}

async function loadGroups() {
  try {
    groups.value = await systemApi.listGroups()
  } catch {
    groups.value = []
  }
}

async function handleSearch() {
  currentPage.value = 1
  await loadUsers()
}

async function updateRole(user: User) {
  const nextRole = roleDrafts.value[user.id]
  if (!nextRole || nextRole === user.role) {
    return
  }

  updatingIds.value.add(user.id)

  try {
    await userApi.updateRole({ id: user.id, role: nextRole })
    user.role = nextRole
    toast.success(t('adminUsers.messages.roleUpdated'))
  } catch (error) {
    roleDrafts.value[user.id] = user.role
    toast.error(getErrorMessage(error))
  } finally {
    updatingIds.value.delete(user.id)
  }
}

async function toggleStatus(user: User) {
  const nextStatus = user.status === 'active' ? 'disabled' : 'active'
  updatingIds.value.add(user.id)

  try {
    await userApi.updateById(user.id, { status: nextStatus })
    user.status = nextStatus
    toast.success(t('adminUsers.messages.statusUpdated'))
  } catch (error) {
    toast.error(getErrorMessage(error))
  } finally {
    updatingIds.value.delete(user.id)
  }
}

async function goToPage(nextPage: number) {
  if (nextPage < 1 || nextPage > totalPages.value || nextPage === currentPage.value) {
    return
  }

  currentPage.value = nextPage
  await loadUsers()
}

onMounted(() => {
  if (!authStore.isAdmin) {
    void router.replace('/')
    return
  }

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
  { immediate: true }
)
</script>

<template>
  <div class="flex h-full w-full flex-col">
    <AdminTopNav />

    <div class="mx-auto flex h-full w-full max-w-7xl flex-col px-4 py-4 lg:px-6">
      <div class="flex flex-1 flex-col gap-4 lg:flex-row">
        <aside
          class="mx-[16px] flex max-w-full flex-row gap-2.5 overflow-x-auto text-left text-sm font-medium scrollbar-none dark:text-gray-200 lg:mx-0 lg:w-50 lg:flex-none lg:flex-col lg:gap-1 lg:px-[16px]"
        >
          <button
            v-for="tab in tabs"
            :key="tab.id"
            type="button"
            class="min-w-fit rounded-lg px-0.5 py-1 text-left transition select-none"
            :class="selectedTab === tab.id
              ? 'text-gray-900 dark:text-gray-100'
              : 'text-gray-300 hover:text-gray-700 dark:text-gray-600 dark:hover:text-white'"
            @click="pushWithCurrentRedirect(`/admin/users/${tab.id}`)"
          >
            {{ t(tab.label) }}
          </button>
        </aside>

        <div class="mt-1 flex-1 overflow-y-auto px-[16px] lg:mt-0 lg:pl-0 lg:pr-[16px]">
          <template v-if="selectedTab === 'overview'">
            <div class="mb-5 flex flex-col gap-3 md:flex-row md:items-end md:justify-between">
              <div>
                <h1 class="text-2xl font-semibold text-gray-900 dark:text-gray-100">{{ t('adminUsers.title') }}</h1>
                <p class="mt-2 text-sm text-gray-500 dark:text-gray-400">
                  {{ t('adminUsers.description') }}
                </p>
              </div>

              <form class="flex gap-3" @submit.prevent="handleSearch">
                <input
                  v-model="searchQuery"
                  type="search"
                  :placeholder="t('adminUsers.searchPlaceholder')"
                  class="w-72 rounded-2xl border border-gray-300 bg-white px-4 py-3 text-sm outline-none focus:border-blue-500 dark:border-gray-700 dark:bg-gray-900 dark:text-gray-100"
                />
                <button
                  type="submit"
                  class="rounded-2xl bg-blue-600 px-5 py-3 text-sm font-medium text-white hover:bg-blue-500"
                >
                  {{ t('common.search') }}
                </button>
              </form>
            </div>

            <div v-if="isLoading" class="rounded-3xl border border-gray-200 bg-white p-8 text-center text-sm text-gray-500 dark:border-gray-800 dark:bg-gray-950 dark:text-gray-400">
              {{ t('adminUsers.loading') }}
            </div>

            <div v-else-if="loadError" class="rounded-3xl bg-red-50 px-5 py-4 text-sm text-red-600 dark:bg-red-950/40 dark:text-red-300">
              {{ loadError }}
            </div>

            <div v-else-if="!users.length" class="rounded-3xl border border-gray-200 bg-white p-8 text-center text-sm text-gray-500 dark:border-gray-800 dark:bg-gray-950 dark:text-gray-400">
              {{ t('adminUsers.emptyUsers') }}
            </div>

            <section v-else class="overflow-hidden rounded-3xl border border-gray-200 bg-white shadow-sm dark:border-gray-800 dark:bg-gray-950">
              <div class="border-b border-gray-200 px-6 py-4 text-sm text-gray-500 dark:border-gray-800 dark:text-gray-400">
                {{ t('adminUsers.summary', { total, currentPage, totalPages }) }}
              </div>

              <div class="overflow-x-auto">
                <table class="min-w-full divide-y divide-gray-200 dark:divide-gray-800">
                  <thead class="bg-gray-50 dark:bg-gray-900/60">
                    <tr class="text-left text-xs font-semibold uppercase tracking-[0.12em] text-gray-500 dark:text-gray-400">
                      <th class="px-6 py-4">{{ t('adminUsers.columns.user') }}</th>
                      <th class="px-6 py-4">{{ t('adminUsers.columns.role') }}</th>
                      <th class="px-6 py-4">{{ t('adminUsers.columns.status') }}</th>
                      <th class="px-6 py-4">{{ t('adminUsers.columns.lastActive') }}</th>
                      <th class="px-6 py-4">{{ t('adminUsers.columns.actions') }}</th>
                    </tr>
                  </thead>
                  <tbody class="divide-y divide-gray-200 dark:divide-gray-800">
                    <tr v-for="user in users" :key="user.id">
                      <td class="px-6 py-4">
                        <div class="font-medium text-gray-900 dark:text-gray-100">{{ user.name }}</div>
                        <div class="mt-1 text-sm text-gray-500 dark:text-gray-400">{{ user.email }}</div>
                      </td>
                      <td class="px-6 py-4">
                        <div class="w-36">
                          <AppSelect v-model="roleDrafts[user.id]" :options="roleOptions" />
                        </div>
                      </td>
                      <td class="px-6 py-4">
                        <span
                          class="rounded-full px-3 py-1 text-xs font-medium"
                          :class="user.status === 'active'
                            ? 'bg-emerald-50 text-emerald-700 dark:bg-emerald-950/40 dark:text-emerald-300'
                            : 'bg-amber-50 text-amber-700 dark:bg-amber-950/40 dark:text-amber-300'"
                        >
                          {{ user.status }}
                        </span>
                      </td>
                      <td class="px-6 py-4 text-sm text-gray-500 dark:text-gray-400">
                        {{ user.last_active_at ? new Date(user.last_active_at).toLocaleString() : '-' }}
                      </td>
                      <td class="px-6 py-4">
                        <div class="flex flex-wrap gap-2">
                          <button
                            type="button"
                            class="rounded-xl border border-gray-300 px-3 py-2 text-sm text-gray-700 hover:border-blue-500 hover:text-blue-600 disabled:cursor-not-allowed disabled:opacity-60 dark:border-gray-700 dark:text-gray-200 dark:hover:border-blue-400 dark:hover:text-blue-300"
                            :disabled="updatingIds.has(user.id)"
                            @click="updateRole(user)"
                          >
                            {{ t('adminUsers.saveRole') }}
                          </button>
                          <button
                            type="button"
                            class="rounded-xl border border-gray-300 px-3 py-2 text-sm text-gray-700 hover:border-amber-500 hover:text-amber-600 disabled:cursor-not-allowed disabled:opacity-60 dark:border-gray-700 dark:text-gray-200 dark:hover:border-amber-400 dark:hover:text-amber-300"
                            :disabled="updatingIds.has(user.id)"
                            @click="toggleStatus(user)"
                          >
                            {{ user.status === 'active' ? t('adminUsers.disable') : t('adminUsers.enable') }}
                          </button>
                        </div>
                      </td>
                    </tr>
                  </tbody>
                </table>
              </div>

              <div class="flex items-center justify-between border-t border-gray-200 px-6 py-4 dark:border-gray-800">
                <button
                  type="button"
                  class="rounded-xl border border-gray-300 px-4 py-2 text-sm text-gray-700 hover:border-blue-500 hover:text-blue-600 disabled:cursor-not-allowed disabled:opacity-60 dark:border-gray-700 dark:text-gray-200 dark:hover:border-blue-400 dark:hover:text-blue-300"
                  :disabled="currentPage <= 1"
                  @click="goToPage(currentPage - 1)"
                >
                  {{ t('common.previousPage') }}
                </button>

                <span class="text-sm text-gray-500 dark:text-gray-400">
                  {{ t('common.pageSummary', { currentPage, totalPages }) }}
                </span>

                <button
                  type="button"
                  class="rounded-xl border border-gray-300 px-4 py-2 text-sm text-gray-700 hover:border-blue-500 hover:text-blue-600 disabled:cursor-not-allowed disabled:opacity-60 dark:border-gray-700 dark:text-gray-200 dark:hover:border-blue-400 dark:hover:text-blue-300"
                  :disabled="currentPage >= totalPages"
                  @click="goToPage(currentPage + 1)"
                >
                  {{ t('common.nextPage') }}
                </button>
              </div>
            </section>
          </template>

          <template v-else>
            <div class="mb-5">
              <h1 class="text-2xl font-semibold text-gray-900 dark:text-gray-100">{{ t('adminUsers.groupsTitle') }}</h1>
              <p class="mt-2 text-sm text-gray-500 dark:text-gray-400">
                {{ t('adminUsers.groupsDescription') }}
              </p>
            </div>

            <div v-if="!groups.length" class="rounded-3xl border border-gray-200 bg-white p-8 text-center text-sm text-gray-500 dark:border-gray-800 dark:bg-gray-950 dark:text-gray-400">
              {{ t('adminUsers.emptyGroups') }}
            </div>

            <div v-else class="grid gap-3 lg:grid-cols-2">
              <article
                v-for="group in groups"
                :key="group.id"
                class="rounded-3xl border border-gray-200 bg-white p-5 dark:border-gray-800 dark:bg-gray-950"
              >
                <div class="text-base font-medium text-gray-900 dark:text-gray-100">{{ group.name }}</div>
                <div class="mt-1 text-xs text-gray-500 dark:text-gray-400">{{ group.id }}</div>
                <p class="mt-3 text-sm leading-6 text-gray-600 dark:text-gray-300">
                  {{ group.description || t('common.noDescription') }}
                </p>
              </article>
            </div>
          </template>
        </div>
      </div>
    </div>
  </div>
</template>
