<script setup lang="ts">
import { ref } from 'vue'

const props = withDefaults(
  defineProps<{
    accept?: string
    multiple?: boolean
    maxSize?: number
    compact?: boolean
    disabled?: boolean
  }>(),
  {
    accept: '',
    multiple: false,
    maxSize: 50,
    compact: false,
    disabled: false,
  }
)

const emit = defineEmits<{
  upload: [files: File[]]
  error: [message: string]
}>()

const fileInputRef = ref<HTMLInputElement | null>(null)
const isDragging = ref(false)

function openFilePicker() {
  if (props.disabled) {
    return
  }

  fileInputRef.value?.click()
}

function normalizeFiles(files: File[]) {
  const oversized = files.find((file) => file.size > props.maxSize * 1024 * 1024)
  if (oversized) {
    emit('error', `文件「${oversized.name}」超过 ${props.maxSize}MB 限制`)
    return []
  }

  return files
}

function emitFiles(fileList: FileList | null) {
  const files = normalizeFiles(Array.from(fileList ?? []))
  if (!files.length) {
    return
  }

  emit('upload', files)
}

function handleChange(event: Event) {
  const target = event.target as HTMLInputElement
  emitFiles(target.files)
  target.value = ''
}

function handleDrop(event: DragEvent) {
  isDragging.value = false

  if (props.disabled) {
    return
  }

  emitFiles(event.dataTransfer?.files ?? null)
}
</script>

<template>
  <div
    :class="[
      compact
        ? 'inline-flex'
        : 'rounded-2xl border-2 border-dashed border-gray-200 bg-gray-50/80 p-4 dark:border-gray-700 dark:bg-gray-900/60',
      isDragging && !compact ? 'border-blue-500 bg-blue-50/70 dark:bg-blue-950/20' : '',
    ]"
    @dragover.prevent="isDragging = true"
    @dragleave.prevent="isDragging = false"
    @drop.prevent="handleDrop"
  >
    <input
      ref="fileInputRef"
      :accept="accept"
      :multiple="multiple"
      :disabled="disabled"
      type="file"
      class="hidden"
      @change="handleChange"
    />

    <button
      v-if="compact"
      type="button"
      class="inline-flex h-9 w-9 items-center justify-center rounded-full text-lg text-gray-500 hover:bg-gray-100 hover:text-gray-900 disabled:cursor-not-allowed disabled:opacity-60 dark:text-gray-300 dark:hover:bg-gray-800 dark:hover:text-gray-100"
      :disabled="disabled"
      @click="openFilePicker"
    >
      +
    </button>

    <button
      v-else
      type="button"
      class="w-full rounded-xl px-3 py-2 text-sm text-gray-600 hover:text-blue-600 dark:text-gray-300 dark:hover:text-blue-300"
      :disabled="disabled"
      @click="openFilePicker"
    >
      点击或拖拽上传
    </button>
  </div>
</template>
