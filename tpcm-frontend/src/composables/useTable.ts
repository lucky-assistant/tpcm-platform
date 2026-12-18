import { reactive, ref, type Ref } from 'vue'
import type { PageResult } from '@/types/common'

export interface BasePageQuery {
  pageNum?: number
  pageSize?: number
}

export interface UseTableReturn<T, Q extends BasePageQuery> {
  loading: Ref<boolean>
  tableData: Ref<T[]>
  total: Ref<number>
  queryParams: Q
  loadData: () => Promise<void>
  handleSearch: () => Promise<void>
  handleReset: () => Promise<void>
  handleAfterDelete: (deletedCount?: number) => Promise<void>
}

/**
 * 轻量分页表格状态与查询逻辑封装
 * 抽离 loading / 分页 / 搜索 / 重置 / 末页删除自动回退 / 并发防竞态逻辑，视图层保持原生 Element Plus 写法。
 */
export function useTable<T, Q extends BasePageQuery>(
  fetcher: (params: Q) => Promise<PageResult<T>>,
  defaultQueryFactory: () => Q
): UseTableReturn<T, Q> {
  const loading = ref(false)
  const tableData = ref<T[]>([]) as Ref<T[]>
  const total = ref(0)
  const queryParams = reactive(defaultQueryFactory() as Record<string, unknown>) as Q

  let requestSeq = 0

  async function loadData(): Promise<void> {
    const currentSeq = ++requestSeq
    loading.value = true
    try {
      const res = await fetcher(queryParams)
      // 忽略已过期的并发响应，防止慢请求覆盖新查询结果
      if (currentSeq !== requestSeq) return
      tableData.value = res?.records ?? []
      total.value = Number(res?.total ?? 0)
    } catch {
      // 业务与网络异常已由全局 request 拦截器统一提示，此处收口避免产生未捕获 Promise 拒绝
    } finally {
      if (currentSeq === requestSeq) {
        loading.value = false
      }
    }
  }

  async function handleSearch(): Promise<void> {
    queryParams.pageNum = 1
    await loadData()
  }

  async function handleReset(): Promise<void> {
    const defaults = defaultQueryFactory() as Record<string, unknown>
    const target = queryParams as Record<string, unknown>
    for (const key of Object.keys(target)) {
      if (!(key in defaults)) {
        delete target[key]
      }
    }
    Object.assign(target, defaults)
    await loadData()
  }

  async function handleAfterDelete(deletedCount = 1): Promise<void> {
    const currentPage = queryParams.pageNum ?? 1
    if (currentPage > 1 && tableData.value.length <= deletedCount) {
      queryParams.pageNum = currentPage - 1
    }
    await loadData()
  }

  return {
    loading,
    tableData,
    total,
    queryParams,
    loadData,
    handleSearch,
    handleReset,
    handleAfterDelete
  }
}
