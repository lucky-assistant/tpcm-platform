import { createApp, defineComponent, h, nextTick } from 'vue'
import { describe, expect, it, vi } from 'vitest'

vi.mock('@/api/dict', () => ({
  getDictRuntimeByCodeApi: vi.fn(async (code: string) => {
    if (code === 'sys_common_status') {
      return {
        dictCode: 'sys_common_status',
        typeEnabled: true,
        items: [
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
    }
    if (code === 'biz_zone') {
      return {
        dictCode: 'biz_zone',
        typeEnabled: true,
        items: [
          {
            id: '10',
            dictCode: 'biz_zone',
            itemLabel: '核心区',
            itemValue: 'CORE',
            tagStyle: 'success',
            sortOrder: 1,
            statusFlag: 1
          },
          {
            id: '11',
            dictCode: 'biz_zone',
            itemLabel: '老机房',
            itemValue: 'OLD',
            tagStyle: 'warning',
            sortOrder: 2,
            statusFlag: 0
          }
        ]
      }
    }
    if (code === 'biz_disabled_type') {
      return {
        dictCode: 'biz_disabled_type',
        typeEnabled: false,
        items: [
          {
            id: '20',
            dictCode: 'biz_disabled_type',
            itemLabel: '历史类别',
            itemValue: 'HIST',
            tagStyle: 'info',
            sortOrder: 1,
            statusFlag: 1
          }
        ]
      }
    }
    return { dictCode: code, typeEnabled: false, items: [] }
  })
}))

import DictSelect from '@/components/DictSelect.vue'
import DictTag from '@/components/DictTag.vue'
import { clearLocalDictCache } from '@/composables/useDict'

describe('components/DictTag & DictSelect', () => {
  it('renders dictionary label and tag type including disabled items and disabled types', async () => {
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
      render: () =>
        h('div', [
          h(DictTag, { code: 'sys_common_status', value: 1 }),
          h(DictTag, { code: 'biz_zone', value: 'OLD' }),
          h(DictTag, { code: 'biz_disabled_type', value: 'HIST' })
        ])
    })
    app.component('ElTag', ElTagStub)
    app.mount(container)

    await vi.waitFor(() => {
      expect(container.textContent).toContain('正常启用')
      expect(container.textContent).toContain('老机房')
      expect(container.textContent).toContain('历史类别')
    })

    expect(container.innerHTML).toContain('el-tag--success')
    expect(container.innerHTML).toContain('el-tag--warning')
    expect(container.innerHTML).toContain('el-tag--info')
    app.unmount()
  })

  it('DictSelect lists only enabled options and echoes disabled selected value as disabled option', async () => {
    clearLocalDictCache()
    const ElSelectStub = defineComponent({
      name: 'ElSelect',
      props: { modelValue: [String, Number], loading: Boolean },
      setup(_props, { slots }) {
        return () => h('div', { class: 'el-select-stub' }, slots.default ? slots.default() : [])
      }
    })
    const ElOptionStub = defineComponent({
      name: 'ElOption',
      props: { label: String, value: [String, Number], disabled: Boolean },
      setup(props) {
        return () =>
          h('span', {
            class: 'el-option-stub',
            'data-value': String(props.value),
            'data-disabled': String(Boolean(props.disabled))
          }, props.label)
      }
    })

    const container = document.createElement('div')
    const app = createApp({
      render: () => h(DictSelect, { code: 'biz_zone', modelValue: 'OLD' })
    })
    app.component('ElSelect', ElSelectStub)
    app.component('ElOption', ElOptionStub)
    app.mount(container)

    await Promise.resolve()
    await nextTick()
    await vi.waitFor(() => {
      expect(container.querySelectorAll('.el-option-stub')).toHaveLength(2)
    })

    const options = Array.from(container.querySelectorAll('.el-option-stub'))
    expect(options[0].textContent).toBe('核心区')
    expect(options[0].getAttribute('data-disabled')).toBe('false')
    expect(options[1].textContent).toBe('老机房（已停用）')
    expect(options[1].getAttribute('data-disabled')).toBe('true')
    app.unmount()
  })
})
