package com.mygpt.javabackend.common.security;

import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;

/**
 * 表示当前登录用户的安全主体对象，供 Spring Security 和后续 JWT 认证流程共享。
 */
public class UserPrincipal implements UserDetails {

    private final String id;
    private final String email;
    private final String passwordHash;
    private final String name;
    private final String role;
    private final String status;
    private final Map<String, Object> permissions;

    public UserPrincipal(
            String id,
            String email,
            String passwordHash,
            String name,
            String role,
            String status,
            Map<String, Object> permissions
    ) {
        this.id = id;
        this.email = email;
        this.passwordHash = passwordHash;
        this.name = name;
        this.role = role;
        this.status = status;
        this.permissions = permissions == null ? Collections.emptyMap() : new LinkedHashMap<>(permissions);
    }

    /**
     * 将当前用户角色转换成 Spring Security 可识别的权限集合。
     */
    @Override
    public Collection<? extends GrantedAuthority> getAuthorities() {
        if (role == null || role.isBlank()) {
            return Collections.emptyList();
        }
        return Collections.singletonList(new SimpleGrantedAuthority("ROLE_" + role.toUpperCase()));
    }

    /**
     * 返回数据库中保存的密码哈希，供登录校验时与明文密码比对。
     */
    @Override
    public String getPassword() {
        return passwordHash;
    }

    /**
     * 统一用邮箱作为用户名标识，便于和登录接口中的 email 字段保持一致。
     */
    @Override
    public String getUsername() {
        return email;
    }

    /**
     * 账户是否未过期，第一阶段暂不单独维护过期状态。
     */
    @Override
    public boolean isAccountNonExpired() {
        return true;
    }

    /**
     * 账户是否未锁定，后续如果需要冻结账号，可在这里接入状态判断。
     */
    @Override
    public boolean isAccountNonLocked() {
        return true;
    }

    /**
     * 凭证是否未过期，第一阶段暂不单独维护密码过期策略。
     */
    @Override
    public boolean isCredentialsNonExpired() {
        return true;
    }

    /**
     * 仅当用户状态为 active 时视为启用，避免被禁用用户继续访问受保护资源。
     */
    @Override
    public boolean isEnabled() {
        return "active".equalsIgnoreCase(status);
    }

    public String getId() {
        return id;
    }

    public String getEmail() {
        return email;
    }

    public String getName() {
        return name;
    }

    public String getRole() {
        return role;
    }

    public String getStatus() {
        return status;
    }

    public Map<String, Object> getPermissions() {
        return Collections.unmodifiableMap(permissions);
    }
}
