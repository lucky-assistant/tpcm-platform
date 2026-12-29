<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, type FormInstance, type FormRules } from 'element-plus'
import { Refresh, Search } from '@element-plus/icons-vue'
import { getMenuTreeApi, updateMenuApi } from '@/api/menu'
import DictTag from '@/components/DictTag.vue'
import { useAuthStore } from '@/stores/auth'
import { registerDynamicRoutes } from '@/router/dynamicRoutes'
import { MENU_ICON_NAMES, MENU_ICON_REGISTRY } from '@/utils/icons'
import type { MenuTreeVO } from '@/types/api'

/**
 * 动态菜单与三级按钮权限受控运维页面
 * 安全边界：
 * 1. 菜单拓扑、权限码、路由、组件路径、侧栏显示标记与授权模块均为出厂元数据，禁止新增、删除或篡改；
 * 2. 一级目录仅允许改名称、排序与备注（子页面全停用时目录自动隐藏）；
 * 3. 菜单管理入口（sys:menu:view / sys:menu:update）禁止停用，防止管理员误操作自锁。
 */

const SELF_LOCK_PERMS = new Set(['sys:menu:view', 'sys:menu:update'])

const router = useRouter()
const authStore = useAuthStore()

const loading = ref(false)
const keyword = ref('')
const menuTree = ref<MenuTreeVO[]>([])

const dialogVisible = ref(false)
const saving = ref(false)
const formRef = ref<FormInstance>()
const currentMenu = ref<MenuTreeVO | null>(null)

const iconOptions = MENU_ICON_NAMES

const menuForm = reactive({
  id: '',
  menuName: '',
  iconName: '',
  sortOrder: 1,
  statusFlag: 1,
  remarkText: ''
})

const isSelfLockProtected = computed(() =>
  Boolean(currentMenu.value?.permCode && SELF_LOCK_PERMS.has(currentMenu.value.permCode))
)

const rules: FormRules = {
  menuName: [
    { required: true, message: '请输入菜单或按钮名称', trigger: 'blur' },
    { max: 64, message: '菜单名称长度不能超过 64 个字符', trigger: 'blur' }
  ]
}

async function loadMenuTree(): Promise<void> {
  loading.value = true
  try {
    const kw = keyword.value.trim() || undefined
    menuTree.value = (await getMenuTreeApi(kw)) || []
  } finally {
    loading.value = false
  }
}

async function syncCurrentUserNav(): Promise<void> {
  try {
    await authStore.fetchCurrentUser()
    registerDynamicRoutes(router, authStore.menus)
    authStore.setDynamicRoutesReady(true)
  } catch {
    // 忽略同步失败
  }
}

function openEdit(row: MenuTreeVO): void {
  currentMenu.value = row
  menuForm.id = row.id
  menuForm.menuName = row.menuName
  menuForm.iconName = row.iconName || ''
  menuForm.sortOrder = row.sortOrder ?? 1
  menuForm.statusFlag = row.statusFlag ?? 1
  menuForm.remarkText = row.remarkText || ''
  dialogVisible.value = true
}

async function handleSubmit(): Promise<void> {
  if (!formRef.value || !currentMenu.value) return
  const valid = await formRef.value.validate().catch(() => false)
  if (!valid) return

  saving.value = true
  try {
    const type = currentMenu.value.menuType
    await updateMenuApi({
      id: menuForm.id,
      menuName: menuForm.menuName.trim(),
      iconName: type === 2 ? menuForm.iconName.trim() || undefined : undefined,
      sortOrder: menuForm.sortOrder,
      statusFlag: type === 1 ? undefined : menuForm.statusFlag,
      remarkText: menuForm.remarkText.trim()
    })
    ElMessage.success('菜单配置已更新并实时生效')
    dialogVisible.value = false
    await loadMenuTree()
    await syncCurrentUserNav()
  } finally {
    saving.value = false
  }
}

function typeTag(t: number): { label: string; type: 'primary' | 'success' | 'info' } {
  if (t === 1) return { label: '目录', type: 'primary' }
  if (t === 2) return { label: '页面', type: 'success' }
  return { label: '按钮', type: 'info' }
}

onMounted(() => {
  void loadMenuTree()
})
</script>

<template>
  <div class="tpcm-page tpcm-page-full">
    <div class="tpcm-card tpcm-toolbar">
      <div class="tpcm-toolbar-left">
        <el-input
          v-model="keyword"
          placeholder="搜索菜单名称 / 权限码"
          clearable
          style="width: 240px"
          @keyup.enter="loadMenuTree"
          @clear="loadMenuTree"
        />
        <el-button type="primary" :icon="Search" @click="loadMenuTree">查询</el-button>
        <el-button :icon="Refresh" @click="loadMenuTree">刷新</el-button>
      </div>
    </div>

    <div class="tpcm-card tpcm-card-fill">
      <div class="tpcm-table-wrap">
        <el-table
          v-loading="loading"
          :data="menuTree"
          row-key="id"
          default-expand-all
          border
          stripe
          size="small"
          height="100%"
          :tree-props="{ children: 'children' }"
        >
        <el-table-column prop="menuName" label="菜单 / 权限名称" min-width="200">
          <template #default="{ row }">
            <strong>{{ row.menuName }}</strong>
          </template>
        </el-table-column>

        <el-table-column label="类型" width="76" align="center">
          <template #default="{ row }">
            <el-tag :type="typeTag(row.menuType).type" size="small" effect="plain">
              {{ typeTag(row.menuType).label }}
            </el-tag>
          </template>
        </el-table-column>

        <el-table-column prop="sortOrder" label="排序" width="72" align="center" />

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

        <el-table-column prop="remarkText" label="备注说明" min-width="220" show-overflow-tooltip>
          <template #default="{ row }">
            <span>{{ row.remarkText || '-' }}</span>
          </template>
        </el-table-column>

        <el-table-column label="操作" width="80" align="center" fixed="right">
          <template #default="{ row }">
            <el-button
              v-perm="'sys:menu:update'"
              type="primary"
              link
              size="small"
              @click="openEdit(row)"
            >
              编辑
            </el-button>
          </template>
        </el-table-column>
      </el-table>
      </div>
    </div>

    <el-dialog v-model="dialogVisible" title="编辑菜单" width="520px" destroy-on-close :close-on-click-modal="false">
      <el-descriptions
        v-if="currentMenu"
        :column="1"
        border
        size="small"
        style="margin-bottom: 16px"
      >
        <el-descriptions-item label="资源类型">
          <el-tag :type="typeTag(currentMenu.menuType).type" size="small" effect="plain">
            {{ typeTag(currentMenu.menuType).label }}
          </el-tag>
        </el-descriptions-item>
        <el-descriptions-item label="权限标识码">
          <span class="tpcm-mono">{{ currentMenu.permCode || '-' }}</span>
        </el-descriptions-item>
      </el-descriptions>

      <el-form ref="formRef" :model="menuForm" :rules="rules" label-width="92px">
        <el-form-item label="节点名称" prop="menuName">
          <el-input v-model="menuForm.menuName" maxlength="64" placeholder="请输入菜单或按钮名称" />
        </el-form-item>

        <el-row :gutter="12">
          <el-col v-if="currentMenu?.menuType === 2" :span="12">
            <el-form-item label="菜单图标">
              <el-select v-model="menuForm.iconName" clearable filterable style="width: 100%">
                <template #prefix>
                  <el-icon v-if="menuForm.iconName && MENU_ICON_REGISTRY[menuForm.iconName]">
                    <component :is="MENU_ICON_REGISTRY[menuForm.iconName]" />
                  </el-icon>
                </template>
                <el-option v-for="ic in iconOptions" :key="ic" :label="ic" :value="ic">
                  <div style="display: flex; align-items: center; gap: 8px">
                    <el-icon><component :is="MENU_ICON_REGISTRY[ic]" /></el-icon>
                    <span>{{ ic }}</span>
                  </div>
                </el-option>
              </el-select>
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="显示排序">
              <el-input-number v-model="menuForm.sortOrder" :min="0" :max="999" style="width: 100%" />
            </el-form-item>
          </el-col>
        </el-row>

        <el-form-item v-if="currentMenu?.menuType !== 1" label="启用状态">
          <el-radio-group v-model="menuForm.statusFlag" :disabled="isSelfLockProtected">
            <el-radio :value="1">启用</el-radio>
            <el-radio :value="0">停用</el-radio>
          </el-radio-group>
          <div v-if="isSelfLockProtected" class="tpcm-form-tip">
            菜单管理入口受保护，不允许停用
          </div>
        </el-form-item>

        <el-form-item label="备注说明">
          <el-input v-model="menuForm.remarkText" type="textarea" :rows="2" maxlength="500" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="handleSubmit">确定保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>
