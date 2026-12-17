import http from '@/utils/request'
import { downloadBlobFile } from '@/utils/download'
import type { PageResult, UserQueryDTO, UserResetPwdDTO, UserSaveDTO, UserVO } from '@/types/api'

/**
 * 用户管理接口模块
 * 对应后端路径前缀：/tpcm/system/users
 */

/** 分页查询用户列表 */
export function getUserPageApi(params: UserQueryDTO): Promise<PageResult<UserVO>> {
  return http.get<PageResult<UserVO>>('/system/users/page', params)
}

/** 新增用户并绑定角色 */
export function createUserApi(data: UserSaveDTO): Promise<void> {
  return http.post<void>('/system/users', data)
}

/** 编辑用户信息、状态与角色 */
export function updateUserApi(data: UserSaveDTO): Promise<void> {
  return http.put<void>('/system/users', data)
}

/** 逻辑删除指定用户 */
export function deleteUserApi(id: string): Promise<void> {
  return http.delete<void>(`/system/users/${id}`)
}

/** 管理员重置指定用户的登录密码（重置后该用户下次登录将强制要求修改密码） */
export function resetUserPasswordApi(data: UserResetPwdDTO): Promise<void> {
  return http.post<void>('/system/users/reset-password', data)
}

/** 手动解除因连续输错密码导致的账号锁定状态 */
export function unlockUserApi(id: string): Promise<void> {
  return http.post<void>(`/system/users/${id}/unlock`)
}

/** 强制踢出在线用户会话（后端同步通过 SSE 推送 FORCE_LOGOUT 通知） */
export function kickUserApi(id: string): Promise<void> {
  return http.post<void>(`/system/users/${id}/kick`)
}

/** 流式导出用户列表 Excel 报表 */
export function exportUsersExcelApi(params?: UserQueryDTO): Promise<void> {
  const query: Record<string, unknown> = {}
  if (params?.keyword) query.keyword = params.keyword
  if (params?.statusFlag !== undefined) query.statusFlag = params.statusFlag
  if (params?.deptId) query.deptId = params.deptId
  return downloadBlobFile('/system/users/export', query, '系统用户列表.xlsx')
}
