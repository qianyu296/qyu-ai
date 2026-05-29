export interface KnowledgeBase {
  id: string
  user_id: string
  name: string
  description: string
  access_grants: string[]
  data?: Record<string, unknown>
  created_at: number
  updated_at: number
}

export interface CreateKnowledgeRequest {
  name: string
  description: string
  access_grants?: string[]
}

export interface AddFileToKnowledgeRequest {
  file_id: string
}

export interface KnowledgeFile {
  id: string
  knowledge_id: string
  file_id: string
  filename: string
  status: string
  content_type?: string | null
  size?: number | null
  process_status?: string | null
  process_result?: Record<string, unknown> | null
  chunk_count?: number | null
  embedding_error?: string | null
  indexed_at?: number | null
  created_at: number
  updated_at?: number | null
}

export interface KnowledgeChunkItem {
  chunkId: string
  knowledgeId: string
  fileId: string
  filename: string | null
  chunkNo: number
  embeddingRef: string | null
  charCount: number
  contentPreview: string
  contentText: string
}

export interface RetrievalDebugQueryRequest {
  knowledgeId: string
  query: string
  k?: number
}

export interface RetrievalDebugQueryResultItem {
  content: string
  score: number | null
  metadata: Record<string, unknown>
}

export interface RetrievalDebugQueryResponse {
  knowledgeId: string
  query: string
  requestedK: number | null
  resultCount: number
  items: RetrievalDebugQueryResultItem[]
}

export interface RetrievalConfigResponse {
  provider: string
  topK: number
  scoreThreshold: number
  chunk: {
    chunkSize: number
    chunkOverlap: number
  }
  qdrant: {
    url: string | null
    apiKey: string | null
    collectionName: string
  }
}

export interface RetrievalEmbeddingConfigResponse {
  embeddingEngine: string
  embeddingModel: string
  openaiConfig: {
    upstreamId?: string
    baseUrl?: string
    apiKey?: string
    [key: string]: unknown
  }
  enabled: boolean
}

export interface RetrievalEmbeddingConnectionTestRequest {
  embeddingEngine: string
  embeddingModel: string
  openaiConfig: {
    upstreamId?: string
    baseUrl?: string
    apiKey?: string
    [key: string]: unknown
  }
  enabled: boolean
  sampleText?: string
}

export interface RetrievalEmbeddingConnectionTestResponse {
  success: boolean
  message: string
  sourceType: string | null
  resolvedBaseUrl: string | null
  upstreamId: string | null
  upstreamName: string | null
  model: string | null
  vectorDimension: number | null
}

export interface RetrievalQuerySettingsResponse {
  k: number
  r: number
  template: string | null
}

export interface RetrievalRerankingConfigResponse {
  rerankingModel: string | null
}

export interface KnowledgeContextSource {
  source_id: string
  knowledge_id: string | null
  file_id: string | null
  filename: string | null
  chunk_start: number | null
  chunk_end: number | null
  score: number | null
  content_preview: string
  embedding_ref: string | null
}

export interface KnowledgeContextEvent {
  status: 'hit' | 'miss' | 'error'
  query: string
  knowledge_ids: string[]
  result_count: number
  items: KnowledgeContextSource[]
}

export interface UpdateRetrievalConfigRequest {
  provider: string
  topK: number
  scoreThreshold: number
  chunk: {
    chunkSize: number
    chunkOverlap: number
  }
  qdrant: {
    url: string | null
    apiKey: string | null
    collectionName: string
  }
}

export interface UpdateRetrievalEmbeddingConfigRequest {
  embeddingEngine: string
  embeddingModel: string
  openaiConfig: {
    upstreamId?: string
    baseUrl?: string
    apiKey?: string
    [key: string]: unknown
  }
  enabled: boolean
}
