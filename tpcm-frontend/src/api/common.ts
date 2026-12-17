import type { AxiosProgressEvent } from 'axios'
import http from '@/utils/request'
import { downloadBlobFile } from '@/utils/download'
import type { StoredFileMeta } from '@/types/api'

/**
 * 公共基础设施接口模块（健康存活探针、一次性幂等令牌与安全文件上传下载）
 * 对应后端：CommonInfraController
 */

/** 后端健康探针 */
export function pingHealthApi(): Promise<{ status: string; engine: string; ts: number | string }> {
  return http.get('/health/ping')
}

/**
 * 申请一次性表单幂等令牌（有效期 15 分钟，消费即焚）
 * 可配合 request.ts 的 withIdempotentToken(token) 传入需要强幂等保护的 POST/PUT 请求头
 */
export function issueIdempotentTokenApi(): Promise<string> {
  return http.get<string>('/common/idempotent-token')
}

/**
 * 通用安全文件上传（后端自动校验扩展名白名单与文件头魔数，并计算 SM3 摘要）
 */
export function uploadFileApi(
  file: File,
  onProgress?: (percent: number, event: AxiosProgressEvent) => void
): Promise<StoredFileMeta> {
  const formData = new FormData()
  formData.append('file', file)
  return http.upload<StoredFileMeta>('/common/file/upload', formData, onProgress)
}

/**
 * 通用安全文件流式下载（自动携带 Token 并解析 RFC 5987 中文文件名）
 */
export function downloadStoredFileApi(relativePath: string, displayName?: string): Promise<void> {
  const fallback = displayName || relativePath.split('/').pop() || 'download_file'
  return downloadBlobFile(
    '/common/file/download',
    displayName ? { path: relativePath, name: displayName } : { path: relativePath },
    fallback
  )
}
