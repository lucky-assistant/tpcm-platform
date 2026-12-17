import http from '@/utils/request'
import type { MenuSaveDTO, MenuTreeVO } from '@/types/api'

/**
 * 动态菜单与三级按钮权限资源接口模块
 * 对应后端路径前缀：/tpcm/system/menus
 */

export function getMenuTreeApi(keyword?: string): Promise<MenuTreeVO[]> {
  return http.get<MenuTreeVO[]>('/system/menus/tree', keyword ? { keyword } : undefined)
}

export function createMenuApi(data: MenuSaveDTO): Promise<void> {
  return http.post<void>('/system/menus', data)
}

export function updateMenuApi(data: MenuSaveDTO): Promise<void> {
  return http.put<void>('/system/menus', data)
}

export function deleteMenuApi(id: string): Promise<void> {
  return http.delete<void>(`/system/menus/${id}`)
}
