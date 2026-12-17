import { describe, expect, it } from 'vitest'
import {
  formatDate,
  formatDateTime,
  formatFileSize,
  formatRelativeTime,
  formatThousands,
  formatTime,
  maskEmail,
  maskIdCard,
  maskMiddle,
  maskPhone
} from '@/utils/format'

describe('utils/format', () => {
  it('formats date, time, datetime and relative time', () => {
    const sample = new Date(2026, 11, 9, 18, 5, 9)
    expect(formatDateTime(sample)).toBe('2026-12-09 18:05:09')
    expect(formatDate(sample)).toBe('2026-12-09')
    expect(formatTime(sample)).toBe('18:05:09')
    expect(formatDateTime(null)).toBe('')
    expect(formatDateTime(String(sample.getTime()))).toBe('2026-12-09 18:05:09')
    // 兼容后端默认返回的空格分隔时间字符串（Safari/WebKit 下需规范化为 T 分隔）
    expect(formatDateTime('2026-12-09 18:05:09')).toBe('2026-12-09 18:05:09')
    expect(formatDate('2026-12-09 18:05:09')).toBe('2026-12-09')
    // 纯日期串按本地零点解析，避免西半球时区偏移，非法日历日期返回空串
    expect(formatDateTime('2026-12-09')).toBe('2026-12-09 00:00:00')
    expect(formatDateTime('2026-02-31')).toBe('')

    const now = sample.getTime()
    expect(formatRelativeTime(now - 30_000, now)).toBe('刚刚')
    expect(formatRelativeTime(now - 5 * 60_000, now)).toBe('5 分钟前')
    expect(formatRelativeTime(now - 2 * 3600_000, now)).toBe('2 小时前')
    expect(formatRelativeTime(now - 3 * 86400_000, now)).toBe('3 天前')
    expect(formatRelativeTime(now - 10 * 86400_000, now)).toBe('2026-11-29')
  })

  it('formats file sizes and thousands', () => {
    expect(formatFileSize(0)).toBe('0 B')
    expect(formatFileSize(512)).toBe('512 B')
    expect(formatFileSize(1536)).toBe('1.50 KB')
    expect(formatFileSize(2 * 1024 * 1024)).toBe('2.00 MB')
    expect(formatThousands(1234567.894, 2)).toBe('1,234,567.89')
    expect(formatThousands('invalid')).toBe('-')
    expect(formatThousands(null)).toBe('-')
    expect(formatThousands('')).toBe('-')
  })

  it('masks sensitive strings consistently with backend DesensitizeUtils', () => {
    expect(maskPhone('13812345678')).toBe('138****5678')
    expect(maskIdCard('11010519900307123X')).toBe('1101**********123X')
    expect(maskEmail('admin@tpcm.local')).toBe('a****@tpcm.local')
    expect(maskMiddle('abcdef', 2, 2)).toBe('ab**ef')
  })
})
