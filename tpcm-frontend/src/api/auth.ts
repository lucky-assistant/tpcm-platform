import http from '@/utils/request'
import { getCachedSm2PublicKey, setCachedSm2PublicKey } from '@/utils/crypto'
import type {
  CaptchaVO,
  ChangePasswordDTO,
  CurrentUserInfoVO,
  LoginRequestDTO,
  LoginResultVO,
  ProfileUpdateDTO
} from '@/types/api'

/**
 * 认证授权与个人中心接口模块
 * 对应后端路径前缀：/tpcm/auth
 */

/** 获取算术图形验证码及服务端国密 SM2 公钥 */
export async function getCaptchaApi(): Promise<CaptchaVO> {
  const res = await http.get<CaptchaVO>('/auth/captcha')
  if (res?.sm2PublicKey) {
    setCachedSm2PublicKey(res.sm2PublicKey)
  }
  return res
}

/** 单独拉取服务端 SM2 公钥（用于页面刷新后改密或管理员重置密码场景） */
export async function getPublicKeyApi(): Promise<string> {
  const raw = await http.get<string | { sm2PublicKey?: string; publicKey?: string }>(
    '/auth/public-key'
  )
  const key =
    typeof raw === 'string' ? raw : raw?.sm2PublicKey || raw?.publicKey || ''
  if (key) {
    setCachedSm2PublicKey(key)
  }
  return key
}

/** 确保已持有可用的服务端 SM2 公钥（优先读内存缓存，无缓存时自动请求后端） */
export async function ensureServerSm2PublicKey(): Promise<string> {
  const cached = getCachedSm2PublicKey()
  if (cached) {
    return cached
  }
  return getPublicKeyApi()
}

/** 账号密码登录（密码须经 SM2 加密） */
export function loginApi(data: LoginRequestDTO): Promise<LoginResultVO> {
  return http.post<LoginResultVO>('/auth/login', data)
}

/** 获取当前登录用户详情、角色编码与权限标识集合 */
export function getCurrentUserApi(): Promise<CurrentUserInfoVO> {
  return http.get<CurrentUserInfoVO>('/auth/me')
}

/** 退出当前登录会话 */
export function logoutApi(): Promise<void> {
  return http.post<void>('/auth/logout')
}

/** 修改当前登录人密码（新旧密码均经 SM2 加密） */
export function changePasswordApi(data: ChangePasswordDTO): Promise<void> {
  return http.post<void>('/auth/change-password', data)
}

/** 更新个人基本资料（姓名、电话、邮箱、头像） */
export function updateProfileApi(data: ProfileUpdateDTO): Promise<void> {
  return http.put<void>('/auth/profile', data)
}
