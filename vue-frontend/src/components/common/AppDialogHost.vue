<script setup lang="ts">
import { useDialogStore } from '@/stores/dialog'
import { computed, nextTick, watch } from 'vue'

const dialogStore = useDialogStore()

const isDanger = computed(() => dialogStore.tone === 'danger')

watch(
  () => dialogStore.isOpen,
  async (open) => {
    if (!open || dialogStore.kind !== 'prompt') {
      return
    }

    await nextTick()
    const input = document.getElementById('app-dialog-input') as HTMLInputElement | null
    input?.focus()
    input?.select()
  }
)
</script>

<template>
  <Teleport to="body">
    <Transition
      enter-active-class="transition duration-200 ease-out"
      enter-from-class="opacity-0"
      enter-to-class="opacity-100"
      leave-active-class="transition duration-150 ease-in"
      leave-from-class="opacity-100"
      leave-to-class="opacity-0"
    >
      <div
        v-if="dialogStore.isOpen"
        class="fixed inset-0 z-[120] flex items-center justify-center bg-slate-950/38 px-4 backdrop-blur-[3px]"
        @click.self="dialogStore.cancel()"
      >
        <Transition
          enter-active-class="transition duration-200 ease-out"
          enter-from-class="translate-y-2 scale-[0.98] opacity-0"
          enter-to-class="translate-y-0 scale-100 opacity-100"
          leave-active-class="transition duration-150 ease-in"
          leave-from-class="translate-y-0 scale-100 opacity-100"
          leave-to-class="translate-y-2 scale-[0.98] opacity-0"
        >
          <div
            class="w-full max-w-md rounded-[1.6rem] border border-white/70 bg-white/92 p-5 shadow-[0_24px_70px_rgba(15,23,42,0.22)] backdrop-blur-xl dark:border-gray-800/80 dark:bg-gray-950/92"
          >
            <div class="flex items-start gap-3">
              <div
                class="mt-0.5 flex h-10 w-10 shrink-0 items-center justify-center rounded-2xl"
                :class="isDanger
                  ? 'bg-red-50 text-red-500 dark:bg-red-950/40 dark:text-red-300'
                  : 'bg-blue-50 text-blue-600 dark:bg-blue-950/40 dark:text-blue-300'"
              >
                <svg v-if="isDanger" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" class="h-5 w-5">
                  <path d="M10.29 3.86 1.82 18a2 2 0 0 0 1.71 3h16.94a2 2 0 0 0 1.71-3L13.71 3.86a2 2 0 0 0-3.42 0Z" stroke-linecap="round" stroke-linejoin="round" />
                  <path d="M12 9v4M12 17h.01" stroke-linecap="round" stroke-linejoin="round" />
                </svg>
                <svg v-else viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" class="h-5 w-5">
                  <path d="M12 8.25h.008v.008H12V8.25ZM12 12h.008v.008H12V12ZM12 15.75h.008v.008H12v-.008ZM12 21a9 9 0 1 0 0-18 9 9 0 0 0 0 18Z" stroke-linecap="round" stroke-linejoin="round" />
                </svg>
              </div>

              <div class="min-w-0 flex-1">
                <div class="text-base font-semibold text-gray-950 dark:text-gray-100">
                  {{ dialogStore.title }}
                </div>
                <div v-if="dialogStore.description" class="mt-1 text-sm leading-6 text-gray-500 dark:text-gray-400">
                  {{ dialogStore.description }}
                </div>
              </div>
            </div>

            <div v-if="dialogStore.kind === 'prompt'" class="mt-4">
              <input
                id="app-dialog-input"
                v-model="dialogStore.inputValue"
                type="text"
                :placeholder="dialogStore.placeholder"
                class="w-full rounded-2xl border border-gray-300 bg-white px-4 py-3 text-sm text-gray-900 outline-none placeholder:text-gray-400 focus:border-blue-500 focus:ring-2 focus:ring-blue-500/20 dark:border-gray-700 dark:bg-gray-900 dark:text-gray-100 dark:placeholder:text-gray-500"
                @keydown.enter.prevent="dialogStore.submit()"
                @keydown.esc.prevent="dialogStore.cancel()"
              />
            </div>

            <div class="mt-5 flex justify-end gap-2">
              <button
                type="button"
                class="rounded-2xl border border-gray-300 px-4 py-2 text-sm font-medium text-gray-700 transition hover:border-gray-400 hover:bg-gray-50 dark:border-gray-700 dark:text-gray-200 dark:hover:bg-gray-900"
                @click="dialogStore.cancel()"
              >
                {{ dialogStore.cancelLabel }}
              </button>
              <button
                type="button"
                class="rounded-2xl px-4 py-2 text-sm font-medium text-white transition"
                :class="isDanger
                  ? 'bg-red-600 hover:bg-red-500'
                  : 'bg-blue-600 hover:bg-blue-500'"
                @click="dialogStore.submit()"
              >
                {{ dialogStore.confirmLabel }}
              </button>
            </div>
          </div>
        </Transition>
      </div>
    </Transition>
  </Teleport>
</template>
