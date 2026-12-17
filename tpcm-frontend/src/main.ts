import { createApp, watch } from 'vue'
import { createPinia } from 'pinia'
import ElementPlus from 'element-plus'

// 引入 Element Plus 基础样式、官方暗黑变量与本项目设计令牌
import 'element-plus/dist/index.css'
import 'element-plus/theme-chalk/dark/css-vars.css'
import '@/styles/variables.css'
import '@/styles/index.css'

import App from './App.vue'
import router from './router'
import { clearDynamicRoutes } from './router/dynamicRoutes'
import { initThemeBeforeMount } from './stores/theme'
import { useAuthStore } from './stores/auth'
import { useNotifyStore } from './stores/notify'
import { useSse } from './composables/useSse'
import { setupPermissionDirective } from './directives/permission'
import { registerRequestAuthHooks } from './utils/request'

/**
 * 前端应用启动主入口
 * 关键启动顺序：
 * 1. 在挂载 DOM 前优先执行 initThemeBeforeMount()，同步恢复主色、皮肤与圆角，消除首屏闪烁；
 * 2. 注册 Pinia、Element Plus、v-perm 按钮权限指令与 Vue Router；
 * 3. 绑定 Axios 全局 401（会话过期）与 4011（密码超期强制改密）单页路由跳转回调。
 */

// 第一步：首屏前同步写入主题 CSS 变量
initThemeBeforeMount()

const app = createApp(App)
const pinia = createPinia()

app.use(pinia)
app.use(ElementPlus)
setupPermissionDirective(app)
app.use(router)

// 第二步：注册 HTTP 拦截器的认证异常无刷跳转回调
const authStore = useAuthStore(pinia)
const notifyStore = useNotifyStore(pinia)
const { stopSse } = useSse()

registerRequestAuthHooks({
  onUnauthorized: () => {
    stopSse()
    clearDynamicRoutes(router)
    authStore.clearSession()
    notifyStore.clearAll()
    if (router.currentRoute.value.path !== '/login') {
      void router.replace({
        path: '/login',
        query: { redirect: router.currentRoute.value.fullPath }
      })
    }
  },
  onForcePasswordChange: () => {
    if (authStore.userInfo) {
      authStore.userInfo.passwordChangeRequired = true
    }
    if (router.currentRoute.value.path !== '/profile') {
      void router.replace({ path: '/profile', query: { forcePwd: '1' } })
    }
  }
})

// 响应式同步浏览器标题，确保页面标题与系统平台名称实时保持一致
watch(
  [() => router.currentRoute.value.meta?.title as string | undefined, () => authStore.siteName],
  ([pageTitle, siteName]) => {
    const baseTitle = siteName || '可信管理平台'
    document.title = pageTitle ? `${pageTitle} - ${baseTitle}` : baseTitle
  },
  { immediate: true }
)

app.mount('#app')
