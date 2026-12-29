/**
 * 系统核心管理模块（部门、用户、角色、字典、参数、OpenAPI、审计、定时任务、监控）类型定义
 */
import type { PageQuery } from './common'

/* ==================== 1. 组织部门与用户管理 ==================== */

export interface DeptTreeVO {
  id: string
  parentId: string
  ancestors?: string
  deptName: string
  leaderUserId?: string | null
  leaderUserName?: string | null
  phoneNumber?: string
  sortOrder: number
  statusFlag: number
  remarkText?: string
  createTime?: string
  children?: DeptTreeVO[]
}

export interface DeptSaveDTO {
  id?: string
  parentId?: string
  deptName: string
  leaderUserId?: string | null
  phoneNumber?: string
  sortOrder: number
  statusFlag: number
  remarkText?: string
}

export interface UserQueryDTO extends PageQuery {
  keyword?: string
  statusFlag?: number
  deptId?: string
}

export interface UserSaveDTO {
  id?: string
  deptId?: string | null
  userAccount: string
  userName: string
  /** 新增用户自定义密码（SM2 密文），使用系统默认初始密码或修改用户时留空 */
  passwordCipher?: string
  /** 新增用户时是否使用系统参数配置的默认初始密码 */
  useDefaultPassword?: boolean
  phoneNumber?: string
  emailAddress?: string
  statusFlag: number
  remarkText?: string
  roleIds: string[]
}

export interface UserResetPwdDTO {
  userId: string
}

export interface UserVO {
  id: string
  deptId?: string | null
  deptName?: string | null
  userAccount: string
  userName: string
  phoneNumber?: string
  emailAddress?: string
  statusFlag: number
  pwdErrorCount?: number
  lockExpireTime?: string
  locked: boolean
  online: boolean
  lastLoginIp?: string
  lastLoginTime?: string
  createTime?: string
  remarkText?: string
  roleIds: string[]
  roleNames: string[]
}

/* ==================== 2. 角色与三级权限树 ==================== */

export interface RoleInfoVO {
  id: string
  roleCode: string
  roleName: string
  /** 数据权限范围：1-全部，2-自定义部门，3-本部门及以下，4-仅本部门，5-仅本人 */
  dataScope?: number
  sortOrder: number
  statusFlag: number
  /** 1-系统内置角色（防误删），0-自定义角色 */
  builtinFlag?: number
  remarkText?: string
  createTime?: string
}

export interface RoleSaveDTO {
  id?: string
  roleCode: string
  roleName: string
  dataScope: number
  deptIds?: string[]
  sortOrder: number
  statusFlag: number
  remarkText?: string
}

export interface RoleGrantPermDTO {
  roleId: string
  permIds: string[]
}

/** 三级权限树节点：1-模块目录 -> 2-页面菜单 -> 3-功能按钮 */
export interface PermTreeVO {
  id: string
  parentId: string
  permName: string
  permType: 1 | 2 | 3 | number
  permCode?: string
  routePath?: string
  iconName?: string
  sortOrder?: number
  children?: PermTreeVO[]
}

/* ==================== 3. 数据字典管理 ==================== */

export interface DictTypeVO {
  id: string
  dictCode: string
  dictName: string
  statusFlag: number
  builtinFlag?: number
  remarkText?: string
  createTime?: string
}

export interface DictTypeSaveDTO {
  id?: string
  dictCode: string
  dictName: string
  statusFlag: number
  remarkText?: string
}

export type DictTagStyle = 'primary' | 'success' | 'warning' | 'danger' | 'info'

export interface DictItemVO {
  id: string
  dictCode: string
  itemLabel: string
  itemValue: string
  tagStyle: DictTagStyle | string
  sortOrder: number
  statusFlag: number
  builtinFlag?: number
  remarkText?: string
}

export interface DictItemSaveDTO {
  id?: string
  dictCode: string
  itemLabel: string
  itemValue: string
  tagStyle: string
  sortOrder: number
  statusFlag: number
  remarkText?: string
}

/** 运行时字典快照（含父类型启停状态与全量字典项，兼顾选值与历史回显） */
export interface DictRuntimeVO {
  dictCode: string
  typeEnabled: boolean
  items: DictItemVO[]
}

/* ==================== 4. 安全与系统参数配置 ==================== */

/** 语义化口令与会话安全策略表单配置 */
export interface SecurityPolicyDTO {
  /** 密码有效周期（天，0 代表永不过期） */
  passwordCycleDays: number
  /** 密码临期提前预警天数 */
  passwordWarnDays: number
  /** 密码连续输错触发锁定的次数 */
  passwordMaxRetryCount: number
  /** 密码锁定持续时长（分钟） */
  passwordLockMinutes: number
  /** 单 Token 无操作最大空闲有效时长（分钟） */
  tokenExpireMinutes: number
  /** 单 Token 绝对最大在线时长（分钟，0 代表不限制绝对上限） */
  tokenAbsoluteExpireMinutes: number
  /** 活跃操作是否自动顺延 Token 有效期 */
  tokenIdleRenewal: boolean
  /** 同账号是否仅允许单处登录（true-后登踢前登，false-允许多端共存） */
  tokenSingleLogin?: boolean
  /** 系统平台展示标题 */
  siteName: string
  /** 新建用户默认初始密码 */
  defaultInitPassword?: string
}

/** 通用系统扩展参数项 */
export interface ConfigParamVO {
  id: string
  configKey: string
  configName: string
  configValue: string
  configGroup?: string
  builtinFlag?: number
  remarkText?: string
  updateTime?: string
}

export interface ConfigParamSaveDTO {
  id?: string
  configKey: string
  configName: string
  configValue: string
  remarkText?: string
}

/* ==================== 5. 第三方应用凭证 (OpenAPI) ==================== */

export interface OpenApiScopeVO {
  permCode: string
  httpMethod: string
  path: string
  desc: string
}

export interface OpenAppSaveDTO {
  id?: string
  /** 唯一必填项：第三方应用名称 */
  appName: string
  /** 选填：来源 IP/CIDR 白名单，多个用逗号分隔，留空代表不限制 */
  ipWhitelist?: string
  /** 选填：允许访问的 OpenAPI 权限码，多个用逗号分隔；填 * 放行全部接口，留空默认拒绝带 Scope 要求的接口 */
  permCodes?: string
  /** 选填：每秒最大请求数 QPS，留空或 0 代表不单独限流 */
  rateLimitQps?: number | null
  /** 选填：凭证过期时间（yyyy-MM-dd HH:mm:ss），留空代表长期有效 */
  expireTime?: string | null
  statusFlag: number
  remarkText?: string
}

export interface OpenAppVO {
  id: string
  appKey: string
  appName: string
  /** 后端自动脱敏后的密钥预览 */
  appSecretPreview: string
  ipWhitelist?: string
  permCodes?: string
  rateLimitQps?: number | null
  expireTime?: string | null
  statusFlag: number
  remarkText?: string
  createTime?: string
}

/** 新建凭证或轮换密钥后一次性返回的明文密钥结果 */
export interface OpenAppCredentialResultVO {
  id: string
  appName: string
  appKey: string
  plainAppSecret: string
}

/* ==================== 6. 安全审计日志 ==================== */

export interface OperAuditQueryDTO extends PageQuery {
  moduleTitle?: string
  operUserName?: string
  resultStatus?: number
  startTime?: string
  endTime?: string
}

export interface OperAuditVO {
  id: string
  traceId: string
  moduleTitle: string
  actionType: string
  httpMethod: string
  requestUri: string
  operUserId?: string
  operUserName: string
  clientIp: string
  requestParam?: string
  resultStatus: number
  costMillis: string | number
  errorMsg?: string
  operTime: string
}

export interface LoginAuditQueryDTO extends PageQuery {
  userAccount?: string
  eventType?: string
  resultStatus?: number
}

export interface LoginAuditVO {
  id: string
  traceId: string
  userAccount: string
  eventType: string
  clientIp: string
  userAgent?: string
  resultStatus: number
  detailMsg?: string
  eventTime: string
}

/* ==================== 7. 定时任务受控运维 ==================== */

export interface ScheduleJobVO {
  id: string
  jobCode: string
  jobName: string
  jobGroup: string
  /** 后端固定处理器 Bean 名称（仅只读展示） */
  handlerName: string
  jobParams?: string | null
  triggerType: 'CRON' | 'FIXED_RATE' | string
  cronExpression?: string | null
  intervalMillis?: string | number | null
  concurrentFlag: number
  misfirePolicy: number
  retryMaxCount: number
  jobStatus: number
  runtimeState: string
  nextFireTime?: string | null
  lastRunTime?: string | null
  lastExecStatus?: number | null
  lastCostMillis?: string | number | null
  lastErrorMsg?: string | null
  remarkText?: string | null
  updateTime?: string
}

export interface ScheduleJobUpdateDTO {
  jobName: string
  cronExpression?: string
  intervalMillis?: number
  jobParams?: string
  concurrentFlag: number
  misfirePolicy: number
  retryMaxCount: number
  remarkText?: string
}

/* ==================== 8. 数据库连接池监控 ==================== */

export interface SlowSqlRecord {
  sqlSummary: string
  costMillis: string | number
  traceId?: string
  occurredTime: string
}

export interface DbPoolMetricsVO {
  poolType: string
  poolName?: string
  maximumPoolSize?: number
  minimumIdle?: number
  activeConnections?: number
  idleConnections?: number
  totalConnections?: number
  threadsAwaitingConnection?: number
  databaseProductName?: string
  databaseProductVersion?: string
  recentSlowSqlCount: number
  recentSlowSqlList: SlowSqlRecord[]
}
