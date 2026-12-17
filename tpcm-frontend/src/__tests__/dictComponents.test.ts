import { defineComponent, h, nextTick } from 'vue'
import { createApp } from 'vue'
import { describe, expect, it, vi } from 'vitest'

vi.mock('@/api/dict', () => ({
  getDictDataByCodeApi: vi.fn(async (code: string) => {
    if (code === 'sys_common_status') {
      return [
        {
          id: '1',
          dictCode: 'sys_common_status',
          itemLabel: '正常启用',
          itemValue: '1',
          tagStyle: 'success',
          sortOrder: 1,
          statusFlag: 1
        },
        {
          id: '2',
          dictCode: 'sys_common_status',
          itemLabel: '已停用',
          itemValue: '0',
          tagStyle: 'danger',
          sortOrder: 2,
          statusFlag: 1
        }
      ]
    }
    return []
  })
}))

import DictTag from '@/components/DictTag.vue'
import { clearLocalDictCache } from '@/composables/useDict'

describe('components/DictTag', () => {
  it('renders dictionary label and tag type using useDict cache', async () => {
    clearLocalDictCache()
    const ElTagStub = defineComponent({
      name: 'ElTag',
      props: { type: String, size: String, effect: String },
      setup(props, { slots }) {
        return () =>
          h('span', { class: `el-tag--${props.type || 'info'}` }, slots.default ? slots.default() : [])
      }
    })

    const container = document.createElement('div')
    const app = createApp({
      render: () => h(DictTag, { code: 'sys_common_status', value: 1 })
    })
    app.component('ElTag', ElTagStub)
    app.mount(container)

    await Promise.resolve()
    await nextTick()
    await nextTick()

    expect(container.textContent?.trim()).toBe('正常启用')
    expect(container.innerHTML).toContain('el-tag--success')
    app.unmount()
  })
})
