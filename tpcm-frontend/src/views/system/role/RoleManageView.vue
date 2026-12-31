<script setup lang="ts">
import { computed, nextTick, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox, type ElTree, type FormInstance, type FormRules } from 'element-plus'
import { Check, Plus, Refresh, Search } from '@element-plus/icons-vue'
import {
  createRoleApi,
  deleteRoleApi,
  getPermTreeApi,
  getRoleDeptIdsApi,
  getRoleListApi,
  getRolePermIdsApi,
  grantRolePermsApi,
  updateRoleApi
} from '@/api/role'
import { getDeptTreeApi } from '@/api/dept'
import DictTag from '@/components/DictTag.vue'
import { useAuthStore } from '@/stores/auth'
import type { DeptTreeVO, PermTreeVO, RoleInfoVO } from '@/types/api'

/**
 * 角色管理与三级标准权限树同屏分配页面
 * 极简交互设计（拒绝繁琐的多级弹窗）：
 * 1. 左栏展示全部角色列表，点击任意角色行，右栏立即加载该角色的勾选权限树；
 * 2. 右栏采用清晰的“目录 -> 页面菜单 -> 功能按钮”三级树，支持一键展开/折叠、全选/清空，点一次“保存权限分配”即刻生效；
 * 3. 采用 check-strictly 精准三规则勾选：回显全量已授权节点，勾选子节点自动补齐祖先链路，取消父节点级联取消后代，且支持仅授页面只读不强选子按钮。
 */

const roleLoading = ref(false)
const roleList = ref<RoleInfoVO[]>([])
const currentRole = ref<RoleInfoVO | null>(null)
const roleQuery = reactive({
  keyword: '',
  statusFlag: undefined as number | undefined
})

const treeLoading = ref(false)
const permLoadFailed = ref(false)
const grantSaving = ref(false)
const permTreeData = ref<PermTreeVO[]>([])
const treeRef = ref<InstanceType<typeof ElTree>>()
const isExpandAll = ref(true)

const authStore = useAuthStore()

/** 是否选中了内置超级管理员角色（超管默认拥有全部权限，无需手工勾选） */
const isSuperAdminSelected = computed(() => currentRole.value?.roleCode === 'super_admin')
/** 非超级管理员不可修改系统内置角色的属性与菜单权限（防止自我提权） */
const isBuiltinLockedForNonSuper = computed(() =>
  Boolean(currentRole.value && currentRole.value.builtinFlag === 1 && !authStore.isSuperAdmin)
)
const isPermTreeReadOnly = computed(
  () => isSuperAdminSelected.value || isBuiltinLockedForNonSuper.value
)

/** 递归提取所有节点 ID、父节点映射与后代节点映射，支撑 check-strictly 精准三规则勾选 */
const allNodeIds = computed<string[]>(() => {
  const ids: string[] = []
  const walk = (nodes: PermTreeVO[]) => {
    for (const n of nodes) {
      ids.push(String(n.id))
      if (n.children && n.children.length > 0) {
        walk(n.children)
      }
    }
  }
  walk(permTreeData.value)
  return ids
})

const treeRelations = computed(() => {
  const parentMap = new Map<string, string>()
  const descendantsMap = new Map<string, string[]>()

  const walk = (nodes: PermTreeVO[], parentId: string): string[] => {
    const collected: string[] = []
    for (const n of nodes) {
      const id = String(n.id)
      parentMap.set(id, parentId)
      const kids = n.children && n.children.length > 0 ? walk(n.children, id) : []
      descendantsMap.set(id, kids)
      collected.push(id, ...kids)
    }
    return collected
  }
  walk(permTreeData.value, '0')
  return { parentMap, descendantsMap }
})

async function loadRolesAndTree(): Promise<void> {
  roleLoading.value = true
  try {
    const [roles, tree] = await Promise.all([
      getRoleListApi({
        keyword: roleQuery.keyword.trim() || undefined,
        statusFlag: roleQuery.statusFlag
      }),
      getPermTreeApi()
    ])
    roleList.value = roles || []
    permTreeData.value = tree || []
    isExpandAll.value = true

    if (roleList.value.length === 0) {
      currentRole.value = null
      treeRef.value?.setCheckedKeys([])
      return
    }

    // 若已选中角色仍存在则刷新其权限；若已被删除或首次进入，则自动选中第一个非超管角色
    const latest = currentRole.value
      ? roleList.value.find((r) => r.id === currentRole.value?.id)
      : undefined
    const target =
      latest || roleList.value.find((r) => r.roleCode !== 'super_admin') || roleList.value[0]
    await handleSelectRole(target)
  } finally {
    roleLoading.value = false
  }
}

let permReqSeq = 0

async function handleSelectRole(role: RoleInfoVO): Promise<void> {
  const seq = ++permReqSeq
  currentRole.value = role
  permLoadFailed.value = false
  await nextTick()
  if (!treeRef.value || seq !== permReqSeq) return

  if (role.roleCode === 'super_admin') {
    treeLoading.value = false
    treeRef.value.setCheckedKeys(allNodeIds.value)
    return
  }

  // 切换角色前先清空旧勾选，防止请求失败时将上一角色的权限误保存覆盖
  treeRef.value.setCheckedKeys([])
  treeLoading.value = true
  try {
    const permIds = await getRolePermIdsApi(role.id)
    if (seq !== permReqSeq || !treeRef.value) return
    // check-strictly 模式下直接精准回显全部已授权节点（完美保留“仅页面只读不勾选子按钮”的授权）
    treeRef.value.setCheckedKeys((permIds || []).map(String))
  } catch {
    if (seq === permReqSeq) {
      permLoadFailed.value = true
    }
  } finally {
    if (seq === permReqSeq) {
      treeLoading.value = false
    }
  }
}

/**
 * check-strictly 下的直观三规则联动：
 * 1. 勾选任意子节点 -> 自动勾选其全部祖先目录/页面（保证菜单路由可见）；
 * 2. 取消勾选父节点 -> 自动取消勾选其全部后代子节点；
 * 3. 勾选二级页面节点 -> 仅勾选自身与上级目录，不强行全选下级增删改按钮（支持只读授权）。
 */
function handlePermTreeCheck(
  nodeData: PermTreeVO,
  info: { checkedKeys: Array<string | number> }
): void {
  if (!treeRef.value || isPermTreeReadOnly.value) return
  const checkedSet = new Set((info.checkedKeys || []).map(String))
  const id = String(nodeData.id)

  if (checkedSet.has(id)) {
    let pid = treeRelations.value.parentMap.get(id)
    while (pid && pid !== '0') {
      checkedSet.add(pid)
      pid = treeRelations.value.parentMap.get(pid)
    }
  } else {
    const descendants = treeRelations.value.descendantsMap.get(id) || []
    for (const cid of descendants) {
      checkedSet.delete(cid)
    }
  }

  treeRef.value.setCheckedKeys(Array.from(checkedSet))
}

/** 展开或折叠全部权限节点 */
function handleToggleExpand(expand: boolean): void {
  isExpandAll.value = expand
  const storeNodesMap = treeRef.value?.store?.nodesMap
  if (storeNodesMap) {
    Object.values(storeNodesMap).forEach((node) => {
      node.expanded = expand
    })
  }
}

/** 全选或清空全部权限节点 */
function handleCheckAll(checked: boolean): void {
  if (!treeRef.value || isPermTreeReadOnly.value) return
  treeRef.value.setCheckedKeys(checked ? allNodeIds.value : [])
}

/** 保存当前角色勾选的权限集合 */
async function handleSavePerms(): Promise<void> {
  if (!currentRole.value || !treeRef.value || isPermTreeReadOnly.value) return
  if (permLoadFailed.value) {
    ElMessage.warning('当前角色权限加载失败，请重新点击该角色加载后再保存')
    return
  }

  const mergedPermIds = Array.from(new Set((treeRef.value.getCheckedKeys() || []).map(String)))

  grantSaving.value = true
  try {
    await grantRolePermsApi({
      roleId: currentRole.value.id,
      permIds: mergedPermIds
    })
    ElMessage.success(`角色【${currentRole.value.roleName}】权限分配已保存生效`)
  } finally {
    grantSaving.value = false
  }
}

/* ---------------- 新增/编辑角色弹窗（含 5 档数据权限） ---------------- */
const dialogVisible = ref(false)
const isEdit = ref(false)
const roleSaving = ref(false)
const roleFormRef = ref<FormInstance>()
const deptTree = ref<DeptTreeVO[]>([])
const customDeptTreeRef = ref<InstanceType<typeof ElTree>>()

const dataScopeOptions = [
  { value: 1, label: '全部数据权限' },
  { value: 2, label: '自定部门数据权限' },
  { value: 3, label: '本部门及以下数据权限' },
  { value: 4, label: '仅本部门数据权限' },
  { value: 5, label: '仅本人数据权限' }
]

/** 根据当前登录人数据权限上限灰置超范围选项，减少误选提交后再被后端拦截 */
const selectableDataScopeOptions = computed(() => {
  const isAll = authStore.isDataScopeAll
  const hasDeptScope = authStore.dataScopeDeptIdSet.size > 0
  return dataScopeOptions.map((opt) => {
    let disabled = false
    if (!isAll) {
      if (opt.value === 1) {
        disabled = true
      } else if (!hasDeptScope && opt.value !== 5) {
        disabled = true
      }
    }
    return { ...opt, disabled }
  })
})

/** 新建角色时默认落在当前操作者确定合法的数据范围档位 */
function resolveDefaultDataScope(): number {
  if (authStore.isDataScopeAll) return 1
  if (authStore.dataScopeDeptIdSet.size > 0) return 4
  return 5
}

/** 自定义部门树按操作者数据权限标记不可勾选的越界部门（后端仍做 Fail-Closed 校验） */
const scopedDeptTree = computed(() => {
  if (authStore.isDataScopeAll) {
    return deptTree.value
  }
  const allowed = authStore.dataScopeDeptIdSet
  const markDisabled = (nodes: DeptTreeVO[]): Array<DeptTreeVO & { disabled?: boolean }> =>
    nodes.map((n) => ({
      ...n,
      disabled: !allowed.has(String(n.id)),
      children: n.children ? markDisabled(n.children) : undefined
    }))
  return markDisabled(deptTree.value)
})

function dataScopeLabel(scope?: number): string {
  return dataScopeOptions.find((o) => o.value === scope)?.label || '全部数据权限'
}

const roleForm = reactive({
  id: '' as string | undefined,
  roleCode: '',
  roleName: '',
  dataScope: 1,
  deptIds: [] as string[],
  sortOrder: 10,
  statusFlag: 1,
  remarkText: ''
})

const roleRules: FormRules = {
  roleCode: [
    { required: true, message: '请输入角色唯一编码（如 dept_leader）', trigger: 'blur' },
    {
      pattern: /^[a-zA-Z0-9_:-]{2,40}$/,
      message: '角色编码仅限字母、数字、下划线或短横线',
      trigger: 'blur'
    }
  ],
  roleName: [{ required: true, message: '请输入角色中文名称', trigger: 'blur' }]
}

async function ensureDeptTreeLoaded(): Promise<void> {
  if (deptTree.value.length > 0) return
  try {
    // 加载全量部门（含已停用部门），避免编辑历史绑定了停用部门的自定义数据权限角色时被静默丢失
    deptTree.value = (await getDeptTreeApi({})) || []
  } catch {
    deptTree.value = []
  }
}

async function openCreateRole(): Promise<void> {
  isEdit.value = false
  roleForm.id = undefined
  roleForm.roleCode = ''
  roleForm.roleName = ''
  roleForm.dataScope = resolveDefaultDataScope()
  roleForm.deptIds = []
  roleForm.sortOrder = 10
  roleForm.statusFlag = 1
  roleForm.remarkText = ''
  await ensureDeptTreeLoaded()
  dialogVisible.value = true
}

let editRoleReqSeq = 0

async function openEditRole(row: RoleInfoVO): Promise<void> {
  const seq = ++editRoleReqSeq
  isEdit.value = true
  roleForm.id = row.id
  roleForm.roleCode = row.roleCode
  roleForm.roleName = row.roleName
  roleForm.dataScope = row.dataScope ?? 1
  roleForm.deptIds = []
  roleForm.sortOrder = row.sortOrder ?? 10
  roleForm.statusFlag = row.statusFlag ?? 1
  roleForm.remarkText = row.remarkText || ''
  await ensureDeptTreeLoaded()
  if (seq !== editRoleReqSeq) return
  if (roleForm.dataScope === 2) {
    try {
      const deptIds = (await getRoleDeptIdsApi(row.id)) || []
      if (seq !== editRoleReqSeq) return
      roleForm.deptIds = deptIds
    } catch {
      if (seq === editRoleReqSeq) {
        ElMessage.error('加载角色已绑定的自定义部门失败，已中止编辑以防误清空原配置')
      }
      return
    }
  }
  dialogVisible.value = true
  await nextTick()
  if (seq === editRoleReqSeq && roleForm.dataScope === 2 && customDeptTreeRef.value) {
    customDeptTreeRef.value.setCheckedKeys(roleForm.deptIds)
  }
}

async function handleSubmitRole(): Promise<void> {
  if (!roleFormRef.value) return
  const valid = await roleFormRef.value.validate().catch(() => false)
  if (!valid) return

  const checkedDeptIds =
    roleForm.dataScope === 2 && customDeptTreeRef.value
      ? (customDeptTreeRef.value.getCheckedKeys() || []).map(String)
      : []

  if (roleForm.dataScope === 2 && checkedDeptIds.length === 0) {
    ElMessage.warning('选择“自定部门数据权限”时至少需勾选一个部门')
    return
  }

  roleSaving.value = true
  try {
    const payload = {
      id: roleForm.id,
      roleCode: roleForm.roleCode.trim(),
      roleName: roleForm.roleName.trim(),
      dataScope: roleForm.dataScope,
      deptIds: checkedDeptIds,
      sortOrder: roleForm.sortOrder,
      statusFlag: roleForm.statusFlag,
      remarkText: roleForm.remarkText.trim()
    }
    if (isEdit.value) {
      await updateRoleApi(payload)
      ElMessage.success('角色信息更新成功')
    } else {
      await createRoleApi(payload)
      ElMessage.success('新建角色成功，请在右侧为其勾选权限')
    }
    dialogVisible.value = false
    await loadRolesAndTree()
  } finally {
    roleSaving.value = false
  }
}

function handleDeleteRole(row: RoleInfoVO): void {
  ElMessageBox.confirm(`确定删除自定义角色【${row.roleName}】吗？`, '删除角色确认', {
    type: 'warning'
  })
    .then(async () => {
      await deleteRoleApi(row.id)
      if (currentRole.value?.id === row.id) {
        currentRole.value = null
      }
      ElMessage.success('角色已删除')
      await loadRolesAndTree()
    })
    .catch(() => {})
}

function resetRoleQuery(): void {
  roleQuery.keyword = ''
  roleQuery.statusFlag = undefined
  void loadRolesAndTree()
}

function permTypeMeta(type?: number): { label: string; tag: 'primary' | 'success' | 'info' } {
  if (type === 1) return { label: '目录', tag: 'primary' }
  if (type === 2) return { label: '页面', tag: 'success' }
  return { label: '按钮', tag: 'info' }
}

onMounted(() => {
  void loadRolesAndTree()
})
</script>

<template>
  <div class="tpcm-page tpcm-page-full">
    <el-row :gutter="14" class="tpcm-split-row">
      <!-- 左栏：角色列表 -->
      <el-col :xs="24" :lg="11" class="tpcm-split-col">
        <div class="tpcm-card tpcm-card-fill">
          <div class="tpcm-toolbar" style="margin-bottom: 10px">
            <div>
              <h3 class="tpcm-section-title">角色列表</h3>
            </div>
            <div class="tpcm-toolbar-right">
              <el-button :icon="Refresh" circle title="刷新" @click="loadRolesAndTree" />
              <el-button
                v-perm="'sys:role:create'"
                type="primary"
                :icon="Plus"
                @click="openCreateRole"
              >
                新建角色
              </el-button>
            </div>
          </div>

          <div style="display: flex; gap: 6px; margin-bottom: 10px; flex-wrap: wrap">
            <el-input
              v-model="roleQuery.keyword"
              placeholder="角色名称 / 编码"
              clearable
              size="small"
              style="flex: 1; min-width: 120px"
              @keyup.enter="loadRolesAndTree"
            />
            <el-select
              v-model="roleQuery.statusFlag"
              placeholder="状态"
              clearable
              size="small"
              style="width: 90px"
              @change="loadRolesAndTree"
            >
              <el-option label="启用" :value="1" />
              <el-option label="停用" :value="0" />
            </el-select>
            <el-button type="primary" size="small" :icon="Search" @click="loadRolesAndTree">查询</el-button>
            <el-button size="small" @click="resetRoleQuery">重置</el-button>
          </div>

          <div class="tpcm-table-wrap">
            <el-table
              v-loading="roleLoading"
              :data="roleList"
              border
              stripe
              height="100%"
              highlight-current-row
              row-key="id"
              :current-row-key="currentRole?.id"
              @row-click="handleSelectRole"
            >
            <el-table-column prop="roleName" label="角色名称" min-width="115">
              <template #default="{ row }">
                <strong>{{ row.roleName }}</strong>
                <el-tag
                  v-if="row.builtinFlag === 1"
                  size="small"
                  type="info"
                  effect="plain"
                  style="margin-left: 6px"
                >
                  内置
                </el-tag>
              </template>
            </el-table-column>

            <el-table-column prop="roleCode" label="角色编码" min-width="105">
              <template #default="{ row }">
                <span class="tpcm-mono">{{ row.roleCode }}</span>
              </template>
            </el-table-column>

            <el-table-column label="数据权限" width="128" show-overflow-tooltip>
              <template #default="{ row }">
                <el-tag size="small" effect="plain" type="info">
                  {{ dataScopeLabel(row.dataScope) }}
                </el-tag>
              </template>
            </el-table-column>

            <el-table-column label="状态" width="98" align="center">
              <template #default="{ row }">
                <DictTag
                  code="sys_common_status"
                  :value="row.statusFlag"
                  :fallback-label="row.statusFlag === 1 ? '正常启用' : '已停用'"
                  :fallback-type="row.statusFlag === 1 ? 'success' : 'danger'"
                />
              </template>
            </el-table-column>

            <el-table-column label="操作" width="100" fixed="right">
              <template #default="{ row }">
                <el-button
                  v-if="
                    row.roleCode !== 'super_admin' &&
                    (row.builtinFlag !== 1 || authStore.isSuperAdmin)
                  "
                  v-perm="'sys:role:update'"
                  type="primary"
                  link
                  size="small"
                  @click.stop="openEditRole(row)"
                >
                  编辑
                </el-button>
                <el-button
                  v-if="row.builtinFlag !== 1"
                  v-perm="'sys:role:delete'"
                  type="danger"
                  link
                  size="small"
                  @click.stop="handleDeleteRole(row)"
                >
                  删除
                </el-button>
              </template>
            </el-table-column>
          </el-table>
          </div>
        </div>
      </el-col>

      <!-- 右栏：三级权限树勾选面板 -->
      <el-col :xs="24" :lg="13" class="tpcm-split-col">
        <div class="tpcm-card tpcm-card-fill">
          <div class="tpcm-toolbar" style="margin-bottom: 12px">
            <div>
              <h3 class="tpcm-section-title">
                菜单与按钮权限
                <el-tag v-if="currentRole" type="primary" effect="light" style="margin-left: 6px">
                  当前角色：{{ currentRole.roleName }}
                </el-tag>
              </h3>
            </div>

            <el-button
              v-if="currentRole && !isPermTreeReadOnly"
              v-perm="'sys:role:grant'"
              type="primary"
              :icon="Check"
              :disabled="treeLoading || permLoadFailed"
              :loading="grantSaving"
              @click="handleSavePerms"
            >
              保存权限分配
            </el-button>
          </div>

          <el-alert
            v-if="isSuperAdminSelected"
            title="超级管理员（super_admin）内置拥有全站全部菜单与接口操作权限，无需手工配置勾选。"
            type="success"
            show-icon
            :closable="false"
            style="margin-bottom: 12px"
          />
          <el-alert
            v-else-if="isBuiltinLockedForNonSuper"
            title="系统内置角色的菜单与属性仅超级管理员可调整，您仍可在用户管理中将其分配给用户。"
            type="info"
            show-icon
            :closable="false"
            style="margin-bottom: 12px"
          />

          <div v-if="currentRole" class="tpcm-tree-toolbar">
            <el-button size="small" @click="handleToggleExpand(!isExpandAll)">
              {{ isExpandAll ? '全部折叠' : '全部展开' }}
            </el-button>
            <el-button
              size="small"
              :disabled="isPermTreeReadOnly"
              @click="handleCheckAll(true)"
            >
              全选权限
            </el-button>
            <el-button
              size="small"
              :disabled="isPermTreeReadOnly"
              @click="handleCheckAll(false)"
            >
              清空勾选
            </el-button>
          </div>

          <div v-loading="treeLoading" class="tpcm-perm-tree-box">
            <el-tree
              ref="treeRef"
              :data="permTreeData"
              node-key="id"
              show-checkbox
              check-strictly
              default-expand-all
              :props="{
                label: 'permName',
                children: 'children',
                disabled: () => isPermTreeReadOnly
              }"
              @check="handlePermTreeCheck"
            >
              <template #default="{ data }">
                <div class="tpcm-tree-node">
                  <el-tag
                    size="small"
                    :type="permTypeMeta(data.permType).tag"
                    effect="plain"
                  >
                    {{ permTypeMeta(data.permType).label }}
                  </el-tag>
                  <span class="tpcm-tree-name">{{ data.permName }}</span>
                  <span v-if="data.permCode" class="tpcm-tree-code tpcm-mono">
                    {{ data.permCode }}
                  </span>
                </div>
              </template>
            </el-tree>
          </div>
        </div>
      </el-col>
    </el-row>

    <!-- 新建 / 编辑角色弹窗 -->
    <el-dialog
      v-model="dialogVisible"
      :title="isEdit ? '编辑角色信息' : '新建系统角色'"
      width="520px"
      destroy-on-close
      :close-on-click-modal="false"
    >
      <el-form ref="roleFormRef" :model="roleForm" :rules="roleRules" label-width="90px">
        <el-form-item label="角色编码" prop="roleCode">
          <el-input
            v-model="roleForm.roleCode"
            :disabled="isEdit"
            placeholder="例如：biz_operator"
          />
        </el-form-item>
        <el-form-item label="角色名称" prop="roleName">
          <el-input v-model="roleForm.roleName" maxlength="40" placeholder="例如：业务审核专员" />
        </el-form-item>
        <el-form-item label="数据权限">
          <el-select v-model="roleForm.dataScope" style="width: 100%">
            <el-option
              v-for="opt in selectableDataScopeOptions"
              :key="opt.value"
              :label="opt.disabled ? `${opt.label}（超出当前范围）` : opt.label"
              :value="opt.value"
              :disabled="opt.disabled"
            />
          </el-select>
        </el-form-item>
        <el-form-item v-if="roleForm.dataScope === 2" label="可见部门">
          <div class="tpcm-perm-tree-box" style="width: 100%; max-height: 180px">
            <el-tree
              ref="customDeptTreeRef"
              :data="scopedDeptTree"
              node-key="id"
              show-checkbox
              check-strictly
              default-expand-all
              :default-checked-keys="roleForm.deptIds"
              :props="{ label: 'deptName', children: 'children', disabled: 'disabled' }"
            >
              <template #default="{ data }">
                <div class="tpcm-tree-node">
                  <span>{{ data.deptName }}</span>
                  <el-tag
                    v-if="data.statusFlag === 0"
                    size="small"
                    type="info"
                    effect="plain"
                  >
                    已停用
                  </el-tag>
                </div>
              </template>
            </el-tree>
          </div>
        </el-form-item>
        <el-row :gutter="12">
          <el-col :span="12">
            <el-form-item label="显示排序">
              <el-input-number v-model="roleForm.sortOrder" :min="1" :max="999" style="width: 100%" />
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="角色状态">
              <el-radio-group v-model="roleForm.statusFlag" class="tpcm-radio-inline">
                <el-radio :value="1">启用</el-radio>
                <el-radio :value="0">停用</el-radio>
              </el-radio-group>
            </el-form-item>
          </el-col>
        </el-row>
        <el-form-item label="职责说明">
          <el-input v-model="roleForm.remarkText" type="textarea" :rows="2" maxlength="200" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="roleSaving" @click="handleSubmitRole">
          确定保存
        </el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.tpcm-tree-toolbar {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  margin-bottom: 10px;
}

.tpcm-perm-tree-box {
  border: 1px solid var(--tpcm-border-color);
  border-radius: var(--tpcm-radius);
  padding: 12px;
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  background: var(--tpcm-bg-subtle);
}

.tpcm-tree-node {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  padding: 2px 0;
}

.tpcm-tree-name {
  font-size: 13.5px;
  color: var(--tpcm-text-primary);
}

.tpcm-tree-code {
  color: var(--tpcm-text-secondary);
  font-size: 12px;
}
</style>
