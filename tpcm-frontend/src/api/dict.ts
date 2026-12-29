import http from '@/utils/request'
import type {
  DictItemSaveDTO,
  DictItemVO,
  DictRuntimeVO,
  DictTypeSaveDTO,
  DictTypeVO
} from '@/types/api'

/**
 * 数据字典类型与字典项接口模块
 * 对应后端路径前缀：/tpcm/system/dicts
 */

/** 查询全部字典类型列表（支持按编码或名称模糊检索） */
export function getDictTypesApi(keyword?: string): Promise<DictTypeVO[]> {
  return http.get<DictTypeVO[]>('/system/dicts/types', keyword ? { keyword } : undefined)
}

/** 新增字典类型 */
export function createDictTypeApi(data: DictTypeSaveDTO): Promise<void> {
  return http.post<void>('/system/dicts/types', data)
}

/** 修改字典类型 */
export function updateDictTypeApi(data: DictTypeSaveDTO): Promise<void> {
  return http.put<void>('/system/dicts/types', data)
}

/** 删除字典类型 */
export function deleteDictTypeApi(id: string): Promise<void> {
  return http.delete<void>(`/system/dicts/types/${id}`)
}

/** 管理端查询指定字典编码下的全部字典项（含停用项） */
export function getDictItemsManageApi(dictCode: string): Promise<DictItemVO[]> {
  return http.get<DictItemVO[]>('/system/dicts/items', { dictCode })
}

/** 业务页面根据字典编码读取已启用字典项列表（带后端缓存加速） */
export function getDictDataByCodeApi(dictCode: string): Promise<DictItemVO[]> {
  return http.get<DictItemVO[]>(`/system/dicts/data/${encodeURIComponent(dictCode)}`)
}

/** 业务页面根据字典编码读取运行时快照（含类型启用状态与全量字典项，支撑选值与历史回显分离） */
export function getDictRuntimeByCodeApi(dictCode: string): Promise<DictRuntimeVO> {
  return http.get<DictRuntimeVO>(`/system/dicts/runtime/${encodeURIComponent(dictCode)}`)
}

/** 新增字典数据项 */
export function createDictItemApi(data: DictItemSaveDTO): Promise<void> {
  return http.post<void>('/system/dicts/items', data)
}

/** 修改字典数据项 */
export function updateDictItemApi(data: DictItemSaveDTO): Promise<void> {
  return http.put<void>('/system/dicts/items', data)
}

/** 删除字典数据项 */
export function deleteDictItemApi(id: string): Promise<void> {
  return http.delete<void>(`/system/dicts/items/${id}`)
}

/** 手动刷新服务端数据字典缓存 */
export function refreshDictCacheApi(): Promise<void> {
  return http.post<void>('/system/dicts/refresh-cache')
}
