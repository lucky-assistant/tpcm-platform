import { ref } from 'vue'
import { fetchEventSource } from '@microsoft/fetch-event-source'
import { ElMessageBox } from 'element-plus'
import { useAuthStore } from '@/stores/auth'
import { useNotifyStore } from '@/stores/notify'
import type { CornerNotifyLevel } from '@/types/api'
import { API_BASE_URL } from '@/utils/request'

/**
 * 服务端 SSE 实时消息订阅通道（基于 @microsoft/fetch-event-source）
 * 安全规范：
 * 1. 严格通过请求头 Authorization: Bearer <token> 传递认证凭证，绝不在 URL 查询参数中暴露 Token；
 * 2. 支持处理两类服务端实时事件：
 *    - FORCE_LOGOUT：会话超时、管理员踢下线或账号停用，立即阻断重连、清理登录态并弹窗提示原因后退回登录页；
 *    - CORNER_NOTIFY：将服务端推送的通知推入 notifyStore，在屏幕右下角排队弹出。
 */

class FatalSseAuthError extends Error {
  constructor(message: string) {
    super(message)
    this.name = 'FatalSseAuthError'
  }
}

interface RawSsePayload {
  eventType?: string
  level?: CornerNotifyLevel
  title?: string
  content?: string
  sticky?: boolean
  actionRoute?: string
  actionText?: string
}

let abortController: AbortController | null = null
let isForceLogoutAlertOpen = false
const sseConnected = ref<boolean>(false)

export function useSse() {
  const authStore = useAuthStore()
  const notifyStore = useNotifyStore()

  /**
   * 建立 SSE 实时长连接（幂等防重复连接）
   * @param onRedirectLogin 强制下线后跳转登录页的回调
   */
  function startSse(onRedirectLogin: () => void): void {
    const token = authStore.token
    if (!token) {
      return
    }
    // 已存在活动连接时直接复用
    if (abortController && !abortController.signal.aborted) {
      return
    }

    abortController = new AbortController()
    const currentSignal = abortController.signal
    const initialToken = token
    const isCurrentConnection = () => abortController?.signal === currentSignal
    let retryAttempt = 0

    void fetchEventSource(`${API_BASE_URL}/sse/connect`, {
      method: 'GET',
      headers: {
        Authorization: `Bearer ${initialToken}`,
        Accept: 'text/event-stream'
      },
      signal: currentSignal,
      openWhenHidden: true,
      async onopen(response) {
        if (!isCurrentConnection()) {
          return
        }
        const contentType = response.headers.get('content-type') || ''
        if (response.ok && contentType.includes('text/event-stream')) {
          retryAttempt = 0
          sseConnected.value = true
          return
        }
        sseConnected.value = false
        if (response.status === 401 || response.status === 403) {
          throw new FatalSseAuthError('SSE 认证失效，停止自动重连')
        }
        if (contentType.includes('application/json')) {
          try {
            const payload = (await response.json()) as { code?: number }
            if (payload.code === 401 || payload.code === 403) {
              throw new FatalSseAuthError('SSE 业务鉴权失效，停止自动重连')
            }
          } catch (e) {
            if (e instanceof FatalSseAuthError) {
              throw e
            }
          }
        }
        throw new Error(`SSE 握手异常: HTTP ${response.status}`)
      },
      onmessage(event) {
        if (!isCurrentConnection() || currentSignal.aborted || !event.data) {
          return
        }
        let parsed: RawSsePayload
        try {
          parsed = JSON.parse(event.data) as RawSsePayload
        } catch {
          // 心跳纯文本忽略解析异常
          return
        }

        const eventName = event.event || parsed.eventType || ''

        // 1. 服务端主动下发强制退登通知
        if (eventName === 'FORCE_LOGOUT') {
          stopSse()
          authStore.clearSession()
          notifyStore.clearAll()

          if (!isForceLogoutAlertOpen) {
            isForceLogoutAlertOpen = true
            ElMessageBox.alert(
              parsed.content || '您的登录会话已过期或已被管理员强制下线，请重新登录。',
              parsed.title || '会话下线通知',
              {
                type: 'warning',
                confirmButtonText: '返回登录页',
                closeOnClickModal: false,
                showClose: false
              }
            ).finally(() => {
              isForceLogoutAlertOpen = false
              onRedirectLogin()
            })
          }
          return
        }

        // 2. 右下角实时通知推送
        if (eventName === 'CORNER_NOTIFY') {
          notifyStore.pushNotify({
            level: parsed.level || 'info',
            title: parsed.title || '系统实时通知',
            content: parsed.content || '',
            sticky: Boolean(parsed.sticky),
            actionRoute: parsed.actionRoute,
            actionText: parsed.actionText
          })
        }
      },
      onclose() {
        if (isCurrentConnection()) {
          sseConnected.value = false
        }
        // 服务端主动断开非人为中止的流且 Token 未变更时，抛给 onerror 执行退避重连，防止立即高频死循环
        if (!currentSignal.aborted && isCurrentConnection() && authStore.token === initialToken) {
          throw new Error('SSE 连接已关闭，准备按退避策略重连')
        }
      },
      onerror(err) {
        if (isCurrentConnection()) {
          sseConnected.value = false
        }
        // 鉴权失败、已登出、Token 已轮换或连接已切换时终止当前旧流重连，避免用旧凭证反复重试
        if (
          err instanceof FatalSseAuthError ||
          !authStore.token ||
          authStore.token !== initialToken ||
          currentSignal.aborted ||
          !isCurrentConnection()
        ) {
          throw err
        }
        // 指数退避重连（6s -> 12s -> 24s -> 封顶 30s），避免服务端短时重启时多标签页同时风暴重连
        const delayMs = Math.min(30000, 6000 * Math.pow(2, Math.min(retryAttempt, 3)))
        retryAttempt += 1
        return delayMs
      }
    }).catch(() => {
      if (isCurrentConnection()) {
        sseConnected.value = false
        abortController = null
      }
    })
  }

  /**
   * 主动断开并清理当前 SSE 连接
   */
  function stopSse(): void {
    sseConnected.value = false
    if (abortController) {
      abortController.abort()
      abortController = null
    }
  }

  return {
    sseConnected,
    startSse,
    stopSse
  }
}
