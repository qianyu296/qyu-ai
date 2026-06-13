<script setup lang="ts">
import { fileApi } from '@/api/files'
import { knowledgeApi } from '@/api/knowledge'
import AppSelect from '@/components/common/AppSelect.vue'
import KnowledgeGraph from '@/components/knowledge/KnowledgeGraph.vue'
import { useDialog } from '@/composables/useDialog'
import WorkspaceTopNav from '@/components/layout/WorkspaceTopNav.vue'
import { useMembershipStore } from '@/stores/membership'
import type {
  ApiError,
  FileRecord,
  KnowledgeBase,
  KnowledgeChunkItem,
  KnowledgeFile,
  KnowledgeGraphNode,
  KnowledgeGraphResponse,
  KnowledgeRelation,
  RetrievalDebugQueryResponse,
  RetrievalDebugQueryResultItem,
} from '@/types'
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { toast } from 'vue-sonner'

const knowledgeBases = ref<KnowledgeBase[]>([])
const selectedKnowledgeId = ref('')
const selectedKnowledge = ref<KnowledgeBase | null>(null)
const knowledgeFiles = ref<KnowledgeFile[]>([])
const knowledgeChunks = ref<KnowledgeChunkItem[]>([])
const knowledgeGraph = ref<KnowledgeGraphResponse | null>(null)
const knowledgeRelations = ref<KnowledgeRelation[]>([])
const selectedGraphNode = ref<KnowledgeGraphNode | null>(null)
const uploadedFiles = ref<FileRecord[]>([])
const fileCounts = ref<Record<string, number>>({})

const isLoading = ref(true)
const isLoadingDetail = ref(false)
const isLoadingChunks = ref(false)
const isLoadingGraph = ref(false)
const isRunningRetrievalDebug = ref(false)
const isSaving = ref(false)
const isUploading = ref(false)
const isReindexing = ref(false)
const isSavingRelation = ref(false)
const deletingRelationIds = ref<string[]>([])
const retryingFileIds = ref<string[]>([])
const loadError = ref('')
const detailError = ref('')
const chunkError = ref('')
const graphError = ref('')
const relationError = ref('')
const retrievalDebugError = ref('')
const searchQuery = ref('')
const showCreateForm = ref(false)
const isDrawerOpen = ref(false)
const isDragOver = ref(false)
const selectedFileId = ref('')
const activeKnowledgeTab = ref<'graph' | 'list' | 'overview' | 'evaluation'>('graph')
const activeKnowledgeStat = ref<'all' | 'files' | 'indexed' | 'failed' | 'chunks'>('all')
const knowledgeFileStatusFilter = ref<'all' | 'indexed' | 'failed'>('all')
const showGraphChunks = ref(false)
const graphChunkLimit = ref(50)
const retrievalDebugQuery = ref('')
const retrievalDebugTopK = ref(6)
const retrievalDebugResult = ref<RetrievalDebugQueryResponse | null>(null)
const expandedChunkIds = ref<Set<string>>(new Set())
const isRunningRetrievalEval = ref(false)
const retrievalEvalError = ref('')
const retrievalEvalRawCases = ref([
  '查一下任务书里面有什么东西',
  '帮我查一下仓库管理模块的用例|任务书|仓库管理员用例',
  '入库管理有哪些操作',
].join('\n'))
const retrievalEvalResults = ref<RetrievalEvalResult[]>([])
const INDEX_POLL_INTERVAL_MS = 3000
const INDEX_POLL_MAX_MS = 10 * 60 * 1000
let indexPollingTimer: number | undefined
let indexPollingStartedAt = 0

interface RetrievalEvalCase {
  id: string
  query: string
  expectedFilename: string
  expectedSection: string
}

interface RetrievalEvalResult extends RetrievalEvalCase {
  response: RetrievalDebugQueryResponse | null
  elapsedMs: number
  error: string
  filenameHit: boolean | null
  sectionHit: boolean | null
  topScore: number | null
}

const { t } = useI18n()
const { confirm } = useDialog()
const membershipStore = useMembershipStore()

const createForm = ref({
  name: '',
  description: '',
})

const detailForm = ref({
  name: '',
  description: '',
})

const relationForm = ref({
  source_node_id: '',
  target_node_id: '',
  relation_type: 'related',
  description: '',
})

const relationTypeOptions = [
  { label: '关联', value: 'related' },
  { label: '引用', value: 'references' },
  { label: '依赖', value: 'depends_on' },
  { label: '相似', value: 'similar' },
  { label: '补充', value: 'supplements' },
  { label: '冲突', value: 'conflicts' },
]

function getErrorMessage(error: unknown) {
  if (typeof error === 'object' && error !== null && 'detail' in error) {
    const detail = (error as ApiError).detail
    return Array.isArray(detail) ? detail.map((item) => item.msg).join('，') : detail
  }

  if (error instanceof Error) {
    return error.message
  }

  return t('common.actionFailed')
}

function normalizeKnowledgeList(payload: KnowledgeBase[] | { items: KnowledgeBase[] }) {
  return Array.isArray(payload) ? payload : payload.items ?? []
}

function normalizeKnowledgeFiles(payload: KnowledgeFile[] | { items: KnowledgeFile[] }) {
  return Array.isArray(payload) ? payload : payload.items ?? []
}

function toTimestamp(value: number) {
  return value < 1_000_000_000_000 ? value * 1000 : value
}

function formatRelativeTime(value: number) {
  const diff = Date.now() - toTimestamp(value)
  const minutes = Math.floor(diff / 60000)
  const hours = Math.floor(minutes / 60)
  const days = Math.floor(hours / 24)

  if (days > 0) {
    return t('knowledge.relative.daysAgo', { count: days })
  }

  if (hours > 0) {
    return t('knowledge.relative.hoursAgo', { count: hours })
  }

  if (minutes > 0) {
    return t('knowledge.relative.minutesAgo', { count: minutes })
  }

  return t('knowledge.relative.justNow')
}

function formatDateTime(value: number) {
  return new Date(toTimestamp(value)).toLocaleString()
}

function isChunkExpanded(chunkId: string) {
  return expandedChunkIds.value.has(chunkId)
}

function isChunkExpandable(chunk: KnowledgeChunkItem) {
  return (chunk.contentText?.length ?? 0) > 220
}

function toggleChunkExpanded(chunkId: string) {
  const next = new Set(expandedChunkIds.value)
  if (next.has(chunkId)) {
    next.delete(chunkId)
  } else {
    next.add(chunkId)
  }
  expandedChunkIds.value = next
}

function resetExpandedChunks() {
  expandedChunkIds.value = new Set()
}

function formatOptionalDateTime(value: number | null | undefined) {
  return typeof value === 'number' ? formatDateTime(value) : ''
}

function syncDetailForm() {
  detailForm.value = {
    name: selectedKnowledge.value?.name ?? '',
    description: selectedKnowledge.value?.description ?? '',
  }
}

function getKnowledgeCoverStyle(_item: KnowledgeBase) {
  return {
    background: [
      'radial-gradient(circle at 14% 22%, rgba(148, 163, 184, 0.10) 0%, transparent 28%)',
      'radial-gradient(circle at 86% 18%, rgba(148, 163, 184, 0.08) 0%, transparent 24%)',
      'linear-gradient(180deg, rgba(248, 250, 252, 0.98) 0%, rgba(255, 255, 255, 0.98) 100%)',
    ].join(', '),
  }
}

function getKnowledgeInitials(name: string) {
  const trimmed = name.trim()
  if (!trimmed) {
    return 'KB'
  }

  return trimmed
    .split(/\s+/)
    .slice(0, 2)
    .map((part) => part.slice(0, 1).toUpperCase())
    .join('')
}

function getKnowledgeFileCount(knowledgeId: string) {
  return fileCounts.value[knowledgeId] ?? 0
}

async function loadKnowledgeFileCounts(items: KnowledgeBase[]) {
  if (!items.length) {
    fileCounts.value = {}
    return
  }

  const entries = await Promise.all(
    items.map(async (item) => {
      try {
        const files = await knowledgeApi.listFiles(item.id)
        return [item.id, normalizeKnowledgeFiles(files).length] as const
      } catch {
        return [item.id, 0] as const
      }
    })
  )

  fileCounts.value = Object.fromEntries(entries)
}

const filteredKnowledgeBases = computed(() => {
  const keyword = searchQuery.value.trim().toLowerCase()
  if (!keyword) {
    return knowledgeBases.value
  }

  return knowledgeBases.value.filter((item) => {
    return [item.name, item.description, item.id].some((value) =>
      value.toLowerCase().includes(keyword)
    )
  })
})

const attachableFileOptions = computed(() => [
  { label: t('knowledge.selectExistingFile'), value: '' },
  ...uploadedFiles.value.map((file) => ({
    label: file.filename,
    value: file.id,
  })),
])

const graphNodeOptions = computed(() => [
  { label: '请选择目标节点', value: '' },
  ...(knowledgeGraph.value?.nodes ?? [])
    .filter((node) => node.id !== relationForm.value.source_node_id)
    .map((node) => ({
      label: `${getGraphNodeTypeLabel(node.type)} · ${node.label}`,
      value: node.id,
    })),
])

const selectedGraphNodeRelations = computed(() => {
  if (!selectedGraphNode.value) {
    return []
  }
  return knowledgeRelations.value.filter((relation) =>
    relation.source_node_id === selectedGraphNode.value?.id || relation.target_node_id === selectedGraphNode.value?.id
  )
})

const manualRelationCount = computed(() => knowledgeRelations.value.length)

const totalKnowledgeFiles = computed(() => Object.values(fileCounts.value).reduce((total, count) => total + count, 0))

const knowledgeDocumentLimit = computed(() => membershipStore.benefits?.knowledgeDocumentLimit ?? -1)

const canUseKnowledgeByMembership = computed(() => membershipStore.benefits?.knowledgeEnabled !== false)

const knowledgeDocumentLimitReached = computed(() => (
  knowledgeDocumentLimit.value >= 0 && totalKnowledgeFiles.value >= knowledgeDocumentLimit.value
))

function assertKnowledgeMembershipAccess(forNewDocument = false) {
  if (!canUseKnowledgeByMembership.value) {
    toast.error('当前会员暂未开放知识库功能')
    return false
  }

  if (forNewDocument && knowledgeDocumentLimitReached.value) {
    toast.error('当前会员知识库文档额度已用完')
    return false
  }

  return true
}

const failedKnowledgeFiles = computed(() =>
  knowledgeFiles.value.filter((file) => ['embedding_failed', 'failed'].includes(getFileEffectiveStatus(file))).length
)

const indexedKnowledgeFiles = computed(() =>
  knowledgeFiles.value.filter((file) => getFileEffectiveStatus(file) === 'indexed').length
)

const visibleKnowledgeFiles = computed(() => {
  if (knowledgeFileStatusFilter.value === 'indexed') {
    return knowledgeFiles.value.filter((file) => getFileEffectiveStatus(file) === 'indexed')
  }

  if (knowledgeFileStatusFilter.value === 'failed') {
    return knowledgeFiles.value.filter((file) => ['embedding_failed', 'failed'].includes(getFileEffectiveStatus(file)))
  }

  return knowledgeFiles.value
})

const knowledgeFileStatusFilterLabel = computed(() => {
  if (knowledgeFileStatusFilter.value === 'indexed') {
    return '已完成索引'
  }

  if (knowledgeFileStatusFilter.value === 'failed') {
    return '索引失败'
  }

  return '全部文件'
})

const dashboardStats = computed(() => [
  {
    label: '知识总数',
    value: knowledgeBases.value.length.toLocaleString(),
    description: '当前账号可访问',
    tone: 'blue',
  },
  {
    label: '文档数量',
    value: totalKnowledgeFiles.value.toLocaleString(),
    description: '全部知识库汇总',
    tone: 'sky',
  },
  {
    label: '知识节点',
    value: (knowledgeGraph.value?.nodes.length ?? 0).toLocaleString(),
    description: '当前知识库图谱',
    tone: 'indigo',
  },
  {
    label: '关联关系',
    value: (knowledgeGraph.value?.edges.length ?? 0).toLocaleString(),
    description: `人工 ${manualRelationCount.value} 条`,
    tone: 'violet',
  },
])

const knowledgeGroups = computed(() => [
  { key: 'all', label: '全部知识库', count: knowledgeBases.value.length },
  { key: 'files', label: '当前知识库文件', count: knowledgeFiles.value.length },
  { key: 'indexed', label: '已完成索引文件', count: indexedKnowledgeFiles.value },
  { key: 'failed', label: '索引失败文件', count: failedKnowledgeFiles.value },
  { key: 'chunks', label: '当前知识分块', count: knowledgeChunks.value.length },
])

const recentUpdates = computed(() => {
  const files = knowledgeFiles.value.slice(0, 6).map((file) => ({
    id: `${file.knowledge_id}-${file.file_id}`,
    title: getFileName(file),
    tag: selectedKnowledge.value?.name ?? '知识库',
    updatedAt: getFileIndexedAt(file) ?? file.updated_at ?? file.created_at,
    tone: getFileEffectiveStatus(file) === 'indexed' ? 'blue' : getFileEffectiveStatus(file) === 'failed' ? 'red' : 'emerald',
  }))

  if (files.length) {
    return files
  }

  return knowledgeBases.value.slice(0, 6).map((item) => ({
    id: item.id,
    title: item.name,
    tag: '知识库',
    updatedAt: item.updated_at,
    tone: 'blue',
  }))
})

const retrievalEvalSummary = computed(() => {
  const results = retrievalEvalResults.value
  const finished = results.filter((item) => !item.error)
  const filenameEvaluable = finished.filter((item) => item.filenameHit !== null)
  const sectionEvaluable = finished.filter((item) => item.sectionHit !== null)
  const filenameHits = filenameEvaluable.filter((item) => item.filenameHit).length
  const sectionHits = sectionEvaluable.filter((item) => item.sectionHit).length

  return {
    total: results.length,
    succeeded: finished.length,
    failed: results.length - finished.length,
    filenameEvaluable: filenameEvaluable.length,
    sectionEvaluable: sectionEvaluable.length,
    filenameRecall: filenameEvaluable.length ? filenameHits / filenameEvaluable.length : null,
    sectionRecall: sectionEvaluable.length ? sectionHits / sectionEvaluable.length : null,
    averageTopScore: finished.length
      ? finished.reduce((total, item) => total + (item.topScore ?? 0), 0) / finished.length
      : null,
  }
})

const activeTabClass = 'border-blue-600 text-blue-600 dark:border-blue-400 dark:text-blue-300'
const inactiveTabClass = 'border-transparent text-slate-500 hover:text-slate-800 dark:text-gray-400 dark:hover:text-gray-100'

function getStatIconClass(tone: string) {
  if (tone === 'sky') {
    return 'bg-sky-50 text-sky-600 ring-sky-100 dark:bg-sky-950/40 dark:text-sky-300 dark:ring-sky-900/50'
  }
  if (tone === 'indigo') {
    return 'bg-indigo-50 text-indigo-600 ring-indigo-100 dark:bg-indigo-950/40 dark:text-indigo-300 dark:ring-indigo-900/50'
  }
  if (tone === 'violet') {
    return 'bg-violet-50 text-violet-600 ring-violet-100 dark:bg-violet-950/40 dark:text-violet-300 dark:ring-violet-900/50'
  }
  return 'bg-blue-50 text-blue-600 ring-blue-100 dark:bg-blue-950/40 dark:text-blue-300 dark:ring-blue-900/50'
}

function getRecentToneClass(tone: string) {
  if (tone === 'red') {
    return 'bg-red-50 text-red-600 ring-red-100 dark:bg-red-950/40 dark:text-red-300 dark:ring-red-900/50'
  }
  if (tone === 'emerald') {
    return 'bg-emerald-50 text-emerald-600 ring-emerald-100 dark:bg-emerald-950/40 dark:text-emerald-300 dark:ring-emerald-900/50'
  }
  return 'bg-blue-50 text-blue-600 ring-blue-100 dark:bg-blue-950/40 dark:text-blue-300 dark:ring-blue-900/50'
}

async function loadKnowledgeBases() {
  isLoading.value = true
  loadError.value = ''

  try {
    const knowledgeResponse = await knowledgeApi.list()

    knowledgeBases.value = normalizeKnowledgeList(knowledgeResponse)
    await loadKnowledgeFileCounts(knowledgeBases.value)

    if (!selectedKnowledgeId.value && knowledgeBases.value.length) {
      selectedKnowledgeId.value = knowledgeBases.value[0].id
    }
  } catch (error) {
    loadError.value = getErrorMessage(error)
    knowledgeBases.value = []
    uploadedFiles.value = []
    fileCounts.value = {}
  } finally {
    isLoading.value = false
  }
}

async function loadKnowledgeDetail(id: string) {
  if (!id) {
    selectedKnowledge.value = null
    knowledgeFiles.value = []
    uploadedFiles.value = []
    return
  }

  isLoadingDetail.value = true
  detailError.value = ''

  try {
    const [knowledge, files] = await Promise.all([
      knowledgeApi.getById(id),
      knowledgeApi.listFiles(id),
    ])

    selectedKnowledge.value = knowledge
    knowledgeFiles.value = normalizeKnowledgeFiles(files)
    uploadedFiles.value = await knowledgeApi.listAttachableFiles(id).catch(() => [])
    fileCounts.value = {
      ...fileCounts.value,
      [id]: knowledgeFiles.value.length,
    }
    syncDetailForm()
  } catch (error) {
    detailError.value = getErrorMessage(error)
    selectedKnowledge.value = null
    knowledgeFiles.value = []
  } finally {
    isLoadingDetail.value = false
  }
}

async function loadKnowledgeChunks(id: string) {
  resetExpandedChunks()

  if (!id) {
    knowledgeChunks.value = []
    chunkError.value = ''
    return
  }

  isLoadingChunks.value = true
  chunkError.value = ''

  try {
    knowledgeChunks.value = await knowledgeApi.listChunks(id, {
      page: 1,
      page_size: 20,
    })
  } catch (error) {
    knowledgeChunks.value = []
    chunkError.value = getErrorMessage(error)
  } finally {
    isLoadingChunks.value = false
  }
}

async function loadKnowledgeGraph(id: string) {
  if (!id) {
    knowledgeGraph.value = null
    selectedGraphNode.value = null
    graphError.value = ''
    return
  }

  isLoadingGraph.value = true
  graphError.value = ''

  try {
    const safeChunkLimit = Math.min(Math.max(Number(graphChunkLimit.value) || 0, 1), 500)
    knowledgeGraph.value = await knowledgeApi.getGraph(id, {
      chunk_limit: showGraphChunks.value ? safeChunkLimit : 0,
    })
    selectedGraphNode.value = knowledgeGraph.value.nodes.find((node) => node.id === selectedGraphNode.value?.id)
      ?? knowledgeGraph.value.nodes[0]
      ?? null
    syncRelationSource()
  } catch (error) {
    knowledgeGraph.value = null
    selectedGraphNode.value = null
    graphError.value = getErrorMessage(error)
  } finally {
    isLoadingGraph.value = false
  }
}

function handleGraphChunkVisibilityChange() {
  if (selectedKnowledge.value) {
    void loadKnowledgeGraph(selectedKnowledge.value.id)
  }
}

async function loadKnowledgeRelations(id: string) {
  if (!id) {
    knowledgeRelations.value = []
    relationError.value = ''
    return
  }

  relationError.value = ''

  try {
    knowledgeRelations.value = await knowledgeApi.listRelations(id)
  } catch (error) {
    knowledgeRelations.value = []
    relationError.value = getErrorMessage(error)
  }
}

async function handleRunRetrievalDebug() {
  if (!selectedKnowledge.value || !retrievalDebugQuery.value.trim()) {
    return
  }

  isRunningRetrievalDebug.value = true
  retrievalDebugError.value = ''

  try {
    retrievalDebugResult.value = await knowledgeApi.debugQuery({
      knowledgeId: selectedKnowledge.value.id,
      query: retrievalDebugQuery.value.trim(),
      k: retrievalDebugTopK.value,
    })
  } catch (error) {
    retrievalDebugResult.value = null
    retrievalDebugError.value = getErrorMessage(error)
  } finally {
    isRunningRetrievalDebug.value = false
  }
}

function parseRetrievalEvalCases() {
  return retrievalEvalRawCases.value
    .split(/\r?\n/)
    .map((line, index) => {
      const [query = '', expectedFilename = '', expectedSection = ''] = line
        .split('|')
        .map((part) => part.trim())

      return {
        id: `case-${index + 1}`,
        query,
        expectedFilename,
        expectedSection,
      }
    })
    .filter((item) => item.query)
}

function metadataText(metadata: Record<string, unknown>, keys: string[]) {
  return keys
    .map((key) => metadata[key])
    .filter((value) => value !== null && value !== undefined)
    .map((value) => Array.isArray(value) ? value.join(' ') : String(value))
    .join(' ')
}

function getRetrievalItemFilename(item: RetrievalDebugQueryResultItem) {
  return metadataText(item.metadata, ['filename', 'file_name', 'source_filename', 'document_name'])
}

function getRetrievalItemSectionText(item: RetrievalDebugQueryResultItem) {
  return [
    metadataText(item.metadata, [
      'section',
      'section_title',
      'heading',
      'heading_path',
      'parent_heading',
      'chapter',
      'title',
    ]),
    item.content,
  ].join(' ')
}

function includesKeyword(text: string, keyword: string) {
  const normalizedKeyword = keyword.trim().toLowerCase()
  if (!normalizedKeyword) {
    return null
  }
  return text.toLowerCase().includes(normalizedKeyword)
}

function evaluateRetrievalHit(
  items: RetrievalDebugQueryResultItem[],
  expected: string,
  textGetter: (item: RetrievalDebugQueryResultItem) => string
) {
  if (!expected.trim()) {
    return null
  }
  return items.some((item) => includesKeyword(textGetter(item), expected) === true)
}

function getRetrievalEvalStatusClass(value: boolean | null) {
  if (value === true) {
    return 'bg-emerald-50 text-emerald-700 ring-emerald-100 dark:bg-emerald-950/40 dark:text-emerald-200 dark:ring-emerald-900/50'
  }
  if (value === false) {
    return 'bg-red-50 text-red-700 ring-red-100 dark:bg-red-950/40 dark:text-red-200 dark:ring-red-900/50'
  }
  return 'bg-slate-100 text-slate-600 ring-slate-200 dark:bg-gray-800 dark:text-gray-300 dark:ring-gray-700'
}

function getRetrievalEvalStatusLabel(value: boolean | null) {
  if (value === true) {
    return '命中'
  }
  if (value === false) {
    return '未命中'
  }
  return '未设置'
}

function formatPercent(value: number | null) {
  return value === null ? '-' : `${Math.round(value * 1000) / 10}%`
}

function formatScore(value: number | null) {
  return typeof value === 'number' ? value.toFixed(3) : '-'
}

async function handleRunRetrievalEvaluation() {
  if (!selectedKnowledge.value || isRunningRetrievalEval.value) {
    return
  }

  const cases = parseRetrievalEvalCases()
  if (!cases.length) {
    retrievalEvalError.value = '请至少填写一个测评问题'
    return
  }

  isRunningRetrievalEval.value = true
  retrievalEvalError.value = ''
  retrievalEvalResults.value = []

  for (const evalCase of cases) {
    const startedAt = performance.now()
    try {
      const response = await knowledgeApi.debugQuery({
        knowledgeId: selectedKnowledge.value.id,
        query: evalCase.query,
        k: retrievalDebugTopK.value,
      })
      const result: RetrievalEvalResult = {
        ...evalCase,
        response,
        elapsedMs: Math.round(performance.now() - startedAt),
        error: '',
        filenameHit: evaluateRetrievalHit(response.items, evalCase.expectedFilename, getRetrievalItemFilename),
        sectionHit: evaluateRetrievalHit(response.items, evalCase.expectedSection, getRetrievalItemSectionText),
        topScore: response.items[0]?.score ?? null,
      }
      retrievalEvalResults.value = [...retrievalEvalResults.value, result]
    } catch (error) {
      retrievalEvalResults.value = [
        ...retrievalEvalResults.value,
        {
          ...evalCase,
          response: null,
          elapsedMs: Math.round(performance.now() - startedAt),
          error: getErrorMessage(error),
          filenameHit: null,
          sectionHit: null,
          topScore: null,
        },
      ]
    }
  }

  isRunningRetrievalEval.value = false
}

async function handleCreateKnowledge() {
  if (!assertKnowledgeMembershipAccess()) {
    return
  }

  isSaving.value = true

  try {
    const created = await knowledgeApi.create({
      name: createForm.value.name.trim(),
      description: createForm.value.description.trim(),
      access_grants: [],
    })

    knowledgeBases.value.unshift(created)
    fileCounts.value = {
      [created.id]: 0,
      ...fileCounts.value,
    }
    selectedKnowledgeId.value = created.id
    createForm.value = { name: '', description: '' }
    showCreateForm.value = false
    toast.success(t('knowledge.messages.created'))
  } catch (error) {
    toast.error(getErrorMessage(error))
  } finally {
    isSaving.value = false
  }
}

async function handleSaveKnowledge() {
  if (!selectedKnowledge.value) {
    return
  }

  isSaving.value = true

  try {
    const updated = await knowledgeApi.update(selectedKnowledge.value.id, {
      name: detailForm.value.name.trim(),
      description: detailForm.value.description.trim(),
    })

    selectedKnowledge.value = updated
    syncDetailForm()

    const target = knowledgeBases.value.find((item) => item.id === updated.id)
    if (target) {
      Object.assign(target, updated)
    }

    toast.success(t('knowledge.messages.updated'))
  } catch (error) {
    toast.error(getErrorMessage(error))
  } finally {
    isSaving.value = false
  }
}

async function handleDeleteKnowledge() {
  if (!selectedKnowledge.value) {
    return
  }

  const confirmed = await confirm({
    title: t('knowledge.deleteKnowledge'),
    description: t('knowledge.confirmDelete', { name: selectedKnowledge.value.name }),
    confirmLabel: t('common.delete'),
    cancelLabel: t('common.cancel'),
    tone: 'danger',
  })
  if (!confirmed) {
    return
  }

  try {
    const deletingId = selectedKnowledge.value.id
    await knowledgeApi.delete(deletingId)
    knowledgeBases.value = knowledgeBases.value.filter((item) => item.id !== deletingId)

    const nextFileCounts = { ...fileCounts.value }
    delete nextFileCounts[deletingId]
    fileCounts.value = nextFileCounts

    selectedKnowledgeId.value = knowledgeBases.value[0]?.id ?? ''
    if (!selectedKnowledgeId.value) {
      isDrawerOpen.value = false
    }

    toast.success(t('knowledge.messages.deleted'))
  } catch (error) {
    toast.error(getErrorMessage(error))
  }
}

async function attachFile(fileId: string) {
  if (!selectedKnowledge.value || !fileId) {
    return
  }

  if (!assertKnowledgeMembershipAccess(true)) {
    return
  }

  try {
    await knowledgeApi.addFile(selectedKnowledge.value.id, { file_id: fileId })
    await loadKnowledgeDetail(selectedKnowledge.value.id)
    startKnowledgeIndexPolling()
    selectedFileId.value = ''
    toast.success('文件已加入知识库，后台索引已开始')
  } catch (error) {
    toast.error(getErrorMessage(error))
  }
}

async function handleAttachSelectedFile() {
  await attachFile(selectedFileId.value)
}

async function handleRemoveKnowledgeFile(fileId: string) {
  if (!selectedKnowledge.value) {
    return
  }

  try {
    await knowledgeApi.removeFile(selectedKnowledge.value.id, { file_id: fileId })
    await refreshKnowledgeIndexPanels()
    toast.success(t('knowledge.messages.fileRemoved'))
  } catch (error) {
    toast.error(getErrorMessage(error))
  }
}

async function refreshKnowledgeIndexPanels() {
  if (!selectedKnowledge.value) {
    return
  }
  await loadKnowledgeDetail(selectedKnowledge.value.id)
  await loadKnowledgeChunks(selectedKnowledge.value.id)
  await loadKnowledgeGraph(selectedKnowledge.value.id)
  await loadKnowledgeRelations(selectedKnowledge.value.id)
}

function hasProcessingKnowledgeFiles() {
  return knowledgeFiles.value.some((file) => getFileEffectiveStatus(file) === 'processing')
}

function stopKnowledgeIndexPolling() {
  if (indexPollingTimer !== undefined) {
    window.clearTimeout(indexPollingTimer)
    indexPollingTimer = undefined
  }
}

function scheduleKnowledgeIndexPolling() {
  stopKnowledgeIndexPolling()
  indexPollingTimer = window.setTimeout(() => {
    void pollKnowledgeIndexStatus()
  }, INDEX_POLL_INTERVAL_MS)
}

function startKnowledgeIndexPolling() {
  indexPollingStartedAt = Date.now()
  scheduleKnowledgeIndexPolling()
}

async function pollKnowledgeIndexStatus() {
  if (!selectedKnowledge.value) {
    stopKnowledgeIndexPolling()
    return
  }

  const knowledgeId = selectedKnowledge.value.id
  await loadKnowledgeDetail(knowledgeId)

  if (hasProcessingKnowledgeFiles() && Date.now() - indexPollingStartedAt < INDEX_POLL_MAX_MS) {
    scheduleKnowledgeIndexPolling()
    return
  }

  stopKnowledgeIndexPolling()
  await loadKnowledgeChunks(knowledgeId)
  await loadKnowledgeGraph(knowledgeId)
  await loadKnowledgeRelations(knowledgeId)
}

async function handleCreateKnowledgeRelation() {
  if (!selectedKnowledge.value || !relationForm.value.source_node_id || !relationForm.value.target_node_id) {
    toast.error('请选择来源节点和目标节点')
    return
  }

  isSavingRelation.value = true

  try {
    await knowledgeApi.createRelation(selectedKnowledge.value.id, {
      source_node_id: relationForm.value.source_node_id,
      target_node_id: relationForm.value.target_node_id,
      relation_type: relationForm.value.relation_type,
      label: getRelationTypeLabel(relationForm.value.relation_type),
      description: relationForm.value.description.trim(),
    })
    relationForm.value.description = ''
    relationForm.value.target_node_id = ''
    await loadKnowledgeRelations(selectedKnowledge.value.id)
    await loadKnowledgeGraph(selectedKnowledge.value.id)
    toast.success('知识关系已添加')
  } catch (error) {
    toast.error(getErrorMessage(error))
  } finally {
    isSavingRelation.value = false
  }
}

async function handleDeleteKnowledgeRelation(relationId: string) {
  if (!selectedKnowledge.value || deletingRelationIds.value.includes(relationId)) {
    return
  }

  deletingRelationIds.value = [...deletingRelationIds.value, relationId]

  try {
    await knowledgeApi.deleteRelation(selectedKnowledge.value.id, relationId)
    await loadKnowledgeRelations(selectedKnowledge.value.id)
    await loadKnowledgeGraph(selectedKnowledge.value.id)
    toast.success('知识关系已删除')
  } catch (error) {
    toast.error(getErrorMessage(error))
  } finally {
    deletingRelationIds.value = deletingRelationIds.value.filter((id) => id !== relationId)
  }
}

async function handleReindexKnowledge() {
  if (!selectedKnowledge.value || isReindexing.value) {
    return
  }

  isReindexing.value = true
  try {
    await knowledgeApi.reindex(selectedKnowledge.value.id)
    await loadKnowledgeDetail(selectedKnowledge.value.id)
    startKnowledgeIndexPolling()
    toast.success('知识库索引重建已开始')
  } catch (error) {
    toast.error(getErrorMessage(error))
  } finally {
    isReindexing.value = false
  }
}

async function handleRetryKnowledgeFile(fileId: string) {
  if (!selectedKnowledge.value || retryingFileIds.value.includes(fileId)) {
    return
  }

  retryingFileIds.value = [...retryingFileIds.value, fileId]
  try {
    await knowledgeApi.updateFile(selectedKnowledge.value.id, { file_id: fileId })
    await loadKnowledgeDetail(selectedKnowledge.value.id)
    startKnowledgeIndexPolling()
    toast.success('文件索引重试已开始')
  } catch (error) {
    toast.error(getErrorMessage(error))
  } finally {
    retryingFileIds.value = retryingFileIds.value.filter((id) => id !== fileId)
  }
}

async function handleUploadFiles(files: File[]) {
  if (!selectedKnowledge.value) {
    toast.error(t('knowledge.messages.selectKnowledgeFirst'))
    return
  }

  if (!assertKnowledgeMembershipAccess(true)) {
    return
  }

  isUploading.value = true

  try {
    for (const file of files) {
      const uploaded = await fileApi.upload(file, { knowledge_id: selectedKnowledge.value.id })
      await knowledgeApi.addFile(selectedKnowledge.value.id, { file_id: uploaded.id })
    }

    await loadKnowledgeDetail(selectedKnowledge.value.id)
    startKnowledgeIndexPolling()
    toast.success('文件已上传，后台索引已开始')
  } catch (error) {
    toast.error(getErrorMessage(error))
  } finally {
    isUploading.value = false
  }
}

function normalizeFiles(files: File[]) {
  const oversized = files.find((file) => file.size > 50 * 1024 * 1024)
  if (oversized) {
    toast.error(`文件「${oversized.name}」超过 50MB 限制`)
    return []
  }

  return files
}

function handleDrop(event: DragEvent) {
  isDragOver.value = false

  if (isUploading.value) {
    return
  }

  const files = normalizeFiles(Array.from(event.dataTransfer?.files ?? []))
  if (!files.length) {
    return
  }

  void handleUploadFiles(files)
}

function handleFileInputChange(event: Event) {
  const target = event.target as HTMLInputElement
  const files = normalizeFiles(Array.from(target.files ?? []))
  if (!files.length) {
    target.value = ''
    return
  }

  void handleUploadFiles(files)
  target.value = ''
}

function getFileName(item: KnowledgeFile) {
  return item.filename || uploadedFiles.value.find((file) => file.id === item.file_id)?.filename || item.file_id
}

function getGraphNodeTypeLabel(type: string) {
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

function getGraphNodeLabel(nodeId: string) {
  return knowledgeGraph.value?.nodes.find((node) => node.id === nodeId)?.label ?? nodeId
}

function getRelationTypeLabel(type: string) {
  return relationTypeOptions.find((item) => item.value === type)?.label ?? type
}

function isDeletingRelation(relationId: string) {
  return deletingRelationIds.value.includes(relationId)
}

function syncRelationSource() {
  relationForm.value.source_node_id = selectedGraphNode.value?.id ?? ''
  if (relationForm.value.target_node_id === relationForm.value.source_node_id) {
    relationForm.value.target_node_id = ''
  }
}

function handleGraphNodeSelect(node: KnowledgeGraphNode | null) {
  selectedGraphNode.value = node
  syncRelationSource()
}

function getFileExtension(filename: string) {
  const segments = filename.split('.')
  return segments.length > 1 ? segments.at(-1)?.toLowerCase() ?? 'file' : 'file'
}

function getFileBadgeClass(filename: string) {
  const extension = getFileExtension(filename)

  if (extension === 'md' || extension === 'markdown') {
    return 'bg-blue-50 text-blue-700 ring-1 ring-blue-100 dark:bg-blue-950/40 dark:text-blue-200 dark:ring-blue-900/50'
  }

  if (extension === 'pdf') {
    return 'bg-rose-50 text-rose-700 ring-1 ring-rose-100 dark:bg-rose-950/40 dark:text-rose-200 dark:ring-rose-900/50'
  }

  if (extension === 'doc' || extension === 'docx') {
    return 'bg-amber-50 text-amber-700 ring-1 ring-amber-100 dark:bg-amber-950/40 dark:text-amber-200 dark:ring-amber-900/50'
  }

  return 'bg-gray-100 text-gray-600 ring-1 ring-gray-200 dark:bg-gray-800 dark:text-gray-300 dark:ring-gray-700'
}

function getFileTypeLabel(filename: string) {
  const extension = getFileExtension(filename)
  return extension === 'file' ? 'FILE' : extension.toUpperCase()
}

function getFileChunkCount(file: KnowledgeFile) {
  if (typeof file.chunk_count === 'number') {
    return file.chunk_count
  }
  const value = file.process_result?.chunk_count
  if (typeof value === 'number') {
    return value
  }
  if (typeof value === 'string') {
    const parsed = Number.parseInt(value, 10)
    return Number.isFinite(parsed) ? parsed : 0
  }
  return 0
}

function getFileIndexedAt(file: KnowledgeFile) {
  if (typeof file.indexed_at === 'number') {
    return file.indexed_at
  }
  const value = file.process_result?.indexed_at
  if (typeof value === 'number') {
    return value
  }
  if (typeof value === 'string') {
    const parsed = Number.parseInt(value, 10)
    return Number.isFinite(parsed) ? parsed : null
  }
  return null
}

function getFileEmbeddingError(file: KnowledgeFile) {
  if (file.embedding_error) {
    return file.embedding_error
  }
  const value = file.process_result?.embedding_error
  return typeof value === 'string' ? value : ''
}

function getFileEffectiveStatus(file: KnowledgeFile) {
  return file.process_status || file.status || 'unknown'
}

function getFileStatusMeta(file: KnowledgeFile) {
  const status = getFileEffectiveStatus(file)
  if (status === 'indexed') {
    return {
      label: '已向量化',
      className: 'bg-emerald-50 text-emerald-700 ring-emerald-100 dark:bg-emerald-950/40 dark:text-emerald-200 dark:ring-emerald-900/50',
    }
  }
  if (status === 'processing') {
    return {
      label: '处理中',
      className: 'bg-blue-50 text-blue-700 ring-blue-100 dark:bg-blue-950/40 dark:text-blue-200 dark:ring-blue-900/50',
    }
  }
  if (status === 'embedding_failed' || status === 'failed') {
    return {
      label: '索引失败',
      className: 'bg-red-50 text-red-700 ring-red-100 dark:bg-red-950/40 dark:text-red-200 dark:ring-red-900/50',
    }
  }
  if (status === 'parsed') {
    return {
      label: '已解析',
      className: 'bg-amber-50 text-amber-700 ring-amber-100 dark:bg-amber-950/40 dark:text-amber-200 dark:ring-amber-900/50',
    }
  }
  return {
    label: status,
    className: 'bg-gray-100 text-gray-600 ring-gray-200 dark:bg-gray-800 dark:text-gray-300 dark:ring-gray-700',
  }
}

function canRetryKnowledgeFile(file: KnowledgeFile) {
  return ['embedding_failed', 'failed', 'parsed'].includes(getFileEffectiveStatus(file))
}

function isRetryingFile(fileId: string) {
  return retryingFileIds.value.includes(fileId)
}

function closeDrawer() {
  isDrawerOpen.value = false
}

function selectKnowledge(item: KnowledgeBase) {
  if (selectedKnowledgeId.value === item.id) {
    void loadKnowledgeDetail(item.id)
    void loadKnowledgeGraph(item.id)
    void loadKnowledgeRelations(item.id)
    return
  }

  selectedKnowledgeId.value = item.id
}

function openKnowledge(item: KnowledgeBase) {
  selectKnowledge(item)
  isDrawerOpen.value = true
}

function handleKnowledgeStatClick(key: 'all' | 'files' | 'indexed' | 'failed' | 'chunks') {
  activeKnowledgeStat.value = key

  if (key === 'all') {
    knowledgeFileStatusFilter.value = 'all'
    activeKnowledgeTab.value = 'list'
    return
  }

  if (key === 'chunks') {
    activeKnowledgeTab.value = 'overview'
    return
  }

  if (key === 'indexed') {
    knowledgeFileStatusFilter.value = 'indexed'
  } else if (key === 'failed') {
    knowledgeFileStatusFilter.value = 'failed'
  } else {
    knowledgeFileStatusFilter.value = 'all'
  }

  if (selectedKnowledge.value) {
    isDrawerOpen.value = true
  } else {
    activeKnowledgeTab.value = 'list'
  }
}

watch(selectedKnowledgeId, (id) => {
  void loadKnowledgeDetail(id)
  void loadKnowledgeChunks(id)
  void loadKnowledgeGraph(id)
  void loadKnowledgeRelations(id)
  retrievalDebugResult.value = null
  retrievalDebugError.value = ''
  retrievalEvalResults.value = []
  retrievalEvalError.value = ''
})

watch(isDrawerOpen, (open) => {
  if (!open) {
    detailError.value = ''
  }
})

onMounted(() => {
  void membershipStore.loadMe().catch(() => undefined)
  void loadKnowledgeBases()
})

onBeforeUnmount(() => {
  stopKnowledgeIndexPolling()
})
</script>

<template>
  <div class="flex h-full w-full flex-col bg-[radial-gradient(circle_at_top,_rgba(191,219,254,0.22),_transparent_32%),linear-gradient(180deg,_#fcfcfd_0%,_#f8fafc_100%)] dark:bg-[linear-gradient(180deg,_#0b1120_0%,_#111827_100%)]">
    <WorkspaceTopNav />

    <div class="mx-auto flex w-full max-w-[1280px] flex-col gap-5 px-4 py-5 md:px-6">
      <div class="flex flex-col gap-4 lg:flex-row lg:items-start lg:justify-between">
        <div class="min-w-0">
          <div class="flex items-center gap-3">
            <h1 class="text-2xl font-semibold tracking-normal text-slate-950 dark:text-gray-100">知识库</h1>
            <span class="rounded-full bg-slate-100 px-2.5 py-1 text-sm font-medium text-slate-500 dark:bg-gray-800 dark:text-gray-300">
              {{ knowledgeBases.length }}
            </span>
          </div>
          <p class="mt-2 text-sm text-slate-500 dark:text-gray-400">智能化管理与探索企业知识资产</p>
        </div>

        <div class="flex w-full flex-col gap-3 sm:flex-row lg:w-auto">
          <div class="flex min-w-0 flex-1 items-center rounded-2xl border border-slate-200 bg-white px-4 py-2.5 shadow-sm dark:border-gray-800 dark:bg-gray-950 lg:w-[22rem]">
            <svg viewBox="0 0 20 20" fill="none" class="mr-3 h-4 w-4 text-slate-400" stroke="currentColor" stroke-width="1.75">
              <circle cx="9" cy="9" r="5.5" />
              <path d="m13.5 13.5 4 4" stroke-linecap="round" />
            </svg>
            <input
              v-model="searchQuery"
              class="min-w-0 flex-1 bg-transparent text-sm outline-none placeholder:text-slate-400 dark:text-gray-100"
              placeholder="搜索知识库、节点或文档..."
            />
          </div>

          <button
            type="button"
            class="inline-flex h-11 items-center justify-center gap-2 rounded-2xl bg-blue-600 px-4 text-sm font-medium text-white shadow-lg shadow-blue-600/20 transition hover:bg-blue-500 disabled:cursor-not-allowed disabled:opacity-60 dark:bg-blue-500 dark:hover:bg-blue-400"
            :disabled="!canUseKnowledgeByMembership"
            :title="canUseKnowledgeByMembership ? '' : '当前会员暂未开放知识库功能'"
            @click="showCreateForm = !showCreateForm"
          >
            <svg viewBox="0 0 20 20" fill="none" class="h-4 w-4" stroke="currentColor" stroke-width="1.9">
              <path d="M10 4.5v11M4.5 10h11" stroke-linecap="round" />
            </svg>
            {{ showCreateForm ? t('common.collapse') : '新建知识库' }}
          </button>
        </div>
      </div>

      <div class="grid gap-4 md:grid-cols-2 xl:grid-cols-4">
        <div
          v-for="stat in dashboardStats"
          :key="stat.label"
          class="rounded-2xl border border-white/80 bg-white/90 p-5 shadow-[0_16px_40px_rgba(15,23,42,0.06)] dark:border-gray-800 dark:bg-gray-950/80"
        >
          <div class="flex items-start justify-between gap-3">
            <div>
              <div class="text-sm text-slate-500 dark:text-gray-400">{{ stat.label }}</div>
              <div class="mt-2 text-2xl font-semibold text-slate-950 dark:text-gray-100">{{ stat.value }}</div>
              <div class="mt-1 text-xs text-slate-500 dark:text-gray-400">{{ stat.description }}</div>
            </div>
            <div
              class="flex h-10 w-10 items-center justify-center rounded-2xl ring-1"
              :class="getStatIconClass(stat.tone)"
            >
              <svg viewBox="0 0 20 20" fill="none" class="h-5 w-5" stroke="currentColor" stroke-width="1.8">
                <path d="M5 5.75a2 2 0 0 1 2-2h6a2 2 0 0 1 2 2v8.5a2 2 0 0 1-2 2H7a2 2 0 0 1-2-2v-8.5Z" stroke-linejoin="round" />
                <path d="M7.75 8.25h4.5M7.75 11h4.5M7.75 13.75h2.5" stroke-linecap="round" />
              </svg>
            </div>
          </div>
        </div>
      </div>

      <section
        v-if="showCreateForm"
        class="rounded-[1.75rem] border border-white/70 bg-white/85 p-6 shadow-[0_18px_40px_rgba(15,23,42,0.08)] backdrop-blur dark:border-gray-800/80 dark:bg-gray-950/85"
      >
        <h2 class="mb-4 text-lg font-semibold text-gray-900 dark:text-gray-100">{{ t('knowledge.createTitle') }}</h2>
        <form class="grid gap-4 md:grid-cols-[1fr_1.4fr_auto]" @submit.prevent="handleCreateKnowledge">
          <input
            v-model="createForm.name"
            :placeholder="t('knowledge.namePlaceholder')"
            class="rounded-2xl border border-gray-300 bg-white px-4 py-3 text-sm outline-none focus:border-blue-500 dark:border-gray-700 dark:bg-gray-900 dark:text-gray-100"
          />
          <input
            v-model="createForm.description"
            :placeholder="t('knowledge.descriptionPlaceholder')"
            class="rounded-2xl border border-gray-300 bg-white px-4 py-3 text-sm outline-none focus:border-blue-500 dark:border-gray-700 dark:bg-gray-900 dark:text-gray-100"
          />
          <button
            type="submit"
            class="rounded-2xl bg-blue-600 px-5 py-3 text-sm font-medium text-white hover:bg-blue-500 disabled:cursor-not-allowed disabled:opacity-60"
            :disabled="isSaving || !createForm.name.trim() || !canUseKnowledgeByMembership"
          >
            {{ isSaving ? t('knowledge.creating') : t('common.create') }}
          </button>
        </form>
      </section>

      <div
        v-if="isLoading"
        class="flex justify-center rounded-[1.75rem] border border-white/70 bg-white/80 py-10 shadow-sm backdrop-blur dark:border-gray-800/80 dark:bg-gray-900/80"
      >
        <div class="text-sm text-gray-500 dark:text-gray-400">{{ t('knowledge.loading') }}</div>
      </div>

      <div
        v-else-if="loadError"
        class="rounded-[1.75rem] bg-red-50 px-5 py-4 text-sm text-red-600 dark:bg-red-950/40 dark:text-red-300"
      >
        {{ loadError }}
      </div>

      <div
        v-else-if="!filteredKnowledgeBases.length"
        class="flex flex-col items-center justify-center rounded-[1.75rem] border border-white/70 bg-white/80 py-16 text-center shadow-sm backdrop-blur dark:border-gray-800/80 dark:bg-gray-900/80"
      >
        <div class="text-lg font-medium text-gray-900 dark:text-gray-100">{{ t('knowledge.emptyTitle') }}</div>
        <div class="mt-1 text-xs text-gray-500 dark:text-gray-400">
          {{ t('knowledge.emptyDescription') }}
        </div>
      </div>

      <div
        v-else
        class="overflow-hidden rounded-2xl border border-white/80 bg-white/90 shadow-[0_18px_48px_rgba(15,23,42,0.08)] dark:border-gray-800 dark:bg-gray-950/80"
      >
        <div class="flex border-b border-slate-200 px-5 dark:border-gray-800">
          <button
            type="button"
            class="border-b-2 px-3 py-4 text-sm font-medium transition"
            :class="activeKnowledgeTab === 'graph' ? activeTabClass : inactiveTabClass"
            @click="activeKnowledgeTab = 'graph'"
          >
            知识图谱
          </button>
          <button
            type="button"
            class="border-b-2 px-3 py-4 text-sm font-medium transition"
            :class="activeKnowledgeTab === 'list' ? activeTabClass : inactiveTabClass"
            @click="activeKnowledgeTab = 'list'"
          >
            知识列表
          </button>
          <button
            type="button"
            class="border-b-2 px-3 py-4 text-sm font-medium transition"
            :class="activeKnowledgeTab === 'overview' ? activeTabClass : inactiveTabClass"
            @click="activeKnowledgeTab = 'overview'"
          >
            数据概览
          </button>
          <button
            type="button"
            class="border-b-2 px-3 py-4 text-sm font-medium transition"
            :class="activeKnowledgeTab === 'evaluation' ? activeTabClass : inactiveTabClass"
            @click="activeKnowledgeTab = 'evaluation'"
          >
            检索测评
          </button>
        </div>

        <div v-if="activeKnowledgeTab === 'graph'" class="grid min-h-[38rem] grid-cols-1 lg:grid-cols-[13rem_minmax(0,1fr)_18rem]">
          <aside class="border-b border-slate-200 p-4 dark:border-gray-800 lg:border-b-0 lg:border-r">
            <div class="mb-4 flex items-center justify-between">
              <div class="text-sm font-medium text-slate-600 dark:text-gray-300">实时统计</div>
              <button
                type="button"
                class="inline-flex h-8 w-8 items-center justify-center rounded-xl bg-slate-100 text-slate-500 transition hover:bg-slate-200 dark:bg-gray-900 dark:text-gray-400 dark:hover:bg-gray-800"
                @click="showCreateForm = true"
              >
                <svg viewBox="0 0 20 20" fill="none" class="h-4 w-4" stroke="currentColor" stroke-width="1.8">
                  <path d="M10 4.75v10.5M4.75 10h10.5" stroke-linecap="round" />
                </svg>
              </button>
            </div>

            <div class="space-y-1.5">
              <button
                v-for="group in knowledgeGroups"
                :key="group.key"
                type="button"
                class="flex w-full items-center justify-between rounded-xl px-3 py-2 text-left text-sm transition focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-blue-500/30"
                :class="activeKnowledgeStat === group.key
                  ? 'bg-blue-50 text-blue-700 shadow-sm dark:bg-blue-950/40 dark:text-blue-200'
                  : 'text-slate-600 hover:bg-slate-50 dark:text-gray-300 dark:hover:bg-gray-900'"
                @click="handleKnowledgeStatClick(group.key)"
              >
                <span class="truncate">{{ group.label }}</span>
                <span class="text-xs text-slate-400 dark:text-gray-500">{{ group.count }}</span>
              </button>
            </div>

            <div class="mt-6 space-y-2">
              <button
                v-for="item in filteredKnowledgeBases.slice(0, 6)"
                :key="item.id"
                type="button"
                class="flex w-full items-center gap-2 rounded-xl px-3 py-2 text-left transition"
                :class="selectedKnowledgeId === item.id
                  ? 'bg-slate-100 text-slate-950 dark:bg-gray-900 dark:text-gray-100'
                  : 'text-slate-500 hover:bg-slate-50 dark:text-gray-400 dark:hover:bg-gray-900'"
                @click="selectKnowledge(item)"
              >
                <span class="flex h-7 w-7 shrink-0 items-center justify-center rounded-lg bg-white text-[10px] font-semibold ring-1 ring-slate-200 dark:bg-gray-950 dark:ring-gray-800">
                  {{ getKnowledgeInitials(item.name) }}
                </span>
                <span class="min-w-0 flex-1 truncate text-sm">{{ item.name }}</span>
              </button>
            </div>
          </aside>

          <section class="min-w-0 p-4">
            <div class="mb-3 flex flex-wrap items-center justify-between gap-3 rounded-2xl border border-slate-200 bg-white px-4 py-3 dark:border-gray-800 dark:bg-gray-950">
              <div class="min-w-0">
                <div class="text-sm font-medium text-slate-900 dark:text-gray-100">
                  {{ showGraphChunks ? 'Chunk 视图' : '文件级视图' }}
                </div>
                <div class="mt-1 text-xs text-slate-500 dark:text-gray-400">
                  默认隐藏 Chunk 节点，避免大文档图谱渲染卡顿。
                </div>
              </div>
              <div class="flex flex-wrap items-center gap-3">
                <label class="inline-flex items-center gap-2 text-sm text-slate-600 dark:text-gray-300">
                  <input
                    v-model="showGraphChunks"
                    type="checkbox"
                    class="h-4 w-4 rounded border-slate-300 text-blue-600 focus:ring-blue-500"
                    @change="handleGraphChunkVisibilityChange"
                  />
                  显示 Chunk
                </label>
                <label class="flex items-center gap-2 text-sm text-slate-600 dark:text-gray-300">
                  <span>上限</span>
                  <input
                    v-model.number="graphChunkLimit"
                    type="number"
                    min="1"
                    max="500"
                    class="h-9 w-20 rounded-xl border border-slate-200 bg-white px-3 text-sm outline-none focus:border-blue-500 disabled:cursor-not-allowed disabled:opacity-60 dark:border-gray-800 dark:bg-gray-950 dark:text-gray-100"
                    :disabled="!showGraphChunks"
                    @change="handleGraphChunkVisibilityChange"
                    @blur="handleGraphChunkVisibilityChange"
                  />
                </label>
              </div>
            </div>
            <KnowledgeGraph
              :graph="knowledgeGraph"
              :loading="isLoadingGraph"
              :error="graphError"
              :show-details="false"
              @select-node="handleGraphNodeSelect"
            />
          </section>

          <aside class="border-t border-slate-200 p-5 dark:border-gray-800 lg:border-l lg:border-t-0">
            <div class="flex items-start gap-3">
              <div class="flex h-10 w-10 shrink-0 items-center justify-center rounded-2xl bg-blue-600 text-white shadow-lg shadow-blue-600/20">
                <svg viewBox="0 0 20 20" fill="none" class="h-5 w-5" stroke="currentColor" stroke-width="1.8">
                  <path d="M4.75 5.5a2 2 0 0 1 2-2h6.5a2 2 0 0 1 2 2v9a1.25 1.25 0 0 1-1.8 1.12L10 13.9l-3.45 1.72a1.25 1.25 0 0 1-1.8-1.12v-9Z" stroke-linejoin="round" />
                  <path d="M7.25 7.25h5.5M7.25 10h4" stroke-linecap="round" />
                </svg>
              </div>
              <div class="min-w-0">
                <h3 class="truncate text-base font-semibold text-slate-950 dark:text-gray-100">
                  {{ selectedGraphNode?.label || selectedKnowledge?.name || '-' }}
                </h3>
                <div class="mt-1 inline-flex rounded-full bg-blue-50 px-2 py-0.5 text-xs font-medium text-blue-600 dark:bg-blue-950/40 dark:text-blue-200">
                  {{ selectedGraphNode ? getGraphNodeTypeLabel(selectedGraphNode.type) : '根节点' }}
                </div>
              </div>
            </div>

            <div class="mt-6 space-y-5">
              <div>
                <h4 class="text-sm font-semibold text-slate-900 dark:text-gray-100">基本信息</h4>
                <dl class="mt-3 space-y-3 text-sm">
                  <div class="flex justify-between gap-3">
                    <dt class="text-slate-500 dark:text-gray-400">节点类型</dt>
                    <dd class="font-medium text-slate-700 dark:text-gray-200">
                      {{ selectedGraphNode ? getGraphNodeTypeLabel(selectedGraphNode.type) : '根节点' }}
                    </dd>
                  </div>
                  <div class="flex justify-between gap-3">
                    <dt class="text-slate-500 dark:text-gray-400">创建时间</dt>
                    <dd class="text-right text-slate-700 dark:text-gray-200">{{ selectedKnowledge ? formatDateTime(selectedKnowledge.created_at) : '-' }}</dd>
                  </div>
                  <div class="flex justify-between gap-3">
                    <dt class="text-slate-500 dark:text-gray-400">更新时间</dt>
                    <dd class="text-right text-slate-700 dark:text-gray-200">{{ selectedKnowledge ? formatDateTime(selectedKnowledge.updated_at) : '-' }}</dd>
                  </div>
                  <div class="flex justify-between gap-3">
                    <dt class="text-slate-500 dark:text-gray-400">人工关系</dt>
                    <dd class="font-medium text-slate-700 dark:text-gray-200">{{ manualRelationCount }}</dd>
                  </div>
                  <div class="flex justify-between gap-3">
                    <dt class="text-slate-500 dark:text-gray-400">包含文档</dt>
                    <dd class="font-medium text-slate-700 dark:text-gray-200">{{ knowledgeFiles.length }}</dd>
                  </div>
                </dl>
              </div>

              <div class="border-t border-slate-200 pt-5 dark:border-gray-800">
                <h4 class="text-sm font-semibold text-slate-900 dark:text-gray-100">节点描述</h4>
                <p class="mt-3 text-sm leading-6 text-slate-600 dark:text-gray-300">
                  {{ String(selectedGraphNode?.data?.content_preview ?? selectedGraphNode?.data?.description ?? selectedKnowledge?.description ?? t('common.noDescription')) }}
                </p>
              </div>

              <div class="border-t border-slate-200 pt-5 dark:border-gray-800">
                <h4 class="text-sm font-semibold text-slate-900 dark:text-gray-100">关联关系</h4>
                <div class="mt-3 space-y-2">
                  <div class="flex items-center justify-between rounded-xl bg-slate-50 px-3 py-2 text-sm dark:bg-gray-900">
                    <span class="text-slate-600 dark:text-gray-300">文件关系</span>
                    <span class="font-medium text-slate-900 dark:text-gray-100">{{ knowledgeFiles.length }}</span>
                  </div>
                  <div class="flex items-center justify-between rounded-xl bg-slate-50 px-3 py-2 text-sm dark:bg-gray-900">
                    <span class="text-slate-600 dark:text-gray-300">Chunk 关系</span>
                    <span class="font-medium text-slate-900 dark:text-gray-100">{{ knowledgeChunks.length }}</span>
                  </div>
                  <div class="flex items-center justify-between rounded-xl bg-indigo-50 px-3 py-2 text-sm dark:bg-indigo-950/30">
                    <span class="text-indigo-700 dark:text-indigo-200">人工维护</span>
                    <span class="font-medium text-indigo-900 dark:text-indigo-100">{{ selectedGraphNodeRelations.length }}</span>
                  </div>
                </div>
              </div>

              <button
                v-if="selectedKnowledge"
                type="button"
                class="w-full rounded-2xl bg-blue-600 px-4 py-3 text-sm font-medium text-white shadow-lg shadow-blue-600/20 transition hover:bg-blue-500"
                @click="openKnowledge(selectedKnowledge)"
              >
                管理相关文档
              </button>
            </div>
          </aside>
        </div>

        <div v-else-if="activeKnowledgeTab === 'list'" class="grid gap-4 p-5 md:grid-cols-2 xl:grid-cols-3">
          <button
            v-for="item in filteredKnowledgeBases"
            :key="item.id"
            type="button"
            class="group rounded-2xl border p-5 text-left transition"
            :class="selectedKnowledgeId === item.id
              ? 'border-blue-200 bg-blue-50/70 dark:border-blue-900/60 dark:bg-blue-950/20'
              : 'border-slate-200 bg-white hover:border-blue-200 hover:bg-slate-50 dark:border-gray-800 dark:bg-gray-950 dark:hover:border-gray-700 dark:hover:bg-gray-900'"
            @click="selectKnowledge(item)"
          >
            <div class="flex items-start justify-between gap-3">
              <div class="min-w-0">
                <div class="truncate text-base font-semibold text-slate-950 dark:text-gray-100">{{ item.name }}</div>
                <p class="mt-2 line-clamp-2 text-sm leading-6 text-slate-500 dark:text-gray-400">
                  {{ item.description || t('common.noDescription') }}
                </p>
              </div>
              <span class="rounded-full bg-white px-2.5 py-1 text-xs text-slate-500 ring-1 ring-slate-200 dark:bg-gray-950 dark:ring-gray-800">
                {{ getKnowledgeFileCount(item.id) }} 文件
              </span>
            </div>
            <div class="mt-4 flex items-center justify-between border-t border-slate-200 pt-3 text-sm dark:border-gray-800">
              <span class="text-slate-500 dark:text-gray-400">{{ formatRelativeTime(item.updated_at) }}</span>
              <span class="font-medium text-blue-600 dark:text-blue-300" @click.stop="openKnowledge(item)">管理</span>
            </div>
          </button>
        </div>

        <div v-else-if="activeKnowledgeTab === 'evaluation'" class="grid gap-5 p-5 xl:grid-cols-[minmax(0,0.95fr)_minmax(0,1.05fr)]">
          <section class="rounded-2xl border border-slate-200 bg-white p-5 dark:border-gray-800 dark:bg-gray-950">
            <div class="flex flex-wrap items-start justify-between gap-4">
              <div>
                <h3 class="font-medium text-slate-900 dark:text-gray-100">真实检索链路测评</h3>
                <p class="mt-1 text-sm leading-6 text-slate-500 dark:text-gray-400">
                  对当前知识库逐条调用后端 debug 检索接口，直接验证 dense、sparse、hybrid、窗口扩展和 rerank 后的线上结果。
                </p>
              </div>
              <label class="block w-28">
                <span class="mb-1 block text-xs font-medium text-slate-500 dark:text-gray-400">Top K</span>
                <input
                  v-model.number="retrievalDebugTopK"
                  type="number"
                  min="1"
                  max="50"
                  class="w-full rounded-xl border border-slate-200 bg-white px-3 py-2 text-sm outline-none focus:border-blue-500 dark:border-gray-800 dark:bg-gray-950 dark:text-gray-100"
                />
              </label>
            </div>

            <label class="mt-5 block">
              <span class="mb-2 block text-sm font-medium text-slate-700 dark:text-gray-200">测评用例</span>
              <textarea
                v-model="retrievalEvalRawCases"
                rows="9"
                class="w-full resize-y rounded-2xl border border-slate-200 bg-white px-4 py-3 text-sm leading-6 outline-none focus:border-blue-500 dark:border-gray-800 dark:bg-gray-950 dark:text-gray-100"
                placeholder="问题|期望文件关键词|期望章节关键词"
              ></textarea>
            </label>

            <div class="mt-3 rounded-xl bg-slate-50 px-4 py-3 text-xs leading-5 text-slate-500 dark:bg-gray-900 dark:text-gray-400">
              每行一个用例。只填问题时只展示候选；填写期望文件或章节关键词时，会计算文件命中率和章节命中率。
            </div>

            <div class="mt-5 flex flex-wrap items-center gap-3">
              <button
                type="button"
                class="rounded-2xl bg-slate-900 px-5 py-3 text-sm font-medium text-white disabled:cursor-not-allowed disabled:opacity-60 dark:bg-white dark:text-slate-900"
                :disabled="isRunningRetrievalEval || !selectedKnowledge"
                @click="handleRunRetrievalEvaluation"
              >
                {{ isRunningRetrievalEval ? '测评中...' : '开始测评' }}
              </button>
              <span class="text-sm text-slate-500 dark:text-gray-400">
                当前知识库：{{ selectedKnowledge?.name || '-' }}
              </span>
            </div>

            <div v-if="retrievalEvalError" class="mt-4 rounded-xl bg-red-50 px-4 py-3 text-sm text-red-600 dark:bg-red-950/40 dark:text-red-300">
              {{ retrievalEvalError }}
            </div>
          </section>

          <section class="rounded-2xl border border-slate-200 bg-white p-5 dark:border-gray-800 dark:bg-gray-950">
            <div class="flex flex-wrap items-center justify-between gap-3">
              <h3 class="font-medium text-slate-900 dark:text-gray-100">测评结果</h3>
              <span class="text-xs text-slate-400 dark:text-gray-500">{{ retrievalEvalSummary.total }} cases</span>
            </div>

            <div class="mt-4 grid gap-3 sm:grid-cols-2 lg:grid-cols-4">
              <div class="rounded-xl bg-slate-50 px-4 py-3 dark:bg-gray-900">
                <div class="text-xs text-slate-500 dark:text-gray-400">成功 / 失败</div>
                <div class="mt-1 text-lg font-semibold text-slate-900 dark:text-gray-100">
                  {{ retrievalEvalSummary.succeeded }} / {{ retrievalEvalSummary.failed }}
                </div>
              </div>
              <div class="rounded-xl bg-slate-50 px-4 py-3 dark:bg-gray-900">
                <div class="text-xs text-slate-500 dark:text-gray-400">文件命中率</div>
                <div class="mt-1 text-lg font-semibold text-slate-900 dark:text-gray-100">
                  {{ formatPercent(retrievalEvalSummary.filenameRecall) }}
                </div>
              </div>
              <div class="rounded-xl bg-slate-50 px-4 py-3 dark:bg-gray-900">
                <div class="text-xs text-slate-500 dark:text-gray-400">章节命中率</div>
                <div class="mt-1 text-lg font-semibold text-slate-900 dark:text-gray-100">
                  {{ formatPercent(retrievalEvalSummary.sectionRecall) }}
                </div>
              </div>
              <div class="rounded-xl bg-slate-50 px-4 py-3 dark:bg-gray-900">
                <div class="text-xs text-slate-500 dark:text-gray-400">平均 Top 分数</div>
                <div class="mt-1 text-lg font-semibold text-slate-900 dark:text-gray-100">
                  {{ formatScore(retrievalEvalSummary.averageTopScore) }}
                </div>
              </div>
            </div>

            <div v-if="!retrievalEvalResults.length" class="mt-8 rounded-xl border border-dashed border-slate-200 py-12 text-center text-sm text-slate-500 dark:border-gray-800 dark:text-gray-400">
              还没有测评结果。
            </div>

            <div v-else class="mt-5 max-h-[35rem] space-y-4 overflow-y-auto pr-1">
              <article
                v-for="result in retrievalEvalResults"
                :key="result.id"
                class="rounded-2xl border border-slate-200 bg-white p-4 dark:border-gray-800 dark:bg-gray-950"
              >
                <div class="flex flex-wrap items-start justify-between gap-3">
                  <div class="min-w-0">
                    <div class="text-sm font-semibold text-slate-900 dark:text-gray-100">{{ result.query }}</div>
                    <div class="mt-1 flex flex-wrap items-center gap-2 text-xs text-slate-500 dark:text-gray-400">
                      <span>{{ result.elapsedMs }}ms</span>
                      <span>·</span>
                      <span>{{ result.response?.items.length ?? 0 }} hits</span>
                      <span>·</span>
                      <span>top {{ formatScore(result.topScore) }}</span>
                    </div>
                  </div>
                  <div class="flex shrink-0 flex-wrap gap-2">
                    <span class="rounded-full px-2.5 py-1 text-xs font-medium ring-1" :class="getRetrievalEvalStatusClass(result.filenameHit)">
                      文件 {{ getRetrievalEvalStatusLabel(result.filenameHit) }}
                    </span>
                    <span class="rounded-full px-2.5 py-1 text-xs font-medium ring-1" :class="getRetrievalEvalStatusClass(result.sectionHit)">
                      章节 {{ getRetrievalEvalStatusLabel(result.sectionHit) }}
                    </span>
                  </div>
                </div>

                <div v-if="result.error" class="mt-3 rounded-xl bg-red-50 px-4 py-3 text-sm text-red-600 dark:bg-red-950/40 dark:text-red-300">
                  {{ result.error }}
                </div>

                <div v-else class="mt-4 space-y-3">
                  <div
                    v-for="(item, index) in (result.response?.items ?? []).slice(0, 5)"
                    :key="`${result.id}-${index}-${item.metadata?.embedding_ref ?? 'hit'}`"
                    class="rounded-xl bg-slate-50 p-3 dark:bg-gray-900"
                  >
                    <div class="flex flex-wrap items-center gap-2 text-xs text-slate-500 dark:text-gray-400">
                      <span class="rounded-full bg-emerald-50 px-2 py-0.5 font-medium text-emerald-700 dark:bg-emerald-950/40 dark:text-emerald-200">
                        #{{ index + 1 }} · {{ formatScore(item.score) }}
                      </span>
                      <span>{{ String(item.metadata?.filename ?? item.metadata?.file_id ?? '-') }}</span>
                      <span>·</span>
                      <span>{{ String(item.metadata?.retriever_provider ?? 'retriever') }}</span>
                      <span>·</span>
                      <span>chunk {{ String(item.metadata?.chunk_start ?? item.metadata?.chunk_no ?? '-') }}</span>
                    </div>
                    <div class="mt-2 line-clamp-3 text-sm leading-6 text-slate-700 dark:text-gray-200">{{ item.content }}</div>
                  </div>
                </div>
              </article>
            </div>
          </section>
        </div>

        <div v-else class="grid gap-5 p-5 lg:grid-cols-[minmax(0,1fr)_minmax(0,1fr)]">
          <section class="rounded-2xl border border-slate-200 bg-white p-5 dark:border-gray-800 dark:bg-gray-950">
            <div class="mb-4 flex items-center justify-between">
              <h3 class="font-medium text-slate-900 dark:text-gray-100">分块预览</h3>
              <span class="text-xs text-slate-400 dark:text-gray-500">{{ knowledgeChunks.length }} chunks</span>
            </div>
            <div v-if="isLoadingChunks" class="py-10 text-center text-sm text-slate-500 dark:text-gray-400">正在加载分块预览...</div>
            <div v-else-if="chunkError" class="rounded-xl bg-red-50 px-4 py-3 text-sm text-red-600 dark:bg-red-950/40 dark:text-red-300">{{ chunkError }}</div>
            <div v-else class="max-h-[25rem] space-y-3 overflow-y-auto pr-1">
              <div
                v-for="chunk in knowledgeChunks"
                :key="chunk.chunkId"
                class="rounded-xl bg-slate-50 p-4 dark:bg-gray-900"
              >
                <div class="text-xs font-medium text-blue-600 dark:text-blue-300">chunk #{{ chunk.chunkNo }}</div>
                <div class="mt-2 line-clamp-4 text-sm leading-6 text-slate-700 dark:text-gray-200">{{ chunk.contentText }}</div>
              </div>
              <div v-if="!knowledgeChunks.length" class="py-10 text-center text-sm text-slate-500 dark:text-gray-400">当前还没有可预览的 chunk。</div>
            </div>
          </section>

          <section class="rounded-2xl border border-slate-200 bg-white p-5 dark:border-gray-800 dark:bg-gray-950">
            <div class="mb-4">
              <h3 class="font-medium text-slate-900 dark:text-gray-100">检索调试</h3>
              <p class="mt-1 text-sm text-slate-500 dark:text-gray-400">直接对当前知识库发起一次检索，查看命中来源。</p>
            </div>
            <div class="flex flex-col gap-3 sm:flex-row">
              <input
                v-model="retrievalDebugQuery"
                class="min-w-0 flex-1 rounded-2xl border border-slate-200 bg-white px-4 py-3 text-sm outline-none focus:border-blue-500 dark:border-gray-800 dark:bg-gray-950 dark:text-gray-100"
                placeholder="输入检索问题"
              />
              <button
                type="button"
                class="rounded-2xl bg-slate-900 px-5 py-3 text-sm font-medium text-white disabled:cursor-not-allowed disabled:opacity-60 dark:bg-white dark:text-slate-900"
                :disabled="isRunningRetrievalDebug || !retrievalDebugQuery.trim()"
                @click="handleRunRetrievalDebug"
              >
                {{ isRunningRetrievalDebug ? '检索中...' : '开始调试' }}
              </button>
            </div>
            <div v-if="retrievalDebugError" class="mt-4 rounded-xl bg-red-50 px-4 py-3 text-sm text-red-600 dark:bg-red-950/40 dark:text-red-300">{{ retrievalDebugError }}</div>
            <div v-else-if="retrievalDebugResult" class="mt-4 max-h-[19rem] space-y-3 overflow-y-auto pr-1">
              <div
                v-for="(item, index) in retrievalDebugResult.items"
                :key="`${index}-${item.metadata?.embedding_ref ?? 'match'}`"
                class="rounded-xl bg-slate-50 p-4 dark:bg-gray-900"
              >
                <div class="flex flex-wrap items-center gap-2 text-xs text-slate-500 dark:text-gray-400">
                  <span class="rounded-full bg-emerald-50 px-2.5 py-1 font-medium text-emerald-700 dark:bg-emerald-950/40 dark:text-emerald-200">
                    score {{ typeof item.score === 'number' ? item.score.toFixed(3) : '--' }}
                  </span>
                  <span>{{ String(item.metadata?.retriever_provider ?? 'vector') }}</span>
                  <span v-if="item.metadata?.sparse_algorithm">· {{ String(item.metadata.sparse_algorithm) }}</span>
                  <span>·</span>
                  <span>
                    chunk
                    {{ String(item.metadata?.chunk_start ?? item.metadata?.chunk_no ?? '-') }}
                    <template v-if="item.metadata?.chunk_end && item.metadata.chunk_end !== item.metadata?.chunk_start">
                      -{{ String(item.metadata.chunk_end) }}
                    </template>
                  </span>
                  <span v-if="item.metadata?.window_expanded" class="rounded-full bg-blue-50 px-2.5 py-1 font-medium text-blue-700 dark:bg-blue-950/40 dark:text-blue-200">
                    window +{{ String(item.metadata?.window_expanded_items ?? 0) }}
                  </span>
                </div>
                <div class="mt-2 line-clamp-4 text-sm leading-6 text-slate-700 dark:text-gray-200">{{ item.content }}</div>
              </div>
            </div>
          </section>
        </div>

        <section class="border-t border-slate-200 p-5 dark:border-gray-800">
          <div class="mb-4 flex items-center justify-between">
            <h3 class="font-medium text-slate-900 dark:text-gray-100">最近更新</h3>
            <button type="button" class="text-sm font-medium text-blue-600 dark:text-blue-300" @click="activeKnowledgeTab = 'list'">
              查看全部
            </button>
          </div>
          <div class="grid gap-x-8 gap-y-3 md:grid-cols-2">
            <div
              v-for="item in recentUpdates"
              :key="item.id"
              class="flex items-center gap-3 rounded-xl px-2 py-2 transition hover:bg-slate-50 dark:hover:bg-gray-900"
            >
              <span
                class="flex h-9 w-9 shrink-0 items-center justify-center rounded-xl ring-1"
                :class="getRecentToneClass(item.tone)"
              >
                <svg viewBox="0 0 20 20" fill="none" class="h-4 w-4" stroke="currentColor" stroke-width="1.8">
                  <path d="M6.25 3.75h5L15 7.5v8.75H6.25A1.25 1.25 0 0 1 5 15V5a1.25 1.25 0 0 1 1.25-1.25Z" stroke-linejoin="round" />
                  <path d="M11.25 3.75V7.5H15M7.75 11h4.5M7.75 13.5h3" stroke-linecap="round" />
                </svg>
              </span>
              <div class="min-w-0 flex-1">
                <div class="flex min-w-0 items-center gap-2">
                  <span class="truncate text-sm font-medium text-slate-900 dark:text-gray-100">{{ item.title }}</span>
                  <span class="shrink-0 rounded-full bg-blue-50 px-2 py-0.5 text-[11px] text-blue-600 dark:bg-blue-950/40 dark:text-blue-200">{{ item.tag }}</span>
                </div>
                <div class="mt-1 text-xs text-slate-500 dark:text-gray-400">更新于 {{ formatOptionalDateTime(item.updatedAt) }}</div>
              </div>
            </div>
          </div>
        </section>
      </div>
    </div>

    <Transition
      enter-active-class="transition duration-300 ease-out"
      enter-from-class="opacity-0"
      enter-to-class="opacity-100"
      leave-active-class="transition duration-200 ease-in"
      leave-from-class="opacity-100"
      leave-to-class="opacity-0"
    >
      <div
        v-if="isDrawerOpen"
        class="fixed inset-0 z-40 bg-slate-900/18 backdrop-blur-[2px]"
        @click="closeDrawer"
      ></div>
    </Transition>

    <Transition
      enter-active-class="transition duration-300 ease-out"
      enter-from-class="translate-x-full opacity-0"
      enter-to-class="translate-x-0 opacity-100"
      leave-active-class="transition duration-200 ease-in"
      leave-from-class="translate-x-0 opacity-100"
      leave-to-class="translate-x-full opacity-0"
    >
      <aside
        v-if="isDrawerOpen"
        class="fixed inset-y-0 right-0 z-50 flex w-full max-w-6xl flex-col border-l border-white/50 bg-white/82 shadow-[0_20px_60px_rgba(15,23,42,0.18)] backdrop-blur-2xl dark:border-gray-800/70 dark:bg-gray-950/82"
      >
        <div class="flex items-center justify-between border-b border-gray-200/70 px-6 py-4 dark:border-gray-800/80">
          <div>
            <div class="text-xs font-medium uppercase tracking-[0.18em] text-gray-400 dark:text-gray-500">
              Knowledge Workspace
            </div>
            <div class="mt-1 text-lg font-semibold text-gray-950 dark:text-gray-100">
              {{ selectedKnowledge?.name || t('knowledge.title') }}
            </div>
          </div>
          <button
            type="button"
            class="inline-flex h-10 w-10 items-center justify-center rounded-full text-gray-500 transition hover:bg-gray-100 hover:text-gray-900 dark:hover:bg-gray-900 dark:hover:text-gray-100"
            @click="closeDrawer"
          >
            <svg viewBox="0 0 20 20" fill="none" stroke="currentColor" stroke-width="1.8" class="h-4 w-4">
              <path d="M5 5 15 15M15 5 5 15" stroke-linecap="round" />
            </svg>
          </button>
        </div>

        <div class="flex-1 overflow-y-auto px-6 py-6">
          <div v-if="isLoadingDetail" class="py-12 text-center text-sm text-gray-500 dark:text-gray-400">
            {{ t('knowledge.loadingDetail') }}
          </div>

          <div
            v-else-if="detailError"
            class="rounded-2xl bg-red-50 px-4 py-3 text-sm text-red-600 dark:bg-red-950/40 dark:text-red-300"
          >
            {{ detailError }}
          </div>

          <div v-else-if="selectedKnowledge" class="space-y-6">
            <section class="rounded-[1.75rem] border border-white/70 bg-white/78 p-5 shadow-sm backdrop-blur dark:border-gray-800/80 dark:bg-gray-900/72">
              <div class="flex flex-wrap items-start justify-between gap-4">
                <div class="min-w-0">
                  <div class="text-sm font-semibold text-gray-950 dark:text-gray-100">
                    {{ selectedKnowledge.name }}
                  </div>
                  <p class="mt-1 truncate text-xs text-gray-500 dark:text-gray-400">{{ selectedKnowledge.id }}</p>
                </div>

                <button
                  type="button"
                  class="inline-flex h-9 w-9 items-center justify-center rounded-full text-red-500 transition hover:bg-red-50 hover:text-red-600 dark:hover:bg-red-950/30"
                  :title="t('knowledge.deleteKnowledge')"
                  @click="handleDeleteKnowledge"
                >
                  <svg viewBox="0 0 20 20" fill="none" stroke="currentColor" stroke-width="1.8" class="h-4 w-4">
                    <path d="M7.25 3.75h5.5M4.75 6.25h10.5M8.25 8.75v5M11.75 8.75v5M6 6.25l.6 9.05a1.5 1.5 0 0 0 1.5 1.4h3.8a1.5 1.5 0 0 0 1.5-1.4l.6-9.05" stroke-linecap="round" stroke-linejoin="round" />
                  </svg>
                </button>
              </div>

              <div class="mt-5 grid gap-4 md:grid-cols-2">
                <label class="block">
                  <span class="mb-2 block text-sm font-medium text-gray-700 dark:text-gray-200">{{ t('common.name') }}</span>
                  <input
                    v-model="detailForm.name"
                    class="w-full rounded-2xl border border-gray-300 bg-white px-4 py-3 text-sm outline-none focus:border-blue-500 dark:border-gray-700 dark:bg-gray-900 dark:text-gray-100"
                  />
                </label>

                <label class="block">
                  <span class="mb-2 block text-sm font-medium text-gray-700 dark:text-gray-200">{{ t('common.description') }}</span>
                  <input
                    v-model="detailForm.description"
                    class="w-full rounded-2xl border border-gray-300 bg-white px-4 py-3 text-sm outline-none focus:border-blue-500 dark:border-gray-700 dark:bg-gray-900 dark:text-gray-100"
                  />
                </label>
              </div>

              <div class="mt-4 flex justify-end">
                <button
                  type="button"
                  class="rounded-2xl bg-blue-600 px-5 py-3 text-sm font-medium text-white hover:bg-blue-500 disabled:cursor-not-allowed disabled:opacity-60"
                  :disabled="isSaving"
                  @click="handleSaveKnowledge"
                >
                  {{ isSaving ? t('common.saving') : t('knowledge.saveDetail') }}
                </button>
              </div>
            </section>

            <section class="rounded-[1.75rem] border border-white/70 bg-white/78 p-5 shadow-sm backdrop-blur dark:border-gray-800/80 dark:bg-gray-900/72">
              <div class="mb-4 flex flex-wrap items-center justify-between gap-3">
                <div>
                  <h3 class="font-medium text-gray-900 dark:text-gray-100">知识节点图谱</h3>
                  <p class="mt-1 text-sm text-gray-500 dark:text-gray-400">
                    以知识库、文件和 chunk 为节点展示索引结构，用于排查文件覆盖、切片数量和 RAG 来源链路。
                  </p>
                </div>
                <div class="flex flex-wrap items-center gap-3">
                  <label class="inline-flex items-center gap-2 text-sm text-slate-600 dark:text-gray-300">
                    <input
                      v-model="showGraphChunks"
                      type="checkbox"
                      class="h-4 w-4 rounded border-slate-300 text-blue-600 focus:ring-blue-500"
                      @change="handleGraphChunkVisibilityChange"
                    />
                    显示 Chunk
                  </label>
                  <label class="flex items-center gap-2 text-sm text-slate-600 dark:text-gray-300">
                    <span>上限</span>
                    <input
                      v-model.number="graphChunkLimit"
                      type="number"
                      min="1"
                      max="500"
                      class="h-9 w-20 rounded-xl border border-slate-200 bg-white px-3 text-sm outline-none focus:border-blue-500 disabled:cursor-not-allowed disabled:opacity-60 dark:border-gray-800 dark:bg-gray-950 dark:text-gray-100"
                      :disabled="!showGraphChunks"
                      @change="handleGraphChunkVisibilityChange"
                      @blur="handleGraphChunkVisibilityChange"
                    />
                  </label>
                  <button
                    type="button"
                    class="rounded-xl border border-gray-300 px-3 py-2 text-xs font-medium text-gray-700 transition hover:border-blue-500 hover:text-blue-600 disabled:cursor-not-allowed disabled:opacity-60 dark:border-gray-700 dark:text-gray-200 dark:hover:border-blue-400 dark:hover:text-blue-300"
                    :disabled="isLoadingGraph || !selectedKnowledge"
                    @click="selectedKnowledge && loadKnowledgeGraph(selectedKnowledge.id)"
                  >
                    {{ isLoadingGraph ? '刷新中...' : '刷新图谱' }}
                  </button>
                </div>
              </div>

              <KnowledgeGraph
                :graph="knowledgeGraph"
                :loading="isLoadingGraph"
                :error="graphError"
                @select-node="handleGraphNodeSelect"
              />
            </section>

            <section class="rounded-[1.75rem] border border-white/70 bg-white/78 p-5 shadow-sm backdrop-blur dark:border-gray-800/80 dark:bg-gray-900/72">
              <div class="mb-4 flex flex-wrap items-start justify-between gap-3">
                <div>
                  <h3 class="font-medium text-gray-900 dark:text-gray-100">人工关系治理</h3>
                  <p class="mt-1 text-sm text-gray-500 dark:text-gray-400">
                    选中图谱节点后，为文档、分块或知识库节点补充业务关系。
                  </p>
                </div>
                <div class="rounded-full bg-indigo-50 px-3 py-1 text-xs font-medium text-indigo-700 dark:bg-indigo-950/40 dark:text-indigo-200">
                  {{ manualRelationCount }} 条人工关系
                </div>
              </div>

              <div class="grid gap-4 lg:grid-cols-[minmax(0,0.9fr)_minmax(0,1.1fr)]">
                <div class="space-y-4 rounded-2xl border border-slate-200 bg-slate-50 p-4 dark:border-gray-800 dark:bg-gray-950/70">
                  <div>
                    <div class="text-xs font-medium uppercase text-slate-400 dark:text-gray-500">来源节点</div>
                    <div class="mt-2 truncate rounded-xl bg-white px-3 py-2 text-sm font-medium text-slate-900 ring-1 ring-slate-200 dark:bg-gray-900 dark:text-gray-100 dark:ring-gray-800">
                      {{ selectedGraphNode ? `${getGraphNodeTypeLabel(selectedGraphNode.type)} · ${selectedGraphNode.label}` : '请先在图谱中选择节点' }}
                    </div>
                  </div>

                  <label class="block">
                    <span class="mb-2 block text-sm font-medium text-slate-700 dark:text-gray-200">目标节点</span>
                    <AppSelect
                      v-model="relationForm.target_node_id"
                      :options="graphNodeOptions"
                      :disabled="!relationForm.source_node_id || !knowledgeGraph?.nodes.length"
                    />
                  </label>

                  <label class="block">
                    <span class="mb-2 block text-sm font-medium text-slate-700 dark:text-gray-200">关系类型</span>
                    <AppSelect v-model="relationForm.relation_type" :options="relationTypeOptions" />
                  </label>

                  <label class="block">
                    <span class="mb-2 block text-sm font-medium text-slate-700 dark:text-gray-200">关系说明</span>
                    <textarea
                      v-model="relationForm.description"
                      rows="3"
                      class="w-full resize-none rounded-2xl border border-slate-200 bg-white px-4 py-3 text-sm text-slate-900 outline-none transition focus:border-blue-500 dark:border-gray-800 dark:bg-gray-900 dark:text-gray-100"
                      placeholder="例如：该 chunk 补充说明了文档中的定价规则"
                    ></textarea>
                  </label>

                  <button
                    type="button"
                    class="w-full rounded-2xl bg-indigo-600 px-4 py-3 text-sm font-medium text-white shadow-lg shadow-indigo-600/15 transition hover:bg-indigo-500 disabled:cursor-not-allowed disabled:opacity-60"
                    :disabled="isSavingRelation || !relationForm.source_node_id || !relationForm.target_node_id"
                    @click="handleCreateKnowledgeRelation"
                  >
                    {{ isSavingRelation ? '保存中...' : '添加关系' }}
                  </button>
                </div>

                <div class="min-h-[18rem] rounded-2xl border border-slate-200 bg-white p-4 dark:border-gray-800 dark:bg-gray-950/80">
                  <div class="mb-3 flex items-center justify-between">
                    <h4 class="text-sm font-semibold text-slate-900 dark:text-gray-100">已维护关系</h4>
                    <span class="text-xs text-slate-400 dark:text-gray-500">{{ selectedGraphNodeRelations.length }} 条相关</span>
                  </div>

                  <div v-if="relationError" class="rounded-xl bg-red-50 px-4 py-3 text-sm text-red-600 dark:bg-red-950/40 dark:text-red-300">
                    {{ relationError }}
                  </div>

                  <div v-else-if="!knowledgeRelations.length" class="flex h-48 items-center justify-center rounded-xl bg-slate-50 px-5 text-center text-sm text-slate-500 dark:bg-gray-900 dark:text-gray-400">
                    当前还没有人工关系。选择一个节点并保存关系后，会在这里展示。
                  </div>

                  <div v-else class="max-h-72 space-y-3 overflow-y-auto pr-1">
                    <div
                      v-for="relation in selectedGraphNodeRelations.length ? selectedGraphNodeRelations : knowledgeRelations"
                      :key="relation.id"
                      class="rounded-xl border border-slate-200 bg-slate-50 p-3 dark:border-gray-800 dark:bg-gray-900"
                    >
                      <div class="flex items-start justify-between gap-3">
                        <div class="min-w-0">
                          <div class="flex min-w-0 flex-wrap items-center gap-2 text-sm">
                            <span class="max-w-[10rem] truncate font-medium text-slate-900 dark:text-gray-100">
                              {{ getGraphNodeLabel(relation.source_node_id) }}
                            </span>
                            <span class="rounded-full bg-indigo-100 px-2 py-0.5 text-[11px] font-medium text-indigo-700 dark:bg-indigo-950/50 dark:text-indigo-200">
                              {{ getRelationTypeLabel(relation.relation_type) }}
                            </span>
                            <span class="max-w-[10rem] truncate font-medium text-slate-900 dark:text-gray-100">
                              {{ getGraphNodeLabel(relation.target_node_id) }}
                            </span>
                          </div>
                          <p v-if="relation.description" class="mt-2 line-clamp-2 text-xs leading-5 text-slate-500 dark:text-gray-400">
                            {{ relation.description }}
                          </p>
                        </div>
                        <button
                          type="button"
                          class="inline-flex h-8 w-8 shrink-0 items-center justify-center rounded-lg text-slate-400 transition hover:bg-red-50 hover:text-red-600 disabled:cursor-not-allowed disabled:opacity-50 dark:hover:bg-red-950/30 dark:hover:text-red-300"
                          :disabled="isDeletingRelation(relation.id)"
                          title="删除关系"
                          @click="handleDeleteKnowledgeRelation(relation.id)"
                        >
                          <svg viewBox="0 0 20 20" fill="none" stroke="currentColor" stroke-width="1.8" class="h-4 w-4">
                            <path d="M7.25 3.75h5.5M4.75 6.25h10.5M8.25 8.75v5M11.75 8.75v5M6 6.25l.6 9.05a1.5 1.5 0 0 0 1.5 1.4h3.8a1.5 1.5 0 0 0 1.5-1.4l.6-9.05" stroke-linecap="round" stroke-linejoin="round" />
                          </svg>
                        </button>
                      </div>
                    </div>
                  </div>
                </div>
              </div>
            </section>

            <section class="rounded-[1.75rem] border border-white/70 bg-white/78 p-5 shadow-sm backdrop-blur dark:border-gray-800/80 dark:bg-gray-900/72">
              <div class="mb-4 flex flex-wrap items-center justify-between gap-3">
                <div>
                  <h3 class="font-medium text-gray-900 dark:text-gray-100">{{ t('knowledge.filesTitle') }}</h3>
                  <p class="mt-1 text-sm text-gray-500 dark:text-gray-400">
                    {{ t('knowledge.filesDescription') }}
                  </p>
                </div>
                <div class="flex items-center gap-2">
                  <div class="rounded-full bg-gray-100 px-3 py-1 text-xs font-medium text-gray-600 dark:bg-gray-800 dark:text-gray-300">
                    {{ knowledgeFileStatusFilterLabel }} · {{ visibleKnowledgeFiles.length }} / {{ knowledgeFiles.length }} 个文件
                  </div>
                  <button
                    v-if="knowledgeFileStatusFilter !== 'all'"
                    type="button"
                    class="rounded-xl border border-gray-300 px-3 py-2 text-xs font-medium text-gray-700 transition hover:border-blue-500 hover:text-blue-600 dark:border-gray-700 dark:text-gray-200 dark:hover:border-blue-400 dark:hover:text-blue-300"
                    @click="knowledgeFileStatusFilter = 'all'"
                  >
                    清除筛选
                  </button>
                  <button
                    type="button"
                    class="rounded-xl border border-gray-300 px-3 py-2 text-xs font-medium text-gray-700 transition hover:border-blue-500 hover:text-blue-600 disabled:cursor-not-allowed disabled:opacity-60 dark:border-gray-700 dark:text-gray-200 dark:hover:border-blue-400 dark:hover:text-blue-300"
                    :disabled="isReindexing || !knowledgeFiles.length"
                    @click="handleReindexKnowledge"
                  >
                    {{ isReindexing ? '重建中...' : '重建索引' }}
                  </button>
                </div>
              </div>

              <label
                class="relative block overflow-hidden rounded-[1.5rem] border-2 border-dashed p-8 text-center transition"
                :class="isDragOver
                  ? 'border-blue-400 bg-blue-50/80 dark:border-blue-500 dark:bg-blue-950/20'
                  : 'border-gray-200 bg-[linear-gradient(180deg,_rgba(248,250,252,0.95),_rgba(241,245,249,0.95))] dark:border-gray-800 dark:bg-[linear-gradient(180deg,_rgba(17,24,39,0.88),_rgba(15,23,42,0.9))]'"
                @dragover.prevent="isDragOver = true"
                @dragleave.prevent="isDragOver = false"
                @drop.prevent="handleDrop"
              >
                <input
                  type="file"
                  multiple
                  class="hidden"
                  :disabled="isUploading || !canUseKnowledgeByMembership || knowledgeDocumentLimitReached"
                  @change="handleFileInputChange"
                />

                <div class="pointer-events-none absolute inset-x-10 top-4 h-20 rounded-full bg-white/40 blur-2xl dark:bg-blue-500/10"></div>

                <div class="relative flex flex-col items-center">
                  <div class="mb-4 flex h-16 w-16 items-center justify-center rounded-[1.4rem] bg-white/80 text-blue-600 shadow-sm ring-1 ring-white/60 backdrop-blur dark:bg-gray-900/80 dark:text-blue-300 dark:ring-gray-800">
                    <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" class="h-8 w-8">
                      <path d="M14.5 4H7a2 2 0 0 0-2 2v12a2 2 0 0 0 2 2h10a2 2 0 0 0 2-2V8.5L14.5 4Z" stroke-linejoin="round" />
                      <path d="M14 4v4.5h4.5M12 11v6M9 14l3-3 3 3" stroke-linecap="round" stroke-linejoin="round" />
                    </svg>
                  </div>
                  <div class="text-sm font-medium text-gray-900 dark:text-gray-100">
                    {{ isUploading ? '正在上传文件...' : '拖拽文件到这里，或点击选择文件' }}
                  </div>
                  <div class="mt-2 max-w-md text-xs leading-6 text-gray-500 dark:text-gray-400">
                    支持将 Markdown、PDF、Word 等资料直接拖进来，悬浮时边框会高亮。
                  </div>
                </div>
              </label>

              <div class="mt-4 flex flex-col gap-3 md:flex-row">
                <div class="min-w-0 flex-1">
                  <AppSelect v-model="selectedFileId" :options="attachableFileOptions" />
                </div>
                <button
                  type="button"
                  class="rounded-2xl border border-gray-300 px-4 py-3 text-sm text-gray-700 hover:border-blue-500 hover:text-blue-600 disabled:cursor-not-allowed disabled:opacity-60 dark:border-gray-700 dark:text-gray-200 dark:hover:border-blue-400 dark:hover:text-blue-300"
                  :disabled="!selectedFileId || !canUseKnowledgeByMembership || knowledgeDocumentLimitReached"
                  @click="handleAttachSelectedFile"
                >
                  {{ t('knowledge.addFile') }}
                </button>
              </div>

              <div
                v-if="!knowledgeFiles.length"
                class="mt-5 rounded-2xl bg-gray-50 px-4 py-6 text-center text-sm text-gray-500 dark:bg-gray-900 dark:text-gray-400"
              >
                {{ t('knowledge.noFiles') }}
              </div>

              <div v-else class="mt-5 space-y-3">
                <div
                  v-if="!visibleKnowledgeFiles.length"
                  class="rounded-2xl bg-gray-50 px-4 py-6 text-center text-sm text-gray-500 dark:bg-gray-900 dark:text-gray-400"
                >
                  当前筛选条件下没有文件。
                </div>
                <div
                  v-for="file in visibleKnowledgeFiles"
                  :key="`${file.knowledge_id}-${file.file_id}`"
                  class="group rounded-2xl border border-gray-200 bg-white/80 px-4 py-3 transition hover:border-gray-300 hover:bg-white dark:border-gray-800 dark:bg-gray-950/70 dark:hover:border-gray-700"
                >
                  <div class="flex flex-wrap items-start justify-between gap-3">
                    <div class="flex min-w-0 items-start gap-3">
                      <span
                        class="inline-flex h-10 min-w-10 items-center justify-center rounded-xl px-2 text-[11px] font-semibold"
                        :class="getFileBadgeClass(getFileName(file))"
                      >
                        {{ getFileTypeLabel(getFileName(file)) }}
                      </span>

                      <div class="min-w-0">
                        <div class="truncate font-medium text-gray-900 dark:text-gray-100">{{ getFileName(file) }}</div>
                        <div class="mt-2 flex flex-wrap items-center gap-2 text-xs text-gray-500 dark:text-gray-400">
                          <span
                            class="inline-flex items-center rounded-full px-2 py-0.5 font-medium ring-1"
                            :class="getFileStatusMeta(file).className"
                          >
                            {{ getFileStatusMeta(file).label }}
                          </span>
                          <span>{{ getFileChunkCount(file) }} chunks</span>
                          <span v-if="getFileIndexedAt(file)">
                            最近索引 {{ formatOptionalDateTime(getFileIndexedAt(file)) }}
                          </span>
                          <span v-else>
                            加入于 {{ formatDateTime(file.created_at) }}
                          </span>
                        </div>
                      </div>
                    </div>

                    <div class="flex items-center gap-2">
                      <button
                        v-if="canRetryKnowledgeFile(file)"
                        type="button"
                        class="rounded-xl border border-gray-300 px-3 py-2 text-xs font-medium text-gray-700 transition hover:border-blue-500 hover:text-blue-600 disabled:cursor-not-allowed disabled:opacity-60 dark:border-gray-700 dark:text-gray-200 dark:hover:border-blue-400 dark:hover:text-blue-300"
                        :disabled="isRetryingFile(file.file_id)"
                        @click="handleRetryKnowledgeFile(file.file_id)"
                      >
                        {{ isRetryingFile(file.file_id) ? '重试中...' : '重试' }}
                      </button>
                      <button
                        type="button"
                        class="inline-flex h-9 w-9 items-center justify-center rounded-full text-gray-400 opacity-0 transition group-hover:opacity-100 hover:bg-red-50 hover:text-red-500 dark:hover:bg-red-950/30"
                        :title="t('common.remove')"
                        @click="handleRemoveKnowledgeFile(file.file_id)"
                      >
                        <svg viewBox="0 0 20 20" fill="none" stroke="currentColor" stroke-width="1.8" class="h-4 w-4">
                          <path d="M7.25 3.75h5.5M4.75 6.25h10.5M8.25 8.75v5M11.75 8.75v5M6 6.25l.6 9.05a1.5 1.5 0 0 0 1.5 1.4h3.8a1.5 1.5 0 0 0 1.5-1.4l.6-9.05" stroke-linecap="round" stroke-linejoin="round" />
                        </svg>
                      </button>
                    </div>
                  </div>

                  <div
                    v-if="getFileEmbeddingError(file)"
                    class="mt-3 rounded-xl bg-red-50 px-3 py-2 text-xs leading-5 text-red-700 dark:bg-red-950/30 dark:text-red-200"
                  >
                    {{ getFileEmbeddingError(file) }}
                  </div>
                </div>
              </div>
            </section>

            <section class="rounded-[1.75rem] border border-white/70 bg-white/78 p-5 shadow-sm backdrop-blur dark:border-gray-800/80 dark:bg-gray-900/72">
              <div class="mb-4 flex flex-wrap items-center justify-between gap-3">
                <div>
                  <h3 class="font-medium text-gray-900 dark:text-gray-100">分块预览</h3>
                  <p class="mt-1 text-sm text-gray-500 dark:text-gray-400">
                    查看当前知识库实际切出来的 chunk，确认切片内容和边界是否合理。
                  </p>
                </div>
                <div class="rounded-full bg-gray-100 px-3 py-1 text-xs font-medium text-gray-600 dark:bg-gray-800 dark:text-gray-300">
                  {{ knowledgeChunks.length }} 个 chunk
                </div>
              </div>

              <div class="mb-4 flex justify-end">
                <button
                  type="button"
                  class="rounded-xl border border-gray-300 px-3 py-2 text-xs font-medium text-gray-700 transition hover:border-blue-500 hover:text-blue-600 disabled:cursor-not-allowed disabled:opacity-60 dark:border-gray-700 dark:text-gray-200 dark:hover:border-blue-400 dark:hover:text-blue-300"
                  :disabled="isLoadingChunks || !selectedKnowledge"
                  @click="selectedKnowledge && loadKnowledgeChunks(selectedKnowledge.id)"
                >
                  {{ isLoadingChunks ? '刷新中...' : '刷新分块' }}
                </button>
              </div>

              <div v-if="isLoadingChunks" class="rounded-2xl bg-gray-50 px-4 py-6 text-center text-sm text-gray-500 dark:bg-gray-900 dark:text-gray-400">
                正在加载分块预览...
              </div>

              <div v-else-if="chunkError" class="rounded-2xl bg-red-50 px-4 py-3 text-sm text-red-600 dark:bg-red-950/40 dark:text-red-300">
                {{ chunkError }}
              </div>

              <div v-else-if="!knowledgeChunks.length" class="rounded-2xl bg-gray-50 px-4 py-6 text-center text-sm text-gray-500 dark:bg-gray-900 dark:text-gray-400">
                当前还没有可预览的 chunk。通常意味着文件尚未完成索引，或该知识库里还没有文本内容。
              </div>

              <div v-else class="space-y-3">
                <div
                  v-for="chunk in knowledgeChunks"
                  :key="chunk.chunkId"
                  class="rounded-2xl border border-gray-200 bg-white/80 p-4 dark:border-gray-800 dark:bg-gray-950/70"
                >
                  <div class="flex flex-wrap items-start justify-between gap-3">
                    <div class="flex flex-wrap items-center gap-2 text-xs text-gray-500 dark:text-gray-400">
                      <span class="rounded-full bg-blue-50 px-2.5 py-1 font-medium text-blue-700 dark:bg-blue-950/40 dark:text-blue-200">
                        chunk #{{ chunk.chunkNo }}
                      </span>
                      <span>{{ chunk.filename || chunk.fileId }}</span>
                      <span>·</span>
                      <span>{{ chunk.charCount }} 字符</span>
                      <span v-if="chunk.embeddingRef">· 已向量化</span>
                    </div>
                    <button
                      v-if="isChunkExpandable(chunk)"
                      type="button"
                      class="inline-flex shrink-0 items-center gap-1 rounded-full border border-gray-200 px-2.5 py-1 text-xs font-medium text-gray-600 transition hover:border-blue-300 hover:bg-blue-50 hover:text-blue-600 dark:border-gray-800 dark:text-gray-300 dark:hover:border-blue-800 dark:hover:bg-blue-950/30 dark:hover:text-blue-200"
                      :aria-expanded="isChunkExpanded(chunk.chunkId)"
                      @click="toggleChunkExpanded(chunk.chunkId)"
                    >
                      <svg
                        viewBox="0 0 20 20"
                        fill="none"
                        stroke="currentColor"
                        stroke-width="1.8"
                        class="h-3.5 w-3.5 transition"
                        :class="isChunkExpanded(chunk.chunkId) ? 'rotate-180' : ''"
                      >
                        <path d="M5.5 7.5 10 12l4.5-4.5" stroke-linecap="round" stroke-linejoin="round" />
                      </svg>
                      {{ isChunkExpanded(chunk.chunkId) ? '收起' : '展开' }}
                    </button>
                  </div>
                  <div class="mt-2 text-[11px] leading-5 text-gray-400 dark:text-gray-500">
                    file_id={{ chunk.fileId }}<span v-if="chunk.embeddingRef"> · embedding_ref={{ chunk.embeddingRef }}</span>
                  </div>
                  <div
                    class="mt-3 whitespace-pre-wrap break-words text-sm leading-7 text-gray-800 dark:text-gray-200"
                    :class="isChunkExpanded(chunk.chunkId) ? '' : 'line-clamp-4'"
                  >
                    {{ chunk.contentText }}
                  </div>
                </div>
              </div>
            </section>

            <section class="rounded-[1.75rem] border border-white/70 bg-white/78 p-5 shadow-sm backdrop-blur dark:border-gray-800/80 dark:bg-gray-900/72">
              <div class="mb-4">
                <h3 class="font-medium text-gray-900 dark:text-gray-100">检索调试</h3>
                <p class="mt-1 text-sm text-gray-500 dark:text-gray-400">
                  直接对当前知识库发起一次检索，查看命中了哪些 chunk、分数多少、来源是否正确。
                </p>
              </div>

              <div class="flex flex-col gap-3 md:flex-row">
                <input
                  v-model="retrievalDebugQuery"
                  class="min-w-0 flex-1 rounded-2xl border border-gray-300 bg-white px-4 py-3 text-sm outline-none focus:border-blue-500 dark:border-gray-700 dark:bg-gray-900 dark:text-gray-100"
                  placeholder="输入检索问题"
                />
                <button
                  type="button"
                  class="rounded-2xl bg-slate-900 px-5 py-3 text-sm font-medium text-white hover:bg-slate-800 disabled:cursor-not-allowed disabled:opacity-60 dark:bg-white dark:text-slate-900 dark:hover:bg-gray-100"
                  :disabled="isRunningRetrievalDebug || !retrievalDebugQuery.trim()"
                  @click="handleRunRetrievalDebug"
                >
                  {{ isRunningRetrievalDebug ? '检索中...' : '开始调试' }}
                </button>
              </div>

              <div v-if="retrievalDebugError" class="mt-4 rounded-2xl bg-red-50 px-4 py-3 text-sm text-red-600 dark:bg-red-950/40 dark:text-red-300">
                {{ retrievalDebugError }}
              </div>

              <div
                v-else-if="retrievalDebugResult && !retrievalDebugResult.items.length"
                class="mt-4 rounded-2xl bg-gray-50 px-4 py-6 text-center text-sm text-gray-500 dark:bg-gray-900 dark:text-gray-400"
              >
                没有命中结果。可以继续尝试调整提问方式，或先检查 chunk 预览内容是否完整。
              </div>

              <div v-else-if="retrievalDebugResult" class="mt-4 space-y-3">
                <div class="text-xs text-gray-500 dark:text-gray-400">
                  共命中 {{ retrievalDebugResult.resultCount }} 条结果
                </div>

                <div
                  v-for="(item, index) in retrievalDebugResult.items"
                  :key="`${index}-${item.metadata?.embedding_ref ?? 'match'}`"
                  class="rounded-2xl border border-gray-200 bg-white/80 p-4 dark:border-gray-800 dark:bg-gray-950/70"
                >
                  <div class="flex flex-wrap items-center gap-2 text-xs text-gray-500 dark:text-gray-400">
                    <span class="rounded-full bg-emerald-50 px-2.5 py-1 font-medium text-emerald-700 dark:bg-emerald-950/40 dark:text-emerald-200">
                      score {{ typeof item.score === 'number' ? item.score.toFixed(3) : '--' }}
                    </span>
                    <span class="rounded-full bg-blue-50 px-2.5 py-1 font-medium text-blue-700 dark:bg-blue-950/40 dark:text-blue-200">
                      {{ String(item.metadata?.retriever_provider ?? 'vector') }}
                    </span>
                    <span v-if="item.metadata?.sparse_score" class="rounded-full bg-amber-50 px-2.5 py-1 font-medium text-amber-700 dark:bg-amber-950/40 dark:text-amber-200">
                      sparse {{ Number(item.metadata.sparse_score).toFixed(3) }}
                    </span>
                    <span>{{ String(item.metadata?.filename ?? item.metadata?.file_id ?? '-') }}</span>
                    <span>·</span>
                    <span>
                      chunk #{{ String(item.metadata?.chunk_start ?? item.metadata?.chunk_no ?? '-') }}
                      <template v-if="item.metadata?.chunk_end && item.metadata.chunk_end !== item.metadata?.chunk_start">
                        -{{ String(item.metadata.chunk_end) }}
                      </template>
                    </span>
                    <span v-if="item.metadata?.window_expanded" class="rounded-full bg-indigo-50 px-2.5 py-1 font-medium text-indigo-700 dark:bg-indigo-950/40 dark:text-indigo-200">
                      window +{{ String(item.metadata?.window_expanded_items ?? 0) }}
                    </span>
                  </div>
                  <div class="mt-3 whitespace-pre-wrap break-words text-sm leading-7 text-gray-800 dark:text-gray-200">
                    {{ item.content }}
                  </div>
                  <div class="mt-3 rounded-xl bg-gray-50 px-3 py-2 text-[11px] leading-5 text-gray-500 dark:bg-gray-900 dark:text-gray-400">
                    <div>knowledge_id: {{ String(item.metadata?.knowledge_id ?? '-') }}</div>
                    <div>file_id: {{ String(item.metadata?.file_id ?? '-') }}</div>
                    <div>embedding_ref: {{ String(item.metadata?.embedding_ref ?? '-') }}</div>
                    <div>window_expanded: {{ String(item.metadata?.window_expanded ?? false) }}</div>
                    <div>window_expanded_items: {{ String(item.metadata?.window_expanded_items ?? 0) }}</div>
                    <div>sparse_algorithm: {{ String(item.metadata?.sparse_algorithm ?? '-') }}</div>
                  </div>
                </div>
              </div>
            </section>
          </div>
        </div>
      </aside>
    </Transition>
  </div>
</template>
