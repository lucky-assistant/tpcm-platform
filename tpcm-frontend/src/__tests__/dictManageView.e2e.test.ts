import { createApp, nextTick } from 'vue'
import ElementPlus from 'element-plus'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import type { DictItemVO, DictTypeVO } from '@/types/api'

const typeRows: DictTypeVO[] = [
  {
    id: '70001',
    dictCode: 'sys_common_status',
    dictName: '通用启停状态',
    statusFlag: 1,
    builtinFlag: 1,
    remarkText: '系统内置状态'
  },
  {
    id: '70200',
    dictCode: 'biz_zone',
    dictName: '业务区域',
    statusFlag: 0,
    builtinFlag: 0,
    remarkText: '已停用自定义字典'
  }
]

const itemRowsMap: Record<string, DictItemVO[]> = {
  sys_common_status: [
    {
      id: '71001',
      dictCode: 'sys_common_status',
      itemLabel: '正常启用',
      itemValue: '1',
      tagStyle: 'success',
      sortOrder: 1,
      statusFlag: 1,
      builtinFlag: 1
    },
    {
      id: '71002',
      dictCode: 'sys_common_status',
      itemLabel: '已停用',
      itemValue: '0',
      tagStyle: 'danger',
      sortOrder: 2,
      statusFlag: 1,
      builtinFlag: 1
    }
  ],
  biz_zone: [
    {
      id: '72001',
      dictCode: 'biz_zone',
      itemLabel: '核心区',
      itemValue: 'CORE',
      tagStyle: 'success',
      sortOrder: 1,
      statusFlag: 1,
      builtinFlag: 0
    },
    {
      id: '72002',
      dictCode: 'biz_zone',
      itemLabel: '老机房',
      itemValue: 'OLD',
      tagStyle: 'warning',
      sortOrder: 2,
      statusFlag: 0,
      builtinFlag: 0
    }
  ]
}

vi.mock('@/api/dict', () => ({
  getDictTypesApi: vi.fn(async () => [...typeRows]),
  getDictItemsManageApi: vi.fn(async (dictCode: string) => [...(itemRowsMap[dictCode] || [])]),
  getDictRuntimeByCodeApi: vi.fn(async (dictCode: string) => {
    const type = typeRows.find((t) => t.dictCode === dictCode)
    return {
      dictCode,
      typeEnabled: type ? type.statusFlag === 1 : false,
      items: [...(itemRowsMap[dictCode] || [])]
    }
  }),
  createDictTypeApi: vi.fn(async () => undefined),
  updateDictTypeApi: vi.fn(async () => undefined),
  deleteDictTypeApi: vi.fn(async () => undefined),
  createDictItemApi: vi.fn(async () => undefined),
  updateDictItemApi: vi.fn(async () => undefined),
  deleteDictItemApi: vi.fn(async () => undefined),
  refreshDictCacheApi: vi.fn(async () => undefined)
}))

import DictManageView from '@/views/system/dict/DictManageView.vue'
import { clearLocalDictCache } from '@/composables/useDict'

describe('views/system/dict/DictManageView E2E', () => {
  let host: HTMLDivElement

  beforeEach(() => {
    clearLocalDictCache()
    host = document.createElement('div')
    document.body.appendChild(host)
  })

  afterEach(() => {
    document.body.innerHTML = ''
  })

  it('guards builtin dict, keeps left table status independent, warns on disabled custom dict, and locks itemValue in edit dialog', async () => {
    const app = createApp(DictManageView)
    app.use(ElementPlus)
    app.directive('perm', () => undefined)
    app.mount(host)

    // 等待初始加载完成（默认选中第一项 sys_common_status）
    await vi.waitFor(() => {
      expect(host.textContent).toContain('通用启停状态')
      expect(host.textContent).toContain('业务区域')
      expect(host.textContent).toContain('系统内置字典：键值与系统逻辑绑定')
    })

    // 1. 左侧已移除多余的 全部/业务字典/系统内置 分段筛选
    expect(host.textContent).not.toContain('业务字典')
    expect(host.querySelectorAll('.el-radio-button')).toHaveLength(0)

    // 2. 选中内置字典时隐藏「新增字典项」按钮
    const findBtn = (text: string) =>
      Array.from(host.querySelectorAll('button')).find((b) => b.textContent?.trim() === text)
    expect(findBtn('新增字典项')).toBeUndefined()

    // 3. 点击左侧表格中的「业务区域」行切换选中已停用自定义字典 biz_zone
    const tables = host.querySelectorAll('.el-table')
    const typeTable = tables[0]
    const bizZoneRow = Array.from(typeTable.querySelectorAll('.el-table__row')).find((row) =>
      row.textContent?.includes('业务区域')
    ) as HTMLElement
    expect(bizZoneRow).toBeDefined()
    bizZoneRow.click()

    await vi.waitFor(() => {
      expect(host.textContent).toContain('当前字典类型已停用')
      expect(findBtn('新增字典项')).toBeDefined()
      // 左侧字典类型目录表状态列必须独立，绝不能出现「随类型暂停」
      expect(typeTable.textContent).not.toContain('随类型暂停')
      expect(typeTable.textContent).toContain('正常启用')
      expect(typeTable.textContent).toContain('已停用')
      // 右侧明细表状态列仅对父停用下的启用子项展示「随类型暂停」
      const itemTable = host.querySelectorAll('.el-table')[1]
      expect(itemTable.textContent).toContain('随类型暂停')
    })

    // 4. 点击右侧第一条子项（CORE）的「编辑」按钮，验证弹窗内键值锁定、单选紧凑单行类及停用提示
    const itemTable = host.querySelectorAll('.el-table')[1]
    const editBtn = Array.from(itemTable.querySelectorAll('button')).find(
      (b) => b.textContent?.trim() === '编辑'
    ) as HTMLElement
    expect(editBtn).toBeDefined()
    editBtn.click()
    await nextTick()

    await vi.waitFor(() => {
      const dialog = document.body.querySelector('.el-dialog')
      expect(dialog).not.toBeNull()
      expect(dialog?.textContent).toContain('编辑字典数据项')
      expect(dialog?.textContent).toContain('所属字典类型当前已停用')
      expect(dialog?.textContent).toContain('存储键值创建后不可修改')
      expect(dialog?.querySelector('.tpcm-radio-inline')).not.toBeNull()

      const disabledInputs = Array.from(dialog?.querySelectorAll('input:disabled') || []) as HTMLInputElement[]
      expect(disabledInputs.some((i) => i.value === 'CORE')).toBe(true)
    })

    app.unmount()
  })
})
