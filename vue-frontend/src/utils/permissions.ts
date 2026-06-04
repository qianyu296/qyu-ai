import type { SessionUser } from '@/types'

export const PERMISSIONS = {
  ADMIN_ACCESS: 'admin:access',
} as const

export type PermissionKey = typeof PERMISSIONS[keyof typeof PERMISSIONS]

export function hasRole(user: SessionUser | null | undefined, role: string) {
  return user?.role?.toLowerCase() === role.toLowerCase()
}

export function hasPermission(user: SessionUser | null | undefined, permission: PermissionKey | string) {
  if (!permission) {
    return false
  }

  if (hasRole(user, 'admin')) {
    return true
  }

  const permissions = user?.permissions
  if (!permissions) {
    return false
  }

  if (permissions[permission] === true) {
    return true
  }

  const permissionList = permissions.permissions
  return Array.isArray(permissionList)
    && permissionList.some((item) => String(item).toLowerCase() === permission.toLowerCase())
}

export function canAccessAdmin(user: SessionUser | null | undefined) {
  return hasPermission(user, PERMISSIONS.ADMIN_ACCESS)
}
