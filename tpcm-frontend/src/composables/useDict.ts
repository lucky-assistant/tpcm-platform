import { ref, toValue, watch, type MaybeRefOrGetter, type Ref } from 'vue'
import { getDictDataByCodeApi } from '@/api/dict'
import type { DictItemVO } from '@/types/api'

/**
 * 数据字典按需加载与本地内存缓存组合式函数
 * 说明：
 * 1. 同一页面或跨页面读取相同 dictCode 时优先复用内存缓存，避免重复发请求；
 * 2. 当管理员在字典管理页增删改或点击“刷新缓存”时，调用 clearLocalDictCache() 即可立即更新；
 * 3. 支持响应式 dictCode（MaybeRefOrGetter）与并发强刷防竞态。
 */

const localDictCache = new Map<string, DictItemVO[]>()
const inflightRequests = new Map<string, Promise<DictItemVO[]>>()
const codeVersionMap = new Map<string, number>()

/** 清空前端字典内存缓存（同步递增版本号并清理在途请求引用，防止旧请求写回脏数据） */
export function clearLocalDictCache(dictCode?: string): void {
  if (dictCode) {
    localDictCache.delete(dictCode)
    inflightRequests.delete(dictCode)
    codeVersionMap.set(dictCode, (codeVersionMap.get(dictCode) || 0) + 1)
  } else {
    for (const key of new Set([...localDictCache.keys(), ...inflightRequests.keys()])) {
      codeVersionMap.set(key, (codeVersionMap.get(key) || 0) + 1)
    }
    localDictCache.clear()
    inflightRequests.clear()
  }
}

/**
 * 响应式读取单个数据字典项列表
 * @param codeSource 字典类型编码或响应式 Getter，如 'sys_common_status' 或 () => props.code
 */
export function useDict(codeSource: MaybeRefOrGetter<string>) {
  const initialCode = toValue(codeSource) || ''
  const items: Ref<DictItemVO[]> = ref(localDictCache.get(initialCode) || [])
  const loading = ref(false)
  let localReqSeq = 0

  async function load(forceRefresh = false): Promise<void> {
    const dictCode = (toValue(codeSource) || '').trim()
    const seq = ++localReqSeq
    if (!dictCode) {
      items.value = []
      loading.value = false
      return
    }
    if (!forceRefresh && localDictCache.has(dictCode)) {
      items.value = localDictCache.get(dictCode) || []
      loading.value = false
      return
    }

    loading.value = true
    let req: Promise<DictItemVO[]> | undefined
    let reqVersion = codeVersionMap.get(dictCode) || 0
    try {
      req = inflightRequests.get(dictCode)
      if (!req || forceRefresh) {
        reqVersion = (codeVersionMap.get(dictCode) || 0) + 1
        codeVersionMap.set(dictCode, reqVersion)
        req = getDictDataByCodeApi(dictCode)
        inflightRequests.set(dictCode, req)
      }
      const list = (await req) || []
      // 仅当当前响应版本不低于该 dictCode 最新发起版本时写入全局缓存，防止旧请求覆盖强刷新数据
      if (reqVersion >= (codeVersionMap.get(dictCode) || 0)) {
        localDictCache.set(dictCode, list)
      }
      if (seq === localReqSeq) {
        items.value = list
      }
    } catch {
      if (seq === localReqSeq) {
        items.value = []
      }
    } finally {
      if (req && inflightRequests.get(dictCode) === req) {
        inflightRequests.delete(dictCode)
      }
      if (seq === localReqSeq) {
        loading.value = false
      }
    }
  }

  /** 根据存储键值匹配展示标签 */
  function getLabel(val: string | number | undefined | null): string {
    if (val === undefined || val === null) return '-'
    const strVal = String(val)
    const found = items.value.find((item) => item.itemValue === strVal)
    return found ? found.itemLabel : strVal
  }

  /** 根据存储键值匹配 Element Plus el-tag 样式类型 */
  function getTagType(
    val: string | number | undefined | null
  ): 'primary' | 'success' | 'warning' | 'danger' | 'info' {
    const strVal = String(val ?? '')
    const found = items.value.find((item) => item.itemValue === strVal)
    const style = found?.tagStyle
    if (
      style === 'primary' ||
      style === 'success' ||
      style === 'warning' ||
      style === 'danger' ||
      style === 'info'
    ) {
      return style
    }
    return 'info'
  }

  watch(
    () => toValue(codeSource),
    () => {
      void load(false)
    },
    { immediate: true }
  )

  return {
    items,
    loading,
    reload: () => load(true),
    getLabel,
    getTagType
  }
}
