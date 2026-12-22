import http from '@/utils/request'
import type { MenuSaveDTO, MenuTreeVO } from '@/types/api'

/**
 * 动态菜单与三级按钮权限资源受控运维接口模块
 * 对应后端路径前缀：/tpcm/system/menus（仅支持查询与展示属性/启停编辑）
 */

export function getMenuTreeApi(keyword?: string): Promise<MenuTreeVO[]> {
  return http.get<MenuTreeVO[]>('/system/menus/tree', keyword ? { keyword } : undefined)
}

export function updateMenuApi(data: MenuSaveDTO): Promise<void> {
  return http.put<void>('/system/menus', data)
}
