/**
 * 通用格式化与展示脱敏工具类（日期时间 / 文件大小 / 千分位金额 / 敏感数据掩码）
 * 与后端 tpcm-common 的 DateTimeUtils / FileSafeUtils / NumberUtils / DesensitizeUtils 保持统一口径。
 */

function pad2(n: number): string {
  return String(n).padStart(2, '0')
}

function parseDateInput(input: Date | string | number | null | undefined): Date | null {
  if (input === null || input === undefined || input === '') return null
  if (input instanceof Date) return Number.isNaN(input.getTime()) ? null : input
  if (typeof input === 'string') {
    const trimmed = input.trim()
    if (!trimmed) return null
    // 兼容后端 Jackson 将 Long 毫秒时间戳序列化为纯数字字符串
    if (/^\d+$/.test(trimmed)) {
      const d = new Date(Number(trimmed))
      return Number.isNaN(d.getTime()) ? null : d
    }
    // 纯日期串 YYYY-MM-DD 按本地时区零点解析，避免原生 Date(str) 按 UTC 解析在西半球时区发生日期前移
    const dateOnlyMatch = /^(\d{4})-(\d{2})-(\d{2})$/.exec(trimmed)
    if (dateOnlyMatch) {
      const year = Number(dateOnlyMatch[1])
      const month = Number(dateOnlyMatch[2])
      const day = Number(dateOnlyMatch[3])
      const d = new Date(year, month - 1, day)
      if (d.getFullYear() !== year || d.getMonth() !== month - 1 || d.getDate() !== day) {
        return null
      }
      return d
    }
    // 兼容 Safari/WebKit：后端默认返回 "yyyy-MM-dd HH:mm:ss"（空格分隔），Safari 仅识别 ISO-8601 "T" 分隔格式
    const normalized = /^\d{4}-\d{2}-\d{2}\s+\d{2}:\d{2}/.test(trimmed)
      ? trimmed.replace(/\s+/, 'T')
      : trimmed
    const d = new Date(normalized)
    return Number.isNaN(d.getTime()) ? null : d
  }
  const d = new Date(input)
  return Number.isNaN(d.getTime()) ? null : d
}

/**
 * 格式化日期时间（默认 YYYY-MM-DD HH:mm:ss）
 * 支持占位符：YYYY / MM / DD / HH / mm / ss
 */
export function formatDateTime(
  input: Date | string | number | null | undefined,
  pattern = 'YYYY-MM-DD HH:mm:ss'
): string {
  const date = parseDateInput(input)
  if (!date) return ''

  return pattern
    .replace('YYYY', String(date.getFullYear()))
    .replace('MM', pad2(date.getMonth() + 1))
    .replace('DD', pad2(date.getDate()))
    .replace('HH', pad2(date.getHours()))
    .replace('mm', pad2(date.getMinutes()))
    .replace('ss', pad2(date.getSeconds()))
}

/** 快捷格式化为日期（YYYY-MM-DD） */
export function formatDate(input: Date | string | number | null | undefined): string {
  return formatDateTime(input, 'YYYY-MM-DD')
}

/** 快捷格式化为时分秒（HH:mm:ss） */
export function formatTime(input: Date | string | number | null | undefined): string {
  return formatDateTime(input, 'HH:mm:ss')
}

/**
 * 人性化相对时间展示（如：刚刚 / 5 分钟前 / 2 小时前 / 3 天前，超过 7 天回退日期）
 */
export function formatRelativeTime(
  input: Date | string | number | null | undefined,
  nowMs: number = Date.now()
): string {
  const date = parseDateInput(input)
  if (!date) return ''

  const diffSec = Math.floor((nowMs - date.getTime()) / 1000)
  if (diffSec < 0 || diffSec < 60) return '刚刚'
  if (diffSec < 3600) return `${Math.floor(diffSec / 60)} 分钟前`
  if (diffSec < 86400) return `${Math.floor(diffSec / 3600)} 小时前`
  if (diffSec < 86400 * 7) return `${Math.floor(diffSec / 86400)} 天前`
  return formatDate(date)
}

/**
 * 文件字节体积人性化格式化（如 1536 -> 1.50 KB）
 */
export function formatFileSize(bytes: number | string | null | undefined): string {
  const num = Number(bytes)
  if (!Number.isFinite(num) || num <= 0) return '0 B'
  const KB = 1024
  const MB = KB * 1024
  const GB = MB * 1024
  if (num >= GB) return `${(num / GB).toFixed(2)} GB`
  if (num >= MB) return `${(num / MB).toFixed(2)} MB`
  if (num >= KB) return `${(num / KB).toFixed(2)} KB`
  return `${Math.round(num)} B`
}

/**
 * 金额或数值千分位格式化（如 1234567.8 -> 1,234,567.80）
 */
export function formatThousands(value: number | string | null | undefined, decimals = 2): string {
  if (value === null || value === undefined || (typeof value === 'string' && value.trim() === '')) {
    return '-'
  }
  const num = Number(value)
  if (!Number.isFinite(num)) return '-'
  const fixed = num.toFixed(Math.max(0, decimals))
  const [intPart, decPart] = fixed.split('.')
  const formattedInt = intPart.replace(/\B(?=(\d{3})+(?!\d))/g, ',')
  return decPart !== undefined ? `${formattedInt}.${decPart}` : formattedInt
}

/**
 * 通用中间掩码脱敏（保留前 prefixKeep 位与后 suffixKeep 位）
 */
export function maskMiddle(raw: string | null | undefined, prefixKeep: number, suffixKeep: number): string {
  if (!raw || !raw.trim()) return raw || ''
  const pre = Math.max(0, prefixKeep)
  const suf = Math.max(0, suffixKeep)
  if (raw.length <= pre + suf) return raw
  return raw.slice(0, pre) + '*'.repeat(raw.length - pre - suf) + (suf > 0 ? raw.slice(-suf) : '')
}

/** 手机号脱敏：138****5678 */
export function maskPhone(phone?: string | null): string {
  return maskMiddle(phone, 3, 4)
}

/** 身份证号脱敏：1101**********1234 */
export function maskIdCard(idCard?: string | null): string {
  return maskMiddle(idCard, 4, 4)
}

/** 邮箱脱敏：a****@example.com */
export function maskEmail(email?: string | null): string {
  if (!email || !email.trim()) return email || ''
  const atIdx = email.indexOf('@')
  if (atIdx <= 1) return email
  return `${email[0]}****${email.slice(atIdx)}`
}

/**
 * 将原始 HTTP User-Agent 解析为简洁可读的客户端环境摘要（如 Chrome 131 / Windows、curl/8.5.0）。
 * 说明：仅用于表格简洁展示，完整原始 UA 仍保留在数据库与 tooltip 中用于安全取证。
 */
export function formatUserAgentSummary(ua?: string | null): string {
  if (!ua || !ua.trim()) return '-'
  const raw = ua.trim()

  // 1. 优先识别脚本/命令行/API 调试客户端，方便安全审计快速区分人工登录与自动化爆破
  const scriptPatterns: RegExp[] = [
    /(curl)\/([\d.]+)/i,
    /(python-requests)\/([\d.]+)/i,
    /(PostmanRuntime)\/([\d.]+)/i,
    /(Apifox)\/([\d.]+)/i,
    /(Wget)\/([\d.]+)/i,
    /(Go-http-client)\/([\d.]+)/i,
    /(okhttp)\/([\d.]+)/i,
    /(Java)\/([\d._]+)/i,
    /(Apache-HttpClient)\/([\d.]+)/i
  ]
  for (const re of scriptPatterns) {
    const m = re.exec(raw)
    if (m) return `${m[1]}/${m[2]}`
  }
  if (/HttpClient/i.test(raw)) {
    return 'HttpClient'
  }

  // 2. 按互斥顺序识别浏览器，避免 Edge/Opera/WeChat/QQ 被误判为 Chrome 或 Chrome 被误判为 Safari
  let browser = ''
  let match: RegExpExecArray | null
  if ((match = /Edg(?:A|iOS)?\/(\d+)/i.exec(raw))) {
    browser = `Edge ${match[1]}`
  } else if ((match = /(?:OPR|Opera)\/(\d+)/i.exec(raw))) {
    browser = `Opera ${match[1]}`
  } else if ((match = /MicroMessenger\/(\d+(?:\.\d+)?)/i.exec(raw))) {
    browser = `WeChat ${match[1]}`
  } else if ((match = /QQBrowser\/(\d+)/i.exec(raw))) {
    browser = `QQBrowser ${match[1]}`
  } else if ((match = /(?:Firefox|FxiOS)\/(\d+)/i.exec(raw))) {
    browser = `Firefox ${match[1]}`
  } else if ((match = /(?:Chrome|CriOS)\/(\d+)/i.exec(raw))) {
    browser = `Chrome ${match[1]}`
  } else if ((match = /Version\/(\d+).*Safari\//i.exec(raw))) {
    browser = `Safari ${match[1]}`
  } else if (/Safari\//i.test(raw)) {
    browser = 'Safari'
  } else if ((match = /(?:MSIE |Trident\/.*rv:)(\d+)/i.exec(raw))) {
    browser = `IE ${match[1]}`
  }

  // 3. 识别操作系统
  let os = ''
  if (/Windows/i.test(raw)) {
    os = 'Windows'
  } else if (/Android/i.test(raw)) {
    os = 'Android'
  } else if (/iPhone|iPad|iPod/i.test(raw)) {
    os = 'iOS'
  } else if (/Mac OS X|Macintosh/i.test(raw)) {
    os = 'macOS'
  } else if (/Linux|Ubuntu|Kylin|UOS|openEuler/i.test(raw)) {
    os = 'Linux'
  }

  if (browser && os) return `${browser} / ${os}`
  if (browser) return browser
  if (os) return os
  return raw.length > 36 ? `${raw.slice(0, 36)}...` : raw
}
