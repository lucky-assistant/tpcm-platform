import http from '@/utils/request'
import type { PermTreeVO, RoleGrantPermDTO, RoleInfoVO, RoleSaveDTO } from '@/types/api'

/**
 * 角色管理与三级权限树分配接口模块
 * 对应后端路径前缀：/tpcm/system/roles
 */

/** 查询角色列表（角色管理页使用，支持关键字与状态筛选） */
export function getRoleListApi(params?: {
  keyword?: string
  statusFlag?: number
}): Promise<RoleInfoVO[]> {
  return http.get<RoleInfoVO[]>('/system/roles/list', params)
}

/** 查询全部启用状态角色（用户管理下拉选择角色使用） */
export function getEnabledRolesApi(): Promise<RoleInfoVO[]> {
  return http.get<RoleInfoVO[]>('/system/roles/enabled')
}

/** 新建自定义角色 */
export function createRoleApi(data: RoleSaveDTO): Promise<void> {
  return http.post<void>('/system/roles', data)
}

/** 更新角色基本信息与状态 */
export function updateRoleApi(data: RoleSaveDTO): Promise<void> {
  return http.put<void>('/system/roles', data)
}

/** 删除自定义角色（内置角色后端禁止删除） */
export function deleteRoleApi(id: string): Promise<void> {
  return http.delete<void>(`/system/roles/${id}`)
}

/** 获取完整的三级标准权限资源树（1-模块目录 -> 2-页面菜单 -> 3-功能按钮） */
export function getPermTreeApi(): Promise<PermTreeVO[]> {
  return http.get<PermTreeVO[]>('/system/roles/perm-tree')
}

/** 查询指定角色当前已拥有的权限节点 ID 集合 */
export function getRolePermIdsApi(roleId: string): Promise<string[]> {
  return http.get<string[]>(`/system/roles/${roleId}/perm-ids`)
}

/** 查询指定角色自定义数据权限绑定的部门 ID 集合 */
export function getRoleDeptIdsApi(roleId: string): Promise<string[]> {
  return http.get<string[]>(`/system/roles/${roleId}/dept-ids`)
}

/** 一键保存角色的勾选权限节点集合 */
export function grantRolePermsApi(data: RoleGrantPermDTO): Promise<void> {
  return http.put<void>('/system/roles/grant-perms', data)
}
