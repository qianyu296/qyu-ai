<script setup lang="ts">
import PromptEditorPanel from '@/components/prompts/PromptEditorPanel.vue'
import PromptListPanel from '@/components/prompts/PromptListPanel.vue'
import PromptPreviewPanel from '@/components/prompts/PromptPreviewPanel.vue'
import PromptStatsHeader from '@/components/prompts/PromptStatsHeader.vue'
import WorkspaceTopNav from '@/components/layout/WorkspaceTopNav.vue'
import { usePromptLibrary } from '@/composables/usePromptLibrary'
import { useRedirectNavigation } from '@/composables/useRedirectNavigation'
import { useDialog } from '@/composables/useDialog'
import type { Prompt } from '@/types'
import { computed, onMounted, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { toast } from 'vue-sonner'

const PAGE_SIZE = 20

const props = withDefaults(defineProps<{
  mode?: 'list' | 'create' | 'edit'
  promptId?: string
}>(), {
  mode: 'list',
  promptId: '',
})

const { replaceWithCurrentRedirect, pushWithCurrentRedirect } = useRedirectNavigation('/')
const { confirm } = useDialog()
const { t } = useI18n()

const {
  prompts,
  isLoading,
  error: loadError,
  loadPrompts,
  createPrompt,
  updatePrompt,
  togglePrompt,
  deletePrompt,
} = usePromptLibrary()

const isSaving = ref(false)
const editorRef = ref<InstanceType<typeof PromptEditorPanel> | null>(null)
const currentPage = ref(1)
const previewPromptId = ref<string | null>(null)

const isEditorRoute = computed(() => props.mode === 'create' || props.mode === 'edit')
const isCreateMode = computed(() => props.mode === 'create')
const isEditMode = computed(() => props.mode === 'edit')

const selectedPrompt = computed(() => {
  if (!props.promptId) {
    return null
  }
  return prompts.value.find((item) => item.id === props.promptId) ?? null
})

const previewPrompt = computed(() => {
  if (!previewPromptId.value) {
    return null
  }
  return prompts.value.find((item) => item.id === previewPromptId.value) ?? null
})

// Client-side pagination
const totalPages = computed(() => Math.max(1, Math.ceil(prompts.value.length / PAGE_SIZE)))
const hasNextPage = computed(() => currentPage.value < totalPages.value)
const paginatedPrompts = computed(() => {
  const start = (currentPage.value - 1) * PAGE_SIZE
  return prompts.value.slice(start, start + PAGE_SIZE)
})

function getErrorMessage(error: unknown) {
  if (typeof error === 'object' && error !== null && 'detail' in error) {
    const detail = (error as { detail: unknown }).detail
    return Array.isArray(detail) ? detail.map((item: { msg: string }) => item.msg).join('，') : String(detail)
  }

  if (error instanceof Error) {
    return error.message
  }

  return t('common.actionFailed')
}

function handleCreate() {
  if (isCreateMode.value) {
    void closeEditor()
    return
  }
  void pushWithCurrentRedirect('/workspace/prompts/create')
}

async function closeEditor() {
  await replaceWithCurrentRedirect('/workspace/prompts')
}

function handleSelect(id: string) {
  void pushWithCurrentRedirect(`/workspace/prompts/edit/${id}`)
}

function handlePreview(id: string) {
  previewPromptId.value = id
}

function closePreview() {
  previewPromptId.value = null
}

async function handleSubmit(payload: { command: string; name: string; content: string; is_active: boolean }) {
  isSaving.value = true
  editorRef.value?.setSaving(true)

  try {
    if (isEditMode.value && props.promptId) {
      await updatePrompt(props.promptId, payload)
      toast.success(t('prompts.messages.updated'))
    } else {
      await createPrompt(payload)
      toast.success(t('prompts.messages.created'))
    }

    editorRef.value?.resetForm()
    await replaceWithCurrentRedirect('/workspace/prompts')
  } catch (error) {
    toast.error(getErrorMessage(error))
  } finally {
    isSaving.value = false
    editorRef.value?.setSaving(false)
  }
}

async function handleToggle(prompt: Prompt) {
  try {
    await togglePrompt(prompt.id)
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
    await deletePrompt(prompt.id)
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
  } catch {
    toast.error(t('prompts.messages.copyFailed'))
  }
}

onMounted(() => {
  void loadPrompts()
})
</script>

<template>
  <div class="flex h-full w-full flex-col">
    <WorkspaceTopNav />

    <div class="mx-auto flex w-full max-w-7xl flex-col gap-4 px-3 py-4 md:px-5">
      <PromptStatsHeader :prompts="prompts" />

      <PromptListPanel
        :prompts="paginatedPrompts"
        :is-loading="isLoading"
        :load-error="loadError"
        :selected-id="promptId"
        :is-create-mode="isCreateMode"
        :current-page="currentPage"
        :total-pages="totalPages"
        :has-next-page="hasNextPage"
        @refresh="loadPrompts(true)"
        @create="handleCreate"
        @select="handleSelect"
        @preview="handlePreview"
        @toggle="handleToggle"
        @copy="handleCopy"
        @delete="handleDelete"
        @prev-page="currentPage--"
        @next-page="currentPage++"
      />

      <!-- Editor Section -->
      <PromptEditorPanel
        v-if="isEditorRoute"
        ref="editorRef"
        :mode="isCreateMode ? 'create' : 'edit'"
        :prompt="selectedPrompt"
        @close="closeEditor"
        @submit="handleSubmit"
      />
    </div>

    <!-- Preview Modal -->
    <PromptPreviewPanel
      v-if="previewPrompt"
      :prompt="previewPrompt"
      @close="closePreview"
      @edit="handleSelect"
      @copy="handleCopy"
    />
  </div>
</template>
