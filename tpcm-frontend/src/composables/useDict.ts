import { computed, ref, toValue, watch, type MaybeRefOrGetter, type Ref } from 'vue'
import { getDictRuntimeByCodeApi } from '@/api/dict'
import type { DictItemVO, DictRuntimeVO } from '@/types/api'

/**
 * 数据字典按需加载与本地内存缓存组合式函数
 * 说明：
 * 1. 同一页面或跨页面读取相同 dictCode 时优先复用内存缓存，单次请求同时支撑选值与历史回显；
 * 2. items 仅返回启用态选项（父类型启用且子项启用，供下拉选值）；allItems 保留全量项（供标签展示翻译历史值）；
 * 3. 当管理员在字典管理页增删改或点击“刷新缓存”时，调用 clearLocalDictCache() 即可立即更新；
 * 4. 支持响应式 dictCode（MaybeRefOrGetter）与并发强刷防竞态。
 */

const localDictCache = new Map<string, DictRuntimeVO>()
const inflightRequests = new Map<string, Promise<DictRuntimeVO>>()
const codeVersionMap = new Map<string, number>()

function emptySnapshot(dictCode: string): DictRuntimeVO {
  return { dictCode, typeEnabled: false, items: [] }
}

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
 * 响应式读取单个数据字典运行时快照
 * @param codeSource 字典类型编码或响应式 Getter，如 'sys_common_status' 或 () => props.code
 */
export function useDict(codeSource: MaybeRefOrGetter<string>) {
  const initialCode = (toValue(codeSource) || '').trim()
  const initialCached = initialCode ? localDictCache.get(initialCode) : undefined
  const typeEnabled = ref(initialCached?.typeEnabled ?? false)
  const allItems: Ref<DictItemVO[]> = ref(initialCached?.items ?? [])
  const loading = ref(false)
  let localReqSeq = 0

  /** 仅包含当前可新选的启用项（父类型停用时为空） */
  const items = computed<DictItemVO[]>(() =>
    typeEnabled.value ? allItems.value.filter((item) => item.statusFlag === 1) : []
  )

  async function load(forceRefresh = false): Promise<void> {
    const dictCode = (toValue(codeSource) || '').trim()
    const seq = ++localReqSeq
    if (!dictCode) {
      typeEnabled.value = false
      allItems.value = []
      loading.value = false
      return
    }
    if (!forceRefresh && localDictCache.has(dictCode)) {
      const cached = localDictCache.get(dictCode) || emptySnapshot(dictCode)
      typeEnabled.value = cached.typeEnabled
      allItems.value = cached.items
      loading.value = false
      return
    }

    loading.value = true
    let req: Promise<DictRuntimeVO> | undefined
    let reqVersion = codeVersionMap.get(dictCode) || 0
    try {
      req = inflightRequests.get(dictCode)
      if (!req || forceRefresh) {
        reqVersion = (codeVersionMap.get(dictCode) || 0) + 1
        codeVersionMap.set(dictCode, reqVersion)
        req = getDictRuntimeByCodeApi(dictCode)
        inflightRequests.set(dictCode, req)
      }
      const raw = await req
      const snapshot: DictRuntimeVO = {
        dictCode: raw?.dictCode || dictCode,
        typeEnabled: Boolean(raw?.typeEnabled),
        items: Array.isArray(raw?.items) ? raw.items : []
      }
      // 仅当当前响应版本不低于该 dictCode 最新发起版本时写入全局缓存，防止旧请求覆盖强刷新数据
      if (reqVersion >= (codeVersionMap.get(dictCode) || 0)) {
        localDictCache.set(dictCode, snapshot)
      }
      if (seq === localReqSeq) {
        typeEnabled.value = snapshot.typeEnabled
        allItems.value = snapshot.items
      }
    } catch {
      if (seq === localReqSeq) {
        typeEnabled.value = false
        allItems.value = []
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

  /** 根据存储键值匹配展示标签（在全量项中查找，确保历史停用值仍能正确翻译） */
  function getLabel(val: string | number | undefined | null): string {
    if (val === undefined || val === null) return '-'
    const strVal = String(val)
    const found = allItems.value.find((item) => item.itemValue === strVal)
    return found ? found.itemLabel : strVal
  }

  /** 根据存储键值匹配 Element Plus el-tag 样式类型（在全量项中查找） */
  function getTagType(
    val: string | number | undefined | null
  ): 'primary' | 'success' | 'warning' | 'danger' | 'info' {
    const strVal = String(val ?? '')
    const found = allItems.value.find((item) => item.itemValue === strVal)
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
    allItems,
    typeEnabled,
    loading,
    reload: () => load(true),
    getLabel,
    getTagType
  }
}
