/**
 * 容错本地存储封装工具（统一包装 localStorage / sessionStorage）
 * 核心特性：
 * 1. 自动捕获隐身模式、配额超限或浏览器禁用存储导致的异常，防止页面白屏崩溃；
 * 2. 支持原始字符串与 JSON 对象的安全读写，以及可选的过期时间（TTL 毫秒）。
 */

interface StorageEnvelope<T> {
  /** 内部信封版本标识，避免将业务自身包含 value 字段的普通 JSON 误拆包 */
  __ksEnvelope?: 1
  value: T
  /** 过期时间戳（毫秒），未设置表示永不过期 */
  expireAt?: number
}

function isStorageEnvelope<T>(obj: unknown): obj is StorageEnvelope<T> {
  if (!obj || typeof obj !== 'object' || Array.isArray(obj)) {
    return false
  }
  const record = obj as Record<string, unknown>
  if (record.__ksEnvelope === 1 && 'value' in record) {
    return true
  }
  // 兼容旧版未带 __ksEnvelope 标识的存储信封（仅允许 value 与可选数字 expireAt 两个键）
  if (!('value' in record)) {
    return false
  }
  const keys = Object.keys(record)
  if (keys.length === 1 && keys[0] === 'value') {
    return true
  }
  if (keys.length === 2 && 'expireAt' in record && typeof record.expireAt === 'number') {
    return true
  }
  return false
}

function resolveStorage(useSession: boolean): Storage | null {
  try {
    return useSession ? window.sessionStorage : window.localStorage
  } catch {
    return null
  }
}

/**
 * 读取原始字符串值（读不到或环境受限时返回空串）
 */
export function getStorageText(key: string, useSession = false): string {
  const store = resolveStorage(useSession)
  if (!store) return ''
  try {
    return store.getItem(key) || ''
  } catch {
    return ''
  }
}

/**
 * 写入或清除原始字符串值（传空串时自动移除 Key）
 */
export function setStorageText(key: string, value: string, useSession = false): void {
  const store = resolveStorage(useSession)
  if (!store) return
  try {
    if (value) {
      store.setItem(key, value)
    } else {
      store.removeItem(key)
    }
  } catch {
    // 忽略配额或隐私模式异常
  }
}

/**
 * 写入 JSON 对象，支持可选过期时间（ttlMs > 0 时启用过期控制）
 */
export function setStorageJson<T>(key: string, value: T, ttlMs?: number, useSession = false): void {
  const store = resolveStorage(useSession)
  if (!store) return
  const payload: StorageEnvelope<T> = {
    __ksEnvelope: 1,
    value,
    expireAt: ttlMs && ttlMs > 0 ? Date.now() + ttlMs : undefined
  }
  try {
    store.setItem(key, JSON.stringify(payload))
  } catch {
    // 忽略配额或隐私模式异常
  }
}

/**
 * 读取 JSON 对象（自动校验过期时间，过期或损坏自动清理并返回 fallback）
 */
export function getStorageJson<T>(key: string, fallback: T, useSession = false): T {
  const store = resolveStorage(useSession)
  if (!store) return fallback
  try {
    const raw = store.getItem(key)
    if (!raw) return fallback
    const parsed: unknown = JSON.parse(raw)
    if (isStorageEnvelope<T>(parsed)) {
      if (typeof parsed.expireAt === 'number' && Date.now() > parsed.expireAt) {
        store.removeItem(key)
        return fallback
      }
      return parsed.value
    }
    // 兼容历史直接存储的纯 JSON 对象
    return parsed as T
  } catch {
    try {
      store.removeItem(key)
    } catch {
      // 忽略清理异常
    }
    return fallback
  }
}

/**
 * 安全移除指定键
 */
export function removeStorageItem(key: string, useSession = false): void {
  const store = resolveStorage(useSession)
  if (!store) return
  try {
    store.removeItem(key)
  } catch {
    // 忽略存储异常
  }
}
