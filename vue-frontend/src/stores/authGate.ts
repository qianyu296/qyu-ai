import { defineStore } from 'pinia'
import { ref } from 'vue'

interface SignInOptions {
  title?: string
  description?: string
}

export const useAuthGateStore = defineStore('authGate', () => {
  const isOpen = ref(false)
  const title = ref('')
  const description = ref('')
  let resolver: ((signedIn: boolean) => void) | null = null

  function requestSignIn(options: SignInOptions = {}) {
    title.value = options.title ?? ''
    description.value = options.description ?? ''
    isOpen.value = true

    return new Promise<boolean>((resolve) => {
      resolver?.(false)
      resolver = resolve
    })
  }

  function resolve(signedIn: boolean) {
    isOpen.value = false
    resolver?.(signedIn)
    resolver = null
  }

  function close() {
    resolve(false)
  }

  function complete() {
    resolve(true)
  }

  return {
    isOpen,
    title,
    description,
    requestSignIn,
    close,
    complete,
  }
})
