import { STRONG_PASSWORD_REGEX, STRONG_PASSWORD_TIP, validateStrongPassword } from './crypto'

/**
 * 通用正则校验与 Element Plus 表单校验器库
 * 所有正则口径与后端 com.acjs.tpcm.common.utils.RegexUtils 保持 100% 一致，
 * 避免前后端表单校验规则不一致导致的联调返工。
 */

export const REGEX_PATTERNS = {
  /** 中国大陆 11 位手机号 */
  MOBILE: /^1[3-9]\d{9}$/,
  /** 通用电子邮箱 */
  EMAIL: /^[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}$/,
  /** 18 位身份证基础格式 */
  ID_CARD_18: /^[1-9]\d{5}(19|20)\d{2}(0[1-9]|1[0-2])(0[1-9]|[12]\d|3[01])\d{3}[0-9Xx]$/,
  /** 统一社会信用代码（18 位） */
  USCC: /^[0-9A-HJ-NPQRTUWXY]{2}\d{6}[0-9A-HJ-NPQRTUWXY]{10}$/,
  /** 登录账号（字母开头，3~32 位字母/数字/下划线/短横线/点号） */
  USERNAME: /^[a-zA-Z][a-zA-Z0-9_.-]{2,31}$/,
  /** 强口令（8~32 位可见 ASCII，含大小写字母、数字和特殊符号） */
  STRONG_PASSWORD: STRONG_PASSWORD_REGEX,
  /** 标准 IPv4 地址 */
  IPV4: /^((25[0-5]|2[0-4]\d|1\d{2}|[1-9]?\d)\.){3}(25[0-5]|2[0-4]\d|1\d{2}|[1-9]?\d)$/,
  /** HTTP / HTTPS URL */
  HTTP_URL: /^https?:\/\/[\w.-]+(:\d+)?(\/\S*)?$/
} as const

const ID_CARD_WEIGHTS = [7, 9, 10, 5, 8, 4, 2, 1, 6, 3, 7, 9, 10, 5, 8, 4, 2]
const ID_CARD_CHECK_CODES = ['1', '0', 'X', '9', '8', '7', '6', '5', '4', '3', '2']

export function isMobile(value?: string | null): boolean {
  return Boolean(value && REGEX_PATTERNS.MOBILE.test(value.trim()))
}

export function isEmail(value?: string | null): boolean {
  return Boolean(value && REGEX_PATTERNS.EMAIL.test(value.trim()))
}

export function isUsername(value?: string | null): boolean {
  return Boolean(value && REGEX_PATTERNS.USERNAME.test(value.trim()))
}

export function isStrongPassword(value?: string | null, userAccount?: string | null): boolean {
  return validateStrongPassword(value, userAccount) === null
}

const IPV6_ALLOWED_CHARS = /^[0-9a-fA-F:.]{2,45}$/

export function isIpv4(value?: string | null): boolean {
  return Boolean(value && REGEX_PATTERNS.IPV4.test(value.trim()))
}

function countIpv6Groups(part: string, allowEmbeddedIpv4AtEnd: boolean): number {
  if (!part) return 0
  const tokens = part.split(':')
  let groups = 0
  for (let i = 0; i < tokens.length; i++) {
    const tok = tokens[i]
    if (!tok) return -1
    if (tok.includes('.')) {
      if (!allowEmbeddedIpv4AtEnd || i !== tokens.length - 1 || !isIpv4(tok)) {
        return -1
      }
      groups += 2
    } else {
      if (!/^[0-9a-fA-F]{1,4}$/.test(tok)) {
        return -1
      }
      groups += 1
    }
  }
  return groups
}

/**
 * 严格校验 IPv6 字面量地址（含 :: 压缩与 IPv4 映射格式，与后端 IpUtils.isValidIpv6 保持一致）
 */
export function isIpv6(value?: string | null): boolean {
  if (!value) return false
  const trimmed = value.trim()
  if (!trimmed.includes(':') || !IPV6_ALLOWED_CHARS.test(trimmed)) return false
  if (trimmed.includes(':::')) return false
  const doubleColonIdx = trimmed.indexOf('::')
  if (doubleColonIdx >= 0 && trimmed.indexOf('::', doubleColonIdx + 2) >= 0) return false
  if (
    (trimmed.startsWith(':') && !trimmed.startsWith('::')) ||
    (trimmed.endsWith(':') && !trimmed.endsWith('::'))
  ) {
    return false
  }
  if (trimmed === '::') return true

  const left = doubleColonIdx >= 0 ? trimmed.slice(0, doubleColonIdx) : trimmed
  const right = doubleColonIdx >= 0 ? trimmed.slice(doubleColonIdx + 2) : ''
  const leftGroups = countIpv6Groups(left, doubleColonIdx < 0)
  if (leftGroups < 0) return false
  const rightGroups = countIpv6Groups(right, true)
  if (rightGroups < 0) return false
  return doubleColonIdx >= 0 ? leftGroups + rightGroups < 8 : leftGroups === 8
}

/**
 * 判断是否为合法的 IPv4 或 IPv6 地址
 */
export function isIp(value?: string | null): boolean {
  return isIpv4(value) || isIpv6(value)
}

/**
 * 校验逗号分隔的 IP 白名单配置（支持 * 通配、精确 IPv4/IPv6 及 CIDR 网段，与后端 IpUtils.matchWhitelist 对齐）
 */
export function isIpWhitelist(value?: string | null): boolean {
  if (!value) return false
  const trimmed = value.trim()
  if (!trimmed) return false
  const items = trimmed.split(',').map((item) => item.trim())
  if (items.some((item) => !item)) return false

  return items.every((item) => {
    if (item === '*') return true
    if (item.includes('/')) {
      const parts = item.split('/')
      if (parts.length !== 2 || !/^\d+$/.test(parts[1])) return false
      const [ipPart, prefixStr] = parts
      const prefix = Number(prefixStr)
      if (isIpv4(ipPart)) return prefix >= 0 && prefix <= 32
      if (isIpv6(ipPart)) return prefix >= 0 && prefix <= 128
      return false
    }
    return isIp(item)
  })
}

export function isHttpUrl(value?: string | null): boolean {
  return Boolean(value && REGEX_PATTERNS.HTTP_URL.test(value.trim()))
}

/**
 * 严格校验 18 位中国居民身份证号（格式 + 出生日期历法合法性 + GB 11643 第 18 位校验码）
 */
export function isValidIdCard18(value?: string | null): boolean {
  if (!value) return false
  const upper = value.trim().toUpperCase()
  if (!REGEX_PATTERNS.ID_CARD_18.test(upper)) return false

  const year = Number(upper.slice(6, 10))
  const month = Number(upper.slice(10, 12))
  const day = Number(upper.slice(12, 14))
  const date = new Date(year, month - 1, day)
  if (
    date.getFullYear() !== year ||
    date.getMonth() + 1 !== month ||
    date.getDate() !== day
  ) {
    return false
  }

  let sum = 0
  for (let i = 0; i < 17; i++) {
    sum += Number(upper[i]) * ID_CARD_WEIGHTS[i]
  }
  return upper[17] === ID_CARD_CHECK_CODES[sum % 11]
}

/**
 * 校验银行卡号（13~19 位数字 + Luhn 模 10 校验）
 */
export function isBankCardLuhn(value?: string | null): boolean {
  if (!value) return false
  const digits = value.replace(/\s+/g, '')
  if (!/^\d{13,19}$/.test(digits)) return false

  let sum = 0
  let doubleDigit = false
  for (let i = digits.length - 1; i >= 0; i--) {
    let n = Number(digits[i])
    if (doubleDigit) {
      n *= 2
      if (n > 9) n -= 9
    }
    sum += n
    doubleDigit = !doubleDigit
  }
  return sum % 10 === 0
}

/**
 * 快捷构造 Element Plus 常用可选校验规则（字段为空时放行，非空时按校验函数验证）
 */
export function createOptionalRule(
  validatorFn: (val: string) => boolean,
  message: string,
  trigger: 'blur' | 'change' = 'blur'
) {
  return {
    validator: (_rule: unknown, value: string, callback: (err?: Error) => void) => {
      if (!value || !String(value).trim()) {
        callback()
        return
      }
      if (validatorFn(String(value))) {
        callback()
      } else {
        callback(new Error(message))
      }
    },
    trigger
  }
}

export { STRONG_PASSWORD_TIP, validateStrongPassword }
