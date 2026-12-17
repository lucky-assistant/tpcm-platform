import { describe, expect, it } from 'vitest'
import { createApp, defineComponent, h, nextTick, ref, resolveDirective, withDirectives } from 'vue'
import { createPinia, setActivePinia } from 'pinia'
import { setupPermissionDirective } from '@/directives/permission'
import { useAuthStore } from '@/stores/auth'

describe('v-perm directive DOM safety', () => {
  it('hides unauthorized buttons in-place without breaking sibling v-if patches', async () => {
    const pinia = createPinia()
    setActivePinia(pinia)
    const authStore = useAuthStore()
    authStore.userInfo = {
      userId: '20002',
      userAccount: 'auditor',
      userName: '审计员',
      superAdmin: false,
      passwordChangeRequired: false,
      roleCodes: ['sec_auditor'],
      permCodes: ['sys:audit:view'],
      menus: [],
      siteName: '可信管理平台'
    }

    const showSibling = ref(false)
    const Host = defineComponent({
      setup() {
        return () => {
          const permDir = resolveDirective('perm')!
          return h('div', { class: 'actions' }, [
            showSibling.value ? h('span', { class: 'sibling-a' }, '解锁') : null,
            withDirectives(h('button', { class: 'perm-btn' }, '删除'), [[permDir, 'sys:user:delete']]),
            showSibling.value ? h('span', { class: 'sibling-b' }, '踢下线') : null
          ])
        }
      }
    })

    const container = document.createElement('div')
    document.body.appendChild(container)
    const app = createApp(Host)
    app.use(pinia)
    setupPermissionDirective(app)
    app.mount(container)

    const permBtn = container.querySelector('.perm-btn') as HTMLElement
    expect(permBtn).not.toBeNull()
    expect(permBtn.style.display).toBe('none')
    expect(permBtn.hidden).toBe(true)

    // 反复切换相邻 v-if 节点，绝不触发 DOMException: insertBefore
    showSibling.value = true
    await nextTick()
    expect(container.querySelector('.sibling-a')).not.toBeNull()
    expect(container.querySelector('.sibling-b')).not.toBeNull()

    showSibling.value = false
    await nextTick()
    expect(container.querySelector('.sibling-a')).toBeNull()

    // 动态授予权限后，原地恢复展示
    authStore.userInfo = {
      ...authStore.userInfo,
      permCodes: ['sys:audit:view', 'sys:user:delete']
    }
    showSibling.value = true
    await nextTick()
    expect(permBtn.style.display).toBe('')
    expect(permBtn.hidden).toBe(false)

    app.unmount()
    container.remove()
  })
})
