import axios, { type AxiosInstance, type AxiosProgressEvent, type AxiosRequestConfig, type AxiosResponse } from 'axios'
import { ElMessage, ElMessageBox } from 'element-plus'
import type { ApiResult } from '@/types/api'
import { getStorageText, setStorageText } from './storage'

declare module 'axios' {
  export interface AxiosRequestConfig {
    /** 静默跳过非 401/4011 的全局错误弹窗（供升级重启期间的后台轮询等场景使用） */
    silentError?: boolean
  }
}

/**
 * 全局统一 HTTP 请求封装（基于 Axios）
 * 核心职责：
 * 1. 通过环境变量 VITE_API_BASE_URL 统一收口后端接口前缀（默认 /tpcm）；
 * 2. 自动从本地会话读取单 Token，注入标准请求头 Authorization: Bearer <token>；
 * 3. 统一解包后端 { code, message, data, traceId, timestamp } 响应结构；
 * 4. 拦截 401（登录过期/未认证，带防抖确认框）与 4011（口令超期/首次登录强制改密跳转）；
 * 5. 提供类型安全的 get/post/put/delete/upload 及一次性幂等头辅助方法。
 */

export const API_BASE_URL = (import.meta.env.VITE_API_BASE_URL || '/tpcm').replace(/\/+$/, '')

export const TOKEN_STORAGE_KEY = 'tpcm_access_token'

/** 读取本地持久化 Token（容错处理受限存储环境） */
export function getStoredToken(): string {
  return getStorageText(TOKEN_STORAGE_KEY)
}

/** 保存或清除本地持久化 Token（容错处理受限存储环境） */
export function setStoredToken(token: string): void {
  setStorageText(TOKEN_STORAGE_KEY, token)
}

/**
 * 外部注入的会话失效与路由跳转钩子（由 main.ts 初始化注入，避免 request <-> store <-> router 循环依赖）
 */
interface AuthNavigationHooks {
  onUnauthorized: () => void
  onForcePasswordChange: () => void
}

let authHooks: AuthNavigationHooks = {
  onUnauthorized: () => {
    setStoredToken('')
    window.location.href = '/login'
  },
  onForcePasswordChange: () => {
    window.location.href = '/profile?forcePwd=1'
  }
}

export function registerRequestAuthHooks(hooks: AuthNavigationHooks): void {
  authHooks = hooks
}

/** 防止并发多个请求同时 401 时重复弹出多个确认框 */
let isUnauthorizedDialogShowing = false

/** 防止并发请求同时触发多次 4011 提示 */
let lastForcePwdNotifyTime = 0

/**
 * 统一处理业务非 200 状态码（无论是 HTTP 200 返回还是 HTTP 4xx/5xx 返回）
 */
export function handleBusinessError(
  code: number,
  message?: string,
  requestUrl?: string,
  silentError = false
): void {
  // 1. 登录态失效或尚未登录：防抖弹窗引导重新登录
  if (code === 401) {
    // 路由守卫校验 /auth/me 或退出登录 /auth/logout 遇到 401 时静默交由调用方回跳 /login，避免在登录页残留孤儿弹窗
    const isSilentAuthLifecycleUrl =
      typeof requestUrl === 'string' && (/\/auth\/me(?:\?|$)/.test(requestUrl) || /\/auth\/logout(?:\?|$)/.test(requestUrl))
    if (isSilentAuthLifecycleUrl || window.location.pathname === '/login') {
      setStoredToken('')
      return
    }
    if (!isUnauthorizedDialogShowing) {
      isUnauthorizedDialogShowing = true
      ElMessageBox.confirm(
        message || '当前登录状态已过期或已在其他终端退出，请重新登录。',
        '登录状态失效',
        {
          confirmButtonText: '重新登录',
          cancelButtonText: '留在本页',
          type: 'warning',
          closeOnClickModal: false
        }
      )
        .then(() => {
          authHooks.onUnauthorized()
        })
        .catch(() => {
          // 用户取消时仅关闭弹窗
        })
        .finally(() => {
          isUnauthorizedDialogShowing = false
        })
    }
    return
  }

  // 2. 口令超期或首次登录/重置后强制改密拦截：引导前往个人中心改密
  if (code === 4011) {
    const now = Date.now()
    if (now - lastForcePwdNotifyTime > 2000) {
      lastForcePwdNotifyTime = now
      ElMessage.warning(message || '您的密码已超出有效周期或需首次修改，请先完成密码修改')
    }
    authHooks.onForcePasswordChange()
    return
  }

  // 3. 其他受控业务提示（如 400 参数校验、403 无权限、409 唯一约束冲突、4291 防重复提交等）
  if (silentError) {
    return
  }
  ElMessage.error(message || '请求处理失败，请稍后重试')
}

const service: AxiosInstance = axios.create({
  baseURL: API_BASE_URL,
  timeout: 20000,
  headers: {
    'Content-Type': 'application/json;charset=UTF-8'
  }
})

// 请求拦截器：注入 Bearer Token
service.interceptors.request.use(
  (config) => {
    const token = getStoredToken()
    if (token && config.headers) {
      config.headers.Authorization = `Bearer ${token}`
    }
    return config
  },
  (error) => Promise.reject(error)
)

export interface BusinessError extends Error {
  code?: number
  data?: unknown
}

function createBusinessError(code: number, message: string, data?: unknown): BusinessError {
  const err = new Error(message) as BusinessError
  err.code = code
  err.data = data
  return err
}

// 响应拦截器：统一解包 ApiResult<T>
service.interceptors.response.use(
  (response: AxiosResponse<ApiResult<unknown>>) => {
    const res = response.data
    // 若非标准 JSON 对象（如文件流），直接原样返回
    if (!res || typeof res.code !== 'number') {
      return response as unknown as AxiosResponse
    }
    if (res.code === 200) {
      return res.data as unknown as AxiosResponse
    }
    handleBusinessError(
      res.code,
      res.message,
      response.config?.url,
      Boolean(response.config?.silentError)
    )
    return Promise.reject(createBusinessError(res.code, res.message || '业务请求失败', res.data))
  },
  (error) => {
    // 主动取消的请求（AbortController / CancelToken）静默透传，不误弹“canceled”错误提示
    if (axios.isCancel(error) || error?.code === 'ERR_CANCELED') {
      return Promise.reject(error)
    }
    const reqUrl = error?.config?.url as string | undefined
    const silentError = Boolean(error?.config?.silentError)
    // 优先解析后端 SecurityFilter 或 GlobalExceptionHandler 返回的标准 JSON ApiResult
    const errData = error?.response?.data as Partial<ApiResult<unknown>> | undefined
    if (errData && typeof errData.code === 'number') {
      handleBusinessError(errData.code, errData.message, reqUrl, silentError)
      return Promise.reject(createBusinessError(errData.code, errData.message || '请求失败', errData.data))
    }

    const status = error?.response?.status as number | undefined
    if (status === 401) {
      handleBusinessError(401, '登录状态已失效，请重新登录', reqUrl, silentError)
    } else if (silentError) {
      return Promise.reject(error)
    } else if (status === 403) {
      ElMessage.error('抱歉，您没有执行该操作的权限')
    } else if (status === 404) {
      ElMessage.error('请求的后端接口不存在 (404)')
    } else if (error?.code === 'ECONNABORTED') {
      ElMessage.error('接口请求超时，请检查网络或稍后重试')
    } else {
      ElMessage.error(error?.message || '网络连接异常，请确认后端服务已启动')
    }
    return Promise.reject(error)
  }
)

/**
 * 类型安全的请求快捷方法（返回值直接为解包后的 data 类型 T）
 */
export const http = {
  get<T>(url: string, params?: object, config?: AxiosRequestConfig): Promise<T> {
    return service.get(url, { params, ...config }) as Promise<T>
  },
  post<T>(url: string, data?: unknown, config?: AxiosRequestConfig): Promise<T> {
    return service.post(url, data, config) as Promise<T>
  },
  put<T>(url: string, data?: unknown, config?: AxiosRequestConfig): Promise<T> {
    return service.put(url, data, config) as Promise<T>
  },
  delete<T>(url: string, params?: object, config?: AxiosRequestConfig): Promise<T> {
    return service.delete(url, { params, ...config }) as Promise<T>
  },
  /**
   * 通用 multipart/form-data 文件上传快捷方法（支持实时上传进度回调）
   */
  upload<T>(
    url: string,
    formData: FormData,
    onProgress?: (percent: number, event: AxiosProgressEvent) => void,
    config?: AxiosRequestConfig
  ): Promise<T> {
    return service.post(url, formData, {
      ...config,
      timeout: config?.timeout ?? 120000,
      headers: {
        ...(config?.headers || {}),
        'Content-Type': 'multipart/form-data'
      },
      onUploadProgress: (event) => {
        if (onProgress && event.total && event.total > 0) {
          onProgress(Math.min(100, Math.round((event.loaded * 100) / event.total)), event)
        }
        config?.onUploadProgress?.(event)
      }
    }) as Promise<T>
  },
  rawInstance: service
}

/**
 * 构造携带一次性幂等令牌（X-Idempotent-Token）的请求配置
 * 配合后端 @Idempotent(mode = Mode.TOKEN) 注解使用
 */
export function withIdempotentToken(
  token: string,
  config?: AxiosRequestConfig
): AxiosRequestConfig {
  return {
    ...config,
    headers: {
      ...(config?.headers || {}),
      'X-Idempotent-Token': token
    }
  }
}

export default http
