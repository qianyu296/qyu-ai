import { membershipApi } from '@/api/membership'
import type {
  MembershipActivationCode,
  MembershipAuditLog,
  MembershipMe,
  MembershipOrder,
  MembershipPlan,
  MembershipUsage,
  MembershipUserItem,
} from '@/types'
import { defineStore } from 'pinia'
import { computed, ref } from 'vue'

export const useMembershipStore = defineStore('membership', () => {
  const me = ref<MembershipMe | null>(null)
  const plans = ref<MembershipPlan[]>([])
  const users = ref<MembershipUserItem[]>([])
  const orders = ref<MembershipOrder[]>([])
  const activationCodes = ref<MembershipActivationCode[]>([])
  const auditLogs = ref<MembershipAuditLog[]>([])
  const isLoadingMe = ref(false)
  const isLoadingAdmin = ref(false)
  const isMeResolved = ref(false)
  let loadMeRequest: Promise<MembershipMe> | null = null

  const benefits = computed(() => me.value?.benefits ?? null)
  const allowedModelIds = computed(() => benefits.value?.allowedModelIds ?? [])
  const imageUsage = computed<MembershipUsage | null>(() => (
    me.value?.usage.find((item) => item.usageType === 'image_generation') ?? null
  ))
  const canUseKnowledge = computed(() => benefits.value?.knowledgeEnabled !== false)
  const canGenerateImage = computed(() => {
    if (benefits.value?.imageGenerationEnabled !== true) {
      return false
    }
    const usage = imageUsage.value
    return usage?.remainingCount == null || usage.remainingCount > 0
  })

  function isModelAllowed(modelId: string) {
    if (!me.value) {
      return false
    }

    const ids = allowedModelIds.value.map((id) => id.trim().toLowerCase()).filter(Boolean)
    return !ids.length || ids.includes(modelId.trim().toLowerCase())
  }

  async function loadMe(force = false) {
    if (me.value && !force) {
      isMeResolved.value = true
      return me.value
    }

    if (loadMeRequest) {
      return loadMeRequest
    }

    isLoadingMe.value = true
    loadMeRequest = membershipApi.getMe()
      .then((current) => {
        me.value = current
        plans.value = current.plans ?? plans.value
        isMeResolved.value = true
        return current
      })
      .catch((error) => {
        isMeResolved.value = true
        throw error
      })
      .finally(() => {
        isLoadingMe.value = false
        loadMeRequest = null
      })

    return loadMeRequest
  }

  async function loadAdminData() {
    isLoadingAdmin.value = true
    try {
      const [planList, userList, orderList, activationCodeList, auditList] = await Promise.all([
        membershipApi.listPlans(),
        membershipApi.listUsers(),
        membershipApi.listOrders(),
        membershipApi.listActivationCodes(),
        membershipApi.listAuditLogs(),
      ])
      plans.value = planList
      users.value = userList
      orders.value = orderList
      activationCodes.value = activationCodeList
      auditLogs.value = auditList
    } finally {
      isLoadingAdmin.value = false
    }
  }

  function clear() {
    me.value = null
    plans.value = []
    users.value = []
    orders.value = []
    activationCodes.value = []
    auditLogs.value = []
    isMeResolved.value = false
  }

  return {
    me,
    plans,
    users,
    orders,
    activationCodes,
    auditLogs,
    isLoadingMe,
    isLoadingAdmin,
    isMeResolved,
    benefits,
    allowedModelIds,
    imageUsage,
    canUseKnowledge,
    canGenerateImage,
    isModelAllowed,
    loadMe,
    loadAdminData,
    clear,
  }
})
