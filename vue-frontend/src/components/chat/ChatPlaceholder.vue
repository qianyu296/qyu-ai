<script setup lang="ts">
import { computed } from 'vue'

const props = withDefaults(
  defineProps<{
    variant?: 'loading' | 'error' | 'empty'
    title: string
    description?: string
  }>(),
  {
    variant: 'empty',
    description: '',
  }
)

const icon = computed(() => {
  if (props.variant === 'loading') {
    return '...'
  }

  if (props.variant === 'error') {
    return '!'
  }

  return 'OW'
})
</script>

<template>
  <div class="flex min-h-full flex-1 items-center justify-center px-6 py-16">
    <div class="max-w-xl text-center">
      <div
        class="mx-auto flex h-14 w-14 items-center justify-center rounded-full border border-gray-200 bg-white text-sm font-semibold text-gray-700 dark:border-gray-800 dark:bg-gray-950 dark:text-gray-200"
      >
        {{ icon }}
      </div>
      <h2 class="mt-5 text-2xl font-semibold text-gray-900 dark:text-gray-100">
        {{ title }}
      </h2>
      <p v-if="description" class="mt-3 text-sm leading-7 text-gray-500 dark:text-gray-400">
        {{ description }}
      </p>
    </div>
  </div>
</template>
