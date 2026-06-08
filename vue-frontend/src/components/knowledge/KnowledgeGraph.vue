<script setup lang="ts">
import type { GraphData, NodeData } from '@antv/g6'
import { Graph } from '@antv/g6'
import type { KnowledgeGraphNode, KnowledgeGraphResponse } from '@/types'
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'

const props = defineProps<{
  graph: KnowledgeGraphResponse | null
  loading?: boolean
  error?: string
  showDetails?: boolean
}>()

const emit = defineEmits<{
  'select-node': [node: KnowledgeGraphNode | null]
}>()

const containerRef = ref<HTMLDivElement | null>(null)
const graphInstance = ref<Graph | null>(null)
const selectedNodeId = ref('')
const viewportAnimation = {
  duration: 220,
  easing: 'ease-in-out',
}

const selectedNode = computed(() => {
  return props.graph?.nodes.find((node) => node.id === selectedNodeId.value) ?? props.graph?.nodes[0] ?? null
})

const graphStats = computed(() => ({
  files: props.graph?.nodes.filter((node) => node.type === 'file').length ?? 0,
  chunks: props.graph?.nodes.filter((node) => node.type === 'chunk').length ?? 0,
}))

function getNodeTone(type: string) {
  if (type === 'knowledge') {
    return {
      fill: '#eff6ff',
      stroke: '#2563eb',
      labelFill: '#0f172a',
      badgeFill: '#dbeafe',
      badgeTextFill: '#1d4ed8',
      panelClass: 'bg-blue-50 text-blue-700 ring-blue-100 dark:bg-blue-950/40 dark:text-blue-200 dark:ring-blue-900/50',
    }
  }

  if (type === 'file') {
    return {
      fill: '#ecfdf5',
      stroke: '#10b981',
      labelFill: '#0f172a',
      badgeFill: '#d1fae5',
      badgeTextFill: '#047857',
      panelClass: 'bg-emerald-50 text-emerald-700 ring-emerald-100 dark:bg-emerald-950/40 dark:text-emerald-200 dark:ring-emerald-900/50',
    }
  }

  return {
    fill: '#fffbeb',
    stroke: '#f59e0b',
    labelFill: '#334155',
    badgeFill: '#fef3c7',
    badgeTextFill: '#b45309',
    panelClass: 'bg-amber-50 text-amber-700 ring-amber-100 dark:bg-amber-950/40 dark:text-amber-200 dark:ring-amber-900/50',
  }
}

function getNodeSize(type: string) {
  if (type === 'knowledge') {
    return [180, 58]
  }
  if (type === 'file') {
    return [158, 50]
  }
  return [118, 38]
}

function getNodeKindLabel(type: string) {
  if (type === 'knowledge') {
    return '知识库'
  }
  if (type === 'file') {
    return '文件'
  }
  if (type === 'chunk') {
    return 'Chunk'
  }
  return type
}

function getNodeRelationCount(nodeId: string) {
  return props.graph?.edges.filter((edge) => edge.source === nodeId || edge.target === nodeId).length ?? 0
}

function emitSelectedNode() {
  emit('select-node', selectedNode.value)
}

function toDisplayValue(value: unknown) {
  if (value === null || value === undefined || value === '') {
    return '-'
  }
  if (typeof value === 'object') {
    return JSON.stringify(value)
  }
  return String(value)
}

function getNodeMetadata(node: KnowledgeGraphNode) {
  return Object.entries(node.data ?? {})
    .filter(([key]) => !['label', 'type', 'contentText'].includes(key))
    .slice(0, 8)
}

function getNodeBadgeText(node: KnowledgeGraphNode) {
  if (node.type === 'chunk') {
    const chunkNo = node.data?.chunk_no
    return chunkNo === null || chunkNo === undefined ? 'Chunk' : `#${String(chunkNo)}`
  }
  return getNodeKindLabel(node.type)
}

function toGraphData(response: KnowledgeGraphResponse): GraphData {
  return {
    nodes: response.nodes.map((node) => ({
      id: node.id,
      type: 'rect',
      data: {
        ...node.data,
        kind: node.type,
        label: node.label,
        badge: getNodeBadgeText(node),
        relationCount: getNodeRelationCount(node.id),
      },
    })),
    edges: response.edges.map((edge) => ({
      id: edge.id,
      source: edge.source,
      target: edge.target,
      data: {
        ...edge.data,
        kind: edge.type,
        label: edge.label,
      },
    })),
  }
}

function getKnowledgeNodeFromDatum(datum: NodeData) {
  const id = String(datum.id)
  return props.graph?.nodes.find((node) => node.id === id) ?? null
}

async function renderGraph() {
  if (!containerRef.value || !props.graph || !props.graph.nodes.length) {
    graphInstance.value?.destroy()
    graphInstance.value = null
    selectedNodeId.value = ''
    emit('select-node', null)
    return
  }

  const data = toGraphData(props.graph)
  selectedNodeId.value = selectedNodeId.value && props.graph.nodes.some((node) => node.id === selectedNodeId.value)
    ? selectedNodeId.value
    : props.graph.nodes[0].id

  graphInstance.value?.destroy()
  const instance = new Graph({
    container: containerRef.value,
    data,
    autoFit: 'view',
    animation: {
      duration: 260,
      easing: 'ease-in-out',
    },
    zoomRange: [0.35, 2.5],
    layout: {
      type: 'force',
      preventOverlap: true,
      nodeSize: (datum: NodeData) => getNodeSize(String(datum.data?.kind ?? 'chunk')),
      linkDistance: (edge: { source?: string; target?: string }) => (
        String(edge.source).startsWith('knowledge:') || String(edge.target).startsWith('knowledge:') ? 150 : 90
      ),
      nodeStrength: -180,
      edgeStrength: 0.62,
    },
    node: {
      style: (datum: NodeData) => {
        const sourceNode = getKnowledgeNodeFromDatum(datum)
        const kind = String(datum.data?.kind ?? sourceNode?.type ?? 'chunk')
        const tone = getNodeTone(kind)
        const selected = String(datum.id) === selectedNodeId.value

        return {
          size: getNodeSize(kind),
          fill: tone.fill,
          fillOpacity: 0.96,
          stroke: selected ? '#0f172a' : tone.stroke,
          lineWidth: selected ? 2.4 : 1.4,
          radius: kind === 'chunk' ? 12 : 16,
          shadowColor: 'rgba(15, 23, 42, 0.12)',
          shadowBlur: selected ? 18 : 10,
          shadowOffsetY: selected ? 8 : 4,
          cursor: 'pointer',
          labelText: String(datum.data?.label ?? sourceNode?.label ?? datum.id),
          labelFill: tone.labelFill,
          labelFontSize: kind === 'chunk' ? 11 : 12,
          labelFontWeight: kind === 'knowledge' ? 700 : 500,
          labelPlacement: 'center',
          labelMaxWidth: kind === 'chunk' ? 104 : 132,
          icon: false,
          badges: [
            {
              text: String(datum.data?.badge ?? getNodeKindLabel(kind)),
              placement: 'right-top',
              fill: tone.badgeFill,
              stroke: 'transparent',
              textFill: tone.badgeTextFill,
              fontSize: 9,
              fontWeight: 700,
              padding: [3, 6],
              radius: 8,
            },
          ],
          halo: selected,
          haloStroke: '#2563eb',
          haloLineWidth: 16,
          haloStrokeOpacity: 0.16,
        }
      },
      state: {
        selected: (datum: NodeData) => {
          const sourceNode = getKnowledgeNodeFromDatum(datum)
          const kind = String(datum.data?.kind ?? sourceNode?.type ?? 'chunk')

          return {
            halo: true,
            haloStroke: '#2563eb',
            haloLineWidth: 18,
            haloStrokeOpacity: 0.2,
            labelFontWeight: 700,
            labelFill: '#0f172a',
            lineWidth: 2.8,
            stroke: '#0f172a',
            shadowBlur: 22,
            shadowOffsetY: 10,
          }
        },
        active: {
          lineWidth: 2,
          stroke: '#2563eb',
        },
      },
      animation: {
        enter: [
          {
            fields: ['opacity'],
            duration: 220,
            easing: 'ease-out',
          },
          {
            fields: ['size'],
            duration: 260,
            easing: 'ease-out',
          },
        ],
        update: [
          {
            fields: ['size', 'lineWidth', 'haloLineWidth', 'haloStrokeOpacity', 'labelFontWeight'],
            duration: 220,
            easing: 'ease-in-out',
          },
          {
            fields: ['x', 'y'],
            duration: 260,
            easing: 'ease-in-out',
          },
        ],
      },
    },
    edge: {
      type: 'line',
      style: (datum: { data?: Record<string, unknown> }) => {
        const isManual = datum.data?.manual === true
        return {
          stroke: isManual ? '#4f46e5' : '#cbd5e1',
          lineWidth: isManual ? 1.8 : 1.1,
          lineDash: isManual ? [6, 4] : undefined,
          endArrow: true,
          endArrowFill: isManual ? '#4f46e5' : '#cbd5e1',
          endArrowStroke: isManual ? '#4f46e5' : '#cbd5e1',
          labelText: isManual ? String(datum.data?.label ?? datum.data?.relation_type ?? 'related') : '',
          labelFill: '#4f46e5',
          labelFontSize: 10,
          labelBackground: true,
          labelBackgroundFill: '#eef2ff',
          labelBackgroundRadius: 6,
          labelBackgroundPadding: [2, 5],
        }
      },
      state: {
        selected: {
          stroke: '#2563eb',
          lineWidth: 2.2,
        },
      },
      animation: {
        enter: [
          {
            fields: ['opacity'],
            duration: 220,
            easing: 'ease-out',
          },
        ],
        update: [
          {
            fields: ['lineWidth', 'stroke'],
            duration: 180,
            easing: 'ease-in-out',
          },
        ],
      },
    },
    behaviors: [
      'drag-canvas',
      {
        type: 'zoom-canvas',
        animation: viewportAnimation,
      },
      'drag-element',
      {
        type: 'hover-activate',
        state: 'active',
        animation: true,
      },
      {
        type: 'click-select',
        key: 'click-select',
        state: 'selected',
        animation: true,
      },
    ],
  })

  instance.on('node:click', (event: { target?: { id?: string } }) => {
    const nodeId = event.target?.id
    if (nodeId) {
      selectedNodeId.value = String(nodeId)
      emitSelectedNode()
      void instance.focusElement(String(nodeId), viewportAnimation)
    }
  })

  graphInstance.value = instance
  await instance.render()
  emitSelectedNode()
  await instance.fitView({ padding: 36 }, viewportAnimation)
}

function fitGraphView() {
  void graphInstance.value?.fitView({ padding: 36 }, viewportAnimation)
}

function zoomGraphBy(ratio: number) {
  void graphInstance.value?.zoomBy(ratio, viewportAnimation)
}

function resetGraphZoom() {
  void graphInstance.value?.zoomTo(1, viewportAnimation)
}

watch(
  () => props.graph,
  () => {
    void nextTick(renderGraph)
  },
  { deep: true, immediate: true }
)

watch(selectedNode, () => {
  emitSelectedNode()
})

onBeforeUnmount(() => {
  graphInstance.value?.destroy()
})

onMounted(() => {
  void nextTick(renderGraph)
})
</script>

<template>
  <div class="overflow-hidden rounded-2xl border border-gray-200 bg-white dark:border-gray-800 dark:bg-gray-950/80">
    <div class="flex flex-wrap items-center justify-between gap-3 border-b border-gray-200 px-4 py-3 dark:border-gray-800">
      <div class="flex flex-wrap items-center gap-2 text-xs">
        <span class="rounded-full bg-gray-100 px-2.5 py-1 font-medium text-gray-600 dark:bg-gray-800 dark:text-gray-300">
          {{ graph?.nodes.length ?? 0 }} 节点
        </span>
        <span class="rounded-full bg-gray-100 px-2.5 py-1 font-medium text-gray-600 dark:bg-gray-800 dark:text-gray-300">
          {{ graph?.edges.length ?? 0 }} 关系
        </span>
        <span class="rounded-full bg-emerald-50 px-2.5 py-1 font-medium text-emerald-700 dark:bg-emerald-950/40 dark:text-emerald-200">
          {{ graphStats.files }} 文件
        </span>
        <span class="rounded-full bg-amber-50 px-2.5 py-1 font-medium text-amber-700 dark:bg-amber-950/40 dark:text-amber-200">
          {{ graphStats.chunks }} chunks
        </span>
      </div>

      <div class="flex items-center rounded-xl border border-gray-300 bg-white p-1 shadow-sm dark:border-gray-700 dark:bg-gray-950">
        <button
          type="button"
          class="inline-flex h-8 w-8 items-center justify-center rounded-lg text-gray-600 transition hover:bg-gray-100 hover:text-blue-600 disabled:cursor-not-allowed disabled:opacity-50 dark:text-gray-300 dark:hover:bg-gray-900 dark:hover:text-blue-300"
          :disabled="loading || !graph?.nodes.length"
          title="缩小"
          @click="zoomGraphBy(0.82)"
        >
          <svg viewBox="0 0 20 20" fill="none" stroke="currentColor" stroke-width="1.8" class="h-4 w-4">
            <path d="M5 10h10" stroke-linecap="round" />
          </svg>
        </button>
        <button
          type="button"
          class="inline-flex h-8 w-8 items-center justify-center rounded-lg text-gray-600 transition hover:bg-gray-100 hover:text-blue-600 disabled:cursor-not-allowed disabled:opacity-50 dark:text-gray-300 dark:hover:bg-gray-900 dark:hover:text-blue-300"
          :disabled="loading || !graph?.nodes.length"
          title="放大"
          @click="zoomGraphBy(1.18)"
        >
          <svg viewBox="0 0 20 20" fill="none" stroke="currentColor" stroke-width="1.8" class="h-4 w-4">
            <path d="M10 5v10M5 10h10" stroke-linecap="round" />
          </svg>
        </button>
        <button
          type="button"
          class="inline-flex h-8 w-8 items-center justify-center rounded-lg text-gray-600 transition hover:bg-gray-100 hover:text-blue-600 disabled:cursor-not-allowed disabled:opacity-50 dark:text-gray-300 dark:hover:bg-gray-900 dark:hover:text-blue-300"
          :disabled="loading || !graph?.nodes.length"
          title="重置缩放"
          @click="resetGraphZoom"
        >
          <svg viewBox="0 0 20 20" fill="none" stroke="currentColor" stroke-width="1.7" class="h-4 w-4">
            <path d="M5.5 7.5A5 5 0 1 1 5 12" stroke-linecap="round" />
            <path d="M5.5 4.75V7.5H8.25" stroke-linecap="round" stroke-linejoin="round" />
          </svg>
        </button>
        <button
          type="button"
          class="inline-flex h-8 items-center gap-1.5 rounded-lg px-2.5 text-xs font-medium text-gray-700 transition hover:bg-gray-100 hover:text-blue-600 disabled:cursor-not-allowed disabled:opacity-50 dark:text-gray-200 dark:hover:bg-gray-900 dark:hover:text-blue-300"
          :disabled="loading || !graph?.nodes.length"
          title="适配视图"
          @click="fitGraphView"
        >
          <svg viewBox="0 0 20 20" fill="none" stroke="currentColor" stroke-width="1.7" class="h-4 w-4">
            <path d="M4.5 8V4.5H8M12 4.5h3.5V8M15.5 12v3.5H12M8 15.5H4.5V12" stroke-linecap="round" stroke-linejoin="round" />
          </svg>
          适配
        </button>
      </div>
    </div>

    <div v-if="loading" class="flex h-[28rem] items-center justify-center text-sm text-gray-500 dark:text-gray-400">
      正在加载知识节点...
    </div>

    <div v-else-if="error" class="m-4 rounded-2xl bg-red-50 px-4 py-3 text-sm text-red-600 dark:bg-red-950/40 dark:text-red-300">
      {{ error }}
    </div>

    <div v-else-if="!graph?.nodes.length" class="flex h-[28rem] items-center justify-center px-6 text-center text-sm text-gray-500 dark:text-gray-400">
      当前知识库还没有可视化节点。添加文件并完成索引后，会在这里看到知识库、文件和 chunk 的关系。
    </div>

    <div
      v-else
      class="grid min-h-[28rem] grid-cols-1"
      :class="showDetails !== false ? 'lg:grid-cols-[minmax(0,1fr)_18rem]' : ''"
    >
      <div ref="containerRef" class="h-[28rem] min-w-0 bg-slate-50 dark:bg-slate-950"></div>

      <aside
        v-if="showDetails !== false"
        class="border-t border-gray-200 bg-white p-4 dark:border-gray-800 dark:bg-gray-950/90 lg:border-l lg:border-t-0"
      >
        <div v-if="selectedNode" class="space-y-4">
          <div>
            <span
              class="inline-flex rounded-full px-2.5 py-1 text-xs font-medium ring-1"
              :class="getNodeTone(selectedNode.type).panelClass"
            >
              {{ getNodeKindLabel(selectedNode.type) }}
            </span>
            <h4 class="mt-3 break-words text-sm font-semibold leading-6 text-gray-950 dark:text-gray-100">
              {{ selectedNode.label }}
            </h4>
            <p class="mt-2 break-all text-[11px] leading-5 text-gray-400 dark:text-gray-500">
              {{ selectedNode.id }}
            </p>
          </div>

          <dl class="space-y-2">
            <div
              v-for="[key, value] in getNodeMetadata(selectedNode)"
              :key="key"
              class="rounded-xl bg-gray-50 px-3 py-2 dark:bg-gray-900"
            >
              <dt class="text-[11px] font-medium uppercase text-gray-400 dark:text-gray-500">{{ key }}</dt>
              <dd class="mt-1 max-h-20 overflow-hidden break-words text-xs leading-5 text-gray-700 dark:text-gray-200">
                {{ toDisplayValue(value) }}
              </dd>
            </div>
          </dl>
        </div>
      </aside>
    </div>
  </div>
</template>
