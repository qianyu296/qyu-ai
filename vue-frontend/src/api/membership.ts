import type {
  MembershipActivationCode,
  MembershipActivationCodeGeneratePayload,
  MembershipActivationCodeRedeemResult,
  MembershipActivationCodeUpdatePayload,
  MembershipAuditLog,
  MembershipBenefits,
  MembershipMe,
  MembershipOrder,
  MembershipPlan,
  MembershipPlanUpdatePayload,
  MembershipUsage,
  MembershipUserItem,
  MembershipUserUpdatePayload,
} from '@/types'
import { apiClient } from './client'

type RawMembershipBenefits = Partial<MembershipBenefits> & {
  chat_enabled?: boolean
  image_generation_enabled?: boolean
  knowledge_enabled?: boolean
  knowledge_document_limit?: number
  daily_image_limit?: number
  allowed_model_ids?: string[]
  extra_benefits?: Record<string, unknown>
}

type RawMembershipUsage = Partial<MembershipUsage> & {
  usage_type?: string
  used_count?: number
  limit_count?: number
  remaining_count?: number | null
}

type RawMembershipPlan = Partial<MembershipPlan> & {
  benefits?: RawMembershipBenefits
  created_at?: number | null
  updated_at?: number | null
}

type RawMembershipMe = Partial<MembershipMe> & {
  user_id?: string
  plan_code?: string
  plan_name?: string
  starts_at?: number | null
  expires_at?: number | null
  benefits?: RawMembershipBenefits
  usage?: RawMembershipUsage[]
  plans?: RawMembershipPlan[]
}

type RawMembershipUserItem = Partial<MembershipUserItem> & {
  id?: string
  user_id?: string
  user_status?: string
  plan_code?: string
  plan_name?: string
  membership_status?: string
  starts_at?: number | null
  expires_at?: number | null
  benefit_overrides?: Record<string, unknown>
  effective_benefits?: MembershipUserItem['effectiveBenefits']
  image_used_today?: number
}

type RawMembershipActivationCode = Partial<MembershipActivationCode> & {
  plan_code?: string
  plan_name?: string
  duration_days?: number | null
  code_expires_at?: number | null
  used_by_user_id?: string | null
  used_by_email?: string | null
  used_at?: number | null
  created_by?: string | null
  updated_by?: string | null
  created_at?: number | null
  updated_at?: number | null
}

type RawMembershipActivationCodeRedeemResult = Partial<MembershipActivationCodeRedeemResult> & {
  activation_code?: RawMembershipActivationCode
  membership?: RawMembershipMe
}

const defaultBenefits: MembershipBenefits = {
  chatEnabled: true,
  imageGenerationEnabled: false,
  knowledgeEnabled: false,
  knowledgeDocumentLimit: 0,
  dailyImageLimit: 0,
  allowedModelIds: [],
  extraBenefits: {},
}

function normalizeBenefits(value?: RawMembershipBenefits | null): MembershipBenefits {
  return {
    chatEnabled: value?.chatEnabled ?? value?.chat_enabled ?? defaultBenefits.chatEnabled,
    imageGenerationEnabled: value?.imageGenerationEnabled ?? value?.image_generation_enabled ?? defaultBenefits.imageGenerationEnabled,
    knowledgeEnabled: value?.knowledgeEnabled ?? value?.knowledge_enabled ?? defaultBenefits.knowledgeEnabled,
    knowledgeDocumentLimit: value?.knowledgeDocumentLimit ?? value?.knowledge_document_limit ?? defaultBenefits.knowledgeDocumentLimit,
    dailyImageLimit: value?.dailyImageLimit ?? value?.daily_image_limit ?? defaultBenefits.dailyImageLimit,
    allowedModelIds: value?.allowedModelIds ?? value?.allowed_model_ids ?? [],
    extraBenefits: value?.extraBenefits ?? value?.extra_benefits ?? {},
  }
}

function normalizeUsage(item: RawMembershipUsage): MembershipUsage {
  return {
    usageType: item.usageType ?? item.usage_type ?? '',
    usedCount: item.usedCount ?? item.used_count ?? 0,
    limitCount: item.limitCount ?? item.limit_count ?? 0,
    remainingCount: item.remainingCount ?? item.remaining_count ?? null,
  }
}

function normalizePlan(item: RawMembershipPlan): MembershipPlan {
  return {
    code: item.code ?? 'normal',
    name: item.name ?? item.code ?? '普通用户',
    status: item.status ?? 'active',
    benefits: normalizeBenefits(item.benefits),
    createdAt: item.createdAt ?? item.created_at ?? null,
    updatedAt: item.updatedAt ?? item.updated_at ?? null,
  }
}

function normalizeMe(item: RawMembershipMe): MembershipMe {
  return {
    userId: item.userId ?? item.user_id ?? '',
    planCode: item.planCode ?? item.plan_code ?? 'normal',
    planName: item.planName ?? item.plan_name ?? '普通用户',
    status: item.status ?? 'active',
    startsAt: item.startsAt ?? item.starts_at ?? null,
    expiresAt: item.expiresAt ?? item.expires_at ?? null,
    expired: item.expired ?? false,
    benefits: normalizeBenefits(item.benefits),
    usage: (item.usage ?? []).map(normalizeUsage),
    plans: (item.plans ?? []).map(normalizePlan),
  }
}

function normalizeMembershipUser(item: RawMembershipUserItem): MembershipUserItem {
  return {
    userId: item.userId ?? item.user_id ?? item.id ?? '',
    name: item.name ?? '',
    email: item.email ?? '',
    role: item.role ?? '',
    userStatus: item.userStatus ?? item.user_status ?? '',
    planCode: item.planCode ?? item.plan_code ?? 'normal',
    planName: item.planName ?? item.plan_name ?? '普通用户',
    membershipStatus: item.membershipStatus ?? item.membership_status ?? 'active',
    startsAt: item.startsAt ?? item.starts_at ?? null,
    expiresAt: item.expiresAt ?? item.expires_at ?? null,
    expired: item.expired ?? false,
    benefitOverrides: item.benefitOverrides ?? item.benefit_overrides ?? {},
    effectiveBenefits: normalizeBenefits(item.effectiveBenefits ?? item.effective_benefits),
    imageUsedToday: item.imageUsedToday ?? item.image_used_today ?? 0,
  }
}

function normalizeActivationCode(item: RawMembershipActivationCode): MembershipActivationCode {
  return {
    id: item.id ?? '',
    code: item.code ?? '',
    planCode: item.planCode ?? item.plan_code ?? 'normal',
    planName: item.planName ?? item.plan_name ?? item.planCode ?? item.plan_code ?? '普通用户',
    durationDays: item.durationDays ?? item.duration_days ?? null,
    status: item.status ?? 'active',
    codeExpiresAt: item.codeExpiresAt ?? item.code_expires_at ?? null,
    expired: item.expired ?? false,
    usedByUserId: item.usedByUserId ?? item.used_by_user_id ?? null,
    usedByEmail: item.usedByEmail ?? item.used_by_email ?? null,
    usedAt: item.usedAt ?? item.used_at ?? null,
    note: item.note ?? null,
    source: item.source ?? null,
    createdBy: item.createdBy ?? item.created_by ?? null,
    updatedBy: item.updatedBy ?? item.updated_by ?? null,
    createdAt: item.createdAt ?? item.created_at ?? null,
    updatedAt: item.updatedAt ?? item.updated_at ?? null,
  }
}

function toPlanUpdateRequest(body: MembershipPlanUpdatePayload) {
  return {
    code: body.code,
    name: body.name,
    status: body.status,
    chat_enabled: body.chatEnabled,
    image_generation_enabled: body.imageGenerationEnabled,
    knowledge_enabled: body.knowledgeEnabled,
    knowledge_document_limit: body.knowledgeDocumentLimit,
    daily_image_limit: body.dailyImageLimit,
    allowed_model_ids: body.allowedModelIds,
    extra_benefits: body.extraBenefits ?? {},
    reason: body.reason,
  }
}

function toUserUpdateRequest(body: MembershipUserUpdatePayload) {
  return {
    plan_code: body.planCode,
    status: body.status,
    starts_at: body.startsAt,
    expires_at: body.expiresAt,
    benefit_overrides: body.benefitOverrides ?? {},
    reason: body.reason,
  }
}

function toActivationCodeGenerateRequest(body: MembershipActivationCodeGeneratePayload) {
  return {
    plan_code: body.planCode,
    count: body.count,
    duration_days: body.durationDays,
    code_expires_at: body.codeExpiresAt,
    prefix: body.prefix,
    note: body.note,
  }
}

function toActivationCodeUpdateRequest(body: MembershipActivationCodeUpdatePayload) {
  return {
    plan_code: body.planCode,
    duration_days: body.durationDays,
    status: body.status,
    code_expires_at: body.codeExpiresAt,
    note: body.note,
    reason: body.reason,
  }
}

export const membershipApi = {
  getMe(): Promise<MembershipMe> {
    return apiClient.get<RawMembershipMe>('/membership/me').then(normalizeMe)
  },

  listPlans(): Promise<MembershipPlan[]> {
    return apiClient.get<RawMembershipPlan[]>('/membership/plans').then((items) => items.map(normalizePlan))
  },

  updatePlans(body: MembershipPlanUpdatePayload[]): Promise<MembershipPlan[]> {
    return apiClient
      .put<RawMembershipPlan[]>('/membership/plans', body.map(toPlanUpdateRequest))
      .then((items) => items.map(normalizePlan))
  },

  listUsers(params?: { query?: string; page?: number }): Promise<MembershipUserItem[]> {
    return apiClient
      .get<RawMembershipUserItem[]>('/membership/users', params as Record<string, string | number | boolean>)
      .then((items) => items.map(normalizeMembershipUser))
  },

  updateUser(userId: string, body: MembershipUserUpdatePayload): Promise<MembershipUserItem> {
    return apiClient
      .post<RawMembershipUserItem>(`/membership/users/${userId}`, toUserUpdateRequest(body))
      .then(normalizeMembershipUser)
  },

  listOrders(params?: { page?: number }): Promise<MembershipOrder[]> {
    return apiClient.get('/membership/orders', params as Record<string, string | number | boolean>)
  },

  listActivationCodes(params?: { query?: string; status?: string; page?: number }): Promise<MembershipActivationCode[]> {
    return apiClient
      .get<RawMembershipActivationCode[]>('/membership/activation-codes', params as Record<string, string | number | boolean>)
      .then((items) => items.map(normalizeActivationCode))
  },

  generateActivationCodes(body: MembershipActivationCodeGeneratePayload): Promise<MembershipActivationCode[]> {
    return apiClient
      .post<RawMembershipActivationCode[]>('/membership/activation-codes/generate', toActivationCodeGenerateRequest(body))
      .then((items) => items.map(normalizeActivationCode))
  },

  updateActivationCode(id: string, body: MembershipActivationCodeUpdatePayload): Promise<MembershipActivationCode> {
    return apiClient
      .put<RawMembershipActivationCode>(`/membership/activation-codes/${encodeURIComponent(id)}`, toActivationCodeUpdateRequest(body))
      .then(normalizeActivationCode)
  },

  deleteActivationCode(id: string): Promise<void> {
    return apiClient.del(`/membership/activation-codes/${encodeURIComponent(id)}`)
  },

  redeemActivationCode(code: string): Promise<MembershipActivationCodeRedeemResult> {
    return apiClient
      .post<RawMembershipActivationCodeRedeemResult>('/membership/activation-codes/redeem', { code })
      .then((item) => ({
        activationCode: normalizeActivationCode(item.activationCode ?? item.activation_code ?? {}),
        membership: normalizeMe(item.membership ?? {}),
      }))
  },

  listAuditLogs(params?: { page?: number }): Promise<MembershipAuditLog[]> {
    return apiClient.get('/membership/audit-logs', params as Record<string, string | number | boolean>)
  },
}
