<script setup lang="ts">
import { computed } from 'vue'

const props = withDefaults(
  defineProps<{
    src: string | null
    name?: string
    size?: 'sm' | 'md' | 'lg'
  }>(),
  {
    name: '',
    size: 'md',
  }
)

const initial = computed(() => props.name?.charAt(0).toUpperCase() || 'Q')
const shouldShowBrandMark = computed(() => !props.src && (!props.name || props.name === 'QYU.AI'))

const sizeClass = computed(() => {
  if (props.size === 'sm') {
    return 'h-6 w-6 text-xs'
  }

  if (props.size === 'lg') {
    return 'h-12 w-12 text-base'
  }

  return 'h-9 w-9 text-sm'
})
</script>

<template>
  <div
    :class="sizeClass"
    class="overflow-hidden rounded-full bg-gray-200 text-gray-700 dark:bg-gray-700 dark:text-gray-100"
  >
    <img v-if="src" :src="src" class="h-full w-full object-cover" />
    <img v-else-if="shouldShowBrandMark" src="/static/qyu-mark.svg" alt="QYU.AI" class="h-full w-full object-cover" />
    <span v-else class="flex h-full w-full items-center justify-center font-medium">
      {{ initial }}
    </span>
  </div>
</template>
