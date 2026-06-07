export interface ModelCapabilities {
  vision: boolean
  file_upload: boolean
  web_search: boolean
  image_generation: boolean
  code_interpreter: boolean
  terminal: boolean
  citations: boolean
  usage: boolean
}

export interface ModelMeta {
  description?: string
  profile_image_url?: string
  capabilities?: ModelCapabilities
  [key: string]: unknown
}

export interface Model {
  id: string
  name: string
  owned_by?: string
  provider?: string
  external?: boolean
  connection_type?: string
  base_model_id?: string | null
  upstream_id?: string | null
  upstreamId?: string | null
  info?: {
    meta: ModelMeta
    params?: Record<string, unknown>
    baseModelId?: string | null
    base_model_id?: string | null
    upstreamId?: string | null
    upstream_id?: string | null
    source?: string | null
    [key: string]: unknown
  }
  meta?: ModelMeta
  params?: Record<string, unknown>
  access_grants?: string[]
  is_active?: boolean
  created_at?: number
  updated_at?: number
}

export interface ModelsResponse {
  data: Model[]
}

export interface CreateModelRequest {
  id: string
  base_model_id: string | null
  name: string
  meta: ModelMeta
  params?: Record<string, unknown>
  access_grants?: string[]
  is_active?: boolean
}

export interface ModelAdminListItem {
  id: string
  name: string
  baseModelId: string | null
  provider: string
  upstreamId?: string | null
  routeWeight?: number | null
  isActive: boolean
  updatedAt: number
  createdAt: number
}

export interface ModelAdminDetail {
  id: string
  baseModelId: string | null
  name: string
  provider: string
  upstreamId?: string | null
  routeWeight?: number | null
  description: string | null
  profileImageUrl: string | null
  meta: Record<string, unknown>
  params: Record<string, unknown>
  accessGrants: unknown[]
  isActive: boolean
  createdAt: number
  updatedAt: number
}

export interface CreateModelAdminRequest {
  id: string
  baseModelId: string | null
  name: string
  provider: string
  upstreamId?: string | null
  description?: string | null
  profileImageUrl?: string | null
  meta?: Record<string, unknown>
  params?: Record<string, unknown>
  accessGrants?: unknown[]
  isActive?: boolean
}

export interface UpdateModelAdminRequest extends CreateModelAdminRequest {}

export interface ModelAdminListParams {
  query?: string
  view_option?: string
  tag?: string
  order_by?: string
  direction?: string
  page?: number
}

export interface ModelToggleResponse {
  id: string
  isActive: boolean
}

export interface ModelOperationResponse {
  success?: boolean
  message?: string
}
