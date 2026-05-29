<script setup lang="ts">
import { apiClient } from '@/api/client'
import WorkspaceTopNav from '@/components/layout/WorkspaceTopNav.vue'
import { useDialog } from '@/composables/useDialog'
import { useRedirectNavigation } from '@/composables/useRedirectNavigation'
import type { ApiError, Prompt } from '@/types'
import { computed, onMounted, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { toast } from 'vue-sonner'

const props = withDefaults(defineProps<{
  mode?: 'list' | 'create' | 'edit'
  promptId?: string
}>(), {
  mode: 'list',
  promptId: '',
})

const { replaceWithCurrentRedirect, pushWithCurrentRedirect } = useRedirectNavigation('/')
const { confirm } = useDialog()
const { t, locale } = useI18n()

const prompts = ref<Prompt[]>([])
const isLoading = ref(true)
const isSaving = ref(false)
const loadError = ref('')
const searchQuery = ref('')
const copiedId = ref<string | null>(null)

const form = ref({
  command: '',
  name: '',
  content: '',
  is_active: true,
})

const isEditorRoute = computed(() => props.mode === 'create' || props.mode === 'edit')
const isCreateMode = computed(() => props.mode === 'create')
const isEditMode = computed(() => props.mode === 'edit')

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

function normalizePromptList(payload: unknown): Prompt[] {
  if (Array.isArray(payload)) {
    return payload as Prompt[]
  }

  if (payload && typeof payload === 'object') {
    if ('items' in payload && Array.isArray((payload as { items?: unknown[] }).items)) {
      return (payload as { items: Prompt[] }).items
    }

    if ('data' in payload && Array.isArray((payload as { data?: unknown[] }).data)) {
      return (payload as { data: Prompt[] }).data
    }
  }

  return []
}

const filteredPrompts = computed(() => {
  const keyword = searchQuery.value.trim().toLowerCase()
  if (!keyword) {
    return prompts.value
  }

  return prompts.value.filter((prompt) => {
    return [prompt.name, prompt.command, prompt.content].some((value) =>
      value.toLowerCase().includes(keyword)
    )
  })
})

const activePromptCount = computed(() => prompts.value.filter((prompt) => prompt.is_active).length)
const inactivePromptCount = computed(() => Math.max(0, prompts.value.length - activePromptCount.value))
const selectedPrompt = computed(() => {
  if (!props.promptId) {
    return null
  }
  return prompts.value.find((item) => item.id === props.promptId) ?? null
})
const previewPrompt = computed(() => selectedPrompt.value ?? filteredPrompts.value[0] ?? null)
const canSubmit = computed(() => {
  return !!form.value.command.trim() && !!form.value.name.trim() && !!form.value.content.trim()
})
const editorTitle = computed(() => (isEditMode.value ? t('prompts.editPrompt') : t('prompts.newPrompt')))
const commandPreview = computed(() => `/${form.value.command.trim().replace(/^\/+/, '') || 'command'}`)

function resetForm() {
  form.value = {
    command: '',
    name: '',
    content: '',
    is_active: true,
  }
}

function fillForm(prompt: Prompt) {
  form.value = {
    command: prompt.command,
    name: prompt.name,
    content: prompt.content,
    is_active: prompt.is_active,
  }
}

function formatTimestamp(timestamp?: number) {
  if (!timestamp) {
    return '—'
  }

  return new Intl.DateTimeFormat(locale.value === 'zh-CN' ? 'zh-CN' : 'en-US', {
    month: '2-digit',
    day: '2-digit',
    hour: '2-digit',
    minute: '2-digit',
  }).format(timestamp)
}

function contentPreview(prompt: Prompt) {
  return prompt.content.replace(/\s+/g, ' ').trim()
}

function handleCreate() {
  if (isCreateMode.value) {
    void closeEditor()
    return
  }

  resetForm()
  void pushWithCurrentRedirect('/workspace/prompts/create')
}

async function closeEditor() {
  resetForm()
  await replaceWithCurrentRedirect('/workspace/prompts')
}

async function syncEditorState() {
  if (isCreateMode.value) {
    resetForm()
    return
  }

  if (!isEditMode.value || !props.promptId) {
    return
  }

  const prompt = prompts.value.find((item) => item.id === props.promptId)
  if (prompt) {
    fillForm(prompt)
    return
  }

  try {
    const payload = await apiClient.get<unknown>('/prompts/list')
    const promptList = normalizePromptList(payload)
    const matched = promptList.find((item) => item.id === props.promptId)

    if (!matched) {
      throw new Error('Prompt not found')
    }

    prompts.value = promptList
    fillForm(matched)
  } catch (error) {
    toast.error(getErrorMessage(error))
    await replaceWithCurrentRedirect('/workspace/prompts')
  }
}

async function loadPrompts() {
  isLoading.value = true
  loadError.value = ''

  try {
    const response = await apiClient.get<unknown>('/prompts/list')
    prompts.value = normalizePromptList(response)
  } catch (error) {
    loadError.value = getErrorMessage(error)
    prompts.value = []
  } finally {
    isLoading.value = false
  }
}

async function handleSubmit() {
  isSaving.value = true

  try {
    const payload = {
      command: form.value.command.trim().replace(/^\/+/, ''),
      name: form.value.name.trim(),
      content: form.value.content.trim(),
      data: {},
      meta: {},
      access_grants: [],
      is_active: form.value.is_active,
    }

    if (isEditMode.value && props.promptId) {
      await apiClient.post(`/prompts/id/${props.promptId}/update`, {
        id: props.promptId,
        ...payload,
      })
      toast.success(t('prompts.messages.updated'))
    } else {
      await apiClient.post('/prompts/create', payload)
      toast.success(t('prompts.messages.created'))
    }

    resetForm()
    await loadPrompts()
    await replaceWithCurrentRedirect('/workspace/prompts')
  } catch (error) {
    toast.error(getErrorMessage(error))
  } finally {
    isSaving.value = false
  }
}

async function handleToggle(prompt: Prompt) {
  try {
    await apiClient.post(`/prompts/id/${prompt.id}/toggle`)
    prompt.is_active = !prompt.is_active
    toast.success(t('prompts.messages.statusUpdated'))
  } catch (error) {
    toast.error(getErrorMessage(error))
  }
}

async function handleDelete(prompt: Prompt) {
  const confirmed = await confirm({
    title: t('common.delete'),
    description: t('prompts.confirmDelete', { name: prompt.name }),
    confirmLabel: t('common.delete'),
    cancelLabel: t('common.cancel'),
    tone: 'danger',
  })
  if (!confirmed) {
    return
  }

  try {
    await apiClient.del(`/prompts/id/${prompt.id}/delete`)
    prompts.value = prompts.value.filter((item) => item.id !== prompt.id)
    if (props.promptId === prompt.id) {
      await replaceWithCurrentRedirect('/workspace/prompts')
    }
    toast.success(t('prompts.messages.deleted'))
  } catch (error) {
    toast.error(getErrorMessage(error))
  }
}

async function handleCopy(prompt: Prompt) {
  try {
    await navigator.clipboard.writeText(prompt.content)
    copiedId.value = prompt.id
    window.setTimeout(() => {
      if (copiedId.value === prompt.id) {
        copiedId.value = null
      }
    }, 2000)
  } catch {
    toast.error(t('prompts.messages.copyFailed'))
  }
}

onMounted(() => {
  void loadPrompts()
})

watch(
  [() => props.mode, () => props.promptId, prompts],
  () => {
    void syncEditorState()
  },
  { immediate: true }
)
</script>

<template>
  <div class="flex h-full w-full flex-col bg-[#f7faf9] dark:bg-[#081311]">
    <WorkspaceTopNav />

    <div class="mx-auto flex w-full max-w-7xl flex-col gap-4 px-3 py-4 md:px-5 md:py-5">
      <section class="rounded-[28px] border border-teal-100 bg-white px-5 py-5 shadow-[0_20px_60px_rgba(15,23,42,0.05)] dark:border-teal-950 dark:bg-[#0b1715] md:px-6">
        <div class="flex flex-col gap-4 xl:flex-row xl:items-end xl:justify-between">
          <div class="min-w-0">
            <div class="inline-flex items-center rounded-full bg-teal-50 px-3 py-1 text-[11px] font-semibold uppercase tracking-[0.18em] text-teal-700 dark:bg-teal-950/60 dark:text-teal-200">
              Prompt Workspace
            </div>
            <h1 class="mt-3 text-[28px] font-semibold tracking-tight text-[#134e4a] dark:text-[#d7fffb]">
              {{ t('prompts.title') }}
            </h1>
            <p class="mt-2 max-w-2xl text-sm leading-6 text-[#4b6965] dark:text-[#8fb2ad]">
              左侧维护命令列表，右侧集中查看与编辑，减少页面切换和视线跳动。
            </p>
          </div>

          <div class="flex flex-wrap gap-2">
            <div class="inline-flex h-11 items-center rounded-2xl border border-teal-100 bg-[#f0fdfa] px-4 text-sm font-medium text-[#134e4a] dark:border-teal-900 dark:bg-[#0d1f1d] dark:text-[#d7fffb]">
              {{ prompts.length }} total
            </div>
            <div class="inline-flex h-11 items-center rounded-2xl border border-teal-100 bg-white px-4 text-sm font-medium text-[#134e4a] dark:border-teal-900 dark:bg-[#0d1a18] dark:text-[#d7fffb]">
              {{ activePromptCount }} {{ t('common.enabled') }}
            </div>
            <div class="inline-flex h-11 items-center rounded-2xl border border-teal-100 bg-white px-4 text-sm font-medium text-[#134e4a] dark:border-teal-900 dark:bg-[#0d1a18] dark:text-[#d7fffb]">
              {{ inactivePromptCount }} {{ t('common.disabled') }}
            </div>
          </div>
        </div>
      </section>

      <div class="grid gap-4 xl:grid-cols-[340px_minmax(0,1fr)]">
        <section class="min-w-0 rounded-[28px] border border-teal-100 bg-white shadow-[0_20px_60px_rgba(15,23,42,0.04)] dark:border-teal-950 dark:bg-[#0b1715]">
          <div class="border-b border-teal-100 px-4 py-4 dark:border-teal-950">
            <div class="space-y-3">
              <div class="flex min-w-0 items-center gap-3 rounded-2xl border border-teal-100 bg-[#f6fbfa] px-4 py-3 dark:border-teal-950 dark:bg-[#0e1c19]">
                <svg
                  viewBox="0 0 20 20"
                  fill="none"
                  class="h-4 w-4 shrink-0 text-[#6b8f8a]"
                  stroke="currentColor"
                  stroke-width="1.75"
                >
                  <circle cx="9" cy="9" r="5.5" />
                  <path d="m13.5 13.5 4 4" stroke-linecap="round" />
                </svg>
                <input
                  v-model="searchQuery"
                  class="w-full bg-transparent text-sm text-[#134e4a] outline-none placeholder:text-[#8aa8a3] dark:text-[#d7fffb] dark:placeholder:text-[#6d8f89]"
                  :placeholder="t('prompts.searchPlaceholder')"
                />
                <button
                  v-if="searchQuery"
                  type="button"
                  aria-label="clear search"
                  class="flex h-9 w-9 cursor-pointer items-center justify-center rounded-full text-[#6b8f8a] transition-colors duration-200 hover:bg-white hover:text-[#134e4a] focus:outline-none focus:ring-2 focus:ring-[#14b8a6] dark:hover:bg-[#10211e] dark:hover:text-[#d7fffb]"
                  @click="searchQuery = ''"
                >
                  <svg viewBox="0 0 20 20" fill="none" class="h-3.5 w-3.5" stroke="currentColor" stroke-width="2">
                    <path d="M5 5l10 10M15 5 5 15" stroke-linecap="round" />
                  </svg>
                </button>
              </div>

              <div class="flex items-center gap-2">
                <button
                  type="button"
                  class="inline-flex h-11 flex-1 cursor-pointer items-center justify-center rounded-2xl border border-teal-200 bg-white px-4 text-sm font-medium text-[#134e4a] transition-colors duration-200 hover:bg-[#f0fdfa] focus:outline-none focus:ring-2 focus:ring-[#14b8a6] dark:border-teal-900 dark:bg-[#0e1c19] dark:text-[#d7fffb] dark:hover:bg-[#112320]"
                  @click="loadPrompts"
                >
                  {{ filteredPrompts.length }} / {{ prompts.length }}
                </button>
                <button
                  type="button"
                  class="inline-flex h-11 cursor-pointer items-center justify-center rounded-2xl bg-[#f97316] px-4 text-sm font-medium text-white transition-colors duration-200 hover:bg-[#ea580c] focus:outline-none focus:ring-2 focus:ring-[#fb923c]"
                  @click="handleCreate"
                >
                  {{ isCreateMode ? t('common.collapse') : t('prompts.newPrompt') }}
                </button>
              </div>
            </div>
          </div>

          <div class="px-3 py-3">
            <div v-if="isLoading" class="space-y-3">
              <div
                v-for="index in 5"
                :key="index"
                class="rounded-[22px] border border-teal-100 bg-[#f8fcfb] p-4 animate-pulse dark:border-teal-950 dark:bg-[#0d1a18]"
              >
                <div class="h-4 w-28 rounded bg-teal-100 dark:bg-teal-900"></div>
                <div class="mt-3 h-3 w-20 rounded bg-teal-100 dark:bg-teal-900"></div>
                <div class="mt-5 space-y-2">
                  <div class="h-3 w-full rounded bg-teal-100 dark:bg-teal-900"></div>
                  <div class="h-3 w-4/5 rounded bg-teal-100 dark:bg-teal-900"></div>
                </div>
              </div>
            </div>

            <div
              v-else-if="loadError"
              class="rounded-[22px] border border-red-200 bg-red-50 px-4 py-4 text-sm text-red-600 dark:border-red-900 dark:bg-red-950/20 dark:text-red-300"
            >
              {{ loadError }}
            </div>

            <div
              v-else-if="!filteredPrompts.length"
              class="flex min-h-[320px] flex-col items-center justify-center rounded-[22px] border border-dashed border-teal-200 bg-[#f8fcfb] px-6 text-center dark:border-teal-900 dark:bg-[#0d1a18]"
            >
              <div class="rounded-full bg-white px-3 py-1 text-[11px] font-semibold uppercase tracking-[0.18em] text-[#6b8f8a] dark:bg-[#10211e] dark:text-[#8fb2ad]">
                Empty State
              </div>
              <div class="mt-4 text-lg font-semibold text-[#134e4a] dark:text-[#d7fffb]">
                {{ t('prompts.emptyTitle') }}
              </div>
              <div class="mt-2 max-w-sm text-sm leading-6 text-[#6b8f8a] dark:text-[#8fb2ad]">
                {{ t('prompts.emptyDescription') }}
              </div>
            </div>

            <div v-else class="space-y-2">
              <article
                v-for="prompt in filteredPrompts"
                :key="prompt.id"
                v-memo="[prompt.id, prompt.updated_at, prompt.is_active, copiedId]"
                class="group flex min-w-0 cursor-pointer flex-col rounded-[22px] border p-4 transition-colors duration-200 focus-within:border-teal-400 dark:border-teal-950"
                :class="props.promptId === prompt.id
                  ? 'border-teal-400 bg-[#f0fdfa] dark:border-teal-700 dark:bg-[#10211e]'
                  : 'border-teal-100 bg-[#fcfffe] hover:border-teal-300 hover:bg-[#f7fbfa] dark:bg-[#0d1a18] dark:hover:border-teal-700 dark:hover:bg-[#10211e]'"
                @click="pushWithCurrentRedirect(`/workspace/prompts/edit/${prompt.id}`)"
              >
                <div class="flex items-start justify-between gap-3">
                  <div class="min-w-0">
                    <div class="truncate text-sm font-semibold text-[#134e4a] dark:text-[#d7fffb]">
                      {{ prompt.name }}
                    </div>
                    <div class="mt-1 inline-flex max-w-full items-center rounded-full bg-teal-50 px-2.5 py-1 text-xs font-medium text-teal-700 dark:bg-teal-950/60 dark:text-teal-200">
                      /{{ prompt.command }}
                    </div>
                  </div>

                  <button
                    type="button"
                    class="inline-flex h-9 min-w-[84px] cursor-pointer items-center justify-center rounded-full px-3 text-[11px] font-semibold transition-colors duration-200 focus:outline-none focus:ring-2 focus:ring-[#14b8a6]"
                    :class="prompt.is_active
                      ? 'bg-teal-50 text-teal-700 dark:bg-teal-950/60 dark:text-teal-200'
                      : 'bg-slate-100 text-slate-600 dark:bg-slate-800 dark:text-slate-300'"
                    @click.stop="handleToggle(prompt)"
                  >
                    {{ prompt.is_active ? t('common.enabled') : t('common.disabled') }}
                  </button>
                </div>

                <p class="mt-3 line-clamp-2 min-h-[48px] text-sm leading-6 text-[#4b6965] dark:text-[#8fb2ad]">
                  {{ contentPreview(prompt) }}
                </p>

                <div class="mt-3 flex items-center justify-between gap-3 text-xs text-[#6b8f8a] dark:text-[#7ca49f]">
                  <div class="truncate">
                    {{ formatTimestamp(prompt.updated_at) }}
                  </div>
                  <div class="truncate">
                    {{ prompt.content.length }} chars
                  </div>
                </div>

                <div class="mt-4 flex flex-wrap gap-2">
                  <button
                    type="button"
                    class="inline-flex h-11 cursor-pointer items-center justify-center rounded-2xl border border-teal-100 bg-white px-3 text-xs font-medium text-[#134e4a] transition-colors duration-200 hover:bg-[#f0fdfa] focus:outline-none focus:ring-2 focus:ring-[#14b8a6] dark:border-teal-900 dark:bg-[#10211e] dark:text-[#d7fffb] dark:hover:bg-[#112320]"
                    @click.stop="handleCopy(prompt)"
                  >
                    {{ copiedId === prompt.id ? t('prompts.copied') : t('common.copy') }}
                  </button>
                  <button
                    type="button"
                    class="inline-flex h-11 cursor-pointer items-center justify-center rounded-2xl border border-teal-100 bg-white px-3 text-xs font-medium text-[#134e4a] transition-colors duration-200 hover:bg-[#f0fdfa] focus:outline-none focus:ring-2 focus:ring-[#14b8a6] dark:border-teal-900 dark:bg-[#10211e] dark:text-[#d7fffb] dark:hover:bg-[#112320]"
                    @click.stop="pushWithCurrentRedirect(`/workspace/prompts/edit/${prompt.id}`)"
                  >
                    {{ t('common.edit') }}
                  </button>
                  <button
                    type="button"
                    class="inline-flex h-11 cursor-pointer items-center justify-center rounded-2xl border border-red-200 bg-white px-3 text-xs font-medium text-red-600 transition-colors duration-200 hover:bg-red-50 focus:outline-none focus:ring-2 focus:ring-red-300 dark:border-red-900 dark:bg-[#10211e] dark:text-red-300 dark:hover:bg-red-950/20"
                    @click.stop="handleDelete(prompt)"
                  >
                    {{ t('common.delete') }}
                  </button>
                </div>
              </article>
            </div>
          </div>
        </section>

        <aside class="min-w-0">
          <section class="xl:sticky xl:top-6 rounded-[28px] border border-teal-100 bg-white shadow-[0_20px_60px_rgba(15,23,42,0.04)] dark:border-teal-950 dark:bg-[#0b1715]">
            <div class="border-b border-teal-100 px-5 py-5 dark:border-teal-950">
              <div class="flex items-start justify-between gap-4">
                <div>
                  <div class="text-[11px] font-semibold uppercase tracking-[0.18em] text-[#6b8f8a] dark:text-[#8fb2ad]">
                    {{ isEditorRoute ? 'Editor' : 'Preview' }}
                  </div>
                  <h2 class="mt-2 text-xl font-semibold text-[#134e4a] dark:text-[#d7fffb]">
                    {{ isEditorRoute ? editorTitle : (previewPrompt?.name || t('prompts.title')) }}
                  </h2>
                  <p class="mt-2 text-sm leading-6 text-[#6b8f8a] dark:text-[#8fb2ad]">
                    {{ isEditorRoute
                      ? '维护命令名、展示名和提示内容。编辑区和列表分离，避免页面上下抖动。'
                      : (previewPrompt
                        ? '右侧优先展示当前选中内容，左侧列表只负责查找和切换。'
                        : '从左侧选择一个 Prompt，或者直接创建新的命令。')
                    }}
                  </p>
                </div>
                <button
                  v-if="isEditorRoute"
                  type="button"
                  class="inline-flex h-10 w-10 cursor-pointer items-center justify-center rounded-2xl border border-teal-100 text-[#6b8f8a] transition-colors duration-200 hover:bg-[#f0fdfa] focus:outline-none focus:ring-2 focus:ring-[#14b8a6] dark:border-teal-900 dark:text-[#8fb2ad] dark:hover:bg-[#10211e]"
                  aria-label="close editor"
                  @click="closeEditor"
                >
                  <svg viewBox="0 0 20 20" fill="none" class="h-4 w-4" stroke="currentColor" stroke-width="1.8">
                    <path d="M5 5l10 10M15 5 5 15" stroke-linecap="round" />
                  </svg>
                </button>
              </div>
            </div>

            <form v-if="isEditorRoute" class="space-y-4 px-5 py-5" @submit.prevent="handleSubmit">
              <div class="rounded-2xl border border-teal-100 bg-[#f8fcfb] px-4 py-3 dark:border-teal-900 dark:bg-[#0e1c19]">
                <div class="text-[11px] font-medium uppercase tracking-[0.16em] text-[#6b8f8a] dark:text-[#8fb2ad]">
                  Command Preview
                </div>
                <div class="mt-2 text-sm font-semibold text-teal-700 dark:text-teal-200">
                  {{ commandPreview }}
                </div>
              </div>

              <label class="block">
                <span class="mb-2 block text-sm font-medium text-[#134e4a] dark:text-[#d7fffb]">
                  {{ t('prompts.fields.command') }}
                </span>
                <input
                  v-model="form.command"
                  placeholder="/summarize"
                  class="h-12 w-full rounded-2xl border border-teal-100 bg-white px-4 text-sm text-[#134e4a] outline-none transition-colors duration-200 placeholder:text-[#8aa8a3] focus:border-teal-400 focus:ring-2 focus:ring-[#14b8a6]/20 dark:border-teal-900 dark:bg-[#10211e] dark:text-[#d7fffb] dark:placeholder:text-[#6d8f89]"
                />
              </label>

              <label class="block">
                <span class="mb-2 block text-sm font-medium text-[#134e4a] dark:text-[#d7fffb]">
                  {{ t('prompts.fields.name') }}
                </span>
                <input
                  v-model="form.name"
                  :placeholder="t('prompts.namePlaceholder')"
                  class="h-12 w-full rounded-2xl border border-teal-100 bg-white px-4 text-sm text-[#134e4a] outline-none transition-colors duration-200 placeholder:text-[#8aa8a3] focus:border-teal-400 focus:ring-2 focus:ring-[#14b8a6]/20 dark:border-teal-900 dark:bg-[#10211e] dark:text-[#d7fffb] dark:placeholder:text-[#6d8f89]"
                />
              </label>

              <label class="block">
                <span class="mb-2 block text-sm font-medium text-[#134e4a] dark:text-[#d7fffb]">
                  {{ t('prompts.fields.content') }}
                </span>
                <textarea
                  v-model="form.content"
                  rows="11"
                  class="w-full resize-none rounded-2xl border border-teal-100 bg-white px-4 py-3 text-sm leading-6 text-[#134e4a] outline-none transition-colors duration-200 placeholder:text-[#8aa8a3] focus:border-teal-400 focus:ring-2 focus:ring-[#14b8a6]/20 dark:border-teal-900 dark:bg-[#10211e] dark:text-[#d7fffb] dark:placeholder:text-[#6d8f89]"
                ></textarea>
              </label>

              <label class="flex h-12 cursor-pointer items-center justify-between rounded-2xl border border-teal-100 bg-[#f8fcfb] px-4 text-sm text-[#134e4a] transition-colors duration-200 hover:bg-[#f0fdfa] dark:border-teal-900 dark:bg-[#0e1c19] dark:text-[#d7fffb] dark:hover:bg-[#112320]">
                <span>{{ t('prompts.fields.enable') }}</span>
                <span class="relative inline-flex items-center">
                  <input
                    v-model="form.is_active"
                    type="checkbox"
                    class="peer sr-only"
                  />
                  <span class="h-6 w-11 rounded-full bg-slate-300 transition-colors duration-200 peer-checked:bg-[#14b8a6] dark:bg-slate-700"></span>
                  <span class="pointer-events-none absolute left-0.5 top-0.5 h-5 w-5 rounded-full bg-white shadow-sm transition-transform duration-200 peer-checked:translate-x-5"></span>
                </span>
              </label>

              <div v-if="isEditMode && selectedPrompt" class="grid grid-cols-2 gap-3">
                <div class="rounded-2xl bg-[#f8fcfb] px-3 py-3 text-xs dark:bg-[#0e1c19]">
                  <div class="uppercase tracking-[0.14em] text-[#6b8f8a] dark:text-[#8fb2ad]">Created</div>
                  <div class="mt-1 font-medium text-[#134e4a] dark:text-[#d7fffb]">
                    {{ formatTimestamp(selectedPrompt.created_at) }}
                  </div>
                </div>
                <div class="rounded-2xl bg-[#f8fcfb] px-3 py-3 text-xs dark:bg-[#0e1c19]">
                  <div class="uppercase tracking-[0.14em] text-[#6b8f8a] dark:text-[#8fb2ad]">Updated</div>
                  <div class="mt-1 font-medium text-[#134e4a] dark:text-[#d7fffb]">
                    {{ formatTimestamp(selectedPrompt.updated_at) }}
                  </div>
                </div>
              </div>

              <div class="flex flex-wrap justify-end gap-2 pt-2">
                <button
                  v-if="isEditMode"
                  type="button"
                  class="inline-flex h-11 cursor-pointer items-center justify-center rounded-2xl border border-teal-100 bg-white px-4 text-sm font-medium text-[#134e4a] transition-colors duration-200 hover:bg-[#f0fdfa] focus:outline-none focus:ring-2 focus:ring-[#14b8a6] dark:border-teal-900 dark:bg-[#10211e] dark:text-[#d7fffb] dark:hover:bg-[#112320]"
                  @click="resetForm"
                >
                  {{ t('common.clear') }}
                </button>
                <button
                  type="submit"
                  class="inline-flex h-11 cursor-pointer items-center justify-center rounded-2xl bg-[#f97316] px-5 text-sm font-medium text-white transition-colors duration-200 hover:bg-[#ea580c] focus:outline-none focus:ring-2 focus:ring-[#fb923c] disabled:cursor-not-allowed disabled:opacity-60"
                  :disabled="isSaving || !canSubmit"
                >
                  {{ isSaving ? t('common.saving') : isEditMode ? t('common.saveChanges') : t('prompts.createPrompt') }}
                </button>
              </div>
            </form>

            <div v-else-if="previewPrompt" class="space-y-5 px-5 py-5">
              <div class="flex items-center gap-2">
                <div class="inline-flex items-center rounded-full bg-teal-50 px-2.5 py-1 text-xs font-medium text-teal-700 dark:bg-teal-950/60 dark:text-teal-200">
                  /{{ previewPrompt.command }}
                </div>
                <div
                  class="inline-flex items-center rounded-full px-2.5 py-1 text-xs font-medium"
                  :class="previewPrompt.is_active
                    ? 'bg-teal-50 text-teal-700 dark:bg-teal-950/60 dark:text-teal-200'
                    : 'bg-slate-100 text-slate-600 dark:bg-slate-800 dark:text-slate-300'"
                >
                  {{ previewPrompt.is_active ? t('common.enabled') : t('common.disabled') }}
                </div>
              </div>

              <div class="grid grid-cols-2 gap-3">
                <div class="rounded-2xl bg-[#f8fcfb] px-3 py-3 text-xs dark:bg-[#0e1c19]">
                  <div class="uppercase tracking-[0.14em] text-[#6b8f8a] dark:text-[#8fb2ad]">Created</div>
                  <div class="mt-1 font-medium text-[#134e4a] dark:text-[#d7fffb]">
                    {{ formatTimestamp(previewPrompt.created_at) }}
                  </div>
                </div>
                <div class="rounded-2xl bg-[#f8fcfb] px-3 py-3 text-xs dark:bg-[#0e1c19]">
                  <div class="uppercase tracking-[0.14em] text-[#6b8f8a] dark:text-[#8fb2ad]">Updated</div>
                  <div class="mt-1 font-medium text-[#134e4a] dark:text-[#d7fffb]">
                    {{ formatTimestamp(previewPrompt.updated_at) }}
                  </div>
                </div>
              </div>

              <div class="rounded-[24px] border border-teal-100 bg-[#fcfffe] p-5 dark:border-teal-900 dark:bg-[#0e1c19]">
                <div class="text-[11px] font-medium uppercase tracking-[0.16em] text-[#6b8f8a] dark:text-[#8fb2ad]">
                  Content
                </div>
                <div class="mt-3 whitespace-pre-wrap text-sm leading-7 text-[#23413d] dark:text-[#c5e7e2]">
                  {{ previewPrompt.content }}
                </div>
              </div>

              <div class="flex flex-wrap gap-2">
                <button
                  type="button"
                  class="inline-flex h-11 cursor-pointer items-center justify-center rounded-2xl border border-teal-100 bg-white px-4 text-sm font-medium text-[#134e4a] transition-colors duration-200 hover:bg-[#f0fdfa] focus:outline-none focus:ring-2 focus:ring-[#14b8a6] dark:border-teal-900 dark:bg-[#10211e] dark:text-[#d7fffb] dark:hover:bg-[#112320]"
                  @click="handleCopy(previewPrompt)"
                >
                  {{ copiedId === previewPrompt.id ? t('prompts.copied') : t('common.copy') }}
                </button>
                <button
                  type="button"
                  class="inline-flex h-11 cursor-pointer items-center justify-center rounded-2xl bg-[#f97316] px-4 text-sm font-medium text-white transition-colors duration-200 hover:bg-[#ea580c] focus:outline-none focus:ring-2 focus:ring-[#fb923c]"
                  @click="pushWithCurrentRedirect(`/workspace/prompts/edit/${previewPrompt.id}`)"
                >
                  {{ t('common.edit') }}
                </button>
                <button
                  type="button"
                  class="inline-flex h-11 cursor-pointer items-center justify-center rounded-2xl border border-red-200 bg-white px-4 text-sm font-medium text-red-600 transition-colors duration-200 hover:bg-red-50 focus:outline-none focus:ring-2 focus:ring-red-300 dark:border-red-900 dark:bg-[#10211e] dark:text-red-300 dark:hover:bg-red-950/20"
                  @click="handleDelete(previewPrompt)"
                >
                  {{ t('common.delete') }}
                </button>
              </div>
            </div>

            <div v-else class="px-5 py-10">
              <div class="rounded-[24px] border border-dashed border-teal-200 bg-[#f8fcfb] px-6 py-10 text-center dark:border-teal-900 dark:bg-[#0e1c19]">
                <div class="text-lg font-semibold text-[#134e4a] dark:text-[#d7fffb]">
                  {{ t('prompts.emptyTitle') }}
                </div>
                <div class="mt-2 text-sm leading-6 text-[#6b8f8a] dark:text-[#8fb2ad]">
                  从左侧创建或选择一个 Prompt。
                </div>
                <button
                  type="button"
                  class="mt-5 inline-flex h-11 cursor-pointer items-center justify-center rounded-2xl bg-[#f97316] px-4 text-sm font-medium text-white transition-colors duration-200 hover:bg-[#ea580c] focus:outline-none focus:ring-2 focus:ring-[#fb923c]"
                  @click="handleCreate"
                >
                  {{ t('prompts.newPrompt') }}
                </button>
              </div>
            </div>
          </section>
        </aside>
      </div>
    </div>
  </div>
</template>
