<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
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
 * 1. 菜单拓扑、权限标识码、路由、组件路径与授权模块属于出厂元数据，严禁在界面新增、物理删除或修改；
 * 2. 仅支持查看菜单树并受控调整节点名称、图标（页面菜单）、排序、侧栏显示（目录/页面）、启用状态与备注。
 */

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
  visibleFlag: 1,
  sortOrder: 1,
  statusFlag: 1,
  remarkText: ''
})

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
  menuForm.visibleFlag = row.visibleFlag ?? 1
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
    const isButton = currentMenu.value.menuType === 3
    await updateMenuApi({
      id: menuForm.id,
      menuName: menuForm.menuName.trim(),
      iconName: isButton ? undefined : menuForm.iconName.trim() || undefined,
      visibleFlag: isButton ? undefined : menuForm.visibleFlag,
      sortOrder: menuForm.sortOrder,
      statusFlag: menuForm.statusFlag,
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
  <div class="tpcm-page">
    <div class="tpcm-card tpcm-toolbar">
      <div class="tpcm-toolbar-left">
        <el-input
          v-model="keyword"
          placeholder="搜索菜单名称 / 权限码 / 路由"
          clearable
          style="width: 240px"
          @keyup.enter="loadMenuTree"
          @clear="loadMenuTree"
        />
        <el-button type="primary" :icon="Search" @click="loadMenuTree">查询</el-button>
        <el-button :icon="Refresh" @click="loadMenuTree">刷新</el-button>
      </div>
    </div>

    <div class="tpcm-card">
      <el-table
        v-loading="loading"
        :data="menuTree"
        row-key="id"
        default-expand-all
        border
        stripe
        size="small"
        :tree-props="{ children: 'children' }"
      >
        <el-table-column prop="menuName" label="菜单 / 权限名称" min-width="180">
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

        <el-table-column prop="permCode" label="权限标识码" min-width="155" show-overflow-tooltip>
          <template #default="{ row }">
            <span class="tpcm-mono">{{ row.permCode || '-' }}</span>
          </template>
        </el-table-column>

        <el-table-column prop="routePath" label="路由地址" min-width="145" show-overflow-tooltip>
          <template #default="{ row }">
            <span class="tpcm-mono">{{ row.routePath || '-' }}</span>
          </template>
        </el-table-column>

        <el-table-column prop="componentPath" label="视图组件路径" min-width="195" show-overflow-tooltip>
          <template #default="{ row }">
            <span class="tpcm-mono">{{ row.componentPath || '-' }}</span>
          </template>
        </el-table-column>

        <el-table-column prop="sortOrder" label="排序" width="64" align="center" />

        <el-table-column label="状态" width="78" align="center">
          <template #default="{ row }">
            <DictTag
              code="sys_common_status"
              :value="row.statusFlag"
              :fallback-label="row.statusFlag === 1 ? '正常启用' : '已停用'"
              :fallback-type="row.statusFlag === 1 ? 'success' : 'danger'"
            />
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

    <el-dialog v-model="dialogVisible" title="编辑菜单与权限" width="540px" destroy-on-close>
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
        <el-descriptions-item v-if="currentMenu.menuType !== 3" label="路由地址">
          <span class="tpcm-mono">{{ currentMenu.routePath || '-' }}</span>
        </el-descriptions-item>
        <el-descriptions-item v-if="currentMenu.menuType === 2" label="视图组件">
          <span class="tpcm-mono">{{ currentMenu.componentPath || '-' }}</span>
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
              <el-input-number v-model="menuForm.sortOrder" :min="0" :max="999" />
            </el-form-item>
          </el-col>
        </el-row>

        <el-row :gutter="12">
          <el-col v-if="currentMenu?.menuType !== 3" :span="12">
            <el-form-item label="侧栏显示">
              <el-radio-group v-model="menuForm.visibleFlag">
                <el-radio :value="1">显示</el-radio>
                <el-radio :value="0">隐藏</el-radio>
              </el-radio-group>
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="启用状态">
              <el-radio-group v-model="menuForm.statusFlag">
                <el-radio :value="1">启用</el-radio>
                <el-radio :value="0">停用</el-radio>
              </el-radio-group>
            </el-form-item>
          </el-col>
        </el-row>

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
