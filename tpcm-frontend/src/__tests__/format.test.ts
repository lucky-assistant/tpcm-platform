import { describe, expect, it } from 'vitest'
import {
  formatDate,
  formatDateTime,
  formatFileSize,
  formatRelativeTime,
  formatThousands,
  formatTime,
  formatUserAgentSummary,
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

  it('parses User-Agent strings into readable client summaries', () => {
    expect(formatUserAgentSummary(null)).toBe('-')
    expect(formatUserAgentSummary('   ')).toBe('-')
    expect(
      formatUserAgentSummary(
        'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36'
      )
    ).toBe('Chrome 131 / Windows')
    expect(
      formatUserAgentSummary(
        'Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36 Edg/131.0.0.0'
      )
    ).toBe('Edge 131 / macOS')
    expect(
      formatUserAgentSummary(
        'Mozilla/5.0 (X11; Linux x86_64; rv:128.0) Gecko/20100101 Firefox/128.0'
      )
    ).toBe('Firefox 128 / Linux')
    expect(
      formatUserAgentSummary(
        'Mozilla/5.0 (iPhone; CPU iPhone OS 17_5 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.5 Mobile/15E148 Safari/604.1'
      )
    ).toBe('Safari 17 / iOS')
    expect(formatUserAgentSummary('curl/8.5.0')).toBe('curl/8.5.0')
    expect(formatUserAgentSummary('python-requests/2.32.3')).toBe('python-requests/2.32.3')
    expect(
      formatUserAgentSummary('CustomScannerAgentThatIsVeryLongAndUnrecognizedByCommonBrowserRules/1.0')
    ).toBe('CustomScannerAgentThatIsVeryLongAndU...')
  })
})
