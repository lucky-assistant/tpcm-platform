import http from '@/utils/request'
import type { CornerNotifyLevel } from '@/types/api'

/**
 * 服务端 SSE 实时推送测试接口
 * 对应后端路径前缀：/tpcm/sse
 */

export interface SseTestNotifyDTO {
  level: CornerNotifyLevel
  title: string
  content: string
  broadcast: boolean
  sticky: boolean
}

export interface SseTestNotifyResult {
  mode: 'self' | 'broadcast'
  sentCount: number | string
  activeConnections: number | string
}

/** 发送实时通知测试消息，用于验证 SSE 通道连通性 */
export function triggerSseTestNotifyApi(data: SseTestNotifyDTO): Promise<SseTestNotifyResult> {
  return http.post<SseTestNotifyResult>('/sse/test-notify', data)
}
