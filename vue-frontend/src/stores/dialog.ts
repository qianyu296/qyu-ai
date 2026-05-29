import { defineStore } from 'pinia'
import { ref } from 'vue'

type DialogKind = 'confirm' | 'prompt'

interface ConfirmDialogOptions {
  title: string
  description?: string
  confirmLabel?: string
  cancelLabel?: string
  tone?: 'default' | 'danger'
}

interface PromptDialogOptions extends ConfirmDialogOptions {
  placeholder?: string
  initialValue?: string
}

export const useDialogStore = defineStore('dialog', () => {
  const isOpen = ref(false)
  const kind = ref<DialogKind>('confirm')
  const title = ref('')
  const description = ref('')
  const confirmLabel = ref('确认')
  const cancelLabel = ref('取消')
  const tone = ref<'default' | 'danger'>('default')
  const placeholder = ref('')
  const inputValue = ref('')

  let resolver: ((value: boolean | string | null) => void) | null = null

  function reset() {
    isOpen.value = false
    kind.value = 'confirm'
    title.value = ''
    description.value = ''
    confirmLabel.value = '确认'
    cancelLabel.value = '取消'
    tone.value = 'default'
    placeholder.value = ''
    inputValue.value = ''
    resolver = null
  }

  function closeWith(value: boolean | string | null) {
    resolver?.(value)
    reset()
  }

  function confirm(options: ConfirmDialogOptions) {
    if (resolver) {
      closeWith(false)
    }

    isOpen.value = true
    kind.value = 'confirm'
    title.value = options.title
    description.value = options.description ?? ''
    confirmLabel.value = options.confirmLabel ?? '确认'
    cancelLabel.value = options.cancelLabel ?? '取消'
    tone.value = options.tone ?? 'default'

    return new Promise<boolean>((resolve) => {
      resolver = (value) => resolve(value === true)
    })
  }

  function prompt(options: PromptDialogOptions) {
    if (resolver) {
      closeWith(null)
    }

    isOpen.value = true
    kind.value = 'prompt'
    title.value = options.title
    description.value = options.description ?? ''
    confirmLabel.value = options.confirmLabel ?? '确认'
    cancelLabel.value = options.cancelLabel ?? '取消'
    tone.value = options.tone ?? 'default'
    placeholder.value = options.placeholder ?? ''
    inputValue.value = options.initialValue ?? ''

    return new Promise<string | null>((resolve) => {
      resolver = (value) => resolve(typeof value === 'string' ? value : null)
    })
  }

  function cancel() {
    closeWith(kind.value === 'confirm' ? false : null)
  }

  function submit() {
    if (kind.value === 'prompt') {
      closeWith(inputValue.value)
      return
    }

    closeWith(true)
  }

  return {
    isOpen,
    kind,
    title,
    description,
    confirmLabel,
    cancelLabel,
    tone,
    placeholder,
    inputValue,
    confirm,
    prompt,
    cancel,
    submit,
  }
})
