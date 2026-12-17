/**
 * 全站公共前后端契约与基础 UI 类型定义
 * 说明：后端开启 Jackson Long -> String 全局序列化，19 位雪花主键与统计数字在 JSON 中可能为 string。
 */

/** 后端统一响应信封结构 */
export interface ApiResult<T = unknown> {
  /** 业务状态码：200-成功，401-未认证，4011-需强制改密，403-无权限 */
  code: number
  /** 提示信息 */
  message: string
  /** 业务载荷数据 */
  data: T
  /** 全链路追踪码，用于快速定位后端日志 */
  traceId: string
  /** 服务端响应毫秒时间戳 */
  timestamp: number | string
}

/** 通用分页查询入参 */
export interface PageQuery {
  pageNum?: number
  pageSize?: number
}

/** 通用分页返回结果（黄金 7 字段，注意后端 long 在 JSON 中序列化为 string，数值运算请转为 Number） */
export interface PageResult<T> {
  records: T[]
  total: string | number
  pageNum: string | number
  pageSize: string | number
  /** 总页数（最大页码） */
  pages?: string | number
  /** 是否存在上一页 */
  hasPrevious?: boolean
  /** 是否存在下一页 */
  hasNext?: boolean
}

export type CornerNotifyLevel = 'info' | 'success' | 'warning' | 'danger'

/** SSE 推送或测试触发的右下角通知消息载荷 */
export interface CornerNotifyPayload {
  level?: CornerNotifyLevel
  title: string
  content: string
  sticky?: boolean
  actionRoute?: string
  actionText?: string
  timestamp?: number | string
}

/** 前端通知队列与历史抽屉中的完整条目 */
export interface CornerNotifyItem {
  id: string
  level: CornerNotifyLevel
  title: string
  content: string
  sticky: boolean
  actionRoute?: string
  actionText?: string
  createdAt: string
  read: boolean
}

export type SkinMode = 'light' | 'dark-sidebar' | 'dark'
export type RadiusSize = 4 | 8 | 12
export type {
  ThemeAppearanceMode,
  LightThemeId,
  DarkThemeId,
  ThemeId,
  ThemePalette
} from '@/styles/themes'

export interface ThemePreset {
  name: string
  color: string
}

/** 后端安全文件上传返回元数据（对应 FileStorageService.StoredFileMeta） */
export interface StoredFileMeta {
  relativePath: string
  originalFilename: string
  sizeBytes: string | number
  readableSize: string
  sm3Digest: string
}
