import type {
  CreateModelAdminRequest,
  Model,
  ModelAdminDetail,
  ModelAdminListItem,
  ModelAdminListParams,
  ModelOperationResponse,
  ModelsResponse,
  ModelToggleResponse,
  UpdateModelAdminRequest,
} from '@/types'
import { apiClient } from './client'

type RawModelAdminListItem = Partial<ModelAdminListItem> & {
  base_model_id?: string | null
  upstream_id?: string | null
  route_weight?: number | null
  is_active?: boolean
  active?: boolean
  updated_at?: number
  created_at?: number
}

type RawModelAdminDetail = Partial<ModelAdminDetail> & {
  base_model_id?: string | null
  upstream_id?: string | null
  route_weight?: number | null
  profile_image_url?: string | null
  access_grants?: unknown[]
  is_active?: boolean
  active?: boolean
  created_at?: number
  updated_at?: number
}

type RawModelToggleResponse = Partial<ModelToggleResponse> & {
  is_active?: boolean
  active?: boolean
}

type RawPublicModel = Partial<Model> & {
  ownedBy?: string
  owned_by?: string
  connectionType?: string
  connection_type?: string
  baseModelId?: string | null
  base_model_id?: string | null
  isActive?: boolean
  is_active?: boolean
  active?: boolean
  createdAt?: number
  created_at?: number
  updatedAt?: number
  updated_at?: number
  info?: {
    meta?: Model['meta']
    params?: Record<string, unknown>
    baseModelId?: string | null
    base_model_id?: string | null
    source?: string | null
    [key: string]: unknown
  }
}

function getAuthHeaders() {
  const token = localStorage.getItem('token')
  return token ? { Authorization: `Bearer ${token}` } : {}
}

function resolveActiveFlag(value: {
  isActive?: boolean
  is_active?: boolean
  active?: boolean
}) {
  if (typeof value.isActive === 'boolean') {
    return value.isActive
  }
  if (typeof value.is_active === 'boolean') {
    return value.is_active
  }
  if (typeof value.active === 'boolean') {
    return value.active
  }
  return false
}

function normalizeModelAdminListItem(item: RawModelAdminListItem): ModelAdminListItem {
  return {
    id: item.id ?? '',
    name: item.name ?? item.id ?? '',
    baseModelId: item.baseModelId ?? item.base_model_id ?? null,
    provider: item.provider ?? 'openai',
    upstreamId: item.upstreamId ?? item.upstream_id ?? null,
    routeWeight: item.routeWeight ?? item.route_weight ?? null,
    isActive: resolveActiveFlag(item),
    updatedAt: item.updatedAt ?? item.updated_at ?? 0,
    createdAt: item.createdAt ?? item.created_at ?? 0,
  }
}

function normalizeModelAdminDetail(item: RawModelAdminDetail): ModelAdminDetail {
  return {
    id: item.id ?? '',
    baseModelId: item.baseModelId ?? item.base_model_id ?? null,
    name: item.name ?? item.id ?? '',
    provider: item.provider ?? 'openai',
    upstreamId: item.upstreamId ?? item.upstream_id ?? null,
    routeWeight: item.routeWeight ?? item.route_weight ?? null,
    description: item.description ?? null,
    profileImageUrl: item.profileImageUrl ?? item.profile_image_url ?? null,
    meta: item.meta ?? {},
    params: item.params ?? {},
    accessGrants: item.accessGrants ?? item.access_grants ?? [],
    isActive: resolveActiveFlag(item),
    createdAt: item.createdAt ?? item.created_at ?? 0,
    updatedAt: item.updatedAt ?? item.updated_at ?? 0,
  }
}

function normalizeToggleResponse(item: RawModelToggleResponse): ModelToggleResponse {
  return {
    id: item.id ?? '',
    isActive: resolveActiveFlag(item),
  }
}

function normalizePublicModel(model: RawPublicModel): Model {
  const ownedBy = model.owned_by ?? model.ownedBy ?? model.provider
  const provider = model.provider ?? ownedBy
  const baseModelId = model.base_model_id ?? model.baseModelId ?? model.info?.base_model_id ?? model.info?.baseModelId ?? null
  const connectionType = model.connection_type ?? model.connectionType
  const params = model.params ?? model.info?.params ?? {}
  const meta = model.meta ?? model.info?.meta

  return {
    ...model,
    id: model.id ?? '',
    name: model.name ?? model.id ?? '',
    owned_by: ownedBy,
    provider,
    connection_type: connectionType,
    base_model_id: baseModelId,
    meta,
    params,
    info: {
      ...(model.info ?? {}),
      baseModelId,
      base_model_id: baseModelId,
      meta: meta ?? {},
      params,
    },
    is_active: resolveActiveFlag(model),
    created_at: model.created_at ?? model.createdAt,
    updated_at: model.updated_at ?? model.updatedAt,
  }
}

function toModelAdminPayload(body: CreateModelAdminRequest | UpdateModelAdminRequest) {
  return {
    id: body.id,
    base_model_id: body.baseModelId,
    name: body.name,
    provider: body.provider,
    upstream_id: body.upstreamId,
    description: body.description,
    profile_image_url: body.profileImageUrl,
    meta: body.meta,
    params: body.params,
    access_grants: body.accessGrants,
    is_active: body.isActive,
  }
}

async function fetchModelEndpoint(path: string): Promise<ModelsResponse> {
  const response = await fetch(path, {
    headers: getAuthHeaders(),
    credentials: 'include',
  })

  if (response.status === 401) {
    localStorage.removeItem('token')
    throw new Error('Unauthorized')
  }

  if (!response.ok) {
    const error = await response.json().catch(() => ({ detail: response.statusText }))
    throw error
  }

  return response.json() as Promise<ModelsResponse>
}

export const modelApi = {
  async getModels(): Promise<ModelsResponse> {
    const response = await fetchModelEndpoint('/api/models')
    return {
      data: (response.data ?? []).map((model) => normalizePublicModel(model as RawPublicModel)),
    }
  },

  async getBaseModels(): Promise<ModelsResponse> {
    const response = await fetchModelEndpoint('/api/models/base')
    return {
      data: response.data ?? [],
    }
  },

  async list(params?: ModelAdminListParams): Promise<ModelAdminListItem[]> {
    const list = await apiClient.get<RawModelAdminListItem[]>('/models/list', params)
    return list.map(normalizeModelAdminListItem)
  },

  async getById(id: string): Promise<ModelAdminDetail> {
    const model = await apiClient.get<RawModelAdminDetail>('/models/model', { id })
    return normalizeModelAdminDetail(model)
  },

  async create(body: CreateModelAdminRequest): Promise<ModelAdminDetail> {
    const model = await apiClient.post<RawModelAdminDetail>('/models/create', toModelAdminPayload(body))
    return normalizeModelAdminDetail(model)
  },

  async update(body: UpdateModelAdminRequest): Promise<ModelAdminDetail> {
    const model = await apiClient.post<RawModelAdminDetail>('/models/model/update', toModelAdminPayload(body))
    return normalizeModelAdminDetail(model)
  },

  async toggle(id: string): Promise<ModelToggleResponse> {
    const response = await apiClient.post<RawModelToggleResponse>(`/models/model/toggle?id=${encodeURIComponent(id)}`)
    return normalizeToggleResponse(response)
  },

  delete(id: string): Promise<ModelOperationResponse> {
    return apiClient.post('/models/model/delete', { id })
  },

  deleteAll(): Promise<ModelOperationResponse> {
    return apiClient.del('/models/delete/all')
  },

  getTags(): Promise<string[]> {
    return apiClient.get('/models/tags')
  },
}
