<script lang="ts">
import DOMPurify from 'dompurify'

let mermaidModulePromise: Promise<typeof import('mermaid')> | null = null
let mermaidInitialized = false

async function getMermaid() {
  if (!mermaidModulePromise) {
    mermaidModulePromise = import('mermaid')
  }

  const module = await mermaidModulePromise

  if (!mermaidInitialized) {
    module.default.initialize({
      startOnLoad: false,
      securityLevel: 'strict',
      theme: 'default',
    })
    mermaidInitialized = true
  }

  return module.default
}
</script>

<script setup lang="ts">
import { useMarkdown } from '@/composables/useMarkdown'
import { computed, nextTick, onMounted, ref, watch } from 'vue'

const props = withDefaults(
  defineProps<{
    content: string
    streaming?: boolean
  }>(),
  {
    streaming: false,
  }
)

const emit = defineEmits<{
  openImage: [payload: { src: string, alt?: string }]
}>()

const { render, renderSafe } = useMarkdown()
const root = ref<HTMLDivElement | null>(null)
let mermaidRenderId = 0

const renderedHtml = computed(() => {
  return props.streaming ? renderSafe(props.content) : render(props.content)
})

async function copyText(text: string) {
  if (navigator.clipboard?.writeText) {
    await navigator.clipboard.writeText(text)
    return
  }

  const textarea = document.createElement('textarea')
  textarea.value = text
  textarea.style.position = 'fixed'
  textarea.style.opacity = '0'
  document.body.appendChild(textarea)
  textarea.select()
  document.execCommand('copy')
  textarea.remove()
}

async function handleClick(event: MouseEvent) {
  const target = event.target
  if (!(target instanceof HTMLElement)) {
    return
  }

  const image = target.closest<HTMLImageElement>('img')
  if (image?.src) {
    event.preventDefault()
    emit('openImage', {
      src: image.src,
      alt: image.alt || undefined,
    })
    return
  }

  const button = target.closest<HTMLButtonElement>('[data-copy-code]')
  if (!button) {
    return
  }

  const block = button.closest('.markdown-code-block')
  const code = block?.querySelector('code')?.textContent
  if (!code) {
    return
  }

  const previousText = button.textContent ?? '复制代码'
  try {
    await copyText(code)
    button.textContent = '已复制'
    window.setTimeout(() => {
      button.textContent = previousText
    }, 1200)
  } catch {
    button.textContent = '复制失败'
    window.setTimeout(() => {
      button.textContent = previousText
    }, 1200)
  }
}

async function renderMermaidBlocks() {
  await nextTick()

  const element = root.value
  if (!element) {
    return
  }

  const blocks = Array.from(element.querySelectorAll<HTMLElement>('.mermaid:not([data-rendered])'))
  if (!blocks.length) {
    return
  }

  const mermaid = await getMermaid()

  for (const block of blocks) {
    const source = block.textContent?.trim()
    if (!source) {
      continue
    }

    try {
      const id = `mermaid-${Date.now()}-${mermaidRenderId++}`
      const result = await mermaid.render(id, source)
      block.innerHTML = DOMPurify.sanitize(result.svg, {
        USE_PROFILES: {
          svg: true,
        },
      })
      block.dataset.rendered = 'true'
      block.removeAttribute('data-processed')
    } catch {
      block.classList.add('mermaid-error')
    }
  }
}

watch(renderedHtml, () => {
  void renderMermaidBlocks()
})

onMounted(() => {
  void renderMermaidBlocks()
})
</script>

<template>
  <div
    ref="root"
    class="markdown-renderer prose prose-sm max-w-none overflow-x-hidden text-gray-900 dark:prose-invert dark:text-gray-100"
    @click="handleClick"
    v-html="renderedHtml"
  ></div>
</template>

<style scoped>
:deep(.markdown-renderer) {
  overflow-wrap: anywhere;
}

:deep(.markdown-renderer .markdown-table-block) {
  width: 100%;
  max-width: 100%;
  overflow-x: auto;
}

:deep(.markdown-renderer table) {
  width: 100%;
}

:deep(.markdown-renderer pre) {
  max-width: 100%;
  overflow-x: auto;
}

:deep(.markdown-renderer .markdown-code-block) {
  max-width: 100%;
  overflow: hidden;
}
</style>
