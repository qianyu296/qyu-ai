package com.mygpt.javabackend.common.security;

import java.util.Collection;
import java.util.Map;

import com.mygpt.javabackend.common.exception.ForbiddenException;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/**
 * 集中承载企业化权限判断，避免业务代码继续散落 role == admin 这类硬编码。
 * 当前先支持管理员、资源 owner 和 access_grants_json，后续可平滑接入角色表与用户组表。
 */
@Service
public class AuthorizationService {

    public boolean isAdmin(UserPrincipal principal) {
        return principal != null && "admin".equalsIgnoreCase(principal.getRole());
    }

    public void requirePermission(UserPrincipal principal, String permission) {
        if (!hasPermission(principal, permission)) {
            throw new ForbiddenException("无权限访问");
        }
    }

    public boolean hasPermission(UserPrincipal principal, String permission) {
        if (isAdmin(principal)) {
            return true;
        }
        if (principal == null || !StringUtils.hasText(permission)) {
            return false;
        }
        Object direct = principal.getPermissions().get(permission);
        if (Boolean.TRUE.equals(direct)) {
            return true;
        }
        Object permissions = principal.getPermissions().get("permissions");
        if (permissions instanceof Collection<?> collection) {
            return collection.stream().anyMatch(item -> permission.equalsIgnoreCase(String.valueOf(item)));
        }
        return false;
    }

    public void requireResourcePermission(
            UserPrincipal principal,
            String ownerUserId,
            Collection<?> accessGrants,
            String permission
    ) {
        if (!hasResourcePermission(principal, ownerUserId, accessGrants, permission)) {
            throw new ForbiddenException("无权限访问该资源");
        }
    }

    public boolean hasResourcePermission(
            UserPrincipal principal,
            String ownerUserId,
            Collection<?> accessGrants,
            String permission
    ) {
        if (isAdmin(principal)) {
            return true;
        }
        if (principal == null) {
            return false;
        }
        if (StringUtils.hasText(ownerUserId) && ownerUserId.equals(principal.getId())) {
            return true;
        }
        if (accessGrants == null || accessGrants.isEmpty()) {
            return false;
        }
        return accessGrants.stream().anyMatch(grant -> matchesGrant(principal, grant, permission));
    }

    private boolean matchesGrant(UserPrincipal principal, Object rawGrant, String permission) {
        if (!(rawGrant instanceof Map<?, ?> grant)) {
            return false;
        }
        String principalType = stringValue(grant.get("principal_type"), grant.get("principalType"));
        String principalId = stringValue(grant.get("principal_id"), grant.get("principalId"));
        if (!matchesPrincipal(principal, principalType, principalId)) {
            return false;
        }
        Object permissions = grant.get("permissions");
        if (permissions instanceof Collection<?> collection) {
            return collection.stream().anyMatch(item -> matchesPermission(String.valueOf(item), permission));
        }
        String singlePermission = stringValue(grant.get("permission"));
        return matchesPermission(singlePermission, permission);
    }

    private boolean matchesPrincipal(UserPrincipal principal, String principalType, String principalId) {
        if (!StringUtils.hasText(principalId)) {
            return false;
        }
        if ("*".equals(principalId)) {
            return true;
        }
        String normalizedType = StringUtils.hasText(principalType) ? principalType.trim().toLowerCase() : "user";
        if ("user".equals(normalizedType)) {
            return principalId.equals(principal.getId()) || principalId.equalsIgnoreCase(principal.getEmail());
        }
        if ("role".equals(normalizedType)) {
            return principalId.equalsIgnoreCase(principal.getRole());
        }
        return false;
    }

    private boolean matchesPermission(String actual, String required) {
        if (!StringUtils.hasText(actual) || !StringUtils.hasText(required)) {
            return false;
        }
        String normalized = actual.trim().toLowerCase();
        return "*".equals(normalized) || normalized.equals(required.trim().toLowerCase());
    }

    private String stringValue(Object... values) {
        for (Object value : values) {
            if (value != null && StringUtils.hasText(String.valueOf(value))) {
                return String.valueOf(value).trim();
            }
        }
        return "";
    }
}
