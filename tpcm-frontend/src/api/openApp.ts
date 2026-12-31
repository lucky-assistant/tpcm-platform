import http from '@/utils/request'
import type { OpenApiScopeVO, OpenAppCredentialResultVO, OpenAppSaveDTO, OpenAppVO } from '@/types/api'

/**
 * 第三方应用接入凭证（OpenAPI）接口模块
 * 对应后端路径前缀：/tpcm/system/open-apps
 */

/** 查询后端自动扫描出的全部开放接口（@OpenApiAuth）权限目录 */
export function getOpenApiScopesApi(): Promise<OpenApiScopeVO[]> {
  return http.get<OpenApiScopeVO[]>('/system/open-apps/scopes')
}

/** 查询第三方接入凭证列表（密钥已自动脱敏，支持关键字与状态筛选） */
export function getOpenAppListApi(params?: {
  keyword?: string
  statusFlag?: number
}): Promise<OpenAppVO[]> {
  return http.get<OpenAppVO[]>('/system/open-apps/list', params)
}

/**
 * 创建新的第三方应用凭证
 * 说明：仅 appName 必填；创建成功后一次性返回明文 plainAppSecret 供复制
 */
export function createOpenAppApi(data: OpenAppSaveDTO): Promise<OpenAppCredentialResultVO> {
  return http.post<OpenAppCredentialResultVO>('/system/open-apps', data)
}

/** 更新第三方应用的 IP 白名单、权限范围、QPS 限流或启停状态 */
export function updateOpenAppApi(data: OpenAppSaveDTO): Promise<void> {
  return http.put<void>('/system/open-apps', data)
}

/**
 * 轮换重置指定第三方应用的密钥（旧 AppSecret 立即作废，一次性返回新明文密钥）
 */
export function rotateOpenAppSecretApi(id: string): Promise<OpenAppCredentialResultVO> {
  return http.post<OpenAppCredentialResultVO>(`/system/open-apps/${id}/rotate-secret`)
}

/** 删除第三方应用凭证 */
export function deleteOpenAppApi(id: string): Promise<void> {
  return http.delete<void>(`/system/open-apps/${id}`)
}
