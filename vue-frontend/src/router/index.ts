import type { RouteRecordRaw } from 'vue-router'
import type { SessionUser } from '@/types'
import { createRouter, createWebHistory } from 'vue-router'

declare module 'vue-router' {
  interface RouteMeta {
    requiresAuth?: boolean
    requiresAdmin?: boolean
    layout?: 'default' | 'none'
    title?: string
  }
}

const routes: RouteRecordRaw[] = [
  {
    path: '/auth/signin',
    name: 'SignIn',
    redirect: { name: 'Home', query: { signin: '1' } },
    meta: { requiresAuth: false, layout: 'none' },
  },
  {
    path: '/',
    component: () => import('@/components/layout/AppLayout.vue'),
    meta: { requiresAuth: false },
    children: [
      {
        path: '',
        name: 'Home',
        component: () => import('@/views/home/HomeView.vue'),
        meta: { requiresAuth: false },
      },
      {
        path: 'c/:chatId',
        name: 'Chat',
        component: () => import('@/views/chat/ChatView.vue'),
        meta: { requiresAuth: false },
        props: true,
      },
      {
        path: 'settings',
        redirect: { name: 'Settings', params: { tab: 'general' } },
        meta: { requiresAuth: true },
      },
      {
        path: 'settings/:tab',
        name: 'Settings',
        component: () => import('@/views/settings/SettingsView.vue'),
        meta: { requiresAuth: true },
        props: true,
      },
      {
        path: 'workspace/models',
        redirect: (to) => ({
          name: 'AdminSettings',
          params: { tab: 'models' },
          query: to.query,
        }),
        meta: { requiresAdmin: true },
      },
      {
        path: 'workspace/models/create',
        redirect: (to) => ({
          name: 'AdminSettingsModelsCreate',
          query: to.query,
        }),
        meta: { requiresAdmin: true },
      },
      {
        path: 'workspace/models/edit/:modelId',
        redirect: (to) => ({
          name: 'AdminSettingsModelsEdit',
          params: { modelId: String(to.params.modelId ?? '') },
          query: to.query,
        }),
        meta: { requiresAdmin: true },
      },
      {
        path: 'workspace/knowledge',
        name: 'WorkspaceKnowledge',
        component: () => import('@/views/workspace/KnowledgeView.vue'),
        meta: { requiresAuth: true },
      },
      {
        path: 'workspace/prompts',
        name: 'WorkspacePrompts',
        component: () => import('@/views/workspace/PromptsView.vue'),
        meta: { requiresAuth: true },
        props: { mode: 'list' },
      },
      {
        path: 'workspace/prompts/create',
        name: 'WorkspacePromptsCreate',
        component: () => import('@/views/workspace/PromptsView.vue'),
        meta: { requiresAuth: true },
        props: { mode: 'create' },
      },
      {
        path: 'workspace/prompts/edit/:promptId',
        name: 'WorkspacePromptsEdit',
        component: () => import('@/views/workspace/PromptsView.vue'),
        meta: { requiresAuth: true },
        props: (route) => ({
          mode: 'edit',
          promptId: String(route.params.promptId ?? ''),
        }),
      },
      {
        path: 'admin/users',
        redirect: { name: 'AdminUsers', params: { tab: 'overview' } },
        meta: { requiresAdmin: true },
      },
      {
        path: 'admin/users/:tab',
        name: 'AdminUsers',
        component: () => import('@/views/admin/UsersView.vue'),
        meta: { requiresAdmin: true },
        props: true,
      },
      {
        path: 'admin/settings',
        redirect: { name: 'AdminSettings', params: { tab: 'general' } },
        meta: { requiresAdmin: true },
      },
      {
        path: 'admin/settings/models/create',
        name: 'AdminSettingsModelsCreate',
        component: () => import('@/views/admin/SettingsView.vue'),
        meta: { requiresAdmin: true },
        props: { tab: 'models', modelMode: 'create' },
      },
      {
        path: 'admin/settings/models/edit/:modelId',
        name: 'AdminSettingsModelsEdit',
        component: () => import('@/views/admin/SettingsView.vue'),
        meta: { requiresAdmin: true },
        props: (route) => ({
          tab: 'models',
          modelMode: 'edit',
          modelId: String(route.params.modelId ?? ''),
        }),
      },
      {
        path: 'admin/settings/:tab',
        name: 'AdminSettings',
        component: () => import('@/views/admin/SettingsView.vue'),
        meta: { requiresAdmin: true },
        props: true,
      },
      {
        path: 'admin/mcp',
        redirect: (to) => ({
          name: 'AdminSettings',
          params: { tab: 'mcp' },
          query: to.query,
        }),
        meta: { requiresAdmin: true },
      },
    ],
  },
  {
    path: '/:pathMatch(.*)*',
    name: 'NotFound',
    component: () => import('@/views/error/NotFoundView.vue'),
  },
]

const router = createRouter({
  history: createWebHistory(),
  routes,
})

router.beforeEach((to, _from, next) => {
  const token = localStorage.getItem('token')
  const sessionUserRaw = localStorage.getItem('sessionUser')
  let sessionUser: SessionUser | null = null

  if (sessionUserRaw) {
    try {
      sessionUser = JSON.parse(sessionUserRaw) as SessionUser
    } catch {
      localStorage.removeItem('sessionUser')
    }
  }

  if (to.meta.requiresAuth !== false && !token) {
    return next({
      name: 'Home',
      query: {
        signin: '1',
        redirect: to.fullPath,
      },
    })
  }

  if (to.name === 'SignIn' && token) {
    return next({ name: 'Home' })
  }

  if (to.meta.requiresAdmin && sessionUser?.role !== 'admin') {
    return next({ name: 'Home' })
  }

  next()
})

export default router
