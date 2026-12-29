<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox, type FormInstance, type FormRules } from 'element-plus'
import { Plus, Refresh, Search } from '@element-plus/icons-vue'
import { createDeptApi, deleteDeptApi, getDeptTreeApi, updateDeptApi } from '@/api/dept'
import DictTag from '@/components/DictTag.vue'
import type { DeptTreeVO } from '@/types/api'

/**
 * 组织部门树管理页面（支持多级树形组织维护、子部门快捷新增、层级调整）
 */

const loading = ref(false)
const keyword = ref('')
const deptTree = ref<DeptTreeVO[]>([])
const fullDeptTree = ref<DeptTreeVO[]>([])

const dialogVisible = ref(false)
const isEdit = ref(false)
const saving = ref(false)
const formRef = ref<FormInstance>()

const deptForm = reactive({
  id: '' as string | undefined,
  parentId: '100',
  deptName: '',
  leaderUserId: undefined as string | undefined,
  phoneNumber: '',
  sortOrder: 1,
  statusFlag: 1,
  remarkText: ''
})

const isEditingRoot = computed(
  () => isEdit.value && (String(deptForm.parentId) === '0' || String(deptForm.id) === '100')
)

const rules: FormRules = {
  parentId: [
    {
      validator: (_rule, value, callback) => {
        if (isEditingRoot.value) {
          callback()
          return
        }
        if (!value || String(value) === '0') {
          callback(new Error('请选择上级部门'))
          return
        }
        callback()
      },
      trigger: 'change'
    }
  ],
  deptName: [{ required: true, message: '请输入部门名称', trigger: 'blur' }]
}

/** 上级部门下拉树选项（严格单根树，禁用当前编辑节点及其子孙节点防环） */
const parentTreeOptions = computed(() => {
  const markDisabled = (nodes: DeptTreeVO[], ancestorDisabled: boolean): Array<DeptTreeVO & { disabled?: boolean }> =>
    nodes.map((node) => {
      const selfDisabled = Boolean(isEdit.value && deptForm.id && String(node.id) === String(deptForm.id))
      const disabled = ancestorDisabled || selfDisabled
      return {
        ...node,
        disabled,
        children: node.children ? markDisabled(node.children, disabled) : []
      }
    })
  return markDisabled(fullDeptTree.value, false)
})

function isRootDept(row: DeptTreeVO): boolean {
  return String(row.parentId) === '0' || String(row.id) === '100'
}

async function loadDeptTree(): Promise<void> {
  loading.value = true
  try {
    const kw = keyword.value.trim() || undefined
    const res = (await getDeptTreeApi({ keyword: kw })) || []
    deptTree.value = res
    if (!kw) {
      fullDeptTree.value = res
    }
  } finally {
    loading.value = false
  }
}

async function ensureFullDeptTreeLoaded(): Promise<void> {
  if (fullDeptTree.value.length > 0 && !keyword.value.trim()) return
  try {
    fullDeptTree.value = (await getDeptTreeApi({})) || []
  } catch {
    // 保留现有数据
  }
}

function openCreate(parentId?: string): void {
  const defaultRootId = fullDeptTree.value[0]?.id || deptTree.value[0]?.id || '100'
  isEdit.value = false
  deptForm.id = undefined
  deptForm.parentId = parentId && parentId !== '0' ? parentId : defaultRootId
  deptForm.deptName = ''
  deptForm.leaderUserId = undefined
  deptForm.phoneNumber = ''
  deptForm.sortOrder = 1
  deptForm.statusFlag = 1
  deptForm.remarkText = ''
  void ensureFullDeptTreeLoaded()
  dialogVisible.value = true
}

function openEdit(row: DeptTreeVO): void {
  isEdit.value = true
  deptForm.id = row.id
  deptForm.parentId = row.parentId || '0'
  deptForm.deptName = row.deptName
  deptForm.leaderUserId = row.leaderUserId ? String(row.leaderUserId) : undefined
  deptForm.phoneNumber = row.phoneNumber || ''
  deptForm.sortOrder = row.sortOrder ?? 1
  deptForm.statusFlag = row.statusFlag ?? 1
  deptForm.remarkText = row.remarkText || ''
  void ensureFullDeptTreeLoaded()
  dialogVisible.value = true
}

async function handleSubmit(): Promise<void> {
  if (!formRef.value) return
  const valid = await formRef.value.validate().catch(() => false)
  if (!valid) return

  saving.value = true
  try {
    const payload = {
      id: deptForm.id,
      parentId: deptForm.parentId || '0',
      deptName: deptForm.deptName.trim(),
      leaderUserId: deptForm.leaderUserId || null,
      phoneNumber: deptForm.phoneNumber.trim() || undefined,
      sortOrder: deptForm.sortOrder,
      statusFlag: deptForm.statusFlag,
      remarkText: deptForm.remarkText.trim()
    }
    if (isEdit.value) {
      await updateDeptApi(payload)
      ElMessage.success('部门信息已更新')
    } else {
      await createDeptApi(payload)
      ElMessage.success('新增部门成功')
    }
    dialogVisible.value = false
    await loadDeptTree()
    if (keyword.value.trim()) {
      await ensureFullDeptTreeLoaded()
    }
  } finally {
    saving.value = false
  }
}

function handleDelete(row: DeptTreeVO): void {
  ElMessageBox.confirm(`确定删除部门【${row.deptName}】吗？`, '删除确认', { type: 'warning' })
    .then(async () => {
      await deleteDeptApi(row.id)
      ElMessage.success('部门已删除')
      await loadDeptTree()
    })
    .catch(() => {})
}

onMounted(() => {
  void loadDeptTree()
})
</script>

<template>
  <div class="tpcm-page tpcm-page-full">
    <div class="tpcm-card tpcm-toolbar">
      <div class="tpcm-toolbar-left">
        <el-input
          v-model="keyword"
          placeholder="搜索部门名称"
          clearable
          style="width: 220px"
          @keyup.enter="loadDeptTree"
          @clear="loadDeptTree"
        />
        <el-button type="primary" :icon="Search" @click="loadDeptTree">查询</el-button>
        <el-button :icon="Refresh" @click="loadDeptTree">刷新</el-button>
      </div>
      <div class="tpcm-toolbar-right">
        <el-button v-perm="'sys:dept:create'" type="primary" :icon="Plus" @click="openCreate()">
          新增部门
        </el-button>
      </div>
    </div>

    <div class="tpcm-card tpcm-card-fill">
      <div class="tpcm-table-wrap">
        <el-table
          v-loading="loading"
          :data="deptTree"
          row-key="id"
          default-expand-all
          border
          stripe
          height="100%"
          :tree-props="{ children: 'children' }"
        >
        <el-table-column prop="deptName" label="部门名称" min-width="200">
          <template #default="{ row }">
            <strong>{{ row.deptName }}</strong>
          </template>
        </el-table-column>
        <el-table-column prop="leaderUserName" label="部门负责人" width="130">
          <template #default="{ row }">{{ row.leaderUserName || '-' }}</template>
        </el-table-column>
        <el-table-column prop="phoneNumber" label="联系电话" width="150">
          <template #default="{ row }">{{ row.phoneNumber || '-' }}</template>
        </el-table-column>
        <el-table-column prop="sortOrder" label="排序" width="75" align="center" />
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
        <el-table-column prop="remarkText" label="备注说明" min-width="160" show-overflow-tooltip />
        <el-table-column label="操作" width="195" fixed="right">
          <template #default="{ row }">
            <el-button
              v-perm="'sys:dept:create'"
              type="primary"
              link
              size="small"
              @click="openCreate(row.id)"
            >
              新增子部门
            </el-button>
            <el-button
              v-perm="'sys:dept:update'"
              type="primary"
              link
              size="small"
              @click="openEdit(row)"
            >
              编辑
            </el-button>
            <el-button
              v-if="!isRootDept(row)"
              v-perm="'sys:dept:delete'"
              type="danger"
              link
              size="small"
              @click="handleDelete(row)"
            >
              删除
            </el-button>
          </template>
        </el-table-column>
      </el-table>
      </div>
    </div>

    <el-dialog
      v-model="dialogVisible"
      :title="isEdit ? '编辑部门信息' : '新增组织部门'"
      width="520px"
      destroy-on-close
      :close-on-click-modal="false"
    >
      <el-form ref="formRef" :model="deptForm" :rules="rules" label-width="90px">
        <el-form-item v-if="!isEditingRoot" label="上级部门" prop="parentId">
          <el-tree-select
            v-model="deptForm.parentId"
            :data="parentTreeOptions"
            node-key="id"
            :props="{ label: 'deptName', children: 'children' }"
            check-strictly
            default-expand-all
            placeholder="请选择上级部门"
            style="width: 100%"
          />
        </el-form-item>
        <el-form-item label="部门名称" prop="deptName">
          <el-input v-model="deptForm.deptName" maxlength="64" placeholder="例如：产品研发部" />
        </el-form-item>
        <el-form-item label="联系电话">
          <el-input v-model="deptForm.phoneNumber" maxlength="32" placeholder="选填" />
        </el-form-item>
        <el-row :gutter="12">
          <el-col :span="12">
            <el-form-item label="显示排序">
              <el-input-number v-model="deptForm.sortOrder" :min="0" :max="999" style="width: 100%" />
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="部门状态">
              <el-radio-group
                v-model="deptForm.statusFlag"
                class="tpcm-radio-inline"
                :disabled="isEditingRoot"
              >
                <el-radio :value="1">启用</el-radio>
                <el-radio :value="0">停用</el-radio>
              </el-radio-group>
            </el-form-item>
          </el-col>
        </el-row>
        <el-form-item label="备注说明">
          <el-input v-model="deptForm.remarkText" type="textarea" :rows="2" maxlength="200" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="handleSubmit">确定保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>
