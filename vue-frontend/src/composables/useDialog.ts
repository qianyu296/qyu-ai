import { useDialogStore } from '@/stores/dialog'

export function useDialog() {
  const dialogStore = useDialogStore()

  return {
    confirm: dialogStore.confirm,
    prompt: dialogStore.prompt,
  }
}
