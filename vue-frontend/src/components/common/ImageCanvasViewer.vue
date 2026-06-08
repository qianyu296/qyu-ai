<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'

const props = defineProps<{
  open: boolean
  src: string
  alt?: string
}>()

const emit = defineEmits<{
  close: []
}>()

const scale = ref(1)
const offsetX = ref(0)
const offsetY = ref(0)
const isDragging = ref(false)
const isDownloading = ref(false)
const dragStart = ref({ x: 0, y: 0, offsetX: 0, offsetY: 0 })
const stage = ref<HTMLDivElement | null>(null)

const imageStyle = computed(() => ({
  transform: `translate3d(${offsetX.value}px, ${offsetY.value}px, 0) scale(${scale.value})`,
}))

const scalePercent = computed(() => `${Math.round(scale.value * 100)}%`)

function clampScale(value: number) {
  return Math.min(5, Math.max(0.2, value))
}

function resetView() {
  scale.value = 1
  offsetX.value = 0
  offsetY.value = 0
}

function zoomBy(delta: number) {
  scale.value = clampScale(Number((scale.value + delta).toFixed(2)))
}

function fitToScreen() {
  resetView()
}

function close() {
  emit('close')
}

function handleWheel(event: WheelEvent) {
  event.preventDefault()
  zoomBy(event.deltaY > 0 ? -0.12 : 0.12)
}

function handlePointerDown(event: PointerEvent) {
  if (event.button !== 0) {
    return
  }
  isDragging.value = true
  dragStart.value = {
    x: event.clientX,
    y: event.clientY,
    offsetX: offsetX.value,
    offsetY: offsetY.value,
  }
  stage.value?.setPointerCapture(event.pointerId)
}

function handlePointerMove(event: PointerEvent) {
  if (!isDragging.value) {
    return
  }
  offsetX.value = dragStart.value.offsetX + event.clientX - dragStart.value.x
  offsetY.value = dragStart.value.offsetY + event.clientY - dragStart.value.y
}

function handlePointerUp(event: PointerEvent) {
  isDragging.value = false
  stage.value?.releasePointerCapture(event.pointerId)
}

function handleKeydown(event: KeyboardEvent) {
  if (!props.open) {
    return
  }
  if (event.key === 'Escape') {
    close()
  }
  if ((event.ctrlKey || event.metaKey) && ['+', '='].includes(event.key)) {
    event.preventDefault()
    zoomBy(0.15)
  }
  if ((event.ctrlKey || event.metaKey) && event.key === '-') {
    event.preventDefault()
    zoomBy(-0.15)
  }
  if ((event.ctrlKey || event.metaKey) && event.key === '0') {
    event.preventDefault()
    resetView()
  }
}

function triggerDownload(href: string) {
  const link = document.createElement('a')
  link.href = href
  link.download = imageFilename.value
  link.rel = 'noreferrer'
  document.body.appendChild(link)
  link.click()
  link.remove()
}

async function downloadImage() {
  if (!props.src || isDownloading.value) {
    return
  }

  isDownloading.value = true
  let objectUrl = ''
  try {
    if (props.src.startsWith('data:image/')) {
      triggerDownload(props.src)
      return
    }

    const response = await fetch(props.src, {
      mode: 'cors',
      credentials: 'omit',
    })
    if (!response.ok) {
      throw new Error(`HTTP ${response.status}`)
    }
    const blob = await response.blob()
    objectUrl = URL.createObjectURL(blob)
    triggerDownload(objectUrl)
  } catch {
    window.open(props.src, '_blank', 'noopener,noreferrer')
  } finally {
    if (objectUrl) {
      window.setTimeout(() => URL.revokeObjectURL(objectUrl), 1000)
    }
    isDownloading.value = false
  }
}

const imageFilename = computed(() => {
  if (props.src.startsWith('data:image/')) {
    const mime = props.src.slice('data:image/'.length, props.src.indexOf(';'))
    return `qyu-image.${mime || 'png'}`
  }
  try {
    const url = new URL(props.src)
    const pathname = url.pathname.split('/').filter(Boolean).at(-1)
    return pathname || 'qyu-image.png'
  } catch {
    return 'qyu-image.png'
  }
})

watch(
  () => props.open,
  async (open) => {
    if (open) {
      resetView()
      await nextTick()
      stage.value?.focus()
      document.body.style.overflow = 'hidden'
    } else {
      document.body.style.overflow = ''
    }
  }
)

onMounted(() => {
  window.addEventListener('keydown', handleKeydown)
})

onBeforeUnmount(() => {
  window.removeEventListener('keydown', handleKeydown)
  document.body.style.overflow = ''
})
</script>

<template>
  <Teleport to="body">
    <Transition name="image-canvas">
      <div
        v-if="open"
        class="fixed inset-0 z-[9999] flex bg-[#f7f8fb] text-gray-900 backdrop-blur-xl dark:bg-gray-950 dark:text-gray-100"
        role="dialog"
        aria-modal="true"
        aria-label="图片画布预览"
      >
        <div class="pointer-events-none absolute inset-x-0 top-0 z-20 bg-gradient-to-b from-white via-white/96 to-white/0 pb-12 dark:from-gray-950 dark:via-gray-950/96 dark:to-gray-950/0">
          <div class="pointer-events-auto flex items-center justify-between gap-3 px-4 py-3 md:px-6">
            <div class="min-w-0">
              <p class="text-sm font-semibold tracking-tight">图片画布</p>
              <p class="truncate text-xs text-gray-500 dark:text-gray-400">{{ imageFilename }}</p>
            </div>

            <div class="flex items-center gap-2">
              <div class="hidden items-center rounded-full border border-gray-200 bg-white/90 p-1 shadow-sm dark:border-gray-800 dark:bg-gray-900/90 sm:flex">
                <button
                  type="button"
                  class="flex h-9 w-9 items-center justify-center rounded-full text-gray-600 transition hover:bg-gray-100 hover:text-gray-950 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-blue-500/30 dark:text-gray-300 dark:hover:bg-gray-800 dark:hover:text-white"
                  aria-label="缩小"
                  @click="zoomBy(-0.15)"
                >
                  <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" class="h-4 w-4">
                    <path stroke-linecap="round" d="M5 12h14" />
                  </svg>
                </button>
                <button
                  type="button"
                  class="h-9 min-w-16 rounded-full px-3 text-xs font-semibold text-gray-600 transition hover:bg-gray-100 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-blue-500/30 dark:text-gray-300 dark:hover:bg-gray-800"
                  @click="fitToScreen"
                >
                  {{ scalePercent }}
                </button>
                <button
                  type="button"
                  class="flex h-9 w-9 items-center justify-center rounded-full text-gray-600 transition hover:bg-gray-100 hover:text-gray-950 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-blue-500/30 dark:text-gray-300 dark:hover:bg-gray-800 dark:hover:text-white"
                  aria-label="放大"
                  @click="zoomBy(0.15)"
                >
                  <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" class="h-4 w-4">
                    <path stroke-linecap="round" d="M12 5v14M5 12h14" />
                  </svg>
                </button>
              </div>

              <button
                type="button"
                :disabled="isDownloading"
                class="flex h-10 items-center gap-2 rounded-full border border-gray-200 bg-white px-4 text-sm font-medium text-gray-700 shadow-sm transition hover:bg-gray-50 hover:text-gray-950 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-blue-500/30 dark:border-gray-800 dark:bg-gray-900 dark:text-gray-200 dark:hover:bg-gray-800"
                :class="isDownloading ? 'cursor-wait opacity-60' : ''"
                @click="downloadImage"
              >
                <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.1" class="h-4 w-4">
                  <path stroke-linecap="round" stroke-linejoin="round" d="M12 3v12m0 0 4-4m-4 4-4-4M4 17v1.5A2.5 2.5 0 0 0 6.5 21h11a2.5 2.5 0 0 0 2.5-2.5V17" />
                </svg>
                <span class="hidden sm:inline">{{ isDownloading ? '下载中' : '下载' }}</span>
              </button>

              <button
                type="button"
                class="flex h-10 w-10 items-center justify-center rounded-full border border-gray-200 bg-white text-gray-600 shadow-sm transition hover:bg-gray-50 hover:text-gray-950 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-blue-500/30 dark:border-gray-800 dark:bg-gray-900 dark:text-gray-300 dark:hover:bg-gray-800 dark:hover:text-white"
                aria-label="关闭图片画布"
                @click="close"
              >
                <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" class="h-5 w-5">
                  <path stroke-linecap="round" stroke-linejoin="round" d="M6 6l12 12M18 6 6 18" />
                </svg>
              </button>
            </div>
          </div>
        </div>

        <div
          ref="stage"
          class="relative flex h-full w-full cursor-grab select-none items-center justify-center overflow-hidden px-4 pb-20 pt-24 outline-none active:cursor-grabbing md:px-10"
          tabindex="0"
          @wheel="handleWheel"
          @pointerdown="handlePointerDown"
          @pointermove="handlePointerMove"
          @pointerup="handlePointerUp"
          @pointercancel="handlePointerUp"
          @dblclick="fitToScreen"
        >
          <div class="absolute inset-0 bg-[radial-gradient(circle_at_center,rgba(15,23,42,0.08)_1px,transparent_1px)] [background-size:24px_24px] opacity-50 dark:opacity-20"></div>
          <img
            :src="src"
            :alt="alt || '预览图片'"
            class="relative max-h-full max-w-full rounded-[1.4rem] bg-white object-contain shadow-[0_26px_90px_rgba(15,23,42,0.22)] ring-1 ring-black/5 transition-transform duration-75 ease-out dark:bg-gray-900 dark:ring-white/10"
            :style="imageStyle"
            draggable="false"
          />
        </div>

        <div class="pointer-events-none absolute inset-x-0 bottom-0 flex justify-center px-4 pb-4">
          <div class="pointer-events-auto flex items-center gap-1 rounded-full border border-gray-200 bg-white/92 p-1 shadow-lg shadow-gray-950/10 backdrop-blur dark:border-gray-800 dark:bg-gray-900/92 sm:hidden">
            <button type="button" class="h-10 rounded-full px-4 text-sm font-semibold" @click="zoomBy(-0.15)">缩小</button>
            <button type="button" class="h-10 rounded-full bg-gray-100 px-4 text-sm font-semibold dark:bg-gray-800" @click="fitToScreen">{{ scalePercent }}</button>
            <button type="button" class="h-10 rounded-full px-4 text-sm font-semibold" @click="zoomBy(0.15)">放大</button>
          </div>
        </div>
      </div>
    </Transition>
  </Teleport>
</template>

<style scoped>
.image-canvas-enter-active,
.image-canvas-leave-active {
  transition: opacity 180ms ease;
}

.image-canvas-enter-from,
.image-canvas-leave-to {
  opacity: 0;
}

@media (prefers-reduced-motion: reduce) {
  .image-canvas-enter-active,
  .image-canvas-leave-active,
  img {
    transition: none;
  }
}
</style>
