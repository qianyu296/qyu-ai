package com.mygpt.javabackend.auth.controller;

import com.mygpt.javabackend.auth.dto.ApiKeyResponse;
import com.mygpt.javabackend.auth.dto.EmailVerificationCodeRequest;
import com.mygpt.javabackend.auth.dto.UpdatePasswordRequest;
import com.mygpt.javabackend.auth.dto.UpdateProfileRequest;
import com.mygpt.javabackend.auth.dto.UpdateTimezoneRequest;
import com.mygpt.javabackend.common.api.ApiResponse;
import com.mygpt.javabackend.auth.dto.SessionUserResponse;
import com.mygpt.javabackend.auth.dto.SignInRequest;
import com.mygpt.javabackend.auth.dto.SignUpRequest;
import com.mygpt.javabackend.auth.service.EmailVerificationService;
import com.mygpt.javabackend.auth.service.AuthService;
import com.mygpt.javabackend.common.exception.UnauthorizedException;
import com.mygpt.javabackend.common.security.AuthorizationService;
import com.mygpt.javabackend.common.security.UserPrincipal;
import com.mygpt.javabackend.system.service.AdminConfigService;
import jakarta.validation.Valid;
import java.util.Map;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/auths")
public class AuthController {

    private final AuthService authService;
    private final AdminConfigService adminConfigService;
    private final EmailVerificationService emailVerificationService;
    private final AuthorizationService authorizationService;

    public AuthController(
            AuthService authService,
            AdminConfigService adminConfigService,
            EmailVerificationService emailVerificationService,
            AuthorizationService authorizationService
    ) {
        this.authService = authService;
        this.adminConfigService = adminConfigService;
        this.emailVerificationService = emailVerificationService;
        this.authorizationService = authorizationService;
    }

    /**
     * 使用邮箱和密码登录，成功后直接返回 token 与当前用户信息。
     */
    @PostMapping("/signin")
    public SessionUserResponse signIn(@Valid @RequestBody SignInRequest request) {
        return authService.signIn(request);
    }

    /**
     * 注册新用户并立即返回登录态，减少前端在注册后额外再调一次登录接口。
     */
    @PostMapping("/signup")
    public SessionUserResponse signUp(@Valid @RequestBody SignUpRequest request) {
        return authService.signUp(request);
    }

    @PostMapping("/email/verification-code")
    public ApiResponse<Void> sendEmailVerificationCode(@Valid @RequestBody EmailVerificationCodeRequest request) {
        return emailVerificationService.sendSignupCode(request.getEmail());
    }

    /**
     * 返回当前登录用户信息，供前端初始化时恢复会话状态。
     */
    @GetMapping({"", "/"})
    public SessionUserResponse currentUser() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !(authentication.getPrincipal() instanceof UserPrincipal principal)) {
            throw new UnauthorizedException("未登录");
        }
        return authService.getCurrentUser(principal.getId());
    }

    /**
     * 当前阶段采用无状态 JWT，退出登录时只向前端返回成功响应。
     */
    @GetMapping("/signout")
    public ApiResponse<Void> signOut() {
        return authService.signOut();
    }

    /**
     * 更新当前登录用户的昵称和头像地址，并返回最新资料。
     */
    @PostMapping("/update/profile")
    public SessionUserResponse updateProfile(@Valid @RequestBody UpdateProfileRequest request) {
        return authService.updateProfile(currentPrincipal().getId(), request);
    }

    /**
     * 校验旧密码后更新新密码，成功时仅返回操作成功。
     */
    @PostMapping("/update/password")
    public ApiResponse<Void> updatePassword(@Valid @RequestBody UpdatePasswordRequest request) {
        return authService.updatePassword(currentPrincipal().getId(), request);
    }

    /**
     * 更新当前登录用户时区设置，成功时仅返回操作成功。
     */
    @PostMapping("/update/timezone")
    public ApiResponse<Void> updateTimezone(@Valid @RequestBody UpdateTimezoneRequest request) {
        return authService.updateTimezone(currentPrincipal().getId(), request);
    }

    /**
     * 为当前用户生成新的 API Key，并使旧 key 失效。
     */
    @PostMapping("/api_key")
    public ApiKeyResponse createApiKey() {
        return authService.createApiKey(currentPrincipal().getId());
    }

    /**
     * 查询当前用户仍然有效的 API Key。
     */
    @GetMapping("/api_key")
    public ApiKeyResponse getApiKey() {
        return authService.getApiKey(currentPrincipal().getId());
    }

    /**
     * 删除当前用户 API Key，当前阶段通过撤销有效记录实现。
     */
    @org.springframework.web.bind.annotation.DeleteMapping("/api_key")
    public ApiResponse<Void> deleteApiKey() {
        return authService.deleteApiKey(currentPrincipal().getId());
    }

    /**
     * 返回管理员配置。
     */
    @GetMapping("/admin/config")
    public Map<String, Object> getAdminConfig() {
        ensureAdmin();
        return adminConfigService.getAdminConfig();
    }

    /**
     * 更新管理员配置。
     */
    @PostMapping("/admin/config")
    public Map<String, Object> updateAdminConfig(@RequestBody Map<String, Object> request) {
        ensureAdmin();
        return adminConfigService.updateAdminConfig(request);
    }

    private UserPrincipal currentPrincipal() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !(authentication.getPrincipal() instanceof UserPrincipal principal)) {
            throw new UnauthorizedException("未登录");
        }
        return principal;
    }

    private void ensureAdmin() {
        authorizationService.requirePermission(currentPrincipal(), "admin:access");
    }
}
