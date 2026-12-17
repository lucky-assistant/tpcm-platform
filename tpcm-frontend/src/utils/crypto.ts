import { sm2 } from 'sm-crypto-v2'

/**
 * 国密 SM2 口令安全加密与密码复杂度规则工具类
 * 对应后端：com.acjs.tpcm.framework.security.manager.ServerCryptoService
 *
 * 加密约定：
 * 1. 明文载荷组装格式为 `${Date.now()}|${plainPassword}`，后端校验时间戳偏差不超过 5 分钟，防止抓包重放攻击；
 * 2. 密文排列模式固定为 1（国家密码管理局标准 C1C3C2 顺序）；
 * 3. sm-crypto 接收 04 开头的 130 位非压缩十六进制公钥，输出的密文后端 Sm2Utils 会自动识别并补齐 04 前缀解密。
 */

/**
 * 与后端 RegexUtils.STRONG_PASSWORD 严格一致的强口令基础正则：
 * 8~32 位可见 ASCII 字符，须同时包含大写字母、小写字母、数字与特殊符号（不含空白及非 ASCII 字符）
 */
export const STRONG_PASSWORD_REGEX =
  /^(?=.*[a-z])(?=.*[A-Z])(?=.*\d)(?=.*[^a-zA-Z0-9])[\x21-\x7E]{8,32}$/

export const STRONG_PASSWORD_TIP =
  '8~32位可见ASCII字符，须同时包含大写字母、小写字母、数字与特殊符号，且不得包含登录账号（如 Trust@14723）'

/**
 * 与后端 RegexUtils.checkStrongPassword 完全同口径的强口令校验函数
 * @returns 校验通过返回 null，否则返回明确中文错误提示
 */
export function validateStrongPassword(
  password?: string | null,
  userAccount?: string | null
): string | null {
  if (!password || !STRONG_PASSWORD_REGEX.test(password)) {
    return '密码不符合安全策略：长度需为 8~32 位可见 ASCII 字符，且必须同时包含大写字母、小写字母、数字与特殊符号（不含空格）'
  }
  if (userAccount) {
    const trimmedAccount = userAccount.trim().toLowerCase()
    if (trimmedAccount.length >= 3 && password.toLowerCase().includes(trimmedAccount)) {
      return '密码不符合安全策略：不得包含登录账号'
    }
  }
  return null
}

const C1C3C2_MODE = 1

/** 内存缓存服务端下发的 SM2 公钥，避免每次改密或重置密码重复请求 */
let cachedSm2PublicKey = ''

/**
 * 缓存服务端 SM2 公钥（登录页拉取验证码时可顺带写入）
 */
export function setCachedSm2PublicKey(pubKeyHex: string): void {
  if (pubKeyHex && pubKeyHex.trim()) {
    cachedSm2PublicKey = normalizePublicKey(pubKeyHex)
  }
}

/**
 * 获取当前已缓存的 SM2 公钥
 */
export function getCachedSm2PublicKey(): string {
  return cachedSm2PublicKey
}

/**
 * 规范化 SM2 公钥为 04 开头的 130 位十六进制字符串
 */
export function normalizePublicKey(publicKeyHex: string): string {
  const clean = publicKeyHex.trim()
  // 128 位十六进制为不含首字节 04 的裸坐标 X||Y，无论 X 是否恰好以 04 开头都必须补齐 04 前缀
  if (clean.length === 128) {
    return `04${clean}`
  }
  return clean
}

/**
 * 使用服务端 SM2 公钥加密明文口令（附带当前毫秒时间戳防重放）
 * @param plainPassword 用户输入的原始明文密码
 * @param publicKeyHex 服务端下发的 SM2 公钥（130位 04... Hex）
 */
export function encryptPasswordWithSm2(plainPassword: string, publicKeyHex?: string): string {
  const targetKey = normalizePublicKey(publicKeyHex || cachedSm2PublicKey)
  if (!targetKey) {
    throw new Error('尚未获取到服务端国密 SM2 公钥，请刷新页面后重试')
  }
  // 拼接毫秒时间戳与明文密码，格式：timestampMillis|plainPassword
  const payload = `${Date.now()}|${plainPassword}`
  const cipherHex = sm2.doEncrypt(payload, targetKey, C1C3C2_MODE)
  if (!cipherHex) {
    throw new Error('国密 SM2 口令加密失败，请检查公钥格式')
  }
  // C1(64字节=128Hex) + C3(32字节=64Hex) + C2(明文UTF-8字节数*2) = 192 + byteLen*2；
  // 带非压缩点前缀 04 时总长度精确为 192 + byteLen*2 + 2，避免裸密文 C1.x 恰好以 04 开头时漏补前缀
  return ensureUncompressedSm2CipherPrefix(cipherHex, payload)
}

/**
 * 为 SM2 C1C3C2 十六进制密文精确补齐非压缩点首字节 04 前缀
 */
export function ensureUncompressedSm2CipherPrefix(cipherHex: string, plainPayload: string): string {
  const expectedWithPrefixLen = 192 + new TextEncoder().encode(plainPayload).length * 2 + 2
  return cipherHex.length === expectedWithPrefixLen && cipherHex.startsWith('04')
    ? cipherHex
    : `04${cipherHex}`
}
