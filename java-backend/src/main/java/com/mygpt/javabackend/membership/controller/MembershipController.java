package com.mygpt.javabackend.membership.controller;

import java.util.List;

import com.mygpt.javabackend.common.exception.UnauthorizedException;
import com.mygpt.javabackend.common.security.AuthorizationService;
import com.mygpt.javabackend.common.security.UserPrincipal;
import com.mygpt.javabackend.membership.dto.MembershipActivationCodeGenerateRequest;
import com.mygpt.javabackend.membership.dto.MembershipActivationCodeRedeemRequest;
import com.mygpt.javabackend.membership.dto.MembershipActivationCodeRedeemResponse;
import com.mygpt.javabackend.membership.dto.MembershipActivationCodeResponse;
import com.mygpt.javabackend.membership.dto.MembershipActivationCodeUpdateRequest;
import com.mygpt.javabackend.membership.dto.MembershipAuditLogResponse;
import com.mygpt.javabackend.membership.dto.MembershipMeResponse;
import com.mygpt.javabackend.membership.dto.MembershipOrderResponse;
import com.mygpt.javabackend.membership.dto.MembershipPlanResponse;
import com.mygpt.javabackend.membership.dto.MembershipPlanUpdateRequest;
import com.mygpt.javabackend.membership.dto.MembershipUserItemResponse;
import com.mygpt.javabackend.membership.dto.MembershipUserUpdateRequest;
import com.mygpt.javabackend.membership.service.MembershipService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 提供会员中心和后台会员管理接口。
 */
@RestController
@RequestMapping("/api/v1/membership")
public class MembershipController {

    private final MembershipService membershipService;
    private final AuthorizationService authorizationService;

    public MembershipController(MembershipService membershipService, AuthorizationService authorizationService) {
        this.membershipService = membershipService;
        this.authorizationService = authorizationService;
    }

    @GetMapping("/me")
    public MembershipMeResponse currentMembership() {
        return membershipService.getCurrentMembership(currentPrincipal());
    }

    @GetMapping("/plans")
    public List<MembershipPlanResponse> listPlans() {
        requireMembershipRead();
        return membershipService.listPlans();
    }

    @PutMapping("/plans")
    public List<MembershipPlanResponse> updatePlans(
            @RequestBody List<MembershipPlanUpdateRequest> requests,
            HttpServletRequest servletRequest
    ) {
        requireMembershipWrite();
        return membershipService.updatePlans(
                currentPrincipal(),
                requests,
                clientIp(servletRequest),
                servletRequest.getHeader(HttpHeaders.USER_AGENT)
        );
    }

    @GetMapping("/users")
    public List<MembershipUserItemResponse> listUsers(
            @RequestParam(value = "query", required = false) String query,
            @RequestParam(value = "page", required = false) Integer page
    ) {
        requireMembershipRead();
        return membershipService.listMembershipUsers(query, page);
    }

    @PostMapping("/users/{id}")
    public MembershipUserItemResponse updateUserMembership(
            @PathVariable("id") String userId,
            @RequestBody MembershipUserUpdateRequest request,
            HttpServletRequest servletRequest
    ) {
        requireMembershipAssign();
        return membershipService.updateUserMembership(
                currentPrincipal(),
                userId,
                request,
                clientIp(servletRequest),
                servletRequest.getHeader(HttpHeaders.USER_AGENT)
        );
    }

    @GetMapping("/orders")
    public List<MembershipOrderResponse> listOrders(@RequestParam(value = "page", required = false) Integer page) {
        requireMembershipRead();
        return membershipService.listOrders(page);
    }

    @GetMapping("/activation-codes")
    public List<MembershipActivationCodeResponse> listActivationCodes(
            @RequestParam(value = "query", required = false) String query,
            @RequestParam(value = "status", required = false) String status,
            @RequestParam(value = "page", required = false) Integer page
    ) {
        requireMembershipRead();
        return membershipService.listActivationCodes(query, status, page);
    }

    @PostMapping("/activation-codes/generate")
    public List<MembershipActivationCodeResponse> generateActivationCodes(
            @RequestBody MembershipActivationCodeGenerateRequest request,
            HttpServletRequest servletRequest
    ) {
        requireMembershipWrite();
        return membershipService.generateActivationCodes(
                currentPrincipal(),
                request,
                clientIp(servletRequest),
                servletRequest.getHeader(HttpHeaders.USER_AGENT)
        );
    }

    @PutMapping("/activation-codes/{id}")
    public MembershipActivationCodeResponse updateActivationCode(
            @PathVariable("id") String id,
            @RequestBody MembershipActivationCodeUpdateRequest request,
            HttpServletRequest servletRequest
    ) {
        requireMembershipWrite();
        return membershipService.updateActivationCode(
                currentPrincipal(),
                id,
                request,
                clientIp(servletRequest),
                servletRequest.getHeader(HttpHeaders.USER_AGENT)
        );
    }

    @DeleteMapping("/activation-codes/{id}")
    public void deleteActivationCode(
            @PathVariable("id") String id,
            HttpServletRequest servletRequest
    ) {
        requireMembershipWrite();
        membershipService.deleteActivationCode(
                currentPrincipal(),
                id,
                clientIp(servletRequest),
                servletRequest.getHeader(HttpHeaders.USER_AGENT)
        );
    }

    @PostMapping("/activation-codes/redeem")
    public MembershipActivationCodeRedeemResponse redeemActivationCode(
            @RequestBody MembershipActivationCodeRedeemRequest request,
            HttpServletRequest servletRequest
    ) {
        return membershipService.redeemActivationCode(
                currentPrincipal(),
                request,
                clientIp(servletRequest),
                servletRequest.getHeader(HttpHeaders.USER_AGENT)
        );
    }

    @GetMapping("/audit-logs")
    public List<MembershipAuditLogResponse> listAuditLogs(@RequestParam(value = "page", required = false) Integer page) {
        authorizationService.requirePermission(currentPrincipal(), "membership:audit:read");
        return membershipService.listAuditLogs(page);
    }

    private void requireMembershipRead() {
        authorizationService.requirePermission(currentPrincipal(), "membership:read");
    }

    private void requireMembershipWrite() {
        authorizationService.requirePermission(currentPrincipal(), "membership:write");
    }

    private void requireMembershipAssign() {
        authorizationService.requirePermission(currentPrincipal(), "membership:assign");
    }

    private UserPrincipal currentPrincipal() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !(authentication.getPrincipal() instanceof UserPrincipal principal)) {
            throw new UnauthorizedException("未登录");
        }
        return principal;
    }

    private String clientIp(HttpServletRequest request) {
        String forwardedFor = request.getHeader("X-Forwarded-For");
        if (forwardedFor != null && !forwardedFor.isBlank()) {
            return forwardedFor.split(",")[0].trim();
        }
        return request.getRemoteAddr();
    }
}
