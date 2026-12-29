<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox, type ElTree, type FormInstance, type FormRules } from 'element-plus'
import { Download, Plus, Refresh, Search } from '@element-plus/icons-vue'
import { ensureServerSm2PublicKey } from '@/api/auth'
import { getDeptTreeApi } from '@/api/dept'
import { getEnabledRolesApi } from '@/api/role'
import {
  createUserApi,
  deleteUserApi,
  exportUsersExcelApi,
  getUserPageApi,
  kickUserApi,
  resetUserPasswordApi,
  unlockUserApi,
  updateUserApi
} from '@/api/user'
import DictSelect from '@/components/DictSelect.vue'
import DictTag from '@/components/DictTag.vue'
import TablePagination from '@/components/TablePagination.vue'
import { useTable } from '@/composables/useTable'
import { useAuthStore } from '@/stores/auth'
import { encryptPasswordWithSm2, STRONG_PASSWORD_TIP, validateStrongPassword } from '@/utils/crypto'
import { createOptionalRule, isEmail, isMobile, REGEX_PATTERNS } from '@/utils/validate'
import type { DeptTreeVO, RoleInfoVO, UserQueryDTO, UserVO } from '@/types/api'

/**
 * 用户管理页面（含左侧组织部门树联动筛选、多角色绑定与数据权限自动生效）
 */

const BUILTIN_PROTECTED_ACCOUNTS = new Set(['admin', 'sysadmin', 'secadmin', 'audadmin'])
function isBuiltinAccount(account?: string): boolean {
  return Boolean(account && BUILTIN_PROTECTED_ACCOUNTS.has(account.toLowerCase()))
}

const authStore = useAuthStore()
const currentLoginUserId = computed(() => String(authStore.userInfo?.userId || ''))
const canAssignRole = computed(() => authStore.hasPerm('sys:user:assign-role'))
const isEditingSelf = computed(
  () => isEdit.value && Boolean(userForm.id) && String(userForm.id) === currentLoginUserId.value
)
/** 编辑内置受保护账号或自身账号时禁止停用状态，与后端前置校验保持一致 */
const isEditingProtectedUser = computed(
  () => isEdit.value && (isBuiltinAccount(userForm.userAccount) || isEditingSelf.value)
)
/** 非超管不可维护其他系统内置账号（sysadmin/secadmin/audadmin） */
function isBuiltinLockedForOperator(row: UserVO): boolean {
  return (
    !authStore.isSuperAdmin &&
    isBuiltinAccount(row.userAccount) &&
    String(row.id) !== currentLoginUserId.value
  )
}

const exporting = ref(false)
const roleOptions = ref<RoleInfoVO[]>([])
const extraRoleOptions = ref<Array<{ id: string; label: string; disabled: boolean }>>([])
const deptTree = ref<DeptTreeVO[]>([])
const extraDeptNode = ref<DeptTreeVO | null>(null)
const deptTreeRef = ref<InstanceType<typeof ElTree>>()

const dialogDeptTree = computed<Array<DeptTreeVO & { disabled?: boolean }>>(() => {
  const baseTree = (() => {
    if (!extraDeptNode.value) return deptTree.value
    const existsInTree = (nodes: DeptTreeVO[], id: string): boolean =>
      nodes.some((n) => n.id === id || (n.children ? existsInTree(n.children, id) : false))
    if (existsInTree(deptTree.value, extraDeptNode.value.id)) {
      return deptTree.value
    }
    return [...deptTree.value, extraDeptNode.value]
  })()

  if (authStore.isDataScopeAll) {
    return baseTree
  }
  const allowed = authStore.dataScopeDeptIdSet
  const selfDeptId = isEditingSelf.value && userForm.deptId ? String(userForm.deptId) : ''
  const markScope = (nodes: DeptTreeVO[]): Array<DeptTreeVO & { disabled?: boolean }> =>
    nodes.map((n) => ({
      ...n,
      disabled: !allowed.has(String(n.id)) && String(n.id) !== selfDeptId,
      children: n.children ? markScope(n.children) : undefined
    }))
  return markScope(baseTree)
})

const superAdminRoleId = computed<string | undefined>(
  () => roleOptions.value.find((r) => r.roleCode === 'super_admin')?.id
)

const isSuperAdminRoleSelected = computed<boolean>(() =>
  Boolean(superAdminRoleId.value && userForm.roleIds.includes(superAdminRoleId.value))
)

const mergedRoleOptions = computed(() => {
  const superId = superAdminRoleId.value
  const lockOthers = isSuperAdminRoleSelected.value
  const base = roleOptions.value.map((r) => ({
    id: r.id,
    label: `${r.roleName} (${r.roleCode})`,
    disabled: Boolean(lockOthers && superId && r.id !== superId)
  }))
  const existingIds = new Set(base.map((item) => item.id))
  const extras = extraRoleOptions.value.filter((item) => !existingIds.has(item.id))
  return [...base, ...extras]
})

function handleRoleSelectionChange(values: string[]): void {
  const superId = superAdminRoleId.value
  if (superId && values.includes(superId) && values.length > 1) {
    userForm.roleIds = [superId]
  }
}

const {
  loading,
  tableData,
  total,
  queryParams,
  loadData: fetchPage,
  handleSearch,
  handleReset: resetTableQuery,
  handleAfterDelete
} = useTable<UserVO, UserQueryDTO>(getUserPageApi, () => ({
  pageNum: 1,
  pageSize: 10,
  keyword: '',
  statusFlag: undefined,
  deptId: undefined
}))

function handleResetQuery(): void {
  deptTreeRef.value?.setCurrentKey(undefined)
  void resetTableQuery()
}

/* ---------------- 新增/编辑用户弹窗 ---------------- */
const dialogVisible = ref(false)
const isEdit = ref(false)
const saving = ref(false)
const userFormRef = ref<FormInstance>()

const userForm = reactive({
  id: '' as string | undefined,
  deptId: undefined as string | undefined,
  userAccount: '',
  userName: '',
  useDefaultPassword: true,
  plainPassword: '',
  phoneNumber: '',
  emailAddress: '',
  statusFlag: 1,
  roleIds: [] as string[],
  remarkText: ''
})

const userRules = computed<FormRules>(() => ({
  userAccount: [
    { required: true, message: '请输入登录账号', trigger: 'blur' },
    {
      pattern: REGEX_PATTERNS.USERNAME,
      message: '账号需以字母开头，3~32 位字母、数字、下划线、短横线或点号',
      trigger: 'blur'
    }
  ],
  userName: [{ required: true, message: '请输入用户姓名', trigger: 'blur' }],
  deptId: [{ required: true, message: '请选择所属部门', trigger: 'change' }],
  plainPassword:
    isEdit.value || userForm.useDefaultPassword
      ? []
      : [
          { required: true, message: '请输入初始密码', trigger: 'blur' },
          {
            validator: (_rule, value: string, callback) => {
              const err = validateStrongPassword(value, userForm.userAccount)
              callback(err ? new Error(err) : undefined)
            },
            trigger: 'blur'
          }
        ],
  phoneNumber: [createOptionalRule(isMobile, '请输入正确的 11 位中国大陆手机号')],
  emailAddress: [createOptionalRule(isEmail, '请输入正确的电子邮箱地址')]
}))

async function loadRoleOptions(): Promise<void> {
  try {
    roleOptions.value = await getEnabledRolesApi()
  } catch {
    roleOptions.value = []
  }
}

async function loadDeptTree(): Promise<void> {
  try {
    deptTree.value = (await getDeptTreeApi({ statusFlag: 1 })) || []
  } catch {
    deptTree.value = []
  }
}

function handleDeptNodeClick(dept: DeptTreeVO): void {
  queryParams.deptId = dept.id
  void handleSearch()
}

function clearDeptFilter(): void {
  queryParams.deptId = undefined
  deptTreeRef.value?.setCurrentKey(undefined)
  void handleSearch()
}

function openCreateDialog(): void {
  isEdit.value = false
  extraRoleOptions.value = []
  extraDeptNode.value = null
  userForm.id = undefined
  const defaultScopedDept =
    !authStore.isDataScopeAll &&
    authStore.userInfo?.deptId &&
    authStore.dataScopeDeptIdSet.has(String(authStore.userInfo.deptId))
      ? String(authStore.userInfo.deptId)
      : undefined
  userForm.deptId = queryParams.deptId || defaultScopedDept
  userForm.userAccount = ''
  userForm.userName = ''
  userForm.useDefaultPassword = true
  userForm.plainPassword = ''
  userForm.phoneNumber = ''
  userForm.emailAddress = ''
  userForm.statusFlag = 1
  userForm.roleIds = []
  userForm.remarkText = ''
  dialogVisible.value = true
}

function openEditDialog(row: UserVO): void {
  isEdit.value = true
  // 补齐当前不在可分配下拉选项中的角色回显（如编辑自身时的 super_admin，或已停用/超范围角色），避免露出 19 位雪花 ID
  const ids = row.roleIds || []
  const names = row.roleNames || []
  const editingSelf = String(row.id) === currentLoginUserId.value
  extraRoleOptions.value = ids.map((id, idx) => ({
    id,
    label: editingSelf ? names[idx] || id : `${names[idx] || id} (不可分配)`,
    disabled: true
  }))
  extraDeptNode.value = row.deptId
    ? {
        id: row.deptId,
        parentId: '0',
        deptName: `${row.deptName || row.deptId} (已停用)`,
        statusFlag: 0,
        sortOrder: 999
      }
    : null
  userForm.id = row.id
  userForm.deptId = row.deptId || undefined
  userForm.userAccount = row.userAccount
  userForm.userName = row.userName
  userForm.plainPassword = ''
  userForm.phoneNumber = row.phoneNumber || ''
  userForm.emailAddress = row.emailAddress || ''
  userForm.statusFlag = row.statusFlag
  userForm.roleIds = [...ids]
  userForm.remarkText = row.remarkText || ''
  dialogVisible.value = true
}

async function handleSubmitUser(): Promise<void> {
  if (!userFormRef.value) return
  const valid = await userFormRef.value.validate().catch(() => false)
  if (!valid) return

  if (canAssignRole.value && userForm.roleIds.length === 0) {
    try {
      await ElMessageBox.confirm(
        '当前尚未为该用户分配任何角色，用户登录后将无业务菜单权限，确定继续保存吗？',
        '未分配角色提示',
        {
          type: 'warning',
          confirmButtonText: '继续保存',
          cancelButtonText: '返回选择'
        }
      )
    } catch {
      return
    }
  }

  saving.value = true
  try {
    let passwordCipher: string | undefined
    if (!isEdit.value && !userForm.useDefaultPassword && userForm.plainPassword) {
      const pubKey = await ensureServerSm2PublicKey()
      passwordCipher = encryptPasswordWithSm2(userForm.plainPassword, pubKey)
    }

    const payload = {
      id: userForm.id,
      deptId: userForm.deptId || null,
      userAccount: userForm.userAccount.trim(),
      userName: userForm.userName.trim(),
      useDefaultPassword: !isEdit.value && userForm.useDefaultPassword,
      passwordCipher,
      phoneNumber: userForm.phoneNumber.trim() || undefined,
      emailAddress: userForm.emailAddress.trim() || undefined,
      statusFlag: userForm.statusFlag,
      roleIds: canAssignRole.value || isEdit.value ? userForm.roleIds : [],
      remarkText: userForm.remarkText.trim()
    }

    if (isEdit.value) {
      await updateUserApi(payload)
      ElMessage.success('用户信息更新成功')
    } else {
      await createUserApi(payload)
      ElMessage.success('新增用户成功')
    }
    dialogVisible.value = false
    await fetchPage()
  } catch (err: unknown) {
    // 非 Axios 的本地 SM2 加密异常需主动提示，其余接口异常已由全局拦截器提示
    if (err instanceof Error && err.message.includes('SM2')) {
      ElMessage.error(err.message)
    }
  } finally {
    saving.value = false
  }
}

function handleResetPwd(row: UserVO): void {
  ElMessageBox.confirm(
    `确定将用户【${row.userName} (${row.userAccount})】的密码重置为系统默认初始密码吗？重置后该用户在线会话将被强制下线，下次登录须修改密码。`,
    '重置密码确认',
    {
      type: 'warning',
      confirmButtonText: '确认重置'
    }
  )
    .then(async () => {
      await resetUserPasswordApi({ userId: row.id })
      ElMessage.success('已重置为系统默认初始密码，该用户下次登录时须修改密码')
      await fetchPage()
    })
    .catch(() => {})
}

function handleUnlock(row: UserVO): void {
  ElMessageBox.confirm(`确定解除账号【${row.userAccount}】的密码错误锁定状态吗？`, '解除锁定', {
    type: 'warning'
  })
    .then(async () => {
      await unlockUserApi(row.id)
      ElMessage.success('账号锁定已解除')
      await fetchPage()
    })
    .catch(() => {})
}

function handleKick(row: UserVO): void {
  ElMessageBox.confirm(
    `确定强制踢出在线用户【${row.userName} (${row.userAccount})】吗？对方页面将立即收到下线通知。`,
    '强制下线确认',
    { type: 'warning' }
  )
    .then(async () => {
      await kickUserApi(row.id)
      ElMessage.success('已强制踢下线并发送实时通知')
      await fetchPage()
    })
    .catch(() => {})
}

function handleDelete(row: UserVO): void {
  ElMessageBox.confirm(`确定删除用户【${row.userName} (${row.userAccount})】吗？`, '删除确认', {
    type: 'warning',
    confirmButtonText: '确定删除'
  })
    .then(async () => {
      await deleteUserApi(row.id)
      ElMessage.success('用户删除成功')
      await handleAfterDelete(1)
    })
    .catch(() => {})
}

async function handleExport(): Promise<void> {
  exporting.value = true
  try {
    await exportUsersExcelApi(queryParams)
  } finally {
    exporting.value = false
  }
}

onMounted(() => {
  void loadDeptTree()
  void loadRoleOptions()
  void fetchPage()
})
</script>

<template>
  <div class="tpcm-page tpcm-page-full">
    <el-row :gutter="14" class="tpcm-split-row">
      <!-- 左侧：组织部门筛选树 -->
      <el-col :xs="24" :lg="5" class="tpcm-split-col">
        <div class="tpcm-card tpcm-card-fill">
          <div class="tpcm-toolbar" style="margin-bottom: 10px">
            <h3 class="tpcm-section-title" style="font-size: 14px">组织部门</h3>
            <el-button v-if="queryParams.deptId" link type="primary" size="small" @click="clearDeptFilter">
              查看全部
            </el-button>
          </div>
          <div class="tpcm-scroll-box">
            <el-tree
              ref="deptTreeRef"
              :data="deptTree"
              node-key="id"
              default-expand-all
              highlight-current
              :expand-on-click-node="false"
              :current-node-key="queryParams.deptId"
              :props="{ label: 'deptName', children: 'children' }"
              @node-click="handleDeptNodeClick"
            />
          </div>
        </div>
      </el-col>

      <!-- 右侧：用户检索栏与数据表 -->
      <el-col :xs="24" :lg="19" class="tpcm-split-col">
        <!-- 顶部检索与操作工具栏 -->
        <div class="tpcm-card tpcm-toolbar" style="margin-bottom: 14px">
      <div class="tpcm-toolbar-left">
        <el-input
          v-model="queryParams.keyword"
          placeholder="搜索登录账号 / 姓名 / 手机号"
          clearable
          style="width: 240px"
          @keyup.enter="handleSearch"
        />
        <DictSelect
          v-model="queryParams.statusFlag"
          code="sys_common_status"
          value-type="number"
          placeholder="账号状态"
          style="width: 140px"
          @change="handleSearch"
        />
        <el-button type="primary" :icon="Search" @click="handleSearch">查询</el-button>
        <el-button :icon="Refresh" @click="handleResetQuery">重置</el-button>
      </div>

      <div class="tpcm-toolbar-right">
        <el-button
          v-perm="'sys:user:create'"
          type="primary"
          :icon="Plus"
          @click="openCreateDialog"
        >
          新增用户
        </el-button>
        <el-button
          v-perm="'sys:user:export'"
          :icon="Download"
          :loading="exporting"
          @click="handleExport"
        >
          导出 Excel
        </el-button>
      </div>
    </div>

    <!-- 用户数据表格 -->
    <div class="tpcm-card tpcm-card-fill">
      <div class="tpcm-table-wrap">
        <el-table v-loading="loading" :data="tableData" border stripe height="100%">
        <el-table-column prop="userAccount" label="登录账号" min-width="135">
          <template #default="{ row }">
            <div style="display: flex; align-items: center; gap: 6px">
              <span class="tpcm-online-dot" :class="{ 'is-online': row.online }" />
              <strong>{{ row.userAccount }}</strong>
            </div>
          </template>
        </el-table-column>

        <el-table-column prop="userName" label="用户姓名" min-width="125" />

        <el-table-column prop="deptName" label="所属部门" min-width="115">
          <template #default="{ row }">{{ row.deptName || '-' }}</template>
        </el-table-column>

        <el-table-column label="所属角色" min-width="150">
          <template #default="{ row }">
            <template v-if="row.roleNames && row.roleNames.length">
              <el-tag
                v-for="rName in row.roleNames"
                :key="rName"
                size="small"
                effect="plain"
                style="margin: 2px 4px 2px 0"
              >
                {{ rName }}
              </el-tag>
            </template>
            <span v-else class="tpcm-section-desc">未绑定角色</span>
          </template>
        </el-table-column>

        <el-table-column prop="phoneNumber" label="联系电话" min-width="125">
          <template #default="{ row }">{{ row.phoneNumber || '-' }}</template>
        </el-table-column>

        <el-table-column label="会话与安全状态" min-width="155">
          <template #default="{ row }">
            <DictTag
              code="sys_common_status"
              :value="row.statusFlag"
              :fallback-label="row.statusFlag === 1 ? '正常启用' : '已停用'"
              :fallback-type="row.statusFlag === 1 ? 'success' : 'danger'"
            />
            <el-tag v-if="row.locked" type="warning" size="small" style="margin-left: 6px">
              密码错误锁定中
            </el-tag>
            <el-tag
              v-else-if="row.online"
              type="primary"
              effect="plain"
              size="small"
              style="margin-left: 6px"
            >
              在线
            </el-tag>
          </template>
        </el-table-column>

        <el-table-column prop="lastLoginTime" label="最近登录时间" width="168">
          <template #default="{ row }">{{ row.lastLoginTime || '-' }}</template>
        </el-table-column>

        <el-table-column label="操作" width="235" fixed="right">
          <template #default="{ row }">
            <template v-if="row.userAccount === 'admin'">
              <el-tag type="info" size="small" effect="plain">创世超管受保护</el-tag>
              <el-button
                v-if="row.locked"
                v-perm="'sys:user:unlock'"
                type="warning"
                link
                size="small"
                style="margin-left: 8px"
                @click="handleUnlock(row)"
              >
                解锁
              </el-button>
            </template>
            <template v-else-if="isBuiltinLockedForOperator(row)">
              <el-tag type="info" size="small" effect="plain">内置受保护</el-tag>
            </template>
            <template v-else>
              <el-button
                v-perm="'sys:user:update'"
                type="primary"
                link
                size="small"
                @click="openEditDialog(row)"
              >
                编辑
              </el-button>
              <el-button
                v-if="String(row.id) !== currentLoginUserId"
                v-perm="'sys:user:reset-pwd'"
                type="primary"
                link
                size="small"
                @click="handleResetPwd(row)"
              >
                重置密码
              </el-button>
              <el-button
                v-if="row.locked"
                v-perm="'sys:user:unlock'"
                type="warning"
                link
                size="small"
                @click="handleUnlock(row)"
              >
                解锁
              </el-button>
              <el-button
                v-if="row.online && String(row.id) !== currentLoginUserId"
                v-perm="'sys:user:kick'"
                type="warning"
                link
                size="small"
                @click="handleKick(row)"
              >
                踢下线
              </el-button>
              <el-button
                v-if="String(row.id) !== currentLoginUserId && !isBuiltinAccount(row.userAccount)"
                v-perm="'sys:user:delete'"
                type="danger"
                link
                size="small"
                @click="handleDelete(row)"
              >
                删除
              </el-button>
            </template>
          </template>
        </el-table-column>
      </el-table>
      </div>

      <TablePagination
        v-model:page-num="queryParams.pageNum"
        v-model:page-size="queryParams.pageSize"
        :total="total"
        @change="fetchPage"
      />
    </div>
      </el-col>
    </el-row>

    <!-- 新增 / 编辑用户弹窗 -->
    <el-dialog
      v-model="dialogVisible"
      :title="isEdit ? '编辑用户信息' : '新增系统用户'"
      width="540px"
      destroy-on-close
      :close-on-click-modal="false"
    >
      <el-form
        ref="userFormRef"
        :model="userForm"
        :rules="userRules"
        :validate-on-rule-change="false"
        label-width="95px"
      >
        <el-form-item label="登录账号" prop="userAccount">
          <el-input
            v-model="userForm.userAccount"
            :disabled="isEdit"
            maxlength="32"
            placeholder="字母开头，3~32位字母、数字、下划线、短横线或点号"
          />
        </el-form-item>

        <el-form-item label="用户姓名" prop="userName">
          <el-input v-model="userForm.userName" maxlength="64" placeholder="请输入真实姓名" />
        </el-form-item>

        <el-form-item label="所属部门" prop="deptId">
          <el-tree-select
            v-model="userForm.deptId"
            :data="dialogDeptTree"
            node-key="id"
            :props="{ label: 'deptName', children: 'children' }"
            check-strictly
            default-expand-all
            placeholder="请选择所属组织部门"
            style="width: 100%"
          />
        </el-form-item>

        <el-form-item v-if="!isEdit" label="初始密码方式">
          <el-radio-group v-model="userForm.useDefaultPassword">
            <el-radio :value="true">使用系统默认初始密码</el-radio>
            <el-radio :value="false">手动自定义密码</el-radio>
          </el-radio-group>
          <div class="tpcm-form-tip">
            默认初始密码可在【安全配置】中维护；两种方式新建账号首次登录均强制要求改密。
          </div>
        </el-form-item>

        <el-form-item v-if="!isEdit && !userForm.useDefaultPassword" label="自定义密码" prop="plainPassword">
          <el-input
            v-model="userForm.plainPassword"
            type="password"
            show-password
            autocomplete="new-password"
            maxlength="32"
            :placeholder="STRONG_PASSWORD_TIP"
          />
        </el-form-item>

        <el-form-item label="分配角色" prop="roleIds">
          <el-select
            v-model="userForm.roleIds"
            multiple
            collapse-tags
            collapse-tags-tooltip
            :max-collapse-tags="3"
            :disabled="!canAssignRole || isEditingSelf"
            :placeholder="
              isEditingSelf
                ? '当前登录账号不允许在此修改自身角色'
                : canAssignRole
                  ? '请选择用户所属角色（选填）'
                  : '当前账号缺少分配角色权限，不可操作'
            "
            style="width: 100%"
            @change="handleRoleSelectionChange"
          >
            <el-option
              v-for="role in mergedRoleOptions"
              :key="role.id"
              :label="role.label"
              :value="role.id"
              :disabled="role.disabled"
            />
          </el-select>
          <div v-if="isEditingSelf" class="tpcm-form-tip">
            为防止自我提权或误降权，不允许在用户管理中修改当前登录账号自身的角色。
          </div>
          <div v-else-if="!canAssignRole" class="tpcm-form-tip">
            当前账号未授予【分配用户角色（sys:user:assign-role）】权限，仅可维护用户基础信息。
          </div>
          <div v-else-if="isSuperAdminRoleSelected" class="tpcm-form-tip">
            超级管理员已拥有全站全部权限，无需叠加其他角色；取消勾选可降级为普通角色。
          </div>
        </el-form-item>

        <el-row :gutter="12">
          <el-col :span="12">
            <el-form-item label="联系电话" prop="phoneNumber">
              <el-input
                v-model="userForm.phoneNumber"
                maxlength="20"
                placeholder="选填（清空保存可清除原号码）"
              />
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="账号状态">
              <el-radio-group
                v-model="userForm.statusFlag"
                class="tpcm-radio-inline"
                :disabled="isEditingProtectedUser"
              >
                <el-radio :value="1">启用</el-radio>
                <el-radio :value="0">停用</el-radio>
              </el-radio-group>
            </el-form-item>
          </el-col>
        </el-row>

        <el-form-item label="电子邮箱" prop="emailAddress">
          <el-input
            v-model="userForm.emailAddress"
            maxlength="100"
            placeholder="选填（清空保存可清除原邮箱）"
          />
        </el-form-item>

        <el-form-item label="备注说明">
          <el-input v-model="userForm.remarkText" type="textarea" :rows="2" maxlength="200" />
        </el-form-item>
      </el-form>

      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="handleSubmitUser">确定保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.tpcm-online-dot {
  width: 8px;
  height: 8px;
  border-radius: 50%;
  background: #cbd5e1;
  flex-shrink: 0;
}

.tpcm-online-dot.is-online {
  background: #10b981;
}
</style>
