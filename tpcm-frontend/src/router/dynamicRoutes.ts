import type { Router, RouteRecordRaw } from 'vue-router'
import type { MenuTreeVO } from '@/types/api'

/**
 * 基于 Vite import.meta.glob 自动收集全部页面视图组件，实现零白屏动态路由装配：
 * 1. 自动导出 AVAILABLE_VIEW_PATHS 供【菜单与权限管理】弹窗下拉选择，避免手敲路径拼错；
 * 2. 若后台新配的菜单组件文件尚未开发完成，自动降级渲染 MissingComponentView 提示页，绝不白屏。
 */
const viewModules = import.meta.glob('../views/**/*.vue')

const normalizedComponentMap = new Map<string, () => Promise<unknown>>()
const availablePaths: string[] = []

for (const [rawKey, loader] of Object.entries(viewModules)) {
  const cleanKey = rawKey.replace(/^\.\.\/views\//, '').replace(/\.vue$/, '')
  normalizedComponentMap.set(cleanKey, loader)
  if (
    !cleanKey.startsWith('login/') &&
    !cleanKey.startsWith('common/') &&
    cleanKey !== 'dashboard/DashboardView' &&
    cleanKey !== 'profile/ProfileView'
  ) {
    availablePaths.push(cleanKey)
  }
}

availablePaths.sort()

/** 供后台菜单管理页面下拉选择的现有业务视图组件路径列表 */
export const AVAILABLE_VIEW_PATHS: readonly string[] = availablePaths

const registeredRouteNames = new Set<string>()

function isExternalLink(path?: string): boolean {
  return Boolean(path && /^https?:\/\//i.test(path.trim()))
}

function resolveViewComponent(componentPath?: string): () => Promise<unknown> {
  if (!componentPath || !componentPath.trim()) {
    return () => import('@/views/common/MissingComponentView.vue')
  }
  const normalized = componentPath
    .trim()
    .replace(/^\/+/, '')
    .replace(/^views\//, '')
    .replace(/\.vue$/, '')
  return (
    normalizedComponentMap.get(normalized) ||
    (() => import('@/views/common/MissingComponentView.vue'))
  )
}

/**
 * 将后端下发的菜单树扁平化为子路由并动态挂载至 RootLayout 下
 */
export function registerDynamicRoutes(router: Router, menus: MenuTreeVO[]): void {
  clearDynamicRoutes(router)

  const walk = (nodes: MenuTreeVO[]) => {
    for (const node of nodes) {
      if (node.menuType === 2 && node.routePath && !isExternalLink(node.routePath)) {
        const cleanPath = node.routePath.trim().replace(/^\/+|\/+$/g, '')
        if (cleanPath && cleanPath !== 'dashboard' && cleanPath !== 'profile') {
          const routeName = `DynMenu_${node.id}`
          const record: RouteRecordRaw = {
            path: cleanPath,
            name: routeName,
            component: resolveViewComponent(node.componentPath),
            meta: {
              title: node.menuName,
              perm: node.permCode || undefined,
              expectedComponent: node.componentPath || ''
            }
          }
          router.addRoute('RootLayout', record)
          registeredRouteNames.add(routeName)
        }
      }
      if (node.children && node.children.length > 0) {
        walk(node.children)
      }
    }
  }

  walk(menus || [])
}

/**
 * 退出登录或切换账号时移除所有已注册的动态菜单路由，防止跨账号路由残留
 */
export function clearDynamicRoutes(router: Router): void {
  for (const name of registeredRouteNames) {
    if (router.hasRoute(name)) {
      router.removeRoute(name)
    }
  }
  registeredRouteNames.clear()
}
