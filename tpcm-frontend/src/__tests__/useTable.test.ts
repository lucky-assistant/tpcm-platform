import { describe, expect, it, vi } from 'vitest'
import { useTable } from '@/composables/useTable'

describe('useTable composable', () => {
  it('loads paginated data, resets query, and steps back page after deleting last item', async () => {
    const fetcher = vi.fn(async (params: { pageNum: number; pageSize: number; keyword: string }) => ({
      records: [{ id: '1', name: params.keyword || 'default' }],
      total: 25,
      pageNum: params.pageNum,
      pageSize: params.pageSize
    }))

    const { loading, tableData, total, queryParams, loadData, handleSearch, handleReset, handleAfterDelete } =
      useTable(fetcher, () => ({
        pageNum: 1,
        pageSize: 10,
        keyword: ''
      }))

    await loadData()
    expect(loading.value).toBe(false)
    expect(total.value).toBe(25)
    expect(tableData.value).toHaveLength(1)

    queryParams.keyword = 'alice'
    queryParams.pageNum = 3
    await handleSearch()
    expect(queryParams.pageNum).toBe(1)

    queryParams.pageNum = 2
    await handleAfterDelete(1)
    expect(queryParams.pageNum).toBe(1)

    await handleReset()
    expect(queryParams.keyword).toBe('')
    expect(queryParams.pageNum).toBe(1)
  })
})
