import { createApp, nextTick, ref } from 'vue'
import ElementPlus from 'element-plus'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

const { mockGet } = vi.hoisted(() => ({
  mockGet: vi.fn()
}))

vi.mock('@/utils/request', () => ({
  default: {
    get: mockGet,
    post: vi.fn(),
    put: vi.fn(),
    delete: vi.fn()
  },
  API_BASE_URL: '/tpcm',
  getStoredToken: () => 'test-token'
}))

vi.mock('@/utils/download', () => ({
  downloadBlobFile: vi.fn()
}))

import { checkOperAuditExportApi } from '@/api/audit'
import OpenApiScopePickerDialog from '@/views/system/openapp/components/OpenApiScopePickerDialog.vue'
import type { OpenApiScopeVO } from '@/types/api'

async function flushUi(rounds = 3): Promise<void> {
  for (let i = 0; i < rounds; i += 1) {
    await nextTick()
    await new Promise((resolve) => setTimeout(resolve, 0))
  }
}

describe('audit export count normalization (Long-as-String safety)', () => {
  beforeEach(() => {
    mockGet.mockReset()
  })

  it('normalizes stringified Long fields returned by Jackson for system oper audit export check', async () => {
    mockGet.mockResolvedValueOnce({
      totalCount: '23',
      maxExportRows: '20000',
      allowed: true
    })

    const res = await checkOperAuditExportApi({ moduleTitle: '字典' })
    expect(typeof res.totalCount).toBe('number')
    expect(typeof res.maxExportRows).toBe('number')
    expect(res.totalCount).toBe(23)
    expect(res.maxExportRows).toBe(20000)
    expect(res.allowed).toBe(true)
    expect(res.totalCount > res.maxExportRows).toBe(false)
    expect(res.maxExportRows.toLocaleString()).toBe('20,000')
  })
})

describe('views/system/openapp/components/OpenApiScopePickerDialog', () => {
  let host: HTMLDivElement

  const sampleScopes: OpenApiScopeVO[] = [
    {
      permCode: 'open:audit:pull',
      httpMethod: 'GET',
      path: '/tpcm/open/gateway/audits-cursor',
      desc: '按时间与游标增量拉取系统操作审计日志'
    },
    {
      permCode: 'open:audit:export',
      httpMethod: 'POST',
      path: '/tpcm/open/gateway/audits-export',
      desc: '导出历史审计快照'
    },
    {
      permCode: 'open:dict:read',
      httpMethod: 'GET',
      path: '/tpcm/open/gateway/dicts/{dictCode}',
      desc: '按字典编码查询启用态字典项列表'
    },
    {
      permCode: 'open:notify:push',
      httpMethod: 'POST',
      path: '/tpcm/open/gateway/push-notify',
      desc: '向在线管理端推送右下角 SSE 实时消息通知'
    }
  ]

  beforeEach(() => {
    host = document.createElement('div')
    document.body.appendChild(host)
  })

  afterEach(() => {
    document.body.innerHTML = ''
  })

  function mountPicker(initialSelected: string[]) {
    const visible = ref(true)
    const modelValue = ref<string[]>([...initialSelected])
    const emitted: string[][] = []

    const app = createApp({
      setup() {
        return {
          visible,
          modelValue,
          availableScopes: sampleScopes,
          onUpdateVisible(v: boolean) {
            visible.value = v
          },
          onUpdateModelValue(val: string[]) {
            emitted.push(val)
            modelValue.value = val
          }
        }
      },
      template: `
        <OpenApiScopePickerDialog
          :visible="visible"
          :model-value="modelValue"
          :available-scopes="availableScopes"
          @update:visible="onUpdateVisible"
          @update:model-value="onUpdateModelValue"
        />
      `
    })
    app.use(ElementPlus)
    app.component('OpenApiScopePickerDialog', OpenApiScopePickerDialog)
    app.mount(host)

    return { app, visible, modelValue, emitted }
  }

  it('renders grouped scopes with descriptions and preserves unregistered custom scopes', async () => {
    const { app } = mountPicker(['legacy:custom:scope'])
    await flushUi()

    const text = document.body.textContent || ''
    expect(text).toContain('审计日志 (open:audit)')
    expect(text).toContain('数据字典 (open:dict)')
    expect(text).toContain('消息通知 (open:notify)')
    expect(text).toContain('自定义 / 历史权限码')
    expect(text).toContain('legacy:custom:scope')
    expect(text).toContain('按时间与游标增量拉取系统操作审计日志')
    expect(text).toContain('向在线管理端推送右下角 SSE 实时消息通知')

    app.unmount()
  })

  it('filters by keyword across permCode/path/desc and supports selected-only view', async () => {
    const { app } = mountPicker(['open:dict:read'])
    await flushUi()

    const searchInput = document.body.querySelector(
      '.scope-search input'
    ) as HTMLInputElement
    expect(searchInput).toBeTruthy()
    searchInput.value = 'sse'
    searchInput.dispatchEvent(new Event('input'))
    await flushUi()

    let items = Array.from(document.body.querySelectorAll('.scope-item'))
    expect(items).toHaveLength(1)
    expect(items[0].textContent).toContain('open:notify:push')

    // 清除关键字并切换到“仅看已选”
    searchInput.value = ''
    searchInput.dispatchEvent(new Event('input'))
    await flushUi()

    const selectedRadio = Array.from(document.body.querySelectorAll('.scope-view-toggle .el-radio-button')).find((el) =>
      el.textContent?.includes('仅看已选')
    ) as HTMLElement
    expect(selectedRadio).toBeTruthy()
    selectedRadio.click()
    await flushUi()

    items = Array.from(document.body.querySelectorAll('.scope-item'))
    expect(items).toHaveLength(1)
    expect(items[0].textContent).toContain('open:dict:read')

    app.unmount()
  })

  it('toggles group selection, supports adding a custom scope, discards on cancel, and emits on confirm', async () => {
    const { app, modelValue, emitted, visible } = mountPicker(['open:dict:read'])
    await flushUi()

    // 点击“审计日志 (open:audit)”分组头部的全选复选框
    const auditGroupHeader = Array.from(document.body.querySelectorAll('.scope-group-header')).find((el) =>
      el.textContent?.includes('审计日志 (open:audit)')
    ) as HTMLElement
    expect(auditGroupHeader).toBeTruthy()
    const auditCheckbox = auditGroupHeader.querySelector('input[type="checkbox"]') as HTMLInputElement
    auditCheckbox.click()
    await flushUi()

    // 添加自定义权限码
    const customInput = document.body.querySelector('.scope-custom-bar input') as HTMLInputElement
    customInput.value = 'open:custom:sync'
    customInput.dispatchEvent(new Event('input'))
    await flushUi()
    const addBtn = Array.from(document.body.querySelectorAll('.scope-custom-bar button')).find((el) =>
      el.textContent?.includes('添加自定义权限码')
    ) as HTMLButtonElement
    addBtn.click()
    await flushUi()

    // 先点击取消：不得修改 modelValue 或触发 emit
    const cancelBtn = Array.from(document.body.querySelectorAll('.scope-footer-actions button')).find((el) =>
      el.textContent?.includes('取消')
    ) as HTMLButtonElement
    cancelBtn.click()
    await flushUi()

    expect(modelValue.value).toEqual(['open:dict:read'])
    expect(emitted).toHaveLength(0)

    // 重新打开弹窗：draft 应恢复为初始值，再次勾选“审计日志”并添加自定义权限码后点击确定
    visible.value = true
    await flushUi()

    const reopenedAuditHeader = Array.from(document.body.querySelectorAll('.scope-group-header')).find((el) =>
      el.textContent?.includes('审计日志 (open:audit)')
    ) as HTMLElement
    const reopenedAuditCheckbox = reopenedAuditHeader.querySelector('input[type="checkbox"]') as HTMLInputElement
    reopenedAuditCheckbox.click()
    await flushUi()

    const reopenedCustomInput = document.body.querySelector('.scope-custom-bar input') as HTMLInputElement
    reopenedCustomInput.value = 'open:custom:sync'
    reopenedCustomInput.dispatchEvent(new Event('input'))
    await flushUi()
    const reopenedAddBtn = Array.from(document.body.querySelectorAll('.scope-custom-bar button')).find((el) =>
      el.textContent?.includes('添加自定义权限码')
    ) as HTMLButtonElement
    reopenedAddBtn.click()
    await flushUi()

    const confirmBtn = Array.from(document.body.querySelectorAll('.scope-footer-actions button')).find((el) =>
      el.textContent?.includes('确定')
    ) as HTMLButtonElement
    confirmBtn.click()
    await flushUi()

    expect(emitted).toHaveLength(1)
    expect(new Set(emitted[0])).toEqual(
      new Set(['open:dict:read', 'open:audit:pull', 'open:audit:export', 'open:custom:sync'])
    )

    app.unmount()
  })
})
