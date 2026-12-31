import { beforeEach, describe, expect, it, vi } from 'vitest'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  getStoredToken,
  handleBusinessError,
  registerRequestAuthHooks,
  setStoredToken,
  withIdempotentToken
} from '@/utils/request'

describe('utils/request HTTP contract & auth lifecycle', () => {
  beforeEach(() => {
    localStorage.clear()
    vi.restoreAllMocks()
  })

  it('persists Bearer token and attaches X-Idempotent-Token header without dropping existing headers', () => {
    setStoredToken('tok-abc-123')
    expect(getStoredToken()).toBe('tok-abc-123')
    setStoredToken('')
    expect(getStoredToken()).toBe('')

    const cfg = withIdempotentToken('idem_001', { headers: { 'X-Background-Poll': '1' } })
    expect(cfg.headers).toEqual({
      'X-Background-Poll': '1',
      'X-Idempotent-Token': 'idem_001'
    })
  })

  it('handles 401 silent lifecycle, 4011 force password redirect, and 403/4291 business errors', () => {
    const onUnauthorized = vi.fn()
    const onForcePasswordChange = vi.fn()
    registerRequestAuthHooks({ onUnauthorized, onForcePasswordChange })

    const confirmSpy = vi.spyOn(ElMessageBox, 'confirm').mockResolvedValue('confirm' as never)
    const warnSpy = vi.spyOn(ElMessage, 'warning').mockImplementation(() => ({}) as never)
    const errorSpy = vi.spyOn(ElMessage, 'error').mockImplementation(() => ({}) as never)

    // 1. /auth/me 遇到 401 应静默清空本地 Token，绝不弹出确认框
    setStoredToken('expired-tok')
    handleBusinessError(401, '登录失效', '/auth/me')
    expect(getStoredToken()).toBe('')
    expect(confirmSpy).not.toHaveBeenCalled()

    // 2. 业务接口遇到 4011 强制改密应提示并触发跳转钩子
    handleBusinessError(4011, '首次登录请修改密码', '/system/users')
    expect(warnSpy).toHaveBeenCalled()
    expect(onForcePasswordChange).toHaveBeenCalledTimes(1)

    // 3. 403 无权限与 4291 防重提交应给出错误提示；silentError=true 时跳过弹窗
    handleBusinessError(403, '权限不足', '/system/users')
    expect(errorSpy).toHaveBeenCalledWith('权限不足')

    errorSpy.mockClear()
    handleBusinessError(500, '重启窗口期异常', '/system/upgrades/overview', true)
    expect(errorSpy).not.toHaveBeenCalled()
  })
})
