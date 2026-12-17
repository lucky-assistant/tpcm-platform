import { describe, expect, it } from 'vitest'
import { defineComponent, h } from 'vue'
import { createMemoryHistory, createRouter, RouterView } from 'vue-router'
import { createPinia, setActivePinia } from 'pinia'
import { useAuthStore } from '@/stores/auth'
import { registerDynamicRoutes } from '@/router/dynamicRoutes'

const DummyLayout = defineComponent({ render: () => h('div', [h(RouterView)]) })
const DummyView = defineComponent({ render: () => h('div', 'page') })
const EmptyFallback = defineComponent({ render: () => null })

describe('Dynamic router refresh navigation', () => {
  it('lands on refreshed dynamic route instead of prematurely redirecting to /dashboard', async () => {
    const pinia = createPinia()
    setActivePinia(pinia)
    const authStore = useAuthStore()
    authStore.token = 'mock-token'
    authStore.profileLoaded = true
    authStore.userInfo = {
      userId: '10001',
      userAccount: 'admin',
      userName: '超级管理员',
      superAdmin: true,
      passwordChangeRequired: false,
      roleCodes: ['super_admin'],
      permCodes: ['*'],
      menus: [
        {
          id: '30100',
          parentId: '0',
          menuName: '系统核心管理',
          menuType: 1,
          routePath: '/system',
          visibleFlag: 1,
          sortOrder: 1,
          statusFlag: 1,
          children: [
            {
              id: '30110',
              parentId: '30100',
              menuName: '用户管理',
              menuType: 2,
              permCode: 'sys:user:view',
              routePath: '/system/user',
              componentPath: 'system/user/UserManageView',
              visibleFlag: 1,
              sortOrder: 2,
              statusFlag: 1
            }
          ]
        }
      ],
      siteName: '可信管理平台'
    }

    const router = createRouter({
      history: createMemoryHistory(),
      routes: [
        {
          path: '/',
          name: 'RootLayout',
          component: DummyLayout,
          redirect: '/dashboard',
          children: [
            { path: 'dashboard', name: 'Dashboard', component: DummyView }
          ]
        },
        {
          path: '/:pathMatch(.*)*',
          name: 'NotFoundFallback',
          component: EmptyFallback
        }
      ]
    })

    router.beforeEach((to) => {
      if (!authStore.dynamicRoutesReady) {
        registerDynamicRoutes(router, authStore.menus)
        authStore.setDynamicRoutesReady(true)
        if (to.name === 'NotFoundFallback' || to.matched.length === 0) {
          const resolved = router.resolve(to.fullPath)
          if (resolved.name && resolved.name !== 'NotFoundFallback') {
            return { path: to.path, query: to.query, hash: to.hash, replace: true }
          }
          return { path: '/dashboard', replace: true }
        }
      }
      if (to.name === 'NotFoundFallback') {
        return { path: '/dashboard', replace: true }
      }
      return true
    })

    await router.push('/system/user?page=2')
    await router.isReady()
    expect(router.currentRoute.value.path).toBe('/system/user')
    expect(router.currentRoute.value.query.page).toBe('2')

    // 真正不存在的未知路径仍然安全回退至 /dashboard
    await router.push('/non-existent-route')
    expect(router.currentRoute.value.path).toBe('/dashboard')
  })
})
