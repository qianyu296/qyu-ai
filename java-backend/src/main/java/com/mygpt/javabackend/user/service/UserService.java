package com.mygpt.javabackend.user.service;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.List;
import java.util.stream.Stream;

import com.mygpt.javabackend.auth.entity.AuthUser;
import com.mygpt.javabackend.auth.repository.UserRepository;
import com.mygpt.javabackend.common.exception.BusinessException;
import com.mygpt.javabackend.common.exception.UnauthorizedException;
import com.mygpt.javabackend.membership.service.MembershipService;
import com.mygpt.javabackend.system.service.AdminConfigService;
import com.mygpt.javabackend.user.dto.AdminUserListItemResponse;
import com.mygpt.javabackend.user.dto.AdminUserResponse;
import com.mygpt.javabackend.user.dto.AdminUserCreateRequest;
import com.mygpt.javabackend.user.dto.AdminUserUpdateRequest;
import com.mygpt.javabackend.user.dto.UpdateUserInfoRequest;
import com.mygpt.javabackend.user.dto.UpdateUserRoleRequest;
import com.mygpt.javabackend.user.dto.UpdateUserSettingsRequest;
import com.mygpt.javabackend.user.dto.UserActiveResponse;
import com.mygpt.javabackend.user.dto.UserInfoResponse;
import com.mygpt.javabackend.user.dto.UserOperationResponse;
import com.mygpt.javabackend.user.dto.UserSimpleResponse;
import com.mygpt.javabackend.user.dto.UserSettingsResponse;
import com.mygpt.javabackend.user.entity.UserSettings;
import com.mygpt.javabackend.user.repository.UserSettingsRepository;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/**
 * 负责第一阶段用户设置、用户资料和头像读取逻辑。
 */
@Service
public class UserService {

    private static final String DEFAULT_PROFILE_IMAGE_URL = "/static/qyu-user-avatar.svg";
    private static final String USER_INFO_KEY = "user_info";
    private static final int PAGE_SIZE = 50;

    private final UserRepository userRepository;
    private final UserSettingsRepository userSettingsRepository;
    private final PasswordEncoder passwordEncoder;
    private final MembershipService membershipService;
    private final AdminConfigService adminConfigService;

    public UserService(
            UserRepository userRepository,
            UserSettingsRepository userSettingsRepository,
            PasswordEncoder passwordEncoder,
            MembershipService membershipService,
            AdminConfigService adminConfigService
    ) {
        this.userRepository = userRepository;
        this.userSettingsRepository = userSettingsRepository;
        this.passwordEncoder = passwordEncoder;
        this.membershipService = membershipService;
        this.adminConfigService = adminConfigService;
    }

    /**
     * 返回当前用户设置。
     * 没有记录时返回前端可直接消费的默认空结构，避免前端初始化时报空。
     */
    public UserSettingsResponse getCurrentUserSettings(String userId) {
        ensureCurrentUser(userId);
        Map<String, Object> settings = loadSettings(userId);
        return UserSettingsResponse.builder()
                .settings(defaultSettings(settings))
                .build();
    }

    /**
     * 更新当前用户设置。
     * 这里采用递归合并，避免前端只改局部配置时把其他设置整段覆盖掉。
     */
    public UserOperationResponse updateCurrentUserSettings(String userId, UpdateUserSettingsRequest request) {
        ensureCurrentUser(userId);

        Map<String, Object> mergedSettings = deepMerge(defaultSettings(loadSettings(userId)), request.getSettings());
        saveSettings(userId, mergedSettings);
        return UserOperationResponse.success();
    }

    /**
     * 返回当前用户资料。
     * 基础字段来自 sys_user，扩展资料先落在 user_settings.user_info 节点中。
     */
    public UserInfoResponse getCurrentUserInfo(String userId) {
        AuthUser authUser = ensureCurrentUser(userId);
        Map<String, Object> userInfo = userInfoSettings(loadSettings(userId));
        return toUserInfoResponse(authUser, userInfo);
    }

    /**
     * 更新当前用户扩展资料。
     * 第一阶段先将 location、bio、gender、date_of_birth 挂到 user_settings 的 user_info 节点下。
     */
    public UserOperationResponse updateCurrentUserInfo(String userId, UpdateUserInfoRequest request) {
        ensureCurrentUser(userId);

        Map<String, Object> settings = defaultSettings(loadSettings(userId));
        Map<String, Object> userInfo = new LinkedHashMap<>(userInfoSettings(settings));

        mergeNullableField(userInfo, "location", request.getLocation());
        mergeNullableField(userInfo, "bio", request.getBio());
        mergeNullableField(userInfo, "gender", request.getGender());
        mergeNullableField(userInfo, "date_of_birth", request.getDateOfBirth());

        settings.put(USER_INFO_KEY, userInfo);
        saveSettings(userId, settings);
        return UserOperationResponse.success();
    }

    /**
     * 返回用户头像。
     * 为兼容浏览器 img 标签，这里优先返回可直接显示的重定向或图片字节，而不是要求前端额外带 Bearer Token。
     */
    public ResponseEntity<?> getUserProfileImage(String userId) {
        AuthUser authUser = userRepository.findById(userId);
        String profileImageUrl = authUser == null ? null : authUser.getProfileImageUrl();

        if (!StringUtils.hasText(profileImageUrl)) {
            return redirect(defaultProfileImageUrl());
        }
        if (profileImageUrl.startsWith("data:image/")) {
            return imageFromDataUri(profileImageUrl);
        }
        return redirect(profileImageUrl);
    }

    /**
     * 供管理员创建用户。
     * 新建用户与普通注册保持同一张表结构，便于后台和自助注册流共享登录体系。
     */
    public AdminUserResponse createUserByAdmin(AdminUserCreateRequest request) {
        String normalizedEmail = request.getEmail() == null ? "" : request.getEmail().trim().toLowerCase();
        AuthUser existingUser = userRepository.findByEmail(normalizedEmail);
        if (existingUser != null) {
            throw new BusinessException("邮箱已被注册");
        }

        long now = System.currentTimeMillis();
        AuthUser authUser = AuthUser.builder()
                .id(generateUserId())
                .email(normalizedEmail)
                .passwordHash(passwordEncoder.encode(request.getPassword()))
                .name(request.getName() == null ? "" : request.getName().trim())
                .role(normalizeRole(request.getRole()))
                .status(normalizeStatus(request.getStatus()))
                .profileImageUrl(StringUtils.hasText(request.getProfileImageUrl())
                        ? request.getProfileImageUrl().trim()
                        : defaultProfileImageUrl())
                .timezone(StringUtils.hasText(request.getTimezone()) ? request.getTimezone().trim() : "Asia/Shanghai")
                .permissionsJson(request.getPermissions() == null
                        ? new LinkedHashMap<>()
                        : new LinkedHashMap<>(request.getPermissions()))
                .lastLoginAt(null)
                .createdAt(now)
                .updatedAt(now)
                .deleted(false)
                .build();

        userRepository.insert(authUser);
        membershipService.ensureDefaultMembership(authUser.getId(), "admin_create");
        return toAdminUserResponse(authUser);
    }

    /**
     * 返回后台用户列表。
     * 第一版先在服务层处理搜索、排序和分页，便于快速补齐管理接口。
     */
    public List<AdminUserListItemResponse> getUserList(
            Integer page,
            String query,
            String role,
            String status,
            String orderBy,
            String direction
    ) {
        Stream<AuthUser> stream = userRepository.findAllActiveUsers().stream();

        if (StringUtils.hasText(query)) {
            String normalizedQuery = query.trim().toLowerCase();
            stream = stream.filter(user -> containsIgnoreCase(user.getId(), normalizedQuery)
                    || containsIgnoreCase(user.getName(), normalizedQuery)
                    || containsIgnoreCase(user.getEmail(), normalizedQuery)
                    || containsIgnoreCase(user.getRole(), normalizedQuery));
        }

        if (StringUtils.hasText(role)) {
            String normalizedRole = role.trim().toLowerCase();
            stream = stream.filter(user -> normalizedRole.equalsIgnoreCase(user.getRole()));
        }

        if (StringUtils.hasText(status)) {
            String normalizedStatus = status.trim().toLowerCase();
            stream = stream.filter(user -> normalizedStatus.equalsIgnoreCase(user.getStatus()));
        }

        List<AuthUser> filteredUsers = stream.sorted(userComparator(orderBy, direction)).toList();
        int currentPage = page == null || page < 1 ? 1 : page;
        int start = Math.max((currentPage - 1) * PAGE_SIZE, 0);
        if (start >= filteredUsers.size()) {
            return Collections.emptyList();
        }
        int end = Math.min(start + PAGE_SIZE, filteredUsers.size());

        return filteredUsers.subList(start, end).stream()
                .map(this::toAdminUserListItemResponse)
                .toList();
    }

    /**
     * 搜索用户列表。
     * 当前实现与普通列表复用同一逻辑，只是显式暴露 search 路径，兼容文档约定。
     */
    public List<AdminUserListItemResponse> searchUsers(Integer page, String query) {
        return getUserList(page, query, null, null, "created_at", "desc");
    }

    /**
     * 返回所有用户的最小标识信息。
     */
    public List<UserSimpleResponse> getAllUsers() {
        return userRepository.findAllActiveUsers().stream()
                .map(user -> UserSimpleResponse.builder().id(user.getId()).name(user.getName()).build())
                .toList();
    }

    /**
     * 返回后台用户详情。
     */
    public AdminUserResponse getUserInfoById(String userId) {
        return toAdminUserResponse(requireUser(userId));
    }

    /**
     * 返回指定用户当前是否处于可用状态。
     */
    public UserActiveResponse getUserActive(String userId) {
        AuthUser authUser = requireUser(userId);
        return new UserActiveResponse("active".equalsIgnoreCase(authUser.getStatus()));
    }

    /**
     * 供管理员更新指定用户。
     * 为了保证登录邮箱唯一性，修改邮箱前会做一次显式查重。
     */
    public UserOperationResponse updateUserByAdmin(String userId, AdminUserUpdateRequest request) {
        AuthUser authUser = requireUser(userId);

        if (StringUtils.hasText(request.getEmail())) {
            AuthUser existingUser = userRepository.findByEmail(request.getEmail());
            if (existingUser != null && !existingUser.getId().equals(userId)) {
                throw new BusinessException("邮箱已被其他用户占用");
            }
            authUser.setEmail(request.getEmail());
        }

        if (StringUtils.hasText(request.getName())) {
            authUser.setName(request.getName());
        }
        if (StringUtils.hasText(request.getRole())) {
            authUser.setRole(request.getRole());
        }
        if (StringUtils.hasText(request.getStatus())) {
            authUser.setStatus(request.getStatus());
        }
        if (request.getProfileImageUrl() != null) {
            authUser.setProfileImageUrl(request.getProfileImageUrl());
        }
        if (request.getTimezone() != null) {
            authUser.setTimezone(request.getTimezone());
        }
        if (request.getPermissions() != null) {
            authUser.setPermissionsJson(new LinkedHashMap<>(request.getPermissions()));
        }
        if (StringUtils.hasText(request.getPassword())) {
            authUser.setPasswordHash(passwordEncoder.encode(request.getPassword()));
        } else {
            // 管理员未传新密码时显式置空，配合动态 SQL 避免误覆盖旧密码。
            authUser.setPasswordHash(null);
        }
        authUser.setUpdatedAt(System.currentTimeMillis());

        userRepository.updateByAdmin(authUser);
        return UserOperationResponse.success();
    }

    /**
     * 逻辑删除指定用户。
     */
    public UserOperationResponse deleteUserByAdmin(String userId) {
        requireUser(userId);
        userRepository.softDeleteById(userId, System.currentTimeMillis());
        return UserOperationResponse.success();
    }

    /**
     * 单独更新指定用户角色。
     */
    public UserOperationResponse updateUserRole(UpdateUserRoleRequest request) {
        if (!StringUtils.hasText(request.getId())) {
            throw new BusinessException("用户ID不能为空");
        }
        if (!StringUtils.hasText(request.getRole())) {
            throw new BusinessException("角色不能为空");
        }

        requireUser(request.getId());
        userRepository.updateRoleById(request.getId(), request.getRole(), System.currentTimeMillis());
        return UserOperationResponse.success();
    }

    private AuthUser ensureCurrentUser(String userId) {
        AuthUser authUser = userRepository.findById(userId);
        if (authUser == null) {
            throw new UnauthorizedException("未登录");
        }
        return authUser;
    }

    private AuthUser requireUser(String userId) {
        if (!StringUtils.hasText(userId)) {
            throw new BusinessException("用户ID不能为空");
        }
        AuthUser authUser = userRepository.findById(userId);
        if (authUser == null) {
            throw new BusinessException("用户不存在");
        }
        return authUser;
    }

    private Map<String, Object> loadSettings(String userId) {
        UserSettings userSettings = userSettingsRepository.findByUserId(userId);
        if (userSettings == null || userSettings.getSettingsJson() == null) {
            return new LinkedHashMap<>();
        }
        return new LinkedHashMap<>(userSettings.getSettingsJson());
    }

    private void saveSettings(String userId, Map<String, Object> settings) {
        long now = System.currentTimeMillis();
        UserSettings existing = userSettingsRepository.findByUserId(userId);

        if (existing == null) {
            userSettingsRepository.insert(UserSettings.builder()
                    .id("us_" + UUID.randomUUID().toString().replace("-", ""))
                    .userId(userId)
                    .settingsJson(settings)
                    .createdAt(now)
                    .updatedAt(now)
                    .build());
            return;
        }

        existing.setSettingsJson(settings);
        existing.setUpdatedAt(now);
        userSettingsRepository.updateByUserId(existing);
    }

    private Map<String, Object> defaultSettings(Map<String, Object> settings) {
        Map<String, Object> normalized = new LinkedHashMap<>();
        normalized.put("ui", new LinkedHashMap<>());
        normalized.put("chat", new LinkedHashMap<>());
        if (settings != null) {
            normalized.putAll(settings);
        }
        return normalized;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> userInfoSettings(Map<String, Object> settings) {
        Object userInfo = settings.get(USER_INFO_KEY);
        if (userInfo instanceof Map<?, ?> userInfoMap) {
            return new LinkedHashMap<>((Map<String, Object>) userInfoMap);
        }
        return new LinkedHashMap<>();
    }

    private UserInfoResponse toUserInfoResponse(AuthUser authUser, Map<String, Object> userInfo) {
        return UserInfoResponse.builder()
                .id(authUser.getId())
                .name(authUser.getName())
                .email(authUser.getEmail())
                .role(authUser.getRole())
                .timezone(authUser.getTimezone())
                .location(stringValue(userInfo.get("location")))
                .profileImageUrl(authUser.getProfileImageUrl())
                .bio(stringValue(userInfo.get("bio")))
                .gender(stringValue(userInfo.get("gender")))
                .dateOfBirth(stringValue(userInfo.get("date_of_birth")))
                .build();
    }

    /**
     * 递归合并 Map，保留旧配置中未被本次请求覆盖的字段。
     */
    @SuppressWarnings("unchecked")
    private Map<String, Object> deepMerge(Map<String, Object> base, Map<String, Object> update) {
        Map<String, Object> merged = new LinkedHashMap<>(base == null ? Collections.emptyMap() : base);
        if (update == null) {
            return merged;
        }

        for (Map.Entry<String, Object> entry : update.entrySet()) {
            Object currentValue = merged.get(entry.getKey());
            Object incomingValue = entry.getValue();

            if (currentValue instanceof Map<?, ?> currentMap && incomingValue instanceof Map<?, ?> incomingMap) {
                merged.put(
                        entry.getKey(),
                        deepMerge(new LinkedHashMap<>((Map<String, Object>) currentMap), (Map<String, Object>) incomingMap)
                );
            } else {
                merged.put(entry.getKey(), incomingValue);
            }
        }
        return merged;
    }

    private void mergeNullableField(Map<String, Object> target, String key, String value) {
        if (value == null) {
            return;
        }
        target.put(key, value);
    }

    private String stringValue(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    private AdminUserListItemResponse toAdminUserListItemResponse(AuthUser authUser) {
        return AdminUserListItemResponse.builder()
                .id(authUser.getId())
                .name(authUser.getName())
                .email(authUser.getEmail())
                .role(authUser.getRole())
                .status(authUser.getStatus())
                .lastLoginAt(authUser.getLastLoginAt())
                .createdAt(authUser.getCreatedAt())
                .updatedAt(authUser.getUpdatedAt())
                .build();
    }

    private AdminUserResponse toAdminUserResponse(AuthUser authUser) {
        return AdminUserResponse.builder()
                .id(authUser.getId())
                .name(authUser.getName())
                .email(authUser.getEmail())
                .role(authUser.getRole())
                .status(authUser.getStatus())
                .timezone(authUser.getTimezone())
                .profileImageUrl(authUser.getProfileImageUrl())
                .permissions(authUser.getPermissionsJson() == null
                        ? new LinkedHashMap<>()
                        : new LinkedHashMap<>(authUser.getPermissionsJson()))
                .lastLoginAt(authUser.getLastLoginAt())
                .createdAt(authUser.getCreatedAt())
                .updatedAt(authUser.getUpdatedAt())
                .build();
    }

    private Comparator<AuthUser> userComparator(String orderBy, String direction) {
        String normalizedOrderBy = orderBy == null ? "" : orderBy.trim().toLowerCase();
        Comparator<AuthUser> comparator = switch (normalizedOrderBy) {
            case "name" -> Comparator.comparing(AuthUser::getName, Comparator.nullsLast(String::compareToIgnoreCase));
            case "email" -> Comparator.comparing(AuthUser::getEmail, Comparator.nullsLast(String::compareToIgnoreCase));
            case "updated_at" -> Comparator.comparing(AuthUser::getUpdatedAt, Comparator.nullsLast(Long::compareTo));
            default -> Comparator.comparing(AuthUser::getCreatedAt, Comparator.nullsLast(Long::compareTo));
        };

        if ("asc".equalsIgnoreCase(direction)) {
            return comparator.thenComparing(AuthUser::getId, Comparator.nullsLast(String::compareToIgnoreCase));
        }
        return comparator.reversed().thenComparing(AuthUser::getId, Comparator.nullsLast(String::compareToIgnoreCase));
    }

    private boolean containsIgnoreCase(String source, String query) {
        return source != null && source.toLowerCase().contains(query);
    }

    private String normalizeRole(String role) {
        String normalized = role == null ? "" : role.trim().toLowerCase();
        return switch (normalized) {
            case "admin", "pending" -> normalized;
            default -> "user";
        };
    }

    private String normalizeStatus(String status) {
        String normalized = status == null ? "" : status.trim().toLowerCase();
        return "disabled".equals(normalized) ? "disabled" : "active";
    }

    private String generateUserId() {
        return "u_" + UUID.randomUUID().toString().replace("-", "");
    }

    private ResponseEntity<Void> redirect(String imageUrl) {
        String target = StringUtils.hasText(imageUrl) ? imageUrl : defaultProfileImageUrl();
        return ResponseEntity.status(302)
                .cacheControl(CacheControl.noCache())
                .location(URI.create(target))
                .build();
    }

    private ResponseEntity<?> imageFromDataUri(String dataUri) {
        int commaIndex = dataUri.indexOf(',');
        if (commaIndex < 0) {
            return redirect(defaultProfileImageUrl());
        }

        String header = dataUri.substring(0, commaIndex);
        String dataPart = dataUri.substring(commaIndex + 1);
        String mediaTypeValue = header.substring("data:".length(), header.indexOf(';'));

        byte[] bytes = Base64.getDecoder().decode(dataPart.getBytes(StandardCharsets.UTF_8));
        return ResponseEntity.ok()
                .header(HttpHeaders.CACHE_CONTROL, CacheControl.noCache().getHeaderValue())
                .contentType(MediaType.parseMediaType(mediaTypeValue))
                .body(bytes);
    }

    private String defaultProfileImageUrl() {
        String configured = adminConfigService.getDefaultUserAvatarUrl();
        return StringUtils.hasText(configured) ? configured : DEFAULT_PROFILE_IMAGE_URL;
    }
}
