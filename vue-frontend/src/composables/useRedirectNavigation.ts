import { computed } from 'vue'
import { useRoute, useRouter } from 'vue-router'

const SIDEBAR_MODULE_PREFIXES = ['/settings', '/workspace', '/admin', '/tools']

export function isSidebarModulePath(path: string) {
  return SIDEBAR_MODULE_PREFIXES.some((prefix) => path === prefix || path.startsWith(`${prefix}/`))
}

export function useRedirectNavigation(defaultTarget = '/') {
  const route = useRoute()
  const router = useRouter()

  const redirectTarget = computed(() => {
    const redirect = route.query.redirect
    if (typeof redirect === 'string' && redirect.startsWith('/')) {
      return redirect
    }

    return defaultTarget
  })

  function getModuleEntryRedirect() {
    const redirect = route.query.redirect
    if (typeof redirect === 'string' && redirect.startsWith('/')) {
      return redirect
    }

    if (isSidebarModulePath(route.path)) {
      return defaultTarget
    }

    return route.fullPath
  }

  async function closeToRedirect() {
    await router.push(redirectTarget.value)
  }

  async function pushWithCurrentRedirect(path: string) {
    await router.push({
      path,
      query: route.query,
    })
  }

  async function replaceWithCurrentRedirect(path: string) {
    await router.replace({
      path,
      query: route.query,
    })
  }

  async function pushModuleEntry(path: string) {
    await router.push({
      path,
      query: {
        redirect: getModuleEntryRedirect(),
      },
    })
  }

  return {
    route,
    router,
    redirectTarget,
    closeToRedirect,
    pushWithCurrentRedirect,
    replaceWithCurrentRedirect,
    pushModuleEntry,
  }
}
