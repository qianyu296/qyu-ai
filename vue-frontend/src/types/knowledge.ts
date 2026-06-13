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

export interface KnowledgeGraphNode {
  id: string
  type: 'knowledge' | 'file' | 'chunk' | string
  label: string
  data: Record<string, unknown>
}

export interface KnowledgeGraphEdge {
  id: string
  source: string
  target: string
  type: string
  label?: string | null
  data?: Record<string, unknown>
}

export interface KnowledgeGraphResponse {
  knowledgeId: string
  nodes: KnowledgeGraphNode[]
  edges: KnowledgeGraphEdge[]
}

export interface KnowledgeRelation {
  id: string
  knowledge_id: string
  source_node_id: string
  target_node_id: string
  relation_type: string
  label?: string | null
  description?: string | null
  data?: Record<string, unknown>
  created_at: number
  updated_at: number
}

export interface CreateKnowledgeRelationRequest {
  source_node_id: string
  target_node_id: string
  relation_type: string
  label?: string
  description?: string
  data?: Record<string, unknown>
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
  candidatePoolSize: number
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
  provider: string
  rerankingModel: string | null
  baseUrl: string | null
  apiKey: string | null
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
  rerank_score?: number | null
  lexical_score?: number | null
  external_rerank_score?: number | null
  rerank_model?: string | null
  similarity_cutoff?: number | null
  retriever_provider?: string
  retriever_score?: number | null
  truncated?: boolean
  merged_embedding_refs?: string[]
  postprocessed?: string
  metadata_window_key?: string
}

export interface KnowledgeContextEvent {
  status: 'hit' | 'miss' | 'error' | 'python'
  query: string
  knowledge_ids?: string[]
  result_count?: number
  citations?: Array<Record<string, unknown>>
  items: KnowledgeContextSource[]
  rewritten_query?: string
  query_rewrite_status?: string
  rerank_status?: string
  rerank_provider?: string
  retriever_provider?: string
  retriever_status?: string
  retriever_items?: number
  selected_rag_items?: number
  truncated_items?: number
  dropped_items?: number
  budget_status?: string
  postprocess_provider?: string
  postprocess_status?: string
  merged_items?: number
  window_expanded_items?: number
  error?: unknown
}

export interface UpdateRetrievalConfigRequest {
  provider: string
  topK: number
  candidatePoolSize: number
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

export interface UpdateRetrievalRerankingConfigRequest {
  provider: string
  rerankingModel: string | null
  baseUrl: string | null
  apiKey: string | null
}
