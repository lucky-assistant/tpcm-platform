import http from '@/utils/request'
import type { DeptSaveDTO, DeptTreeVO } from '@/types/api'

/**
 * 组织部门树维护接口模块
 * 对应后端路径前缀：/tpcm/system/depts
 */

export function getDeptTreeApi(params?: {
  keyword?: string
  statusFlag?: number
}): Promise<DeptTreeVO[]> {
  return http.get<DeptTreeVO[]>('/system/depts/tree', params)
}

export function createDeptApi(data: DeptSaveDTO): Promise<void> {
  return http.post<void>('/system/depts', data)
}

export function updateDeptApi(data: DeptSaveDTO): Promise<void> {
  return http.put<void>('/system/depts', data)
}

export function deleteDeptApi(id: string): Promise<void> {
  return http.delete<void>(`/system/depts/${id}`)
}
