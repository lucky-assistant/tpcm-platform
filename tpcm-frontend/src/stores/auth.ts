import { computed, ref } from 'vue'
import { defineStore } from 'pinia'
import { ensureServerSm2PublicKey, getCurrentUserApi, loginApi, logoutApi } from '@/api/auth'
import { encryptPasswordWithSm2 } from '@/utils/crypto'
import { getStoredToken, setStoredToken } from '@/utils/request'
import type { CurrentUserInfoVO, LoginResultVO, MenuTreeVO } from '@/types/api'

/**
 * 登录会话、当前用户信息、动态菜单与按钮权限状态仓库
 * 说明：
 * 1. 采用无 Cookie 的单 Token（Authorization: Bearer <token>）方案；
 * 2. 超级管理员（superAdmin === true）自动放行全站所有菜单与 v-perm 按钮指令；
 * 3. 维护 passwordChangeRequired 状态与动态菜单树 menus，配合路由守卫实现动态路由挂载与强制改密闭环。
 */
export const useAuthStore = defineStore('tpcm-auth', () => {
  const token = ref<string>(getStoredToken())
  const userInfo = ref<CurrentUserInfoVO | null>(null)
  const profileLoaded = ref<boolean>(false)
  const dynamicRoutesReady = ref<boolean>(false)
  const publicSiteName = ref<string>('')

  const isLoggedIn = computed(() => Boolean(token.value))
  const isSuperAdmin = computed(() => Boolean(userInfo.value?.superAdmin))
  const isBuiltinSuperAdmin = computed(() => Boolean(userInfo.value?.builtinSuperAdmin))
  const isSecurityGrantAdmin = computed(() => Boolean(userInfo.value?.securityGrantAdmin))
  const isDataScopeAll = computed(
    () => Boolean(userInfo.value?.superAdmin || userInfo.value?.dataScopeAll)
  )
  const dataScopeDeptIdSet = computed<Set<string>>(
    () => new Set((userInfo.value?.dataScopeDeptIds || []).map(String))
  )
  const passwordChangeRequired = computed(() => Boolean(userInfo.value?.passwordChangeRequired))
  const siteName = computed(
    () => userInfo.value?.siteName || publicSiteName.value || '可信管理平台'
  )
  const menus = computed<MenuTreeVO[]>(() => userInfo.value?.menus || [])

  /** 权限码 Set 加速比对 */
  const permCodeSet = computed(() => new Set(userInfo.value?.permCodes || []))

  /**
   * 校验当前用户是否具备指定权限码（支持单个字符串或任一满足的字符串数组）
   */
  function hasPerm(required?: string | string[]): boolean {
    if (!required || (Array.isArray(required) && required.length === 0)) {
      return true
    }
    if (isSuperAdmin.value || permCodeSet.value.has('*') || permCodeSet.value.has('*:*:*')) {
      return true
    }
    if (typeof required === 'string') {
      return permCodeSet.value.has(required)
    }
    return required.some((code) => permCodeSet.value.has(code))
  }

  /**
   * 执行国密 SM2 加密登录并拉取当前登录人权限档案
   */
  async function loginWithAccount(params: {
    userAccount: string
    plainPassword: string
    captchaKey: string
    captchaCode: string
    sm2PublicKey?: string
  }): Promise<LoginResultVO> {
    const pubKey = params.sm2PublicKey || (await ensureServerSm2PublicKey())
    const passwordCipher = encryptPasswordWithSm2(params.plainPassword, pubKey)

    const loginRes = await loginApi({
      userAccount: params.userAccount.trim(),
      passwordCipher,
      captchaKey: params.captchaKey,
      captchaCode: params.captchaCode.trim()
    })

    token.value = loginRes.accessToken
    setStoredToken(loginRes.accessToken)
    profileLoaded.value = false
    dynamicRoutesReady.value = false

    try {
      await fetchCurrentUser()
    } catch (err) {
      // 拉取用户档案失败时立即回滚半登录态，避免残留脏 Token 阻塞重试
      clearSession()
      throw err
    }
    return loginRes
  }

  /**
   * 拉取当前登录人基础信息、角色列表及权限码列表
   */
  async function fetchCurrentUser(): Promise<CurrentUserInfoVO> {
    const info = await getCurrentUserApi()
    userInfo.value = info
    profileLoaded.value = true
    return info
  }

  /**
   * 修改密码成功后清除前端强制改密标记，无需退出重登即可恢复正常访问
   */
  function markPasswordChanged(): void {
    if (userInfo.value) {
      userInfo.value = {
        ...userInfo.value,
        passwordChangeRequired: false
      }
    }
  }

  /**
   * 仅清空本地会话凭证（用于 401 失效或 SSE 强制下线清理）
   */
  function clearSession(): void {
    token.value = ''
    userInfo.value = null
    profileLoaded.value = false
    dynamicRoutesReady.value = false
    setStoredToken('')
  }

  function setDynamicRoutesReady(ready: boolean): void {
    dynamicRoutesReady.value = ready
  }

  /**
   * 主动退出登录：通知后端销毁服务端会话并清理前端状态
   */
  async function logout(): Promise<void> {
    try {
      if (token.value) {
        await logoutApi()
      }
    } catch {
      // 忽略登出时后端会话已过期的错误
    } finally {
      clearSession()
    }
  }

  function setPublicSiteName(name?: string): void {
    if (name && name.trim()) {
      publicSiteName.value = name.trim()
    }
  }

  return {
    token,
    userInfo,
    profileLoaded,
    dynamicRoutesReady,
    isLoggedIn,
    isSuperAdmin,
    isBuiltinSuperAdmin,
    isSecurityGrantAdmin,
    isDataScopeAll,
    dataScopeDeptIdSet,
    passwordChangeRequired,
    siteName,
    menus,
    hasPerm,
    loginWithAccount,
    fetchCurrentUser,
    markPasswordChanged,
    setDynamicRoutesReady,
    setPublicSiteName,
    clearSession,
    logout
  }
})
