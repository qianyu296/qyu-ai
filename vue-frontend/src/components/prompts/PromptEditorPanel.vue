<script setup lang="ts">
import type { Prompt } from '@/types'
import { computed, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'

const props = defineProps<{
  mode: 'create' | 'edit'
  prompt: Prompt | null
}>()

const emit = defineEmits<{
  close: []
  submit: [payload: { command: string; name: string; content: string; is_active: boolean }]
}>()

const { t } = useI18n()
const isSaving = ref(false)

const form = ref({
  command: '',
  name: '',
  content: '',
  is_active: true,
})

const isEditMode = computed(() => props.mode === 'edit')
const editorTitle = computed(() => (isEditMode.value ? t('prompts.editPrompt') : t('prompts.newPrompt')))
const commandPreview = computed(() => `/${form.value.command.trim().replace(/^\/+/, '') || 'command'}`)
const canSubmit = computed(() => {
  return !!form.value.command.trim() && !!form.value.name.trim() && !!form.value.content.trim()
})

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

  return new Intl.DateTimeFormat('zh-CN', {
    month: '2-digit',
    day: '2-digit',
    hour: '2-digit',
    minute: '2-digit',
  }).format(timestamp)
}

function handleSubmit() {
  emit('submit', {
    command: form.value.command.trim().replace(/^\/+/, ''),
    name: form.value.name.trim(),
    content: form.value.content.trim(),
    is_active: form.value.is_active,
  })
}

function setSaving(value: boolean) {
  isSaving.value = value
}

watch(
  () => props.prompt,
  (prompt) => {
    if (prompt && isEditMode.value) {
      fillForm(prompt)
    } else {
      resetForm()
    }
  },
  { immediate: true }
)

defineExpose({ setSaving, resetForm })
</script>

<template>
  <section class="rounded-3xl border border-gray-200 bg-white p-6 shadow-sm dark:border-gray-800 dark:bg-gray-950">
    <div class="border-b border-gray-100 px-5 py-5 dark:border-gray-850">
      <div class="flex items-start justify-between gap-4">
        <div>
          <div class="text-xs font-medium uppercase tracking-[0.18em] text-gray-400 dark:text-gray-500">
            {{ t('prompts.editorLabel') }}
          </div>
          <h2 class="mt-2 text-lg font-semibold text-gray-950 dark:text-gray-100">
            {{ editorTitle }}
          </h2>
          <p class="mt-1 text-sm text-gray-500 dark:text-gray-400">
            {{ t('prompts.editorHint') }}
          </p>
        </div>
        <button
          type="button"
          class="inline-flex h-9 w-9 cursor-pointer items-center justify-center rounded-xl border border-gray-200 text-gray-400 transition hover:border-gray-300 hover:bg-gray-50 focus:outline-none focus:ring-2 focus:ring-blue-500/20 dark:border-gray-800 dark:text-gray-500 dark:hover:bg-gray-850"
          aria-label="close editor"
          @click="emit('close')"
        >
          <svg viewBox="0 0 20 20" fill="none" class="h-4 w-4" stroke="currentColor" stroke-width="1.8">
            <path d="M5 5l10 10M15 5 5 15" stroke-linecap="round" />
          </svg>
        </button>
      </div>
    </div>

    <form class="space-y-4 px-5 py-5" @submit.prevent="handleSubmit">
      <div class="rounded-2xl border border-gray-100 bg-gray-50/80 px-4 py-3 dark:border-gray-800 dark:bg-gray-900/60">
        <div class="text-xs font-medium uppercase tracking-[0.16em] text-gray-400 dark:text-gray-500">
          Command Preview
        </div>
        <div class="mt-2 text-sm font-semibold text-blue-600 dark:text-blue-300">
          {{ commandPreview }}
        </div>
      </div>

      <label class="block">
        <span class="mb-2 block text-sm font-medium text-gray-700 dark:text-gray-200">
          {{ t('prompts.fields.command') }}
        </span>
        <input
          v-model="form.command"
          placeholder="/summarize"
          class="h-11 w-full rounded-2xl border border-gray-200 bg-white px-4 text-sm text-gray-900 outline-none transition focus:border-blue-300 focus:bg-white focus:ring-4 focus:ring-blue-500/10 dark:border-gray-800 dark:bg-gray-900 dark:text-gray-100 dark:focus:border-blue-700 dark:focus:bg-gray-950"
        />
      </label>

      <label class="block">
        <span class="mb-2 block text-sm font-medium text-gray-700 dark:text-gray-200">
          {{ t('prompts.fields.name') }}
        </span>
        <input
          v-model="form.name"
          :placeholder="t('prompts.namePlaceholder')"
          class="h-11 w-full rounded-2xl border border-gray-200 bg-white px-4 text-sm text-gray-900 outline-none transition focus:border-blue-300 focus:bg-white focus:ring-4 focus:ring-blue-500/10 dark:border-gray-800 dark:bg-gray-900 dark:text-gray-100 dark:focus:border-blue-700 dark:focus:bg-gray-950"
        />
      </label>

      <label class="block">
        <span class="mb-2 block text-sm font-medium text-gray-700 dark:text-gray-200">
          {{ t('prompts.fields.content') }}
        </span>
        <textarea
          v-model="form.content"
          rows="11"
          class="w-full resize-none rounded-2xl border border-gray-200 bg-white px-4 py-3 text-sm leading-6 text-gray-900 outline-none transition focus:border-blue-300 focus:bg-white focus:ring-4 focus:ring-blue-500/10 dark:border-gray-800 dark:bg-gray-900 dark:text-gray-100 dark:focus:border-blue-700 dark:focus:bg-gray-950"
        ></textarea>
      </label>

      <label class="flex h-11 cursor-pointer items-center justify-between rounded-2xl border border-gray-200 bg-gray-50/80 px-4 text-sm text-gray-700 transition hover:bg-gray-50 dark:border-gray-800 dark:bg-gray-900/60 dark:text-gray-200 dark:hover:bg-gray-900">
        <span>{{ t('prompts.fields.enable') }}</span>
        <span class="relative inline-flex items-center">
          <input
            v-model="form.is_active"
            type="checkbox"
            class="peer sr-only"
          />
          <span class="h-6 w-11 rounded-full bg-gray-300 transition-colors duration-200 peer-checked:bg-blue-600 dark:bg-gray-700"></span>
          <span class="pointer-events-none absolute left-0.5 top-0.5 h-5 w-5 rounded-full bg-white shadow-sm transition-transform duration-200 peer-checked:translate-x-5"></span>
        </span>
      </label>

      <div v-if="isEditMode && prompt" class="grid grid-cols-2 gap-3">
        <div class="rounded-2xl border border-gray-100 bg-gray-50/80 px-3 py-3 text-xs dark:border-gray-800 dark:bg-gray-900/60">
          <div class="uppercase tracking-[0.14em] text-gray-400 dark:text-gray-500">Created</div>
          <div class="mt-1 font-medium text-gray-900 dark:text-gray-100">
            {{ formatTimestamp(prompt.created_at) }}
          </div>
        </div>
        <div class="rounded-2xl border border-gray-100 bg-gray-50/80 px-3 py-3 text-xs dark:border-gray-800 dark:bg-gray-900/60">
          <div class="uppercase tracking-[0.14em] text-gray-400 dark:text-gray-500">Updated</div>
          <div class="mt-1 font-medium text-gray-900 dark:text-gray-100">
            {{ formatTimestamp(prompt.updated_at) }}
          </div>
        </div>
      </div>

      <div class="flex flex-wrap justify-end gap-2 pt-2">
        <button
          v-if="isEditMode"
          type="button"
          class="inline-flex min-h-11 items-center justify-center gap-2 rounded-2xl border border-gray-200 bg-white px-4 text-sm font-medium text-gray-700 shadow-sm transition hover:border-gray-300 hover:bg-gray-50 focus:outline-none focus:ring-2 focus:ring-blue-500/20 dark:border-gray-800 dark:bg-gray-900 dark:text-gray-100 dark:hover:bg-gray-850"
          @click="resetForm"
        >
          {{ t('common.clear') }}
        </button>
        <button
          type="submit"
          class="inline-flex min-h-11 items-center justify-center gap-2 rounded-2xl bg-blue-600 px-5 text-sm font-semibold text-white shadow-sm shadow-blue-600/20 transition hover:bg-blue-500 focus:outline-none focus:ring-2 focus:ring-blue-500/30 disabled:cursor-not-allowed disabled:opacity-60 dark:bg-blue-500 dark:hover:bg-blue-400"
          :disabled="isSaving || !canSubmit"
        >
          {{ isSaving ? t('common.saving') : isEditMode ? t('common.saveChanges') : t('prompts.createPrompt') }}
        </button>
      </div>
    </form>
  </section>
</template>
