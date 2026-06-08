package com.mygpt.javabackend.membership.service;

import java.time.LocalDate;
import java.time.ZoneId;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import com.mygpt.javabackend.auth.entity.AuthUser;
import com.mygpt.javabackend.auth.repository.UserRepository;
import com.mygpt.javabackend.common.exception.BusinessException;
import com.mygpt.javabackend.common.security.AuthorizationService;
import com.mygpt.javabackend.common.security.UserPrincipal;
import com.mygpt.javabackend.membership.dto.MembershipAuditLogResponse;
import com.mygpt.javabackend.membership.dto.MembershipActivationCodeGenerateRequest;
import com.mygpt.javabackend.membership.dto.MembershipActivationCodeRedeemRequest;
import com.mygpt.javabackend.membership.dto.MembershipActivationCodeRedeemResponse;
import com.mygpt.javabackend.membership.dto.MembershipActivationCodeResponse;
import com.mygpt.javabackend.membership.dto.MembershipActivationCodeUpdateRequest;
import com.mygpt.javabackend.membership.dto.MembershipBenefitsResponse;
import com.mygpt.javabackend.membership.dto.MembershipMeResponse;
import com.mygpt.javabackend.membership.dto.MembershipOrderResponse;
import com.mygpt.javabackend.membership.dto.MembershipPlanResponse;
import com.mygpt.javabackend.membership.dto.MembershipPlanUpdateRequest;
import com.mygpt.javabackend.membership.dto.MembershipUsageResponse;
import com.mygpt.javabackend.membership.dto.MembershipUserItemResponse;
import com.mygpt.javabackend.membership.dto.MembershipUserUpdateRequest;
import com.mygpt.javabackend.membership.entity.MembershipActivationCode;
import com.mygpt.javabackend.membership.entity.MembershipAuditLog;
import com.mygpt.javabackend.membership.entity.MembershipOrder;
import com.mygpt.javabackend.membership.entity.MembershipPlan;
import com.mygpt.javabackend.membership.entity.UserMembership;
import com.mygpt.javabackend.membership.repository.MembershipActivationCodeRepository;
import com.mygpt.javabackend.membership.repository.MembershipAuditLogRepository;
import com.mygpt.javabackend.membership.repository.MembershipOrderRepository;
import com.mygpt.javabackend.membership.repository.MembershipPlanRepository;
import com.mygpt.javabackend.membership.repository.MembershipUsageDailyRepository;
import com.mygpt.javabackend.membership.repository.UserMembershipRepository;
import com.mygpt.javabackend.rag.repository.KnowledgeFileRelRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

/**
 * 会员体系的统一业务边界。
 * 这里集中处理权益合并、额度扣减和后台审计，避免各业务模块散落会员判断。
 */
@Service
public class MembershipService {

    public static final String PLAN_NORMAL = "normal";
    public static final String PLAN_VIP = "vip";
    public static final String PLAN_SVIP = "svip";
    public static final String USAGE_IMAGE_GENERATION = "image_generation";

    private static final int PAGE_SIZE = 50;
    private static final int MAX_ACTIVATION_CODE_BATCH_SIZE = 500;
    private static final char[] ACTIVATION_CODE_CHARS = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789".toCharArray();
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    private final MembershipPlanRepository planRepository;
    private final UserMembershipRepository userMembershipRepository;
    private final MembershipUsageDailyRepository usageDailyRepository;
    private final MembershipOrderRepository orderRepository;
    private final MembershipActivationCodeRepository activationCodeRepository;
    private final MembershipAuditLogRepository auditLogRepository;
    private final UserRepository userRepository;
    private final KnowledgeFileRelRepository knowledgeFileRelRepository;
    private final AuthorizationService authorizationService;

    public MembershipService(
            MembershipPlanRepository planRepository,
            UserMembershipRepository userMembershipRepository,
            MembershipUsageDailyRepository usageDailyRepository,
            MembershipOrderRepository orderRepository,
            MembershipActivationCodeRepository activationCodeRepository,
            MembershipAuditLogRepository auditLogRepository,
            UserRepository userRepository,
            KnowledgeFileRelRepository knowledgeFileRelRepository,
            AuthorizationService authorizationService
    ) {
        this.planRepository = planRepository;
        this.userMembershipRepository = userMembershipRepository;
        this.usageDailyRepository = usageDailyRepository;
        this.orderRepository = orderRepository;
        this.activationCodeRepository = activationCodeRepository;
        this.auditLogRepository = auditLogRepository;
        this.userRepository = userRepository;
        this.knowledgeFileRelRepository = knowledgeFileRelRepository;
        this.authorizationService = authorizationService;
    }

    public MembershipMeResponse getCurrentMembership(UserPrincipal principal) {
        ensureDefaultPlans();
        EffectiveMembership effective = resolveEffectiveMembership(principal == null ? null : principal.getId());
        return MembershipMeResponse.builder()
                .userId(principal == null ? "" : principal.getId())
                .planCode(effective.plan().getCode())
                .planName(effective.plan().getName())
                .status(effective.membership() == null ? "active" : effective.membership().getStatus())
                .startsAt(effective.membership() == null ? null : effective.membership().getStartsAt())
                .expiresAt(effective.membership() == null ? null : effective.membership().getExpiresAt())
                .expired(effective.expired())
                .benefits(effective.benefits())
                .usage(List.of(imageUsage(principal == null ? null : principal.getId(), effective.benefits())))
                .plans(listPlans())
                .build();
    }

    public List<MembershipPlanResponse> listPlans() {
        ensureDefaultPlans();
        return planRepository.findAll().stream().map(this::toPlanResponse).toList();
    }

    @Transactional
    public List<MembershipPlanResponse> updatePlans(
            UserPrincipal actor,
            List<MembershipPlanUpdateRequest> requests,
            String ipAddress,
            String userAgent
    ) {
        ensureDefaultPlans();
        if (requests == null || requests.isEmpty()) {
            return listPlans();
        }
        for (MembershipPlanUpdateRequest request : requests) {
            updatePlan(actor, request, ipAddress, userAgent);
        }
        return listPlans();
    }

    public List<MembershipUserItemResponse> listMembershipUsers(String query, Integer page) {
        ensureDefaultPlans();
        String keyword = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
        int currentPage = page == null || page < 1 ? 1 : page;
        int start = (currentPage - 1) * PAGE_SIZE;
        return userRepository.findAllActiveUsers().stream()
                .filter(user -> !StringUtils.hasText(keyword)
                        || contains(user.getId(), keyword)
                        || contains(user.getEmail(), keyword)
                        || contains(user.getName(), keyword))
                .skip(start)
                .limit(PAGE_SIZE)
                .map(this::toMembershipUserItem)
                .toList();
    }

    /**
     * 为新用户或历史用户补齐默认普通会员记录。
     * 该方法是幂等的，已有未删除会员记录时不会重复插入。
     */
    @Transactional
    public void ensureDefaultMembership(String userId, String source) {
        if (!StringUtils.hasText(userId)) {
            return;
        }
        ensureDefaultPlans();
        if (userMembershipRepository.findByUserId(userId) != null) {
            return;
        }
        UserMembership membership = newMembership(userId, null);
        membership.setSource(StringUtils.hasText(source) ? source.trim() : "system");
        userMembershipRepository.insertIgnore(membership);
    }

    @Transactional
    public MembershipUserItemResponse updateUserMembership(
            UserPrincipal actor,
            String userId,
            MembershipUserUpdateRequest request,
            String ipAddress,
            String userAgent
    ) {
        ensureDefaultPlans();
        AuthUser user = requireUser(userId);
        String planCode = normalizePlanCode(request.getPlanCode());
        MembershipPlan plan = requirePlan(planCode);
        UserMembership before = userMembershipRepository.findByUserId(userId);
        UserMembership after = before == null ? newMembership(userId, actor) : copyMembership(before);

        after.setPlanCode(plan.getCode());
        after.setStatus(normalizeMembershipStatus(request.getStatus()));
        after.setStartsAt(request.getStartsAt());
        after.setExpiresAt(request.getExpiresAt());
        after.setBenefitOverridesJson(request.getBenefitOverrides() == null
                ? Collections.emptyMap()
                : new LinkedHashMap<>(request.getBenefitOverrides()));
        after.setSource("admin");
        after.setUpdatedBy(actor == null ? null : actor.getId());
        after.setUpdatedAt(System.currentTimeMillis());
        after.setDeleted(false);

        if (before == null) {
            userMembershipRepository.insert(after);
        } else {
            userMembershipRepository.update(after);
        }

        writeAudit(
                actor,
                before == null ? "membership_user_create" : "membership_user_update",
                "user_membership",
                userId,
                before == null ? null : membershipToMap(before),
                membershipToMap(after),
                request.getReason(),
                ipAddress,
                userAgent
        );
        return toMembershipUserItem(user);
    }

    public List<MembershipOrderResponse> listOrders(Integer page) {
        int offset = offset(page);
        return orderRepository.findRecent(offset, PAGE_SIZE).stream().map(this::toOrderResponse).toList();
    }

    public List<MembershipActivationCodeResponse> listActivationCodes(String query, String status, Integer page) {
        ensureDefaultPlans();
        int offset = offset(page);
        String normalizedStatus = StringUtils.hasText(status) ? normalizeActivationCodeStatus(status, false) : "";
        String keyword = query == null ? "" : query.trim();
        return activationCodeRepository.findRecent(keyword, normalizedStatus, offset, PAGE_SIZE).stream()
                .map(this::toActivationCodeResponse)
                .toList();
    }

    @Transactional
    public List<MembershipActivationCodeResponse> generateActivationCodes(
            UserPrincipal actor,
            MembershipActivationCodeGenerateRequest request,
            String ipAddress,
            String userAgent
    ) {
        ensureDefaultPlans();
        String planCode = normalizePlanCode(request == null ? null : request.getPlanCode());
        MembershipPlan plan = requirePlan(planCode);
        int count = request == null || request.getCount() == null ? 1 : request.getCount();
        if (count < 1 || count > MAX_ACTIVATION_CODE_BATCH_SIZE) {
            throw new BusinessException("单次生成数量需在 1 到 500 之间");
        }
        Integer durationDays = normalizeDurationDays(request.getDurationDays());
        Long codeExpiresAt = normalizeFutureTimestamp(request.getCodeExpiresAt(), "激活码有效期必须晚于当前时间");
        String note = normalizeNullableText(request.getNote(), 512);
        String prefix = normalizeActivationCodePrefix(request.getPrefix());
        long now = System.currentTimeMillis();
        List<MembershipActivationCode> created = new ArrayList<>();

        for (int i = 0; i < count; i += 1) {
            MembershipActivationCode activationCode = MembershipActivationCode.builder()
                    .id("mac_" + UUID.randomUUID().toString().replace("-", ""))
                    .code(generateUniqueActivationCode(prefix))
                    .planCode(plan.getCode())
                    .durationDays(durationDays)
                    .status("active")
                    .codeExpiresAt(codeExpiresAt)
                    .note(note)
                    .source("admin")
                    .createdBy(actor == null ? null : actor.getId())
                    .updatedBy(actor == null ? null : actor.getId())
                    .createdAt(now)
                    .updatedAt(now)
                    .deleted(false)
                    .build();
            activationCodeRepository.insert(activationCode);
            created.add(activationCode);
        }

        Map<String, Object> after = new LinkedHashMap<>();
        after.put("count", count);
        after.put("plan_code", plan.getCode());
        after.put("duration_days", durationDays);
        after.put("code_expires_at", codeExpiresAt);
        after.put("prefix", prefix);
        writeAudit(
                actor,
                "membership_activation_code_generate",
                "membership_activation_code",
                "batch",
                null,
                after,
                note,
                ipAddress,
                userAgent
        );
        return created.stream().map(this::toActivationCodeResponse).toList();
    }

    @Transactional
    public MembershipActivationCodeResponse updateActivationCode(
            UserPrincipal actor,
            String id,
            MembershipActivationCodeUpdateRequest request,
            String ipAddress,
            String userAgent
    ) {
        ensureDefaultPlans();
        MembershipActivationCode before = requireActivationCode(id);
        if ("used".equalsIgnoreCase(before.getStatus()) || StringUtils.hasText(before.getUsedByUserId())) {
            throw new BusinessException("已使用的激活码不能修改");
        }
        MembershipActivationCode after = copyActivationCode(before);
        if (request != null && StringUtils.hasText(request.getPlanCode())) {
            after.setPlanCode(requirePlan(normalizePlanCode(request.getPlanCode())).getCode());
        }
        if (request != null && request.getDurationDays() != null) {
            after.setDurationDays(normalizeDurationDays(request.getDurationDays()));
        }
        if (request != null && StringUtils.hasText(request.getStatus())) {
            after.setStatus(normalizeActivationCodeStatus(request.getStatus(), true));
        }
        if (request != null) {
            after.setCodeExpiresAt(normalizeFutureTimestamp(request.getCodeExpiresAt(), "激活码有效期必须晚于当前时间"));
            after.setNote(normalizeNullableText(request.getNote(), 512));
        }
        after.setUpdatedBy(actor == null ? null : actor.getId());
        after.setUpdatedAt(System.currentTimeMillis());
        activationCodeRepository.update(after);
        writeAudit(
                actor,
                "membership_activation_code_update",
                "membership_activation_code",
                after.getId(),
                activationCodeToMap(before),
                activationCodeToMap(after),
                request == null ? null : request.getReason(),
                ipAddress,
                userAgent
        );
        return toActivationCodeResponse(after);
    }

    @Transactional
    public void deleteActivationCode(UserPrincipal actor, String id, String ipAddress, String userAgent) {
        MembershipActivationCode before = requireActivationCode(id);
        activationCodeRepository.softDelete(id, actor == null ? null : actor.getId(), System.currentTimeMillis());
        writeAudit(
                actor,
                "membership_activation_code_delete",
                "membership_activation_code",
                id,
                activationCodeToMap(before),
                Collections.emptyMap(),
                "后台删除激活码",
                ipAddress,
                userAgent
        );
    }

    @Transactional
    public MembershipActivationCodeRedeemResponse redeemActivationCode(
            UserPrincipal principal,
            MembershipActivationCodeRedeemRequest request,
            String ipAddress,
            String userAgent
    ) {
        ensureDefaultPlans();
        AuthUser user = requireUser(principal == null ? null : principal.getId());
        String code = normalizeActivationCode(request == null ? null : request.getCode());
        MembershipActivationCode activationCode = activationCodeRepository.findByCode(code);
        validateRedeemableActivationCode(activationCode);

        MembershipPlan plan = requirePlan(normalizePlanCode(activationCode.getPlanCode()));
        if (!"active".equalsIgnoreCase(plan.getStatus())) {
            throw new BusinessException("激活码对应会员等级已停用");
        }

        long now = System.currentTimeMillis();
        int marked = activationCodeRepository.markUsed(activationCode.getId(), user.getId(), user.getEmail(), now);
        if (marked == 0) {
            throw new BusinessException("激活码已失效或已被使用");
        }

        UserMembership before = userMembershipRepository.findByUserId(user.getId());
        UserMembership after = before == null ? newMembership(user.getId(), principal) : copyMembership(before);
        after.setPlanCode(plan.getCode());
        after.setStatus("active");
        after.setStartsAt(now);
        after.setExpiresAt(resolveRedeemedExpiresAt(before, plan.getCode(), activationCode.getDurationDays(), now));
        after.setBenefitOverridesJson(Collections.emptyMap());
        after.setSource("activation_code");
        after.setUpdatedBy(user.getId());
        after.setUpdatedAt(now);
        after.setDeleted(false);
        if (before == null) {
            userMembershipRepository.insert(after);
        } else {
            userMembershipRepository.update(after);
        }

        MembershipActivationCode usedCode = activationCodeRepository.findById(activationCode.getId());
        Map<String, Object> afterAudit = new LinkedHashMap<>();
        afterAudit.put("activation_code", activationCodeToMap(usedCode));
        afterAudit.put("membership", membershipToMap(after));
        writeAudit(
                principal,
                "membership_activation_code_redeem",
                "membership_activation_code",
                activationCode.getId(),
                before == null ? null : membershipToMap(before),
                afterAudit,
                "用户兑换激活码",
                ipAddress,
                userAgent
        );
        return MembershipActivationCodeRedeemResponse.builder()
                .activationCode(toActivationCodeResponse(usedCode))
                .membership(getCurrentMembership(principal))
                .build();
    }

    public List<MembershipAuditLogResponse> listAuditLogs(Integer page) {
        int offset = offset(page);
        return auditLogRepository.findRecent(offset, PAGE_SIZE).stream().map(this::toAuditResponse).toList();
    }

    public void assertCanChat(UserPrincipal principal, String modelId) {
        if (authorizationService.isAdmin(principal)) {
            return;
        }
        EffectiveMembership effective = resolveEffectiveMembership(principal == null ? null : principal.getId());
        MembershipBenefitsResponse benefits = effective.benefits();
        if (!Boolean.TRUE.equals(benefits.getChatEnabled())) {
            throw new BusinessException("当前会员不可使用模型对话");
        }
        List<String> allowedModelIds = benefits.getAllowedModelIds() == null ? List.of() : benefits.getAllowedModelIds();
        if (!allowedModelIds.isEmpty() && StringUtils.hasText(modelId)
                && allowedModelIds.stream().noneMatch(item -> item.equalsIgnoreCase(modelId.trim()))) {
            throw new BusinessException("当前会员不可使用该模型");
        }
    }

    public void assertCanRequestImageGeneration(UserPrincipal principal) {
        if (authorizationService.isAdmin(principal)) {
            return;
        }
        assertUserCanRequestImageGeneration(principal == null ? null : principal.getId());
    }

    /**
     * 供内部网关按 userId 做权限判断，覆盖 Python MCP Agent 这类不直接持有 Spring Principal 的链路。
     */
    public void assertUserCanRequestImageGeneration(String userId) {
        if (isAdminUser(userId)) {
            return;
        }
        EffectiveMembership effective = resolveEffectiveMembership(userId);
        MembershipBenefitsResponse benefits = effective.benefits();
        if (!Boolean.TRUE.equals(benefits.getImageGenerationEnabled())) {
            throw new BusinessException("当前会员不可使用图像生成功能");
        }
        MembershipUsageResponse usage = imageUsage(userId, benefits);
        if (usage.getRemainingCount() != null && usage.getRemainingCount() <= 0) {
            throw new BusinessException("今日图像生成次数已用完");
        }
    }

    /**
     * 返回当前用户是否仍可看到/调用图像生成类 MCP 工具。
     * 这里只做只读判断，不扣减额度；真实扣减仍发生在生成图归档成功后。
     */
    public boolean canRequestImageGeneration(String userId) {
        try {
            assertUserCanRequestImageGeneration(userId);
            return true;
        } catch (BusinessException exception) {
            return false;
        }
    }

    @Transactional
    public void recordImageGenerationUsage(String userId) {
        if (isAdminUser(userId)) {
            return;
        }
        EffectiveMembership effective = resolveEffectiveMembership(userId);
        int limit = safeLimit(effective.benefits().getDailyImageLimit());
        if (limit == 0) {
            throw new BusinessException("当前会员不可使用图像生成功能");
        }
        String usageDate = today();
        long now = System.currentTimeMillis();
        usageDailyRepository.ensureRow(
                "mud_" + UUID.randomUUID().toString().replace("-", ""),
                userId,
                usageDate,
                USAGE_IMAGE_GENERATION,
                now
        );
        int updated = usageDailyRepository.incrementWithinLimit(userId, usageDate, USAGE_IMAGE_GENERATION, 1, limit, now);
        if (updated == 0) {
            throw new BusinessException("今日图像生成次数已用完");
        }
    }

    public void assertCanUseKnowledge(UserPrincipal principal) {
        if (authorizationService.isAdmin(principal)) {
            return;
        }
        assertUserCanUseKnowledge(principal == null ? null : principal.getId());
    }

    public void assertUserCanUseKnowledge(String userId) {
        if (isAdminUser(userId)) {
            return;
        }
        EffectiveMembership effective = resolveEffectiveMembership(userId);
        if (!Boolean.TRUE.equals(effective.benefits().getKnowledgeEnabled())) {
            throw new BusinessException("当前会员不可使用知识库功能");
        }
    }

    public void assertCanAddKnowledgeFile(UserPrincipal principal, String fileId) {
        assertCanUseKnowledge(principal);
        if (authorizationService.isAdmin(principal)) {
            return;
        }
        assertUserCanAddKnowledgeFile(principal == null ? null : principal.getId(), fileId);
    }

    public void assertUserCanAddKnowledgeFile(String userId, String fileId) {
        if (isAdminUser(userId)) {
            return;
        }
        assertUserCanUseKnowledge(userId);
        EffectiveMembership effective = resolveEffectiveMembership(userId);
        int limit = safeLimit(effective.benefits().getKnowledgeDocumentLimit());
        if (limit < 0) {
            return;
        }
        int currentCount = knowledgeFileRelRepository.countDistinctFilesByUserId(userId);
        if (currentCount >= limit) {
            throw new BusinessException("当前会员知识库文档数量已达上限");
        }
    }

    public EffectiveMembership resolveEffectiveMembership(String userId) {
        ensureDefaultPlans();
        UserMembership membership = StringUtils.hasText(userId) ? userMembershipRepository.findByUserId(userId) : null;
        boolean expired = isExpired(membership);
        String planCode = membership == null || expired || !"active".equalsIgnoreCase(membership.getStatus())
                ? PLAN_NORMAL
                : normalizePlanCode(membership.getPlanCode());
        MembershipPlan plan = requirePlan(planCode);
        MembershipBenefitsResponse benefits = mergeBenefits(plan, membership == null || expired ? null : membership.getBenefitOverridesJson());
        return new EffectiveMembership(plan, membership, benefits, expired);
    }

    private void updatePlan(
            UserPrincipal actor,
            MembershipPlanUpdateRequest request,
            String ipAddress,
            String userAgent
    ) {
        String code = normalizePlanCode(request.getCode());
        MembershipPlan before = requirePlan(code);
        MembershipPlan after = copyPlan(before);
        if (StringUtils.hasText(request.getName())) {
            after.setName(request.getName().trim());
        }
        if (StringUtils.hasText(request.getStatus())) {
            after.setStatus(request.getStatus().trim().toLowerCase(Locale.ROOT));
        }
        if (request.getChatEnabled() != null) {
            after.setChatEnabled(request.getChatEnabled());
        }
        if (request.getImageGenerationEnabled() != null) {
            after.setImageGenerationEnabled(request.getImageGenerationEnabled());
        }
        if (request.getKnowledgeEnabled() != null) {
            after.setKnowledgeEnabled(request.getKnowledgeEnabled());
        }
        if (request.getKnowledgeDocumentLimit() != null) {
            after.setKnowledgeDocumentLimit(request.getKnowledgeDocumentLimit());
        }
        if (request.getDailyImageLimit() != null) {
            after.setDailyImageLimit(request.getDailyImageLimit());
        }
        if (request.getAllowedModelIds() != null) {
            after.setAllowedModelIdsJson(new ArrayList<>(request.getAllowedModelIds()));
        }
        if (request.getExtraBenefits() != null) {
            after.setBenefitsJson(new LinkedHashMap<>(request.getExtraBenefits()));
        }
        after.setUpdatedAt(System.currentTimeMillis());
        planRepository.update(after);
        writeAudit(
                actor,
                "membership_plan_update",
                "membership_plan",
                code,
                planToMap(before),
                planToMap(after),
                request.getReason(),
                ipAddress,
                userAgent
        );
    }

    private void ensureDefaultPlans() {
        long now = System.currentTimeMillis();
        ensureDefaultPlan(MembershipPlan.builder()
                .code(PLAN_NORMAL)
                .name("普通用户")
                .status("active")
                .chatEnabled(true)
                .imageGenerationEnabled(false)
                .knowledgeEnabled(false)
                .knowledgeDocumentLimit(0)
                .dailyImageLimit(0)
                .allowedModelIdsJson(new ArrayList<>())
                .benefitsJson(new LinkedHashMap<>())
                .createdAt(now)
                .updatedAt(now)
                .build());
        ensureDefaultPlan(MembershipPlan.builder()
                .code(PLAN_VIP)
                .name("VIP")
                .status("active")
                .chatEnabled(true)
                .imageGenerationEnabled(true)
                .knowledgeEnabled(true)
                .knowledgeDocumentLimit(1)
                .dailyImageLimit(20)
                .allowedModelIdsJson(new ArrayList<>())
                .benefitsJson(new LinkedHashMap<>())
                .createdAt(now)
                .updatedAt(now)
                .build());
        ensureDefaultPlan(MembershipPlan.builder()
                .code(PLAN_SVIP)
                .name("SVIP")
                .status("active")
                .chatEnabled(true)
                .imageGenerationEnabled(true)
                .knowledgeEnabled(true)
                .knowledgeDocumentLimit(-1)
                .dailyImageLimit(100)
                .allowedModelIdsJson(new ArrayList<>())
                .benefitsJson(new LinkedHashMap<>())
                .createdAt(now)
                .updatedAt(now)
                .build());
    }

    private void ensureDefaultPlan(MembershipPlan plan) {
        if (planRepository.findByCode(plan.getCode()) == null) {
            planRepository.insert(plan);
        }
    }

    private MembershipBenefitsResponse mergeBenefits(MembershipPlan plan, Map<String, Object> overrides) {
        MembershipBenefitsResponse benefits = toBenefits(plan);
        if (overrides == null || overrides.isEmpty()) {
            return benefits;
        }
        benefits.setChatEnabled(booleanOverride(overrides, benefits.getChatEnabled(), "chatEnabled", "chat_enabled"));
        benefits.setImageGenerationEnabled(booleanOverride(overrides, benefits.getImageGenerationEnabled(), "imageGenerationEnabled", "image_generation_enabled"));
        benefits.setKnowledgeEnabled(booleanOverride(overrides, benefits.getKnowledgeEnabled(), "knowledgeEnabled", "knowledge_enabled"));
        benefits.setKnowledgeDocumentLimit(integerOverride(overrides, benefits.getKnowledgeDocumentLimit(), "knowledgeDocumentLimit", "knowledge_document_limit"));
        benefits.setDailyImageLimit(integerOverride(overrides, benefits.getDailyImageLimit(), "dailyImageLimit", "daily_image_limit"));
        Object modelIds = firstValue(overrides, "allowedModelIds", "allowed_model_ids");
        if (modelIds instanceof List<?> list) {
            benefits.setAllowedModelIds(list.stream().map(String::valueOf).filter(StringUtils::hasText).toList());
        }
        Object extra = firstValue(overrides, "extraBenefits", "extra_benefits");
        if (extra instanceof Map<?, ?> map) {
            Map<String, Object> normalized = new LinkedHashMap<>();
            map.forEach((key, value) -> normalized.put(String.valueOf(key), value));
            benefits.setExtraBenefits(normalized);
        }
        return benefits;
    }

    private MembershipBenefitsResponse toBenefits(MembershipPlan plan) {
        return MembershipBenefitsResponse.builder()
                .chatEnabled(Boolean.TRUE.equals(plan.getChatEnabled()))
                .imageGenerationEnabled(Boolean.TRUE.equals(plan.getImageGenerationEnabled()))
                .knowledgeEnabled(Boolean.TRUE.equals(plan.getKnowledgeEnabled()))
                .knowledgeDocumentLimit(safeLimit(plan.getKnowledgeDocumentLimit()))
                .dailyImageLimit(safeLimit(plan.getDailyImageLimit()))
                .allowedModelIds(toStringList(plan.getAllowedModelIdsJson()))
                .extraBenefits(plan.getBenefitsJson() == null ? Collections.emptyMap() : new LinkedHashMap<>(plan.getBenefitsJson()))
                .build();
    }

    private MembershipPlanResponse toPlanResponse(MembershipPlan plan) {
        return MembershipPlanResponse.builder()
                .code(plan.getCode())
                .name(plan.getName())
                .status(plan.getStatus())
                .benefits(toBenefits(plan))
                .createdAt(plan.getCreatedAt())
                .updatedAt(plan.getUpdatedAt())
                .build();
    }

    private MembershipUserItemResponse toMembershipUserItem(AuthUser user) {
        ensureDefaultMembership(user.getId(), "system");
        EffectiveMembership effective = resolveEffectiveMembership(user.getId());
        UserMembership membership = effective.membership();
        return MembershipUserItemResponse.builder()
                .userId(user.getId())
                .name(user.getName())
                .email(user.getEmail())
                .role(user.getRole())
                .userStatus(user.getStatus())
                .planCode(effective.plan().getCode())
                .planName(effective.plan().getName())
                .membershipStatus(membership == null ? "active" : membership.getStatus())
                .startsAt(membership == null ? null : membership.getStartsAt())
                .expiresAt(membership == null ? null : membership.getExpiresAt())
                .expired(effective.expired())
                .benefitOverrides(membership == null || membership.getBenefitOverridesJson() == null
                        ? Collections.emptyMap()
                        : membership.getBenefitOverridesJson())
                .effectiveBenefits(effective.benefits())
                .imageUsedToday(usedCount(user.getId(), USAGE_IMAGE_GENERATION))
                .build();
    }

    private MembershipUsageResponse imageUsage(String userId, MembershipBenefitsResponse benefits) {
        int used = usedCount(userId, USAGE_IMAGE_GENERATION);
        int limit = safeLimit(benefits.getDailyImageLimit());
        return MembershipUsageResponse.builder()
                .usageType(USAGE_IMAGE_GENERATION)
                .usedCount(used)
                .limitCount(limit)
                .remainingCount(limit < 0 ? null : Math.max(0, limit - used))
                .build();
    }

    private int usedCount(String userId, String usageType) {
        if (!StringUtils.hasText(userId)) {
            return 0;
        }
        Integer count = usageDailyRepository.findUsedCount(userId, today(), usageType);
        return count == null ? 0 : count;
    }

    private MembershipOrderResponse toOrderResponse(MembershipOrder order) {
        return MembershipOrderResponse.builder()
                .id(order.getId())
                .userId(order.getUserId())
                .planCode(order.getPlanCode())
                .periodMonths(order.getPeriodMonths())
                .amount(order.getAmount())
                .currency(order.getCurrency())
                .status(order.getStatus())
                .paymentChannel(order.getPaymentChannel())
                .externalOrderNo(order.getExternalOrderNo())
                .paidAt(order.getPaidAt())
                .metadata(order.getMetadataJson())
                .createdAt(order.getCreatedAt())
                .updatedAt(order.getUpdatedAt())
                .build();
    }

    private MembershipActivationCodeResponse toActivationCodeResponse(MembershipActivationCode activationCode) {
        MembershipPlan plan = activationCode == null ? null : planRepository.findByCode(activationCode.getPlanCode());
        return MembershipActivationCodeResponse.builder()
                .id(activationCode == null ? "" : activationCode.getId())
                .code(activationCode == null ? "" : activationCode.getCode())
                .planCode(activationCode == null ? "" : activationCode.getPlanCode())
                .planName(plan == null ? (activationCode == null ? "" : activationCode.getPlanCode()) : plan.getName())
                .durationDays(activationCode == null ? null : activationCode.getDurationDays())
                .status(activationCode == null ? "" : activationCode.getStatus())
                .codeExpiresAt(activationCode == null ? null : activationCode.getCodeExpiresAt())
                .expired(activationCode != null && isActivationCodeExpired(activationCode))
                .usedByUserId(activationCode == null ? null : activationCode.getUsedByUserId())
                .usedByEmail(activationCode == null ? null : activationCode.getUsedByEmail())
                .usedAt(activationCode == null ? null : activationCode.getUsedAt())
                .note(activationCode == null ? null : activationCode.getNote())
                .source(activationCode == null ? null : activationCode.getSource())
                .createdBy(activationCode == null ? null : activationCode.getCreatedBy())
                .updatedBy(activationCode == null ? null : activationCode.getUpdatedBy())
                .createdAt(activationCode == null ? null : activationCode.getCreatedAt())
                .updatedAt(activationCode == null ? null : activationCode.getUpdatedAt())
                .build();
    }

    private MembershipAuditLogResponse toAuditResponse(MembershipAuditLog log) {
        return MembershipAuditLogResponse.builder()
                .id(log.getId())
                .actorUserId(log.getActorUserId())
                .actorEmail(log.getActorEmail())
                .action(log.getAction())
                .targetType(log.getTargetType())
                .targetId(log.getTargetId())
                .before(log.getBeforeJson())
                .after(log.getAfterJson())
                .reason(log.getReason())
                .ipAddress(log.getIpAddress())
                .userAgent(log.getUserAgent())
                .createdAt(log.getCreatedAt())
                .build();
    }

    private void writeAudit(
            UserPrincipal actor,
            String action,
            String targetType,
            String targetId,
            Map<String, Object> before,
            Map<String, Object> after,
            String reason,
            String ipAddress,
            String userAgent
    ) {
        auditLogRepository.insert(MembershipAuditLog.builder()
                .id("mal_" + UUID.randomUUID().toString().replace("-", ""))
                .actorUserId(actor == null ? null : actor.getId())
                .actorEmail(actor == null ? null : actor.getEmail())
                .action(action)
                .targetType(targetType)
                .targetId(targetId)
                .beforeJson(before == null ? Collections.emptyMap() : before)
                .afterJson(after == null ? Collections.emptyMap() : after)
                .reason(StringUtils.hasText(reason) ? reason.trim() : null)
                .ipAddress(ipAddress)
                .userAgent(userAgent)
                .createdAt(System.currentTimeMillis())
                .build());
    }

    private MembershipPlan requirePlan(String code) {
        MembershipPlan plan = planRepository.findByCode(code);
        if (plan == null) {
            throw new BusinessException("会员等级不存在");
        }
        return plan;
    }

    private MembershipActivationCode requireActivationCode(String id) {
        if (!StringUtils.hasText(id)) {
            throw new BusinessException("激活码不存在");
        }
        MembershipActivationCode activationCode = activationCodeRepository.findById(id);
        if (activationCode == null) {
            throw new BusinessException("激活码不存在");
        }
        return activationCode;
    }

    private AuthUser requireUser(String userId) {
        AuthUser user = userRepository.findById(userId);
        if (user == null) {
            throw new BusinessException("用户不存在");
        }
        return user;
    }

    private boolean isAdminUser(String userId) {
        if (!StringUtils.hasText(userId)) {
            return false;
        }
        AuthUser user = userRepository.findById(userId);
        return user != null && "admin".equalsIgnoreCase(user.getRole());
    }

    private UserMembership newMembership(String userId, UserPrincipal actor) {
        long now = System.currentTimeMillis();
        return UserMembership.builder()
                .id("um_" + UUID.randomUUID().toString().replace("-", ""))
                .userId(userId)
                .planCode(PLAN_NORMAL)
                .status("active")
                .startsAt(now)
                .benefitOverridesJson(Collections.emptyMap())
                .source("admin")
                .createdBy(actor == null ? null : actor.getId())
                .updatedBy(actor == null ? null : actor.getId())
                .createdAt(now)
                .updatedAt(now)
                .deleted(false)
                .build();
    }

    private boolean isExpired(UserMembership membership) {
        return membership != null && membership.getExpiresAt() != null && membership.getExpiresAt() > 0
                && membership.getExpiresAt() < System.currentTimeMillis();
    }

    private String normalizePlanCode(String code) {
        String normalized = StringUtils.hasText(code) ? code.trim().toLowerCase(Locale.ROOT) : PLAN_NORMAL;
        if (!List.of(PLAN_NORMAL, PLAN_VIP, PLAN_SVIP).contains(normalized)) {
            throw new BusinessException("会员等级不合法");
        }
        return normalized;
    }

    private String normalizeMembershipStatus(String status) {
        String normalized = StringUtils.hasText(status) ? status.trim().toLowerCase(Locale.ROOT) : "active";
        if (!List.of("active", "disabled", "expired").contains(normalized)) {
            throw new BusinessException("会员状态不合法");
        }
        return normalized;
    }

    private String normalizeActivationCodeStatus(String status, boolean adminEditable) {
        String normalized = StringUtils.hasText(status) ? status.trim().toLowerCase(Locale.ROOT) : "active";
        List<String> allowed = adminEditable ? List.of("active", "disabled") : List.of("active", "disabled", "used");
        if (!allowed.contains(normalized)) {
            throw new BusinessException("激活码状态不合法");
        }
        return normalized;
    }

    private String normalizeActivationCode(String code) {
        if (!StringUtils.hasText(code)) {
            throw new BusinessException("请输入激活码");
        }
        String normalized = code.trim().replace(" ", "").replace("-", "").toUpperCase(Locale.ROOT);
        if (normalized.length() < 8 || normalized.length() > 64) {
            throw new BusinessException("激活码格式不正确");
        }
        return normalized;
    }

    private String normalizeActivationCodePrefix(String prefix) {
        if (!StringUtils.hasText(prefix)) {
            return "";
        }
        String normalized = prefix.trim().replace(" ", "").replace("-", "").toUpperCase(Locale.ROOT);
        normalized = normalized.replaceAll("[^A-Z0-9]", "");
        return normalized.length() > 12 ? normalized.substring(0, 12) : normalized;
    }

    private Integer normalizeDurationDays(Integer durationDays) {
        if (durationDays == null) {
            return null;
        }
        if (durationDays < -1 || durationDays == 0) {
            throw new BusinessException("有效天数需大于 0，或填 -1 表示长期有效");
        }
        return durationDays;
    }

    private Long normalizeFutureTimestamp(Long timestamp, String errorMessage) {
        if (timestamp == null || timestamp <= 0) {
            return null;
        }
        if (timestamp <= System.currentTimeMillis()) {
            throw new BusinessException(errorMessage);
        }
        return timestamp;
    }

    private String normalizeNullableText(String value, int maxLength) {
        if (!StringUtils.hasText(value)) {
            return null;
        }
        String normalized = value.trim();
        return normalized.length() > maxLength ? normalized.substring(0, maxLength) : normalized;
    }

    private void validateRedeemableActivationCode(MembershipActivationCode activationCode) {
        if (activationCode == null || Boolean.TRUE.equals(activationCode.getDeleted())) {
            throw new BusinessException("激活码不存在或已失效");
        }
        if (!"active".equalsIgnoreCase(activationCode.getStatus())) {
            throw new BusinessException("激活码不可用");
        }
        if (StringUtils.hasText(activationCode.getUsedByUserId())) {
            throw new BusinessException("激活码已被使用");
        }
        if (isActivationCodeExpired(activationCode)) {
            throw new BusinessException("激活码已过期");
        }
    }

    private boolean isActivationCodeExpired(MembershipActivationCode activationCode) {
        return activationCode != null
                && activationCode.getCodeExpiresAt() != null
                && activationCode.getCodeExpiresAt() > 0
                && activationCode.getCodeExpiresAt() < System.currentTimeMillis();
    }

    private Long resolveRedeemedExpiresAt(UserMembership before, String planCode, Integer durationDays, long now) {
        if (durationDays == null || durationDays < 0) {
            return null;
        }
        long base = now;
        if (before != null
                && "active".equalsIgnoreCase(before.getStatus())
                && planCode.equalsIgnoreCase(before.getPlanCode())
                && before.getExpiresAt() != null
                && before.getExpiresAt() > now) {
            base = before.getExpiresAt();
        }
        return base + durationDays * 24L * 60L * 60L * 1000L;
    }

    private String generateUniqueActivationCode(String prefix) {
        for (int i = 0; i < 10; i += 1) {
            String candidate = prefix + randomActivationCodeBody();
            if (activationCodeRepository.findByCode(candidate) == null) {
                return candidate;
            }
        }
        return prefix + UUID.randomUUID().toString().replace("-", "").substring(0, 20).toUpperCase(Locale.ROOT);
    }

    private String randomActivationCodeBody() {
        StringBuilder builder = new StringBuilder();
        for (int i = 0; i < 16; i += 1) {
            builder.append(ACTIVATION_CODE_CHARS[SECURE_RANDOM.nextInt(ACTIVATION_CODE_CHARS.length)]);
        }
        return builder.toString();
    }

    private int offset(Integer page) {
        int currentPage = page == null || page < 1 ? 1 : page;
        return (currentPage - 1) * PAGE_SIZE;
    }

    private String today() {
        return LocalDate.now(ZoneId.systemDefault()).toString();
    }

    private int safeLimit(Integer value) {
        return value == null ? 0 : value;
    }

    private boolean contains(String value, String keyword) {
        return value != null && value.toLowerCase(Locale.ROOT).contains(keyword);
    }

    private List<String> toStringList(List<Object> values) {
        if (values == null || values.isEmpty()) {
            return new ArrayList<>();
        }
        return values.stream()
                .filter(item -> item != null && StringUtils.hasText(String.valueOf(item)))
                .map(item -> String.valueOf(item).trim())
                .toList();
    }

    private Boolean booleanOverride(Map<String, Object> values, Boolean fallback, String... keys) {
        Object value = firstValue(values, keys);
        return value == null ? fallback : Boolean.parseBoolean(String.valueOf(value));
    }

    private Integer integerOverride(Map<String, Object> values, Integer fallback, String... keys) {
        Object value = firstValue(values, keys);
        if (value == null) {
            return fallback;
        }
        if (value instanceof Number number) {
            return number.intValue();
        }
        try {
            return Integer.parseInt(String.valueOf(value).trim());
        } catch (NumberFormatException exception) {
            return fallback;
        }
    }

    private Object firstValue(Map<String, Object> values, String... keys) {
        for (String key : keys) {
            if (values.containsKey(key)) {
                return values.get(key);
            }
        }
        return null;
    }

    private MembershipPlan copyPlan(MembershipPlan source) {
        return MembershipPlan.builder()
                .code(source.getCode())
                .name(source.getName())
                .status(source.getStatus())
                .chatEnabled(source.getChatEnabled())
                .imageGenerationEnabled(source.getImageGenerationEnabled())
                .knowledgeEnabled(source.getKnowledgeEnabled())
                .knowledgeDocumentLimit(source.getKnowledgeDocumentLimit())
                .dailyImageLimit(source.getDailyImageLimit())
                .allowedModelIdsJson(source.getAllowedModelIdsJson() == null ? new ArrayList<>() : new ArrayList<>(source.getAllowedModelIdsJson()))
                .benefitsJson(source.getBenefitsJson() == null ? new LinkedHashMap<>() : new LinkedHashMap<>(source.getBenefitsJson()))
                .createdAt(source.getCreatedAt())
                .updatedAt(source.getUpdatedAt())
                .build();
    }

    private UserMembership copyMembership(UserMembership source) {
        return UserMembership.builder()
                .id(source.getId())
                .userId(source.getUserId())
                .planCode(source.getPlanCode())
                .status(source.getStatus())
                .startsAt(source.getStartsAt())
                .expiresAt(source.getExpiresAt())
                .benefitOverridesJson(source.getBenefitOverridesJson() == null ? new LinkedHashMap<>() : new LinkedHashMap<>(source.getBenefitOverridesJson()))
                .source(source.getSource())
                .createdBy(source.getCreatedBy())
                .updatedBy(source.getUpdatedBy())
                .createdAt(source.getCreatedAt())
                .updatedAt(source.getUpdatedAt())
                .deleted(source.getDeleted())
                .build();
    }

    private MembershipActivationCode copyActivationCode(MembershipActivationCode source) {
        return MembershipActivationCode.builder()
                .id(source.getId())
                .code(source.getCode())
                .planCode(source.getPlanCode())
                .durationDays(source.getDurationDays())
                .status(source.getStatus())
                .codeExpiresAt(source.getCodeExpiresAt())
                .usedByUserId(source.getUsedByUserId())
                .usedByEmail(source.getUsedByEmail())
                .usedAt(source.getUsedAt())
                .note(source.getNote())
                .source(source.getSource())
                .createdBy(source.getCreatedBy())
                .updatedBy(source.getUpdatedBy())
                .createdAt(source.getCreatedAt())
                .updatedAt(source.getUpdatedAt())
                .deleted(source.getDeleted())
                .build();
    }

    private Map<String, Object> planToMap(MembershipPlan plan) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("code", plan.getCode());
        map.put("name", plan.getName());
        map.put("status", plan.getStatus());
        map.put("benefits", toBenefits(plan));
        map.put("updated_at", plan.getUpdatedAt());
        return map;
    }

    private Map<String, Object> membershipToMap(UserMembership membership) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("id", membership.getId());
        map.put("user_id", membership.getUserId());
        map.put("plan_code", membership.getPlanCode());
        map.put("status", membership.getStatus());
        map.put("starts_at", membership.getStartsAt());
        map.put("expires_at", membership.getExpiresAt());
        map.put("benefit_overrides", membership.getBenefitOverridesJson());
        map.put("updated_at", membership.getUpdatedAt());
        return map;
    }

    private Map<String, Object> activationCodeToMap(MembershipActivationCode activationCode) {
        Map<String, Object> map = new LinkedHashMap<>();
        if (activationCode == null) {
            return map;
        }
        map.put("id", activationCode.getId());
        map.put("code", activationCode.getCode());
        map.put("plan_code", activationCode.getPlanCode());
        map.put("duration_days", activationCode.getDurationDays());
        map.put("status", activationCode.getStatus());
        map.put("code_expires_at", activationCode.getCodeExpiresAt());
        map.put("used_by_user_id", activationCode.getUsedByUserId());
        map.put("used_by_email", activationCode.getUsedByEmail());
        map.put("used_at", activationCode.getUsedAt());
        map.put("note", activationCode.getNote());
        map.put("updated_at", activationCode.getUpdatedAt());
        return map;
    }

    public record EffectiveMembership(
            MembershipPlan plan,
            UserMembership membership,
            MembershipBenefitsResponse benefits,
            boolean expired
    ) {
    }
}
