import http from '@/utils/request'
import { downloadBlobFile } from '@/utils/download'
import type {
  LoginAuditQueryDTO,
  LoginAuditVO,
  OperAuditQueryDTO,
  OperAuditVO,
  PageResult
} from '@/types/api'

/**
 * 操作审计日志与登录安全审计接口模块
 * 对应后端路径前缀：/tpcm/audit
 */

/** 分页查询系统操作审计日志 */
export function getOperAuditPageApi(params: OperAuditQueryDTO): Promise<PageResult<OperAuditVO>> {
  return http.get<PageResult<OperAuditVO>>('/audit/oper/page', params)
}

/** 预检当前筛选条件下的操作审计导出条数（上限 20,000） */
export async function checkOperAuditExportApi(
  params?: OperAuditQueryDTO
): Promise<{ totalCount: number; maxExportRows: number; allowed: boolean }> {
  const query: Record<string, unknown> = {}
  if (params?.moduleTitle) query.moduleTitle = params.moduleTitle
  if (params?.operUserName) query.operUserName = params.operUserName
  if (params?.resultStatus !== undefined) query.resultStatus = params.resultStatus
  if (params?.startTime) query.startTime = params.startTime
  if (params?.endTime) query.endTime = params.endTime
  // 后端 Jackson 全局将 Long 序列化为字符串，这里统一归一化为 JS number，避免字符串比较误判上限
  const res = await http.get<{
    totalCount: number | string
    maxExportRows: number | string
    allowed: boolean
  }>('/audit/oper/export/check', query)
  return {
    totalCount: Number(res?.totalCount ?? 0),
    maxExportRows: Number(res?.maxExportRows ?? 0),
    allowed: Boolean(res?.allowed)
  }
}

/** 流式导出操作审计日志 Excel 报表 */
export function exportOperAuditExcelApi(params?: OperAuditQueryDTO): Promise<void> {
  const query: Record<string, unknown> = {}
  if (params?.moduleTitle) query.moduleTitle = params.moduleTitle
  if (params?.operUserName) query.operUserName = params.operUserName
  if (params?.resultStatus !== undefined) query.resultStatus = params.resultStatus
  if (params?.startTime) query.startTime = params.startTime
  if (params?.endTime) query.endTime = params.endTime
  return downloadBlobFile('/audit/oper/export', query, '系统操作审计日志.xlsx')
}

/** 分页查询登录与会话安全审计日志 */
export function getLoginAuditPageApi(
  params: LoginAuditQueryDTO
): Promise<PageResult<LoginAuditVO>> {
  return http.get<PageResult<LoginAuditVO>>('/audit/login/page', params)
}
