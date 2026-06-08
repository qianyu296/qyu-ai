import type { Model } from '@/types'
import { modelApi } from '@/api/models'
import { defineStore } from 'pinia'
import { computed, ref } from 'vue'

const PUBLIC_MODELS_CACHE_KEY = 'qyu_public_models_cache'
const PUBLIC_MODELS_CACHE_TTL = 60 * 1000

interface PublicModelsCache {
  savedAt: number
  data: Model[]
}

export const useModelStore = defineStore('model', () => {
  const models = ref<Model[]>([])
  const baseModels = ref<Model[]>([])
  const isLoading = ref(false)
  const loadedAt = ref(0)
  let loadModelsRequest: Promise<Model[]> | null = null

  const activeModels = computed(() => models.value.filter((model) => model.is_active !== false && isChatCompletionModel(model)))
  const modelsByProvider = computed(() => {
    const map = new Map<string, Model[]>()

    for (const model of activeModels.value) {
      const key = model.owned_by ?? 'other'
      if (!map.has(key)) {
        map.set(key, [])
      }
      map.get(key)?.push(model)
    }

    return map
  })
  const defaultModel = computed(() => activeModels.value[0] ?? null)
  const defaultAllowedModel = computed(() => (isAllowed?: (modelId: string) => boolean) => {
    if (!isAllowed) {
      return defaultModel.value
    }
    return activeModels.value.find((model) => isAllowed(model.id)) ?? null
  })

  function normalizeModel(model: Model): Model {
    const info = model.info ?? undefined
    const params = model.params ?? (info?.params && typeof info.params === 'object'
      ? info.params as Record<string, unknown>
      : {})
    const meta = model.meta ?? info?.meta
    const baseModelId = model.base_model_id ?? (
      typeof info?.base_model_id === 'string'
        ? info.base_model_id
        : typeof info?.baseModelId === 'string'
          ? info.baseModelId
          : null
    )
    const upstreamId = model.upstream_id ?? model.upstreamId ?? (
      typeof info?.upstream_id === 'string'
        ? info.upstream_id
        : typeof info?.upstreamId === 'string'
          ? info.upstreamId
          : typeof params.upstream_id === 'string'
            ? params.upstream_id
            : typeof params.upstreamId === 'string'
              ? params.upstreamId
              : null
    )

    return {
      ...model,
      owned_by: model.owned_by ?? model.provider,
      provider: model.provider ?? model.owned_by,
      base_model_id: baseModelId,
      upstream_id: upstreamId,
      meta,
      params,
      is_active: model.is_active === true,
    }
  }

  function isChatCompletionModel(model: Model) {
    const modelId = model.id.toLowerCase()
    if (modelId.includes('image') || modelId.includes('embedding') || modelId.includes('rerank')) {
      return false
    }

    const endpoint = typeof model.params?.endpoint === 'string'
      ? model.params.endpoint.toLowerCase()
      : ''
    return !endpoint || endpoint.includes('/chat/completions') || endpoint.includes('/responses')
  }

  function setModels(list: Model[]) {
    models.value = list.map(normalizeModel)
    loadedAt.value = Date.now()
    cacheModels(models.value)
  }

  function setBaseModels(list: Model[]) {
    baseModels.value = list.map(normalizeModel)
  }

  function getModelById(id: string) {
    return models.value.find((model) => model.id === id)
  }

  function addModel(model: Model) {
    models.value.push(normalizeModel(model))
  }

  function updateModel(id: string, updates: Partial<Model>) {
    const index = models.value.findIndex((model) => model.id === id)
    if (index !== -1) {
      models.value[index] = normalizeModel({
        ...models.value[index],
        ...updates,
      })
    }
  }

  function removeModel(id: string) {
    models.value = models.value.filter((model) => model.id !== id)
  }

  function cacheModels(list: Model[]) {
    try {
      const payload: PublicModelsCache = {
        savedAt: loadedAt.value || Date.now(),
        data: list,
      }
      sessionStorage.setItem(PUBLIC_MODELS_CACHE_KEY, JSON.stringify(payload))
    } catch {
      // Session storage is only a startup acceleration; ignore quota/privacy failures.
    }
  }

  function restoreCachedModels() {
    if (models.value.length) {
      return true
    }

    try {
      const raw = sessionStorage.getItem(PUBLIC_MODELS_CACHE_KEY)
      if (!raw) {
        return false
      }
      const payload = JSON.parse(raw) as PublicModelsCache
      if (!Array.isArray(payload.data) || Date.now() - payload.savedAt > PUBLIC_MODELS_CACHE_TTL) {
        sessionStorage.removeItem(PUBLIC_MODELS_CACHE_KEY)
        return false
      }
      models.value = payload.data.map(normalizeModel)
      loadedAt.value = payload.savedAt
      return true
    } catch {
      sessionStorage.removeItem(PUBLIC_MODELS_CACHE_KEY)
      return false
    }
  }

  async function loadModels(force = false) {
    if (!force && restoreCachedModels()) {
      return models.value
    }

    if (loadModelsRequest) {
      return loadModelsRequest
    }

    isLoading.value = true
    loadModelsRequest = modelApi.getModels()
      .then((response) => {
        setModels(response.data ?? [])
        return models.value
      })
      .finally(() => {
        isLoading.value = false
        loadModelsRequest = null
      })

    return loadModelsRequest
  }

  async function refreshModels() {
    return loadModels(true)
  }

  return {
    models,
    baseModels,
    isLoading,
    loadedAt,
    activeModels,
    modelsByProvider,
    defaultModel,
    defaultAllowedModel,
    setModels,
    setBaseModels,
    loadModels,
    refreshModels,
    getModelById,
    addModel,
    updateModel,
    removeModel,
  }
})
