import { beforeEach, describe, expect, it, vi } from 'vitest'
import {
  getStorageJson,
  getStorageText,
  removeStorageItem,
  setStorageJson,
  setStorageText
} from '@/utils/storage'

describe('utils/storage', () => {
  beforeEach(() => {
    localStorage.clear()
    sessionStorage.clear()
  })

  it('reads and writes text and JSON with optional TTL', () => {
    setStorageText('k_token', 'abc123')
    expect(getStorageText('k_token')).toBe('abc123')
    setStorageText('k_token', '')
    expect(getStorageText('k_token')).toBe('')

    setStorageJson('k_obj', { role: 'admin' })
    expect(getStorageJson('k_obj', { role: '' })).toEqual({ role: 'admin' })

    // 兼容历史裸 JSON 写入，且不会把业务对象中的 { value, label } 误当信封拆包
    localStorage.setItem('k_legacy', JSON.stringify({ theme: 'dark' }))
    expect(getStorageJson('k_legacy', { theme: 'light' })).toEqual({ theme: 'dark' })
    localStorage.setItem('k_plain_value_obj', JSON.stringify({ value: 42, label: 'ok' }))
    expect(getStorageJson('k_plain_value_obj', { value: 0, label: '' })).toEqual({ value: 42, label: 'ok' })

    // 损坏 JSON 读取失败时自动清理并返回 fallback
    localStorage.setItem('k_corrupted', '{broken json')
    expect(getStorageJson('k_corrupted', { ok: false })).toEqual({ ok: false })
    expect(localStorage.getItem('k_corrupted')).toBeNull()

    // 过期自动清理回退
    vi.useFakeTimers()
    setStorageJson('k_ttl', { v: 1 }, 500)
    expect(getStorageJson('k_ttl', { v: 0 })).toEqual({ v: 1 })
    vi.advanceTimersByTime(600)
    expect(getStorageJson('k_ttl', { v: 0 })).toEqual({ v: 0 })
    expect(localStorage.getItem('k_ttl')).toBeNull()
    vi.useRealTimers()

    setStorageText('k_sess', 's1', true)
    expect(getStorageText('k_sess', true)).toBe('s1')
    removeStorageItem('k_sess', true)
    expect(getStorageText('k_sess', true)).toBe('')
  })
})
