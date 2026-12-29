/** 系统预置数据字典编码常量（集中收口，避免业务页面散落魔法字符串） */
export const DICT_CODE = {
  COMMON_STATUS: 'sys_common_status',
  EXEC_RESULT: 'sys_exec_result',
  AUDIT_ACTION: 'sys_audit_action',
  LOGIN_EVENT: 'sys_login_event'
} as const

export const BUILTIN_DICT_CODES: ReadonlySet<string> = new Set([
  DICT_CODE.COMMON_STATUS,
  DICT_CODE.EXEC_RESULT,
  DICT_CODE.AUDIT_ACTION,
  DICT_CODE.LOGIN_EVENT
])
