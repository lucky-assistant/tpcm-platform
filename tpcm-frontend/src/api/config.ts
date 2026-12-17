import http from '@/utils/request'
import type { ConfigParamSaveDTO, ConfigParamVO, SecurityPolicyDTO } from '@/types/api'

/**
 * 安全策略配置与通用系统参数接口模块
 * 对应后端路径前缀：/tpcm/system/configs
 */

/** 获取当前口令周期、错误锁定、单 Token 有效期等语义化安全策略配置 */
export function getSecurityPolicyApi(): Promise<SecurityPolicyDTO> {
  return http.get<SecurityPolicyDTO>('/system/configs/security-policy')
}

/** 保存修改后的语义化安全策略配置（立即对后续登录与会话生效） */
export function updateSecurityPolicyApi(data: SecurityPolicyDTO): Promise<void> {
  return http.put<void>('/system/configs/security-policy', data)
}

/** 查询全部系统参数列表（含内置参数与自定义扩展参数） */
export function getConfigParamListApi(): Promise<ConfigParamVO[]> {
  return http.get<ConfigParamVO[]>('/system/configs/list')
}

/** 新增或更新自定义扩展系统参数（有 id 走 PUT 修改，无 id 走 POST 新增） */
export function saveConfigParamApi(data: ConfigParamSaveDTO): Promise<void> {
  return data.id ? http.put<void>('/system/configs', data) : http.post<void>('/system/configs', data)
}

/** 删除自定义扩展参数（系统内置参数后端禁止删除） */
export function deleteConfigParamApi(id: string): Promise<void> {
  return http.delete<void>(`/system/configs/${id}`)
}
