<script setup lang="ts">
import { useBrandingStore } from '@/stores/branding'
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

const brandingStore = useBrandingStore()
const initial = computed(() => props.name?.charAt(0).toUpperCase() || 'Q')
const isLegacyDefaultAvatar = computed(() => props.src?.split('?')[0] === '/static/favicon.png')
const avatarSrc = computed(() => isLegacyDefaultAvatar.value ? null : props.src)
const shouldShowBrandMark = computed(() => isLegacyDefaultAvatar.value || (!avatarSrc.value && (!props.name || props.name === brandingStore.appName || props.name === 'QYU.AI')))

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
    <img v-if="avatarSrc" :src="avatarSrc" :alt="props.name || brandingStore.appName" class="h-full w-full object-cover" />
    <img v-else-if="shouldShowBrandMark" :src="brandingStore.defaultUserAvatarDisplayUrl" :alt="brandingStore.appName" class="h-full w-full object-cover" />
    <span v-else class="flex h-full w-full items-center justify-center font-medium">
      {{ initial }}
    </span>
  </div>
</template>
