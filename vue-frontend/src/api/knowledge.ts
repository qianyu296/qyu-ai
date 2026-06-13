import type {
  AddFileToKnowledgeRequest,
  CreateKnowledgeRelationRequest,
  CreateKnowledgeRequest,
  FileRecord,
  KnowledgeChunkItem,
  KnowledgeBase,
  KnowledgeFile,
  KnowledgeGraphResponse,
  KnowledgeRelation,
  RetrievalConfigResponse,
  RetrievalDebugQueryRequest,
  RetrievalDebugQueryResponse,
  RetrievalEmbeddingConnectionTestRequest,
  RetrievalEmbeddingConnectionTestResponse,
  RetrievalEmbeddingConfigResponse,
  RetrievalQuerySettingsResponse,
  RetrievalRerankingConfigResponse,
  UpdateRetrievalConfigRequest,
  UpdateRetrievalEmbeddingConfigRequest,
  UpdateRetrievalRerankingConfigRequest,
} from '@/types'
import { apiClient } from './client'

const KNOWLEDGE_INDEX_TIMEOUT_MS = 10 * 60 * 1000

function normalizeRetrievalConfigResponse(payload: Record<string, any>): RetrievalConfigResponse {
  const chunk = payload?.chunk ?? {}
  const qdrant = payload?.qdrant ?? {}

  return {
    provider: payload?.provider ?? 'qdrant',
    topK: typeof payload?.top_k === 'number' ? payload.top_k : Number(payload?.top_k ?? 4),
    candidatePoolSize: typeof payload?.candidate_pool_size === 'number'
      ? payload.candidate_pool_size
      : Number(payload?.candidate_pool_size ?? 30),
    scoreThreshold: typeof payload?.score_threshold === 'number'
      ? payload.score_threshold
      : Number(payload?.score_threshold ?? 0),
    chunk: {
      chunkSize: typeof chunk?.chunk_size === 'number' ? chunk.chunk_size : Number(chunk?.chunk_size ?? 800),
      chunkOverlap: typeof chunk?.chunk_overlap === 'number' ? chunk.chunk_overlap : Number(chunk?.chunk_overlap ?? 120),
    },
    qdrant: {
      url: qdrant?.url ?? null,
      apiKey: qdrant?.api_key ?? null,
      collectionName: qdrant?.collection_name ?? 'rag_document_chunk',
    },
  }
}

function normalizeEmbeddingConfigResponse(payload: Record<string, any>): RetrievalEmbeddingConfigResponse {
  const openaiConfig = payload?.openai_config ?? {}

  return {
    embeddingEngine: payload?.embedding_engine ?? 'openai',
    embeddingModel: payload?.embedding_model ?? 'text-embedding-3-small',
    openaiConfig: {
      upstreamId: typeof openaiConfig?.upstreamId === 'string'
        ? openaiConfig.upstreamId
        : typeof openaiConfig?.upstream_id === 'string'
          ? openaiConfig.upstream_id
          : undefined,
      baseUrl: typeof openaiConfig?.baseUrl === 'string'
        ? openaiConfig.baseUrl
        : typeof openaiConfig?.base_url === 'string'
          ? openaiConfig.base_url
          : undefined,
      apiKey: typeof openaiConfig?.apiKey === 'string'
        ? openaiConfig.apiKey
        : typeof openaiConfig?.api_key === 'string'
          ? openaiConfig.api_key
          : undefined,
    },
    enabled: payload?.enabled !== false,
  }
}

function normalizeQuerySettingsResponse(payload: Record<string, any>): RetrievalQuerySettingsResponse {
  return {
    k: typeof payload?.k === 'number' ? payload.k : Number(payload?.k ?? 4),
    r: typeof payload?.r === 'number' ? payload.r : Number(payload?.r ?? 1),
    template: payload?.template ?? null,
  }
}

function normalizeRerankingConfigResponse(payload: Record<string, any>): RetrievalRerankingConfigResponse {
  return {
    provider: payload?.provider ?? 'deterministic',
    rerankingModel: payload?.reranking_model ?? null,
    baseUrl: payload?.base_url ?? null,
    apiKey: payload?.api_key ?? null,
  }
}

function normalizeEmbeddingConnectionTestResponse(
  payload: Record<string, any>
): RetrievalEmbeddingConnectionTestResponse {
  return {
    success: payload?.success === true,
    message: payload?.message ?? '',
    sourceType: payload?.source_type ?? null,
    resolvedBaseUrl: payload?.resolved_base_url ?? null,
    upstreamId: payload?.upstream_id ?? null,
    upstreamName: payload?.upstream_name ?? null,
    model: payload?.model ?? null,
    vectorDimension: typeof payload?.vector_dimension === 'number'
      ? payload.vector_dimension
      : payload?.vector_dimension == null
        ? null
        : Number(payload.vector_dimension),
  }
}

function normalizeChunkItem(payload: Record<string, any>): KnowledgeChunkItem {
  const chunkNo = payload?.chunkNo ?? payload?.chunk_no
  const charCount = payload?.charCount ?? payload?.char_count

  return {
    chunkId: payload?.chunkId ?? payload?.chunk_id ?? '',
    knowledgeId: payload?.knowledgeId ?? payload?.knowledge_id ?? '',
    fileId: payload?.fileId ?? payload?.file_id ?? '',
    filename: payload?.filename ?? null,
    chunkNo: typeof chunkNo === 'number' ? chunkNo : Number(chunkNo ?? 0),
    embeddingRef: payload?.embeddingRef ?? payload?.embedding_ref ?? null,
    charCount: typeof charCount === 'number' ? charCount : Number(charCount ?? 0),
    contentPreview: payload?.contentPreview ?? payload?.content_preview ?? '',
    contentText: payload?.contentText ?? payload?.content_text ?? '',
  }
}

function normalizeRetrievalDebugQueryResponse(payload: Record<string, any>): RetrievalDebugQueryResponse {
  const requestedK = payload?.requestedK ?? payload?.requested_k
  const items = Array.isArray(payload?.items) ? payload.items : []

  return {
    knowledgeId: payload?.knowledgeId ?? payload?.knowledge_id ?? '',
    query: payload?.query ?? '',
    requestedK: requestedK == null ? null : Number(requestedK),
    resultCount: Number(payload?.resultCount ?? payload?.result_count ?? items.length),
    items: items.map((item: Record<string, any>) => ({
      content: item?.content ?? '',
      score: item?.score == null ? null : Number(item.score),
      metadata: item?.metadata && typeof item.metadata === 'object' ? item.metadata : {},
    })),
  }
}

function toRetrievalConfigRequest(body: UpdateRetrievalConfigRequest) {
  return {
    provider: body.provider,
    top_k: body.topK,
    candidate_pool_size: body.candidatePoolSize,
    score_threshold: body.scoreThreshold,
    chunk: {
      chunk_size: body.chunk.chunkSize,
      chunk_overlap: body.chunk.chunkOverlap,
    },
    qdrant: {
      url: body.qdrant.url,
      api_key: body.qdrant.apiKey,
      collection_name: body.qdrant.collectionName,
    },
  }
}

function toEmbeddingConfigRequest(body: UpdateRetrievalEmbeddingConfigRequest) {
  return {
    embedding_engine: body.embeddingEngine,
    embedding_model: body.embeddingModel,
    openai_config: {
      ...(body.openaiConfig ?? {}),
      upstream_id: typeof body.openaiConfig?.upstreamId === 'string' ? body.openaiConfig.upstreamId : undefined,
      base_url: typeof body.openaiConfig?.baseUrl === 'string' ? body.openaiConfig.baseUrl : undefined,
      api_key: typeof body.openaiConfig?.apiKey === 'string' ? body.openaiConfig.apiKey : undefined,
    },
    enabled: body.enabled,
  }
}

function toEmbeddingConnectionTestRequest(body: RetrievalEmbeddingConnectionTestRequest) {
  return {
    embedding_engine: body.embeddingEngine,
    embedding_model: body.embeddingModel,
    openai_config: {
      ...(body.openaiConfig ?? {}),
      upstream_id: typeof body.openaiConfig?.upstreamId === 'string' ? body.openaiConfig.upstreamId : undefined,
      base_url: typeof body.openaiConfig?.baseUrl === 'string' ? body.openaiConfig.baseUrl : undefined,
      api_key: typeof body.openaiConfig?.apiKey === 'string' ? body.openaiConfig.apiKey : undefined,
    },
    enabled: body.enabled,
    sample_text: body.sampleText,
  }
}

function toRerankingConfigRequest(body: UpdateRetrievalRerankingConfigRequest) {
  return {
    provider: body.provider,
    reranking_model: body.rerankingModel,
    base_url: body.baseUrl,
    api_key: body.apiKey,
  }
}

export const knowledgeApi = {
  create(body: CreateKnowledgeRequest): Promise<KnowledgeBase> {
    return apiClient.post('/knowledge/create', body)
  },

  list(page?: number): Promise<KnowledgeBase[] | { items: KnowledgeBase[] }> {
    return apiClient.get('/knowledge/', page ? { page } : undefined)
  },

  search(params?: {
    query?: string
    view_option?: string
    page?: number
  }): Promise<KnowledgeBase[] | { items: KnowledgeBase[] }> {
    return apiClient.get('/knowledge/search', params)
  },

  getById(id: string): Promise<KnowledgeBase> {
    return apiClient.get(`/knowledge/${id}`)
  },

  async listChunks(
    id: string,
    params?: {
      page?: number
      page_size?: number
    }
  ): Promise<KnowledgeChunkItem[]> {
    const response = await apiClient.get<Record<string, any>[] | { items: Record<string, any>[] }>(
      `/knowledge/${id}/chunks`,
      params
    )
    const items = Array.isArray(response) ? response : response.items ?? []
    return items.map(normalizeChunkItem)
  },

  getGraph(
    id: string,
    params?: {
      chunk_limit?: number
    }
  ): Promise<KnowledgeGraphResponse> {
    return apiClient.get(`/knowledge/${id}/graph`, params)
  },

  listRelations(id: string): Promise<KnowledgeRelation[]> {
    return apiClient.get(`/knowledge/${id}/relations`)
  },

  createRelation(id: string, body: CreateKnowledgeRelationRequest): Promise<KnowledgeRelation> {
    return apiClient.post(`/knowledge/${id}/relations`, body)
  },

  deleteRelation(id: string, relationId: string): Promise<void> {
    return apiClient.del(`/knowledge/${id}/relations/${relationId}`)
  },

  listFiles(
    id: string,
    params?: {
      query?: string
      view_option?: string
      order_by?: string
      direction?: 'asc' | 'desc'
      page?: number
    }
  ): Promise<KnowledgeFile[] | { items: KnowledgeFile[] }> {
    return apiClient.get(`/knowledge/${id}/files`, params)
  },

  listAttachableFiles(id: string): Promise<FileRecord[]> {
    return apiClient.get(`/knowledge/${id}/available-files`)
  },

  update(
    id: string,
    body: Partial<KnowledgeBase> & { name?: string; description?: string; data?: Record<string, unknown> }
  ): Promise<KnowledgeBase> {
    return apiClient.post(`/knowledge/${id}/update`, body)
  },

  addFile(id: string, body: AddFileToKnowledgeRequest): Promise<KnowledgeFile> {
    return apiClient.post(`/knowledge/${id}/file/add`, body, KNOWLEDGE_INDEX_TIMEOUT_MS)
  },

  updateFile(id: string, body: AddFileToKnowledgeRequest): Promise<KnowledgeFile> {
    return apiClient.post(`/knowledge/${id}/file/update`, body, KNOWLEDGE_INDEX_TIMEOUT_MS)
  },

  removeFile(id: string, body: AddFileToKnowledgeRequest): Promise<void> {
    return apiClient.post(`/knowledge/${id}/file/remove`, body)
  },

  reset(id: string): Promise<void> {
    return apiClient.post(`/knowledge/${id}/reset`, undefined, KNOWLEDGE_INDEX_TIMEOUT_MS)
  },

  reindex(id: string): Promise<void> {
    return apiClient.post(`/knowledge/${id}/reindex`, undefined, KNOWLEDGE_INDEX_TIMEOUT_MS)
  },

  delete(id: string): Promise<void> {
    return apiClient.del(`/knowledge/${id}/delete`)
  },

  async getRetrievalConfig(): Promise<RetrievalConfigResponse> {
    const response = await apiClient.get<Record<string, any>>('/retrieval/config')
    return normalizeRetrievalConfigResponse(response)
  },

  async updateRetrievalConfig(body: UpdateRetrievalConfigRequest): Promise<RetrievalConfigResponse> {
    const response = await apiClient.post<Record<string, any>>('/retrieval/config/update', toRetrievalConfigRequest(body))
    return normalizeRetrievalConfigResponse(response)
  },

  async getEmbeddingConfig(): Promise<RetrievalEmbeddingConfigResponse> {
    const response = await apiClient.get<Record<string, any>>('/retrieval/embedding')
    return normalizeEmbeddingConfigResponse(response)
  },

  async updateEmbeddingConfig(body: UpdateRetrievalEmbeddingConfigRequest): Promise<RetrievalEmbeddingConfigResponse> {
    const response = await apiClient.post<Record<string, any>>('/retrieval/embedding/update', toEmbeddingConfigRequest(body))
    return normalizeEmbeddingConfigResponse(response)
  },

  async testEmbeddingConnection(
    body: RetrievalEmbeddingConnectionTestRequest
  ): Promise<RetrievalEmbeddingConnectionTestResponse> {
    const response = await apiClient.post<Record<string, any>>(
      '/retrieval/embedding/test',
      toEmbeddingConnectionTestRequest(body)
    )
    return normalizeEmbeddingConnectionTestResponse(response)
  },

  async getQuerySettings(): Promise<RetrievalQuerySettingsResponse> {
    const response = await apiClient.get<Record<string, any>>('/retrieval/query/settings')
    return normalizeQuerySettingsResponse(response)
  },

  async getRerankingConfig(): Promise<RetrievalRerankingConfigResponse> {
    const response = await apiClient.get<Record<string, any>>('/retrieval/reranking')
    return normalizeRerankingConfigResponse(response)
  },

  async updateRerankingConfig(
    body: UpdateRetrievalRerankingConfigRequest
  ): Promise<RetrievalRerankingConfigResponse> {
    const response = await apiClient.post<Record<string, any>>(
      '/retrieval/reranking/update',
      toRerankingConfigRequest(body)
    )
    return normalizeRerankingConfigResponse(response)
  },

  async debugQuery(body: RetrievalDebugQueryRequest): Promise<RetrievalDebugQueryResponse> {
    const response = await apiClient.post<Record<string, any>>('/retrieval/query/debug', {
      knowledge_id: body.knowledgeId,
      query: body.query,
      k: body.k,
    })
    return normalizeRetrievalDebugQueryResponse(response)
  },
}
