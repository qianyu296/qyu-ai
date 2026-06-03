import type { Prompt } from '@/types'
import { promptApi, type PromptSavePayload } from '@/api/prompts'
import { computed, ref } from 'vue'
import { normalizePromptCommand } from '@/utils/promptCommands'

const prompts = ref<Prompt[]>([])
const isLoaded = ref(false)
const isLoading = ref(false)
const error = ref('')

export function usePromptLibrary() {
  const activePrompts = computed(() => {
    return prompts.value.filter((prompt) => prompt.is_active)
  })

  async function loadPrompts(force = false) {
    if (isLoading.value) {
      return prompts.value
    }

    if (isLoaded.value && !force) {
      return prompts.value
    }

    isLoading.value = true
    error.value = ''

    try {
      prompts.value = await promptApi.list()
      isLoaded.value = true
      return prompts.value
    } catch (loadError) {
      error.value = loadError instanceof Error ? loadError.message : 'Failed to load prompts'
      return prompts.value
    } finally {
      isLoading.value = false
    }
  }

  async function getPromptByCommand(command: string) {
    const normalizedCommand = normalizePromptCommand(command)
    if (!normalizedCommand) {
      return null
    }

    const cached = prompts.value.find((prompt) => {
      return prompt.is_active && normalizePromptCommand(prompt.command) === normalizedCommand
    })
    if (cached) {
      return cached
    }

    try {
      const prompt = await promptApi.getByCommand(normalizedCommand)
      const existingIndex = prompts.value.findIndex((item) => item.id === prompt.id)
      if (existingIndex >= 0) {
        prompts.value.splice(existingIndex, 1, prompt)
      } else {
        prompts.value.unshift(prompt)
      }
      isLoaded.value = true
      return prompt
    } catch {
      return null
    }
  }

  async function createPrompt(payload: PromptSavePayload): Promise<Prompt> {
    const created = await promptApi.create(payload)
    prompts.value.unshift(created)
    return created
  }

  async function updatePrompt(id: string, payload: PromptSavePayload): Promise<Prompt> {
    const updated = await promptApi.update(id, payload)
    const index = prompts.value.findIndex((item) => item.id === id)
    if (index >= 0) {
      prompts.value.splice(index, 1, updated)
    }
    return updated
  }

  async function togglePrompt(id: string): Promise<void> {
    await promptApi.toggle(id)
    const prompt = prompts.value.find((item) => item.id === id)
    if (prompt) {
      prompt.is_active = !prompt.is_active
    }
  }

  async function deletePrompt(id: string): Promise<void> {
    await promptApi.remove(id)
    prompts.value = prompts.value.filter((item) => item.id !== id)
  }

  return {
    prompts,
    activePrompts,
    isLoaded,
    isLoading,
    error,
    loadPrompts,
    getPromptByCommand,
    createPrompt,
    updatePrompt,
    togglePrompt,
    deletePrompt,
  }
}
