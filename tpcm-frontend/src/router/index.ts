import { defineComponent } from 'vue'
import { createRouter, createWebHistory, type RouteRecordRaw } from 'vue-router'
import { ElMessage } from 'element-plus'
import { useAuthStore } from '@/stores/auth'
import { clearDynamicRoutes, registerDynamicRoutes } from '@/router/dynamicRoutes'
import { getStorageText, removeStorageItem, setStorageText } from '@/utils/storage'
import AdminLayout from '@/layouts/AdminLayout.vue'

/** 空白占位组件：用于动态路由尚未加载时的通配路由，避免 Vue Router 4 提前执行 redirect 吞掉原地址 */
const EmptyFallbackView = defineComponent({
  name: 'EmptyFallbackView',
  render: () => null
})

/**
 * 全局路由表与动态权限路由导航守卫
 * 核心机制：
 * 1. 静态固定路由仅保留 /login、/dashboard 与 /profile，其余所有业务菜单路由由后端 /auth/me 下发并动态注册；
 * 2. 未登录拦截：除 /login 外全部跳转登录页并保留回跳地址；
 * 3. 强制改密拦截：passwordChangeRequired === true 时锁定在 /profile?forcePwd=1；
 * 4. 发版分包自愈：捕获旧 Chunk 加载失败并最多静默刷新重试 1 次。
 */

const routes: RouteRecordRaw[] = [
  {
    path: '/login',
    name: 'Login',
    component: () => import('@/views/login/LoginView.vue'),
    meta: { title: '账号安全登录', public: true }
  },
  {
    path: '/',
    name: 'RootLayout',
    component: AdminLayout,
    redirect: '/dashboard',
    children: [
      {
        path: 'dashboard',
        name: 'Dashboard',
        component: () => import('@/views/dashboard/DashboardView.vue'),
        meta: { title: '工作台' }
      },
      {
        path: 'profile',
        name: 'Profile',
        component: () => import('@/views/profile/ProfileView.vue'),
        meta: { title: '个人中心与改密' }
      }
    ]
  },
  {
    path: '/:pathMatch(.*)*',
    name: 'NotFoundFallback',
    component: EmptyFallbackView
  }
]

const router = createRouter({
  history: createWebHistory(),
  routes,
  scrollBehavior: () => ({ top: 0 })
})

router.beforeEach(async (to) => {
  const authStore = useAuthStore()

  // 1. 公开页面：已登录访问 /login 时自动回跳首页或强制改密页
  if (to.meta?.public) {
    if (authStore.isLoggedIn) {
      return authStore.passwordChangeRequired
        ? { path: '/profile', query: { forcePwd: '1' } }
        : { path: '/dashboard' }
    }
    return true
  }

  // 2. 未持有 Token 时清理动态路由并跳转登录
  if (!authStore.isLoggedIn) {
    clearDynamicRoutes(router)
    return {
      path: '/login',
      query: to.fullPath && to.fullPath !== '/dashboard' ? { redirect: to.fullPath } : undefined
    }
  }

  // 3. 首次进入或刷新页面时拉取用户档案并挂载动态菜单路由
  if (!authStore.profileLoaded) {
    try {
      await authStore.fetchCurrentUser()
    } catch {
      clearDynamicRoutes(router)
      authStore.clearSession()
      return { path: '/login' }
    }
  }

  if (!authStore.dynamicRoutesReady) {
    registerDynamicRoutes(router, authStore.menus)
    authStore.setDynamicRoutesReady(true)
    // 刚挂载完动态路由，若原目标被兜底命中或尚未解析，保留完整 path/query/hash 重新解析真实动态路由
    if (to.name === 'NotFoundFallback' || to.matched.length === 0) {
      const resolved = router.resolve(to.fullPath)
      if (resolved.name && resolved.name !== 'NotFoundFallback') {
        return { path: to.path, query: to.query, hash: to.hash, replace: true }
      }
      ElMessage.warning('目标页面不存在或您暂无访问权限，已返回工作台')
      return { path: '/dashboard', replace: true }
    }
  }

  // 动态路由已就绪但仍命中通配兜底路由（未知或已被删除的菜单路径），提示并回退到工作台
  if (to.name === 'NotFoundFallback') {
    ElMessage.warning('目标页面不存在或您暂无访问权限，已返回工作台')
    return { path: '/dashboard', replace: true }
  }

  // 4. 强制修改密码硬拦截
  if (authStore.passwordChangeRequired && to.path !== '/profile') {
    ElMessage.warning('当前账号需先完成密码修改后方可继续使用系统')
    return { path: '/profile', query: { forcePwd: '1' } }
  }

  // 5. 页面级权限校验
  const requiredPerm = to.meta?.perm as string | undefined
  if (requiredPerm && !authStore.hasPerm(requiredPerm)) {
    ElMessage.warning('抱歉，您暂无访问该功能页面的权限')
    return { path: '/dashboard' }
  }

  return true
})

const CHUNK_RELOAD_KEY = 'tpcm_chunk_reload_path'

router.afterEach(() => {
  // 路由成功切换后清理 chunk 刷新标记，确保同一标签页后续再次发版时仍能自动恢复
  removeStorageItem(CHUNK_RELOAD_KEY, true)
})

router.onError((error, to) => {
  const msg = String(error?.message || '')
  const isChunkLoadError =
    msg.includes('Failed to fetch dynamically imported module') ||
    msg.includes('Importing a module script failed') ||
    msg.includes('Unable to preload CSS')

  if (isChunkLoadError && to?.fullPath) {
    const lastReloadedPath = getStorageText(CHUNK_RELOAD_KEY, true)
    if (lastReloadedPath !== to.fullPath) {
      setStorageText(CHUNK_RELOAD_KEY, to.fullPath, true)
      window.location.assign(to.fullPath)
    }
  }
})

export default router
