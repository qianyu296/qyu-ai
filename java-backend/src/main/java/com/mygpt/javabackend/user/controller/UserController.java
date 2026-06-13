package com.mygpt.javabackend.user.controller;

import java.util.List;

import com.mygpt.javabackend.common.exception.UnauthorizedException;
import com.mygpt.javabackend.common.security.AuthorizationService;
import com.mygpt.javabackend.common.security.UserPrincipal;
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
import com.mygpt.javabackend.user.service.UserService;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 提供第一阶段用户设置、资料和头像接口。
 */
@RestController
@RequestMapping("/api/v1/users")
public class UserController {

    private final UserService userService;
    private final AuthorizationService authorizationService;

    public UserController(
            UserService userService,
            AuthorizationService authorizationService
    ) {
        this.userService = userService;
        this.authorizationService = authorizationService;
    }

    /**
     * 返回当前登录用户设置，供前端初始化本地设置状态。
     */
    @GetMapping("/user/settings")
    public UserSettingsResponse getCurrentUserSettings() {
        return userService.getCurrentUserSettings(currentPrincipal().getId());
    }

    /**
     * 更新当前登录用户设置。
     */
    @PostMapping("/user/settings/update")
    public UserOperationResponse updateCurrentUserSettings(@RequestBody UpdateUserSettingsRequest request) {
        return userService.updateCurrentUserSettings(currentPrincipal().getId(), request);
    }

    /**
     * 返回当前登录用户资料。
     */
    @GetMapping("/user/info")
    public UserInfoResponse getCurrentUserInfo() {
        return userService.getCurrentUserInfo(currentPrincipal().getId());
    }

    /**
     * 更新当前登录用户扩展资料。
     */
    @PostMapping("/user/info/update")
    public UserOperationResponse updateCurrentUserInfo(@Valid @RequestBody UpdateUserInfoRequest request) {
        return userService.updateCurrentUserInfo(currentPrincipal().getId(), request);
    }

    /**
     * 返回用户头像图片或头像地址重定向结果，供浏览器 img 标签直接访问。
     */
    @GetMapping("/{id}/profile/image")
    public ResponseEntity<?> getUserProfileImage(@PathVariable("id") String userId) {
        return userService.getUserProfileImage(userId);
    }

    /**
     * 供管理员创建用户。
     */
    @PostMapping("/create")
    public AdminUserResponse createUserByAdmin(@Valid @RequestBody AdminUserCreateRequest request) {
        requireAdmin();
        return userService.createUserByAdmin(request);
    }

    /**
     * 返回后台用户列表。
     */
    @GetMapping({"", "/"})
    public List<AdminUserListItemResponse> getUserList(
            @RequestParam(value = "page", required = false) Integer page,
            @RequestParam(value = "query", required = false) String query,
            @RequestParam(value = "role", required = false) String role,
            @RequestParam(value = "status", required = false) String status,
            @RequestParam(value = "order_by", required = false) String orderBy,
            @RequestParam(value = "direction", required = false) String direction
    ) {
        requireAdmin();
        return userService.getUserList(page, query, role, status, orderBy, direction);
    }

    /**
     * 返回搜索后的用户列表。
     */
    @GetMapping("/search")
    public List<AdminUserListItemResponse> searchUsers(
            @RequestParam(value = "page", required = false) Integer page,
            @RequestParam(value = "query", required = false) String query
    ) {
        requireAdmin();
        return userService.searchUsers(page, query);
    }

    /**
     * 返回所有用户的简要标识信息。
     */
    @GetMapping("/all")
    public List<UserSimpleResponse> getAllUsers() {
        requireAdmin();
        return userService.getAllUsers();
    }

    /**
     * 返回后台用户详情。
     */
    @GetMapping("/{id}/info")
    public AdminUserResponse getUserInfoById(@PathVariable("id") String userId) {
        requireAdmin();
        return userService.getUserInfoById(userId);
    }

    /**
     * 返回指定用户是否处于 active 状态。
     */
    @GetMapping("/{id}/active")
    public UserActiveResponse getUserActive(@PathVariable("id") String userId) {
        requireAdmin();
        return userService.getUserActive(userId);
    }

    /**
     * 供管理员更新指定用户。
     */
    @PostMapping("/{id}/update")
    public UserOperationResponse updateUserByAdmin(
            @PathVariable("id") String userId,
            @RequestBody AdminUserUpdateRequest request
    ) {
        requireAdmin();
        return userService.updateUserByAdmin(userId, request);
    }

    /**
     * 逻辑删除指定用户。
     */
    @DeleteMapping("/{id}")
    public UserOperationResponse deleteUserByAdmin(@PathVariable("id") String userId) {
        requireAdmin();
        return userService.deleteUserByAdmin(userId);
    }

    /**
     * 单独更新用户角色。
     */
    @PostMapping("/update/role")
    public UserOperationResponse updateUserRole(@RequestBody UpdateUserRoleRequest request) {
        requireAdmin();
        return userService.updateUserRole(request);
    }

    private UserPrincipal currentPrincipal() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !(authentication.getPrincipal() instanceof UserPrincipal principal)) {
            throw new UnauthorizedException("未登录");
        }
        return principal;
    }

    /**
     * 后台用户管理使用统一权限点判断，后续可从角色表或策略表扩展。
     */
    private void requireAdmin() {
        authorizationService.requirePermission(currentPrincipal(), "admin:access");
    }
}
