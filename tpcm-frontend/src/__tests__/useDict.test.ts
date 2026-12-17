import { beforeEach, describe, expect, it, vi } from 'vitest'
import { nextTick, ref } from 'vue'
import type { DictItemVO } from '@/types/api'

const mockGetDictData = vi.fn<(code: string) => Promise<DictItemVO[]>>()

vi.mock('@/api/dict', () => ({
  getDictDataByCodeApi: (code: string) => mockGetDictData(code)
}))

import { clearLocalDictCache, useDict } from '@/composables/useDict'

function makeItem(dictCode: string, itemLabel: string, itemValue: string, tagStyle: DictItemVO['tagStyle'] = 'info'): DictItemVO {
  return {
    id: `${dictCode}_${itemValue}`,
    dictCode,
    itemLabel,
    itemValue,
    tagStyle,
    sortOrder: 1,
    statusFlag: 1
  }
}

describe('composables/useDict', () => {
  beforeEach(() => {
    clearLocalDictCache()
    mockGetDictData.mockReset()
  })

  it('resets loading cleanly when reactive code switches to empty or cached dict while inflight', async () => {
    let resolveSlow!: (v: DictItemVO[]) => void
    mockGetDictData.mockImplementation((code) => {
      if (code === 'cached_code') {
        return Promise.resolve([makeItem('cached_code', '已缓存', '1', 'success')])
      }
      return new Promise<DictItemVO[]>((resolve) => {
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
    resolveSlow([makeItem('slow_code', '慢响应', '9', 'info')])
    await Promise.resolve()
    expect(state.getLabel('1')).toBe('已缓存')
    expect(state.loading.value).toBe(false)
  })

  it('prevents stale inflight responses from repopulating cache after clearLocalDictCache', async () => {
    let resolveOld!: (v: DictItemVO[]) => void
    let call = 0
    mockGetDictData.mockImplementation(() => {
      call += 1
      if (call === 1) {
        return new Promise<DictItemVO[]>((resolve) => {
          resolveOld = resolve
        })
      }
      return Promise.resolve([makeItem('sys_status', '新值', '1', 'primary')])
    })

    const d = useDict('sys_status')
    clearLocalDictCache('sys_status')
    resolveOld([makeItem('sys_status', '旧值', '1', 'info')])
    await Promise.resolve()

    await d.reload()
    expect(d.getLabel('1')).toBe('新值')
  })
})
