import { describe, expect, it } from 'vitest'
import { sm2 } from 'sm-crypto-v2'
import {
  encryptPasswordWithSm2,
  ensureUncompressedSm2CipherPrefix,
  normalizePublicKey,
  setCachedSm2PublicKey,
  getCachedSm2PublicKey
} from '@/utils/crypto'
import { extractFileName } from '@/utils/download'

describe('utils/crypto & utils/download', () => {
  it('encrypts password with sm-crypto-v2 in C1C3C2 mode and decrypts back', () => {
    const { publicKey, privateKey } = sm2.generateKeyPairHex()
    const cipher = encryptPasswordWithSm2('Admin@123456', publicKey)
    expect(cipher.startsWith('04')).toBe(true)
    const plain = sm2.doDecrypt(cipher.slice(2), privateKey, 1, { output: 'string' })
    expect(plain.endsWith('|Admin@123456')).toBe(true)

    // 裸密文 C1.x 恰好以 04 开头时（总长 = 192 + payloadBytes*2），也必须精确补齐 04 前缀；已有 04 前缀则不重复拼接
    const payload = '1764420000000|Pass@123'
    const byteLen = new TextEncoder().encode(payload).length
    const rawLeading04 = '04' + 'a'.repeat(190 + byteLen * 2)
    expect(ensureUncompressedSm2CipherPrefix(rawLeading04, payload)).toBe('04' + rawLeading04)
    const alreadyPrefixed = '04' + rawLeading04
    expect(ensureUncompressedSm2CipherPrefix(alreadyPrefixed, payload)).toBe(alreadyPrefixed)
  })

  it('normalizes 128-char SM2 public key by prepending 04', () => {
    const raw128 = 'a'.repeat(128)
    const normalized = normalizePublicKey(raw128)
    expect(normalized.length).toBe(130)
    expect(normalized.startsWith('04')).toBe(true)

    // X 坐标恰好以 04 开头的 128 位裸公钥也必须补齐 04 前缀至 130 位
    const raw128Leading04 = '04' + 'b'.repeat(126)
    expect(normalizePublicKey(raw128Leading04)).toBe('04' + raw128Leading04)

    setCachedSm2PublicKey(raw128)
    expect(getCachedSm2PublicKey()).toBe(normalized)
  })

  it('extracts RFC 5987 UTF-8 filename and fallback plain filename', () => {
    expect(
      extractFileName("attachment; filename=\"fallback.xlsx\"; filename*=UTF-8''%E7%94%A8%E6%88%B7%E5%8F%B0%E8%B4%A6.xlsx")
    ).toBe('用户台账.xlsx')
    expect(extractFileName('attachment; filename="report.pdf"')).toBe('report.pdf')
    expect(extractFileName('')).toBe('')
  })
})
