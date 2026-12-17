import type { App, Directive, DirectiveBinding } from 'vue'
import { useAuthStore } from '@/stores/auth'

/**
 * 细粒度按钮权限指令 v-perm
 * 用法示例：
 *   1. 单个权限码：<el-button v-perm="'sys:user:create'">新增用户</el-button>
 *   2. 满足其一即可：<el-button v-perm="['sys:dict:create', 'sys:dict:update']">保存</el-button>
 *
 * 说明：
 * 1. 采用原地隐藏（display: none + hidden）而非 detach/replaceChild 篡改父级子节点树，
 *    避免同容器内相邻 v-if / v-for 节点更新时触发 Vue insertBefore DOMException 崩溃；
 * 2. 前端指令仅用于隐藏无权限操作入口提升体验，真实安全拦截由后端 @PreAuthorize 兜底保障。
 */
const originalDisplayMap = new WeakMap<HTMLElement, string>()

function checkAndToggleElement(el: HTMLElement, binding: DirectiveBinding<string | string[]>): void {
  const authStore = useAuthStore()
  const requiredPerm = binding.value
  const allowed = !requiredPerm || authStore.hasPerm(requiredPerm)

  if (!allowed) {
    if (!originalDisplayMap.has(el)) {
      originalDisplayMap.set(el, el.style.display || '')
    }
    el.style.display = 'none'
    el.hidden = true
  } else {
    if (originalDisplayMap.has(el)) {
      el.style.display = originalDisplayMap.get(el) || ''
    }
    el.hidden = false
  }
}

export const permDirective: Directive<HTMLElement, string | string[]> = {
  mounted(el, binding) {
    checkAndToggleElement(el, binding)
  },
  updated(el, binding) {
    checkAndToggleElement(el, binding)
  }
}

export function setupPermissionDirective(app: App): void {
  app.directive('perm', permDirective)
}
