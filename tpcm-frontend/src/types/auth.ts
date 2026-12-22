/**
 * 认证、个人中心与动态菜单权限类型定义
 */

/** 算术图形验证码、SM2 公钥与当前平台名称响应 */
export interface CaptchaVO {
  captchaKey: string
  imageBase64: string
  sm2PublicKey: string
  siteName?: string
}

/** 登录请求入参（passwordCipher 为 SM2 加密后的 "时间戳|明文密码" 密文） */
export interface LoginRequestDTO {
  userAccount: string
  passwordCipher: string
  captchaKey: string
  captchaCode: string
}

/** 登录成功返回凭证 */
export interface LoginResultVO {
  accessToken: string
  expireMinutes: number
  /** 是否触发首次登录或密码超期强制改密拦截 */
  passwordChangeRequired: boolean
  /** 距离密码过期不足预警天数时返回剩余天数，否则为 null */
  passwordExpireWarnDays: string | number | null
}

export interface MenuTreeVO {
  id: string
  parentId: string
  menuName: string
  /** 1-目录，2-页面菜单，3-功能按钮 */
  menuType: 1 | 2 | 3 | number
  permCode?: string
  licenseModule?: string
  routePath?: string
  componentPath?: string
  iconName?: string
  visibleFlag?: number
  sortOrder?: number
  statusFlag?: number
  remarkText?: string
  children?: MenuTreeVO[]
}

export interface MenuSaveDTO {
  id?: string
  parentId?: string
  menuName: string
  menuType: 1 | 2 | 3 | number
  permCode?: string
  licenseModule?: string
  routePath?: string
  componentPath?: string
  iconName?: string
  visibleFlag: number
  sortOrder: number
  statusFlag: number
  remarkText?: string
}

/** 当前登录人详情、分层身份、行级数据权限范围、权限集合及后端下发的动态菜单树 */
export interface CurrentUserInfoVO {
  userId: string
  deptId?: string | null
  deptName?: string | null
  userAccount: string
  userName: string
  phoneNumber?: string
  emailAddress?: string
  avatarUrl?: string
  superAdmin: boolean
  /** 是否为 L0 内置创世超管（admin + super_admin） */
  builtinSuperAdmin?: boolean
  /** 是否为专职安全授权官（内置 sec_admin 或拥有全套角色授权核心权限） */
  securityGrantAdmin?: boolean
  /** 是否拥有全部数据权限（用于前端表单联动，后端仍强制校验） */
  dataScopeAll?: boolean
  /** 非全部数据权限时可管理的部门 ID 集合 */
  dataScopeDeptIds?: string[]
  passwordChangeRequired: boolean
  roleCodes: string[]
  roleNames?: string[]
  permCodes: string[]
  menus: MenuTreeVO[]
  siteName?: string
}

/** 个人修改密码请求入参 */
export interface ChangePasswordDTO {
  oldPasswordCipher: string
  newPasswordCipher: string
}

/** 个人基本资料修改入参 */
export interface ProfileUpdateDTO {
  userName: string
  phoneNumber?: string
  emailAddress?: string
  avatarUrl?: string
}
