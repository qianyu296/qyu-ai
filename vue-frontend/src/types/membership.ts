export type MembershipPlanCode = 'normal' | 'vip' | 'svip'
export type MembershipStatus = 'active' | 'disabled' | 'expired'

export interface MembershipBenefits {
  chatEnabled: boolean
  imageGenerationEnabled: boolean
  knowledgeEnabled: boolean
  knowledgeDocumentLimit: number
  dailyImageLimit: number
  allowedModelIds: string[]
  extraBenefits: Record<string, unknown>
}

export interface MembershipUsage {
  usageType: string
  usedCount: number
  limitCount: number
  remainingCount: number | null
}

export interface MembershipPlan {
  code: MembershipPlanCode | string
  name: string
  status: MembershipStatus | string
  benefits: MembershipBenefits
  createdAt: number | null
  updatedAt: number | null
}

export interface MembershipMe {
  userId: string
  planCode: MembershipPlanCode | string
  planName: string
  status: MembershipStatus | string
  startsAt: number | null
  expiresAt: number | null
  expired: boolean
  benefits: MembershipBenefits
  usage: MembershipUsage[]
  plans: MembershipPlan[]
}

export interface MembershipUserItem {
  userId: string
  name: string
  email: string
  role: string
  userStatus: string
  planCode: MembershipPlanCode | string
  planName: string
  membershipStatus: MembershipStatus | string
  startsAt: number | null
  expiresAt: number | null
  expired: boolean
  benefitOverrides: Record<string, unknown>
  effectiveBenefits: MembershipBenefits
  imageUsedToday: number
}

export interface MembershipPlanUpdatePayload {
  code: string
  name: string
  status: string
  chatEnabled: boolean
  imageGenerationEnabled: boolean
  knowledgeEnabled: boolean
  knowledgeDocumentLimit: number
  dailyImageLimit: number
  allowedModelIds: string[]
  extraBenefits?: Record<string, unknown>
  reason?: string
}

export interface MembershipUserUpdatePayload {
  planCode: string
  status: string
  startsAt: number | null
  expiresAt: number | null
  benefitOverrides?: Record<string, unknown>
  reason?: string
}

export interface MembershipActivationCode {
  id: string
  code: string
  planCode: string
  planName: string
  durationDays: number | null
  status: string
  codeExpiresAt: number | null
  expired: boolean
  usedByUserId: string | null
  usedByEmail: string | null
  usedAt: number | null
  note: string | null
  source: string | null
  createdBy: string | null
  updatedBy: string | null
  createdAt: number | null
  updatedAt: number | null
}

export interface MembershipActivationCodeGeneratePayload {
  planCode: string
  count: number
  durationDays: number | null
  codeExpiresAt: number | null
  prefix?: string
  note?: string
}

export interface MembershipActivationCodeUpdatePayload {
  planCode: string
  durationDays: number | null
  status: string
  codeExpiresAt: number | null
  note?: string | null
  reason?: string
}

export interface MembershipActivationCodeRedeemResult {
  activationCode: MembershipActivationCode
  membership: MembershipMe
}

export interface MembershipOrder {
  id: string
  userId: string
  planCode: string
  periodMonths: number
  amount: number
  currency: string
  status: string
  paymentChannel: string | null
  externalOrderNo: string | null
  paidAt: number | null
  metadata: Record<string, unknown>
  createdAt: number | null
  updatedAt: number | null
}

export interface MembershipAuditLog {
  id: string
  actorUserId: string
  actorEmail: string
  action: string
  targetType: string
  targetId: string
  before: Record<string, unknown>
  after: Record<string, unknown>
  reason: string | null
  ipAddress: string | null
  userAgent: string | null
  createdAt: number | null
}
