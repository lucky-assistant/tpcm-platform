import { beforeEach, describe, expect, it, vi } from 'vitest'
import { createPinia, setActivePinia } from 'pinia'

interface MockFetchEventSourceOptions {
  signal?: AbortSignal
  onopen?: (response: Response) => Promise<void>
  onclose?: () => void
  onerror?: (err: unknown) => number | null | undefined | void
}

const capturedCalls: MockFetchEventSourceOptions[] = []

vi.mock('@microsoft/fetch-event-source', () => ({
  fetchEventSource: vi.fn((_url: string, opts: MockFetchEventSourceOptions) => {
    capturedCalls.push(opts)
    return new Promise<void>(() => {
      // 由测试显式触发回调模拟连接生命周期
    })
  })
}))

import { useAuthStore } from '@/stores/auth'
import { useSse } from '@/composables/useSse'

describe('composables/useSse', () => {
  beforeEach(() => {
    setActivePinia(createPinia())
    localStorage.clear()
    capturedCalls.length = 0
    const { stopSse } = useSse()
    stopSse()
  })

  it('ignores stale connection callbacks after reconnecting and stops retry when token rotates', async () => {
    const authStore = useAuthStore()
    authStore.token = 'token-v1'

    const { sseConnected, startSse, stopSse } = useSse()
    startSse(() => {})
    expect(capturedCalls.length).toBe(1)
    const firstConn = capturedCalls[0]

    // 第 1 条连接建立成功
    await firstConn.onopen?.(
      new Response('', { status: 200, headers: { 'content-type': 'text/event-stream' } })
    )
    expect(sseConnected.value).toBe(true)

    // 主动断开旧连接并切换新 Token 启动第 2 条连接
    stopSse()
    authStore.token = 'token-v2'
    startSse(() => {})
    expect(capturedCalls.length).toBe(2)
    const secondConn = capturedCalls[1]

    await secondConn.onopen?.(
      new Response('', { status: 200, headers: { 'content-type': 'text/event-stream' } })
    )
    expect(sseConnected.value).toBe(true)

    // 旧连接延迟触发 onclose，绝不能把当前活跃的第 2 条连接状态误置为 false
    firstConn.onclose?.()
    expect(sseConnected.value).toBe(true)

    // 若当前活跃连接存续期间 Token 被外部轮换，onerror 应主动抛错终止旧 Token 无限重试
    authStore.token = 'token-v3'
    expect(() => secondConn.onerror?.(new Error('network drop'))).toThrow('network drop')
    expect(sseConnected.value).toBe(false)
  })
})
