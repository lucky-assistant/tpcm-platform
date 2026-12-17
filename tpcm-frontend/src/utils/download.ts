import axios from 'axios'
import { ElMessage } from 'element-plus'
import type { ApiResult } from '@/types/api'
import { API_BASE_URL, getStoredToken, handleBusinessError } from './request'

/**
 * 二进制流式文件下载工具（专用于 Excel 报表导出等场景）
 * 亮点设计：
 * 当后端因无权限(403)、Token失效(401)或业务校验失败返回 application/json 时，
 * 自动读取 Blob 内的 JSON 错误信息并友好提示，绝不下载损坏的假 .xlsx 文件！
 */
export async function downloadBlobFile(
  url: string,
  params: Record<string, unknown> | undefined,
  fallbackFileName: string
): Promise<void> {
  const token = getStoredToken()
  try {
    const response = await axios.get<Blob>(url, {
      baseURL: API_BASE_URL,
      params,
      responseType: 'blob',
      timeout: 60000,
      headers: token ? { Authorization: `Bearer ${token}` } : {}
    })

    const blob = response.data
    // 若响应内容实际为 JSON 错误报文，解析并提示错误原因
    if (blob.type && blob.type.toLowerCase().includes('application/json')) {
      const jsonText = await blob.text()
      const errObj = JSON.parse(jsonText) as Partial<ApiResult<unknown>>
      handleBusinessError(errObj.code || 500, errObj.message || '文件导出失败')
      return
    }

    // 解析响应头 Content-Disposition 中的文件名（支持 RFC 5987 UTF-8 编码格式）
    const disposition = (response.headers['content-disposition'] as string) || ''
    const fileName = extractFileName(disposition) || fallbackFileName

    const blobUrl = window.URL.createObjectURL(blob)
    const link = document.createElement('a')
    link.href = blobUrl
    link.download = fileName
    document.body.appendChild(link)
    link.click()
    document.body.removeChild(link)
    // 延迟释放 ObjectURL，避免 Safari / Firefox 异步触发下载时被立即回收
    window.setTimeout(() => window.URL.revokeObjectURL(blobUrl), 1000)
    ElMessage.success('导出文件下载已开始')
  } catch (error: unknown) {
    // 处理 HTTP 4xx/5xx 状态下返回 Blob JSON 或网关非 JSON 错误响应
    if (axios.isAxiosError(error)) {
      if (error.response?.data instanceof Blob) {
        try {
          const text = await error.response.data.text()
          const parsed = JSON.parse(text) as Partial<ApiResult<unknown>>
          if (parsed && typeof parsed.code === 'number') {
            handleBusinessError(parsed.code, parsed.message)
            return
          }
        } catch {
          // 非 JSON Blob 继续按 HTTP 状态码兜底提示
        }
      }
      const status = error.response?.status
      if (status === 401) {
        handleBusinessError(401, '登录状态已失效，请重新登录')
        return
      }
      if (status === 403) {
        ElMessage.error('抱歉，您没有执行该导出操作的权限')
        return
      }
      if (error.code === 'ECONNABORTED') {
        ElMessage.error('文件导出超时，请缩小筛选范围后重试')
        return
      }
    }
    ElMessage.error('导出文件失败，请稍后重试')
  }
}

/**
 * 从 Content-Disposition 响应头提取服务端指定的文件名
 */
export function extractFileName(disposition: string): string {
  if (!disposition) return ''
  // 优先匹配 filename*=UTF-8''xxx
  const utf8Match = disposition.match(/filename\*=UTF-8''([^;]+)/i)
  if (utf8Match && utf8Match[1]) {
    try {
      return decodeURIComponent(utf8Match[1].trim())
    } catch {
      return utf8Match[1].trim()
    }
  }
  // 其次匹配常规 filename="xxx"
  const plainMatch = disposition.match(/filename="?([^";]+)"?/i)
  if (plainMatch && plainMatch[1]) {
    try {
      return decodeURIComponent(plainMatch[1].trim())
    } catch {
      return plainMatch[1].trim()
    }
  }
  return ''
}
