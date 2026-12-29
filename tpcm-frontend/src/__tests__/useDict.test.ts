import { beforeEach, describe, expect, it, vi } from 'vitest'
import { nextTick, ref } from 'vue'
import type { DictItemVO, DictRuntimeVO } from '@/types/api'

const mockGetDictRuntime = vi.fn<(code: string) => Promise<DictRuntimeVO>>()

vi.mock('@/api/dict', () => ({
  getDictRuntimeByCodeApi: (code: string) => mockGetDictRuntime(code)
}))

import { clearLocalDictCache, useDict } from '@/composables/useDict'

function makeItem(
  dictCode: string,
  itemLabel: string,
  itemValue: string,
  tagStyle: DictItemVO['tagStyle'] = 'info',
  statusFlag = 1
): DictItemVO {
  return {
    id: `${dictCode}_${itemValue}`,
    dictCode,
    itemLabel,
    itemValue,
    tagStyle,
    sortOrder: 1,
    statusFlag
  }
}

function makeRuntime(dictCode: string, typeEnabled: boolean, items: DictItemVO[]): DictRuntimeVO {
  return { dictCode, typeEnabled, items }
}

describe('composables/useDict', () => {
  beforeEach(() => {
    clearLocalDictCache()
    mockGetDictRuntime.mockReset()
  })

  it('resets loading cleanly when reactive code switches to empty or cached dict while inflight', async () => {
    let resolveSlow!: (v: DictRuntimeVO) => void
    mockGetDictRuntime.mockImplementation((code) => {
      if (code === 'cached_code') {
        return Promise.resolve(makeRuntime('cached_code', true, [makeItem('cached_code', '已缓存', '1', 'success')]))
      }
      return new Promise<DictRuntimeVO>((resolve) => {
        resolveSlow = resolve
      })
    })

    // 预热 cached_code
    const warm = useDict('cached_code')
    await vi.waitFor(() => expect(warm.items.value).toHaveLength(1))

    // 发起慢请求，随后在请求完成前切换回已缓存的 cached_code：loading 必须立即复位为 false
    const dynamicCode = ref('slow_code')
    const state = useDict(() => dynamicCode.value)
    expect(state.loading.value).toBe(true)

    dynamicCode.value = 'cached_code'
    await nextTick()
    expect(state.loading.value).toBe(false)
    expect(state.getLabel('1')).toBe('已缓存')

    // 旧请求返回后不应覆盖当前已切换的字典项
    resolveSlow(makeRuntime('slow_code', true, [makeItem('slow_code', '慢响应', '9', 'info')]))
    await Promise.resolve()
    expect(state.getLabel('1')).toBe('已缓存')
    expect(state.loading.value).toBe(false)
  })

  it('prevents stale inflight responses from repopulating cache after clearLocalDictCache', async () => {
    let resolveOld!: (v: DictRuntimeVO) => void
    let call = 0
    mockGetDictRuntime.mockImplementation(() => {
      call += 1
      if (call === 1) {
        return new Promise<DictRuntimeVO>((resolve) => {
          resolveOld = resolve
        })
      }
      return Promise.resolve(makeRuntime('sys_status', true, [makeItem('sys_status', '新值', '1', 'primary')]))
    })

    const d = useDict('sys_status')
    clearLocalDictCache('sys_status')
    resolveOld(makeRuntime('sys_status', true, [makeItem('sys_status', '旧值', '1', 'info')]))
    await Promise.resolve()

    await d.reload()
    expect(d.getLabel('1')).toBe('新值')
  })

  it('filters disabled items and disabled types from selectable items while preserving full translation', async () => {
    mockGetDictRuntime.mockImplementation(async (code) => {
      if (code === 'biz_zone') {
        return makeRuntime('biz_zone', true, [
          makeItem('biz_zone', '核心区', 'CORE', 'success', 1),
          makeItem('biz_zone', '老机房', 'OLD', 'warning', 0)
        ])
      }
      return makeRuntime('biz_retired', false, [
        makeItem('biz_retired', '旧选项', 'LEGACY', 'info', 1)
      ])
    })

    const activeDict = useDict('biz_zone')
    await vi.waitFor(() => expect(activeDict.allItems.value).toHaveLength(2))
    expect(activeDict.typeEnabled.value).toBe(true)
    expect(activeDict.items.value).toHaveLength(1)
    expect(activeDict.items.value[0].itemValue).toBe('CORE')
    expect(activeDict.getLabel('OLD')).toBe('老机房')
    expect(activeDict.getTagType('OLD')).toBe('warning')

    const disabledTypeDict = useDict('biz_retired')
    await vi.waitFor(() => expect(disabledTypeDict.allItems.value).toHaveLength(1))
    expect(disabledTypeDict.typeEnabled.value).toBe(false)
    expect(disabledTypeDict.items.value).toHaveLength(0)
    expect(disabledTypeDict.getLabel('LEGACY')).toBe('旧选项')
    expect(disabledTypeDict.getTagType('LEGACY')).toBe('info')
  })
})
