package com.mygpt.javabackend.auth.service;

import java.util.Collections;
import java.util.Map;
import java.util.UUID;

import com.mygpt.javabackend.auth.dto.ApiKeyResponse;
import com.mygpt.javabackend.auth.dto.SessionUserResponse;
import com.mygpt.javabackend.auth.dto.SignInRequest;
import com.mygpt.javabackend.auth.dto.SignUpRequest;
import com.mygpt.javabackend.auth.dto.UpdatePasswordRequest;
import com.mygpt.javabackend.auth.dto.UpdateProfileRequest;
import com.mygpt.javabackend.auth.dto.UpdateTimezoneRequest;
import com.mygpt.javabackend.auth.entity.AuthToken;
import com.mygpt.javabackend.auth.entity.AuthUser;
import com.mygpt.javabackend.auth.repository.AuthTokenRepository;
import com.mygpt.javabackend.auth.repository.UserRepository;
import com.mygpt.javabackend.common.api.ApiResponse;
import com.mygpt.javabackend.common.exception.BusinessException;
import com.mygpt.javabackend.common.exception.UnauthorizedException;
import com.mygpt.javabackend.common.security.JwtTokenProvider;
import com.mygpt.javabackend.common.security.UserPrincipal;
import com.mygpt.javabackend.membership.service.MembershipService;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

/**
 * 负责登录、注册和当前登录用户恢复等认证核心流程。
 */
@Service
public class AuthService {

    private static final String DEFAULT_PROFILE_IMAGE_URL = "/static/qyu-user-avatar.svg";

    private final UserRepository userRepository;
    private final AuthTokenRepository authTokenRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtTokenProvider jwtTokenProvider;
    private final EmailVerificationService emailVerificationService;
    private final MembershipService membershipService;

    public AuthService(
            UserRepository userRepository,
            AuthTokenRepository authTokenRepository,
            PasswordEncoder passwordEncoder,
            JwtTokenProvider jwtTokenProvider,
            EmailVerificationService emailVerificationService,
            MembershipService membershipService
    ) {
        this.userRepository = userRepository;
        this.authTokenRepository = authTokenRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtTokenProvider = jwtTokenProvider;
        this.emailVerificationService = emailVerificationService;
        this.membershipService = membershipService;
    }

    /**
     * 校验邮箱和密码，成功后返回前端所需的 token 和当前用户信息。
     */
    public SessionUserResponse signIn(SignInRequest request) {
        AuthUser authUser = userRepository.findByEmail(request.getEmail());
        if (authUser == null || !passwordEncoder.matches(request.getPassword(), authUser.getPasswordHash())) {
            throw new UnauthorizedException("邮箱或密码错误");
        }
        if (!"active".equalsIgnoreCase(authUser.getStatus())) {
            throw new UnauthorizedException("当前账号不可用");
        }

        long now = System.currentTimeMillis();
        authUser.setLastLoginAt(now);
        authUser.setUpdatedAt(now);
        userRepository.updateLoginInfo(authUser);
        return toSessionUserResponse(authUser);
    }

    /**
     * 注册新用户，写库成功后直接返回登录态，减少前端额外再调一次登录接口。
     */
    @Transactional
    public SessionUserResponse signUp(SignUpRequest request) {
        String email = request.getEmail() == null ? "" : request.getEmail().trim().toLowerCase();
        AuthUser existingUser = userRepository.findByEmail(email);
        if (existingUser != null) {
            throw new BusinessException("邮箱已被注册");
        }
        emailVerificationService.verifySignupCode(email, request.getVerificationCode());

        long now = System.currentTimeMillis();
        AuthUser authUser = AuthUser.builder()
                .id(generateUserId())
                .email(email)
                .passwordHash(passwordEncoder.encode(request.getPassword()))
                .name(request.getName())
                .role("user")
                .status("active")
                .profileImageUrl(StringUtils.hasText(request.getProfileImageUrl()) ? request.getProfileImageUrl() : DEFAULT_PROFILE_IMAGE_URL)
                .timezone("Asia/Shanghai")
                .permissionsJson(Collections.emptyMap())
                .lastLoginAt(now)
                .createdAt(now)
                .updatedAt(now)
                .deleted(false)
                .build();

        userRepository.insert(authUser);
        membershipService.ensureDefaultMembership(authUser.getId(), "signup");
        return toSessionUserResponse(authUser);
    }

    /**
     * 根据当前登录用户 ID 返回会话信息，供前端初始化时恢复登录态。
     */
    public SessionUserResponse getCurrentUser(String userId) {
        AuthUser authUser = userRepository.findById(userId);
        if (authUser == null) {
            throw new UnauthorizedException("未登录");
        }
        return SessionUserResponse.builder()
                .id(authUser.getId())
                .name(authUser.getName())
                .email(authUser.getEmail())
                .role(authUser.getRole())
                .permissions(defaultPermissions(authUser.getPermissionsJson()))
                .profileImageUrl(authUser.getProfileImageUrl())
                .build();
    }

    /**
     * 当前阶段采用无状态 JWT，退出登录时只向前端确认成功；如后续引入 token 表，可在此处补失效处理。
     */
    public ApiResponse<Void> signOut() {
        return ApiResponse.success();
    }

    /**
     * 更新当前登录用户的个人资料，并返回更新后的基础信息。
     */
    public SessionUserResponse updateProfile(String userId, UpdateProfileRequest request) {
        AuthUser authUser = userRepository.findById(userId);
        if (authUser == null) {
            throw new UnauthorizedException("未登录");
        }

        authUser.setName(request.getName());
        authUser.setProfileImageUrl(
                StringUtils.hasText(request.getProfileImageUrl()) ? request.getProfileImageUrl() : authUser.getProfileImageUrl()
        );
        authUser.setUpdatedAt(System.currentTimeMillis());
        userRepository.updateProfile(authUser);

        AuthUser updatedUser = userRepository.findById(userId);
        if (updatedUser == null) {
            throw new UnauthorizedException("未登录");
        }
        return SessionUserResponse.builder()
                .id(updatedUser.getId())
                .name(updatedUser.getName())
                .email(updatedUser.getEmail())
                .role(updatedUser.getRole())
                .permissions(defaultPermissions(updatedUser.getPermissionsJson()))
                .profileImageUrl(updatedUser.getProfileImageUrl())
                .build();
    }

    /**
     * 修改当前登录用户密码，要求先校验旧密码再更新新密码哈希。
     */
    public ApiResponse<Void> updatePassword(String userId, UpdatePasswordRequest request) {
        AuthUser authUser = userRepository.findById(userId);
        if (authUser == null) {
            throw new UnauthorizedException("未登录");
        }
        if (!passwordEncoder.matches(request.getPassword(), authUser.getPasswordHash())) {
            throw new BusinessException("原密码错误");
        }
        if (request.getPassword().equals(request.getNewPassword())) {
            throw new BusinessException("新密码不能与原密码相同");
        }

        authUser.setPasswordHash(passwordEncoder.encode(request.getNewPassword()));
        authUser.setUpdatedAt(System.currentTimeMillis());
        userRepository.updatePassword(authUser);
        return ApiResponse.success();
    }

    /**
     * 更新当前用户时区配置，供前端按用户偏好展示时间。
     */
    public ApiResponse<Void> updateTimezone(String userId, UpdateTimezoneRequest request) {
        AuthUser authUser = userRepository.findById(userId);
        if (authUser == null) {
            throw new UnauthorizedException("未登录");
        }

        authUser.setTimezone(request.getTimezone());
        authUser.setUpdatedAt(System.currentTimeMillis());
        userRepository.updateTimezone(authUser);
        return ApiResponse.success();
    }

    /**
     * 创建新的 API Key，当前阶段会先撤销旧 key，再生成一把新的有效 key。
     */
    public ApiKeyResponse createApiKey(String userId) {
        ensureCurrentUser(userId);
        authTokenRepository.revokeActiveApiKeysByUserId(userId);

        long now = System.currentTimeMillis();
        String apiKey = generateApiKey();
        AuthToken authToken = AuthToken.builder()
                .id("tk_" + UUID.randomUUID().toString().replace("-", ""))
                .userId(userId)
                .tokenType("api_key")
                .tokenValue(apiKey)
                .expiresAt(Long.MAX_VALUE)
                .createdAt(now)
                .revoked(false)
                .build();
        authTokenRepository.insert(authToken);
        return new ApiKeyResponse(apiKey);
    }

    /**
     * 读取当前用户仍然有效的 API Key，没有时返回空值结构，方便前端直接消费。
     */
    public ApiKeyResponse getApiKey(String userId) {
        ensureCurrentUser(userId);
        AuthToken authToken = authTokenRepository.findActiveApiKeyByUserId(userId);
        return new ApiKeyResponse(authToken == null ? null : authToken.getTokenValue());
    }

    /**
     * 删除当前用户 API Key，本质上是将有效记录标记为撤销。
     */
    public ApiResponse<Void> deleteApiKey(String userId) {
        ensureCurrentUser(userId);
        authTokenRepository.revokeActiveApiKeysByUserId(userId);
        return ApiResponse.success();
    }
    /**
     * 填充token至登录返回对象中
     * */
    private SessionUserResponse toSessionUserResponse(AuthUser authUser) {
        UserPrincipal principal = new UserPrincipal(
                authUser.getId(),
                authUser.getEmail(),
                authUser.getPasswordHash(),
                authUser.getName(),
                authUser.getRole(),
                authUser.getStatus(),
                defaultPermissions(authUser.getPermissionsJson())
        );
        String token = jwtTokenProvider.generateToken(principal);
        return SessionUserResponse.builder()
                .token(token)
                .tokenType("Bearer")
                .id(authUser.getId())
                .name(authUser.getName())
                .email(authUser.getEmail())
                .role(authUser.getRole())
                .permissions(defaultPermissions(authUser.getPermissionsJson()))
                .profileImageUrl(authUser.getProfileImageUrl())
                .build();
    }
    // 返回默认的主体
    private Map<String, Object> defaultPermissions(Map<String, Object> permissions) {
        return permissions == null ? Collections.emptyMap() : permissions;
    }
    // 生成UUID类型的用户ID
    private String generateUserId() {
        return "u_" + UUID.randomUUID().toString().replace("-", "");
    }

    private String generateApiKey() {
        return "sk-" + UUID.randomUUID().toString().replace("-", "");
    }

    private void ensureCurrentUser(String userId) {
        if (userRepository.findById(userId) == null) {
            throw new UnauthorizedException("未登录");
        }
    }
}
