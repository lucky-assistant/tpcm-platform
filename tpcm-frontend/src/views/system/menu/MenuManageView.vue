<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox, type FormInstance, type FormRules } from 'element-plus'
import { Plus, Refresh, Search } from '@element-plus/icons-vue'
import { createMenuApi, deleteMenuApi, getMenuTreeApi, updateMenuApi } from '@/api/menu'
import DictTag from '@/components/DictTag.vue'
import { useAuthStore } from '@/stores/auth'
import { AVAILABLE_VIEW_PATHS, registerDynamicRoutes } from '@/router/dynamicRoutes'
import { MENU_ICON_NAMES, MENU_ICON_REGISTRY } from '@/utils/icons'
import type { MenuTreeVO } from '@/types/api'

/**
 * 动态菜单与三级按钮权限管理页面
 * 特性：
 * 1. 可视化维护“一级目录 -> 二级页面菜单 -> 三级按钮权限”，告别手写 SQL 改库；
 * 2. 页面组件路径支持从工程已有视图下拉选择或自定义输入，新增/调整后实时同步侧边栏与动态路由。
 */

const router = useRouter()
const authStore = useAuthStore()

const loading = ref(false)
const keyword = ref('')
const menuTree = ref<MenuTreeVO[]>([])
const fullMenuTree = ref<MenuTreeVO[]>([])

const dialogVisible = ref(false)
const isEdit = ref(false)
const saving = ref(false)
const formRef = ref<FormInstance>()

const iconOptions = MENU_ICON_NAMES

const menuForm = reactive({
  id: '' as string | undefined,
  parentId: '0',
  menuName: '',
  menuType: 2 as 1 | 2 | 3,
  permCode: '',
  licenseModule: '',
  routePath: '',
  componentPath: '',
  iconName: 'Document',
  visibleFlag: 1,
  sortOrder: 1,
  statusFlag: 1,
  remarkText: ''
})

const rules: FormRules = {
  menuName: [{ required: true, message: '请输入菜单或按钮名称', trigger: 'blur' }],
  routePath: [
    {
      validator: (_rule, value: string, callback) => {
        if (menuForm.menuType === 2 && (!value || !value.trim())) {
          callback(new Error('页面菜单必须填写路由路径（如 /biz/order）或外链地址'))
          return
        }
        callback()
      },
      trigger: 'blur'
    }
  ]
}

/** 仅允许选择“顶级根目录 / 目录 / 页面菜单”作为上级（基于全量树，且禁用当前编辑节点及其后代防环） */
const parentMenuOptions = computed(() => {
  const filterParents = (
    nodes: MenuTreeVO[],
    ancestorDisabled: boolean
  ): Array<MenuTreeVO & { disabled?: boolean }> => {
    const res: Array<MenuTreeVO & { disabled?: boolean }> = []
    for (const n of nodes) {
      if (n.menuType === 3) continue
      const selfDisabled = Boolean(isEdit.value && menuForm.id && String(n.id) === String(menuForm.id))
      const disabled = ancestorDisabled || selfDisabled
      res.push({
        ...n,
        disabled,
        children: n.children ? filterParents(n.children, disabled) : []
      })
    }
    return res
  }
  return [
    {
      id: '0',
      menuName: '顶层根目录',
      children: filterParents(fullMenuTree.value, false)
    }
  ]
})

async function loadMenuTree(): Promise<void> {
  loading.value = true
  try {
    const kw = keyword.value.trim() || undefined
    const res = (await getMenuTreeApi(kw)) || []
    menuTree.value = res
    if (!kw) {
      fullMenuTree.value = res
    }
  } finally {
    loading.value = false
  }
}

async function ensureFullMenuTreeLoaded(): Promise<void> {
  if (fullMenuTree.value.length > 0 && !keyword.value.trim()) return
  try {
    fullMenuTree.value = (await getMenuTreeApi()) || []
  } catch {
    // 保留现有数据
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

function openCreate(parentRow?: MenuTreeVO): void {
  isEdit.value = false
  menuForm.id = undefined
  if (!parentRow) {
    menuForm.parentId = '0'
    menuForm.menuType = 1
  } else if (parentRow.menuType === 1) {
    menuForm.parentId = parentRow.id
    menuForm.menuType = 2
  } else {
    menuForm.parentId = parentRow.id
    menuForm.menuType = 3
  }
  menuForm.menuName = ''
  menuForm.permCode = ''
  menuForm.licenseModule = ''
  menuForm.routePath = ''
  menuForm.componentPath = ''
  menuForm.iconName = menuForm.menuType === 1 ? 'Folder' : 'Document'
  menuForm.visibleFlag = 1
  menuForm.sortOrder = 1
  menuForm.statusFlag = 1
  menuForm.remarkText = ''
  void ensureFullMenuTreeLoaded()
  dialogVisible.value = true
}

function openEdit(row: MenuTreeVO): void {
  isEdit.value = true
  menuForm.id = row.id
  menuForm.parentId = row.parentId || '0'
  menuForm.menuName = row.menuName
  menuForm.menuType = (row.menuType as 1 | 2 | 3) || 2
  menuForm.permCode = row.permCode || ''
  menuForm.licenseModule = row.licenseModule || ''
  menuForm.routePath = row.routePath || ''
  menuForm.componentPath = row.componentPath || ''
  menuForm.iconName = row.iconName || ''
  menuForm.visibleFlag = row.visibleFlag ?? 1
  menuForm.sortOrder = row.sortOrder ?? 1
  menuForm.statusFlag = row.statusFlag ?? 1
  menuForm.remarkText = row.remarkText || ''
  void ensureFullMenuTreeLoaded()
  dialogVisible.value = true
}

async function handleSubmit(): Promise<void> {
  if (!formRef.value) return
  const valid = await formRef.value.validate().catch(() => false)
  if (!valid) return

  saving.value = true
  try {
    const payload = {
      id: menuForm.id,
      parentId: menuForm.parentId || '0',
      menuName: menuForm.menuName.trim(),
      menuType: menuForm.menuType,
      permCode: menuForm.permCode.trim() || undefined,
      licenseModule: menuForm.licenseModule.trim() || undefined,
      routePath: menuForm.menuType === 3 ? undefined : menuForm.routePath.trim() || undefined,
      componentPath:
        menuForm.menuType === 2 ? menuForm.componentPath.trim() || undefined : undefined,
      iconName: menuForm.menuType === 3 ? undefined : menuForm.iconName.trim() || undefined,
      visibleFlag: menuForm.visibleFlag,
      sortOrder: menuForm.sortOrder,
      statusFlag: menuForm.statusFlag,
      remarkText: menuForm.remarkText.trim()
    }
    if (isEdit.value) {
      await updateMenuApi(payload)
      ElMessage.success('菜单权限已更新并实时生效')
    } else {
      await createMenuApi(payload)
      ElMessage.success('新增菜单权限成功')
    }
    dialogVisible.value = false
    await loadMenuTree()
    if (keyword.value.trim()) {
      await ensureFullMenuTreeLoaded()
    }
    await syncCurrentUserNav()
  } finally {
    saving.value = false
  }
}

function handleDelete(row: MenuTreeVO): void {
  ElMessageBox.confirm(`确定删除【${row.menuName}】吗？`, '删除确认', { type: 'warning' })
    .then(async () => {
      await deleteMenuApi(row.id)
      ElMessage.success('菜单节点已删除')
      await loadMenuTree()
      await syncCurrentUserNav()
    })
    .catch(() => {})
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
          placeholder="搜索菜单名称 / 权限码 / 授权模块 / 路由"
          clearable
          style="width: 260px"
          @keyup.enter="loadMenuTree"
          @clear="loadMenuTree"
        />
        <el-button type="primary" :icon="Search" @click="loadMenuTree">查询</el-button>
        <el-button :icon="Refresh" @click="loadMenuTree">刷新</el-button>
      </div>
      <div class="tpcm-toolbar-right">
        <el-button v-perm="'sys:menu:create'" type="primary" :icon="Plus" @click="openCreate()">
          新增菜单 / 权限
        </el-button>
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

        <el-table-column prop="licenseModule" label="授权模块" min-width="125" show-overflow-tooltip>
          <template #default="{ row }">
            <span class="tpcm-mono">{{ row.licenseModule || '-' }}</span>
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

        <el-table-column label="操作" width="175" fixed="right">
          <template #default="{ row }">
            <el-button
              v-if="row.menuType !== 3"
              v-perm="'sys:menu:create'"
              type="primary"
              link
              size="small"
              @click="openCreate(row)"
            >
              新增子项
            </el-button>
            <el-button
              v-perm="'sys:menu:update'"
              type="primary"
              link
              size="small"
              @click="openEdit(row)"
            >
              编辑
            </el-button>
            <el-button
              v-perm="'sys:menu:delete'"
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

    <el-dialog
      v-model="dialogVisible"
      :title="isEdit ? '编辑菜单与权限' : '新增菜单与权限'"
      width="560px"
      destroy-on-close
    >
      <el-form ref="formRef" :model="menuForm" :rules="rules" label-width="100px">
        <el-form-item label="上级节点">
          <el-tree-select
            v-model="menuForm.parentId"
            :data="parentMenuOptions"
            node-key="id"
            :props="{ label: 'menuName', children: 'children' }"
            check-strictly
            default-expand-all
            style="width: 100%"
          />
        </el-form-item>

        <el-form-item label="资源类型">
          <el-radio-group v-model="menuForm.menuType">
            <el-radio :value="1">一级目录</el-radio>
            <el-radio :value="2">页面菜单</el-radio>
            <el-radio :value="3">功能按钮</el-radio>
          </el-radio-group>
        </el-form-item>

        <el-form-item label="节点名称" prop="menuName">
          <el-input v-model="menuForm.menuName" maxlength="64" placeholder="例如：订单管理 / 审核通过" />
        </el-form-item>

        <el-form-item label="权限标识码">
          <el-input
            v-model="menuForm.permCode"
            maxlength="100"
            placeholder="例如：biz:order:view 或 biz:order:approve（与后端 @perm.has 一致）"
          />
        </el-form-item>

        <el-form-item label="授权模块码">
          <el-input
            v-model="menuForm.licenseModule"
            maxlength="64"
            :disabled="!authStore.isSuperAdmin"
            placeholder="例如：MOD_OPENAPI / MOD_AUDIT（留空表示基础必选或继承上级）"
          />
          <div class="tpcm-form-tip">
            留空表示基础必选或自动继承上级目录/菜单的授权模块，仅超级管理员可配置。
          </div>
        </el-form-item>

        <el-form-item v-if="menuForm.menuType === 2" label="路由地址" prop="routePath">
          <el-input
            v-model="menuForm.routePath"
            maxlength="200"
            placeholder="站内路由如 /biz/order，或完整外链 https://..."
          />
        </el-form-item>

        <el-form-item v-if="menuForm.menuType === 2" label="视图组件">
          <el-select
            v-model="menuForm.componentPath"
            filterable
            allow-create
            default-first-option
            clearable
            placeholder="下拉选择已有页面组件，或输入新组件相对路径（不含 .vue）"
            style="width: 100%"
          >
            <el-option v-for="p in AVAILABLE_VIEW_PATHS" :key="p" :label="p" :value="p" />
          </el-select>
          <div class="tpcm-form-tip">
            自动扫描 <span class="tpcm-mono">src/views/**</span> 现有页面；若组件尚未创建，访问时自动展示友好提示页不会白屏。
          </div>
        </el-form-item>

        <el-row :gutter="12">
          <el-col v-if="menuForm.menuType === 2" :span="12">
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
          <el-col v-if="menuForm.menuType !== 3" :span="12">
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
          <el-input v-model="menuForm.remarkText" type="textarea" :rows="2" maxlength="200" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="handleSubmit">确定保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>
