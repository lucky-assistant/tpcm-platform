import { describe, expect, it } from 'vitest'
import {
  createOptionalRule,
  isBankCardLuhn,
  isEmail,
  isHttpUrl,
  isIp,
  isIpv4,
  isIpv6,
  isIpWhitelist,
  isMobile,
  isStrongPassword,
  isUsername,
  isValidIdCard18
} from '@/utils/validate'

describe('utils/validate', () => {
  it('validates common fields consistently with backend RegexUtils', () => {
    expect(isMobile('13812345678')).toBe(true)
    expect(isMobile('12812345678')).toBe(false)
    expect(isEmail('dev@tpcm.local')).toBe(true)
    expect(isEmail('bad-email')).toBe(false)
    expect(isUsername('admin_01')).toBe(true)
    expect(isUsername('john.doe-01')).toBe(true)
    expect(isUsername('1admin')).toBe(false)
    // 强口令（8~32 位可见 ASCII，四类字符全齐且不包含登录账号）
    expect(isStrongPassword('Ops@2026')).toBe(true)
    expect(isStrongPassword('Trust@14723')).toBe(true)
    expect(isStrongPassword('Admin@123456', 'zhangsan')).toBe(true)
    expect(isStrongPassword('Op@2026')).toBe(false) // 7 位不足 8 位
    expect(isStrongPassword('trust@14723')).toBe(false) // 缺大写
    expect(isStrongPassword('TRUST@14723')).toBe(false) // 缺小写
    expect(isStrongPassword('Trust@Abc')).toBe(false) // 缺数字
    expect(isStrongPassword('Trust14723')).toBe(false) // 缺特殊符号
    expect(isStrongPassword('Keyst one@2026')).toBe(false) // 含空格
    expect(isStrongPassword('Trust14723中')).toBe(false) // 中文不得冒充特殊符号
    expect(isStrongPassword('Admin@123456', 'admin')).toBe(false) // 包含登录账号
    expect(isStrongPassword('MyZhangSan@29', 'zhangsan')).toBe(false) // 忽略大小写包含登录账号
    expect(isIpv4('192.168.1.1')).toBe(true)
    expect(isHttpUrl('https://tpcm.local:8891/tpcm')).toBe(true)
  })

  it('validates 18-digit ID card checksum and leap year', () => {
    expect(isValidIdCard18('11010519491231002X')).toBe(true)
    expect(isValidIdCard18('110105194912310029')).toBe(false)
    expect(isValidIdCard18('11010520230229002X')).toBe(false)
  })

  it('validates bank card Luhn and optional form rule helper', () => {
    expect(isBankCardLuhn('6222021001112223331')).toBe(true)
    expect(isBankCardLuhn('6222021001112223332')).toBe(false)

    const rule = createOptionalRule(isMobile, '手机号格式不正确')
    let err: Error | undefined
    rule.validator({}, '', (e) => {
      err = e
    })
    expect(err).toBeUndefined()

    rule.validator({}, '12345', (e) => {
      err = e
    })
    expect(err?.message).toBe('手机号格式不正确')
  })

  it('validates IPv6 literals and IP/CIDR whitelist consistently with backend IpUtils', () => {
    expect(isIpv6('::1')).toBe(true)
    expect(isIpv6('2001:db8::1')).toBe(true)
    expect(isIpv6('::ffff:192.168.1.1')).toBe(true)
    expect(isIpv6('fe80:0000:0000:0000:0202:b3ff:fe1e:8329')).toBe(true)
    expect(isIpv6('2001:db8:::1')).toBe(false)
    expect(isIpv6('2001::db8::1')).toBe(false)
    expect(isIpv6('192.168.1.1')).toBe(false)

    expect(isIp('10.0.0.1')).toBe(true)
    expect(isIp('::1')).toBe(true)
    expect(isIp('not-an-ip')).toBe(false)

    expect(isIpWhitelist('*')).toBe(true)
    expect(isIpWhitelist('127.0.0.1, 192.168.1.0/24, ::1, 2001:db8::/32')).toBe(true)
    expect(isIpWhitelist('192.168.1.0/33')).toBe(false)
    expect(isIpWhitelist('2001:db8::/129')).toBe(false)
    expect(isIpWhitelist('127.0.0.1,')).toBe(false)
    expect(isIpWhitelist('invalid-host')).toBe(false)
  })
})
