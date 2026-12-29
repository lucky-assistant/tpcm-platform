<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox, type FormInstance, type FormRules } from 'element-plus'
import { Plus, Refresh, Search } from '@element-plus/icons-vue'
import {
  createDictItemApi,
  createDictTypeApi,
  deleteDictItemApi,
  deleteDictTypeApi,
  getDictItemsManageApi,
  getDictTypesApi,
  refreshDictCacheApi,
  updateDictItemApi,
  updateDictTypeApi
} from '@/api/dict'
import DictTag from '@/components/DictTag.vue'
import { clearLocalDictCache } from '@/composables/useDict'
import { BUILTIN_DICT_CODES } from '@/constants/dict'
import type { DictItemVO, DictTypeVO } from '@/types/api'

/**
 * 数据字典同屏管理页（左类型 + 右字典项）
 * 设计目标：告别点击跳转新页面的繁琐层级，一屏完成字典分类切换与字典键值维护。
 */

/**
 * 字典数据项标签语义颜色选项（与后端 SysDictService.VALID_TAG_STYLES 及全站 DictTag 组件保持一致）。
 * 注意：标签颜色属于字典数据项（sys_dict_item.tag_style），全站状态/审计标签均依赖该字段渲染，不可移除。
 */
const TAG_STYLE_OPTIONS: Array<{
  value: 'primary' | 'success' | 'warning' | 'danger' | 'info'
  label: string
}> = [
  { value: 'primary', label: '默认蓝 (primary)' },
  { value: 'success', label: '成功绿 (success)' },
  { value: 'warning', label: '警告橙 (warning)' },
  { value: 'danger', label: '危险红 (danger)' },
  { value: 'info', label: '中性灰 (info)' }
]

function isBuiltinDict(dictCode?: string): boolean {
  return Boolean(dictCode && BUILTIN_DICT_CODES.has(dictCode.trim().toLowerCase()))
}

function isBuiltinType(row?: DictTypeVO | null): boolean {
  return Boolean(row && (row.builtinFlag === 1 || isBuiltinDict(row.dictCode)))
}

function isBuiltinItem(row?: DictItemVO | null): boolean {
  return Boolean(row && row.builtinFlag === 1)
}

const typeKeyword = ref('')
const typeLoading = ref(false)
const dictTypes = ref<DictTypeVO[]>([])
const currentType = ref<DictTypeVO | null>(null)

const itemLoading = ref(false)
const dictItems = ref<DictItemVO[]>([])
const cacheRefreshing = ref(false)

/* ---------------- 字典类型弹窗 ---------------- */
const typeDialogVisible = ref(false)
const isTypeEdit = ref(false)
const isEditingBuiltinType = ref(false)
const typeSaving = ref(false)
const typeFormRef = ref<FormInstance>()
const typeForm = reactive({
  id: '' as string | undefined,
  dictCode: '',
  dictName: '',
  statusFlag: 1,
  remarkText: ''
})

const typeRules: FormRules = {
  dictCode: [
    { required: true, message: '请输入字典编码（如 biz_order_status）', trigger: 'blur' },
    { pattern: /^[a-zA-Z0-9_:-]{2,64}$/, message: '仅限字母、数字或下划线', trigger: 'blur' }
  ],
  dictName: [{ required: true, message: '请输入字典中文名称', trigger: 'blur' }]
}

/* ---------------- 字典数据项弹窗 ---------------- */
const itemDialogVisible = ref(false)
const isItemEdit = ref(false)
const isEditingBuiltinItem = ref(false)
const itemSaving = ref(false)
const itemFormRef = ref<FormInstance>()
const itemForm = reactive({
  id: '' as string | undefined,
  dictCode: '',
  itemLabel: '',
  itemValue: '',
  tagStyle: 'primary',
  sortOrder: 1,
  statusFlag: 1,
  remarkText: ''
})

const itemRules: FormRules = {
  itemLabel: [{ required: true, message: '请输入展示标签名称', trigger: 'blur' }],
  itemValue: [{ required: true, message: '请输入字典存储键值', trigger: 'blur' }]
}

async function loadDictTypes(): Promise<void> {
  typeLoading.value = true
  try {
    const list = await getDictTypesApi(typeKeyword.value.trim() || undefined)
    dictTypes.value = list || []
    if (dictTypes.value.length === 0) {
      itemReqSeq += 1
      itemLoading.value = false
      currentType.value = null
      dictItems.value = []
      return
    }
    const matched = currentType.value
      ? dictTypes.value.find((t) => t.id === currentType.value?.id)
      : undefined
    await handleSelectType(matched || dictTypes.value[0])
  } finally {
    typeLoading.value = false
  }
}

async function handleSelectType(row: DictTypeVO): Promise<void> {
  currentType.value = row
  await loadDictItems(row.dictCode)
}

let itemReqSeq = 0

async function loadDictItems(dictCode: string): Promise<void> {
  if (!dictCode) return
  const seq = ++itemReqSeq
  // 切换字典类型时先清空旧明细，避免请求失败或慢响应时残留上一字典数据
  dictItems.value = []
  itemLoading.value = true
  try {
    const list = (await getDictItemsManageApi(dictCode)) || []
    if (seq === itemReqSeq) {
      dictItems.value = list
    }
  } finally {
    if (seq === itemReqSeq) {
      itemLoading.value = false
    }
  }
}

async function handleRefreshCache(): Promise<void> {
  cacheRefreshing.value = true
  try {
    await refreshDictCacheApi()
    clearLocalDictCache()
    ElMessage.success('服务端与前端字典缓存已同步刷新')
  } finally {
    cacheRefreshing.value = false
  }
}

function openCreateType(): void {
  isTypeEdit.value = false
  isEditingBuiltinType.value = false
  typeForm.id = undefined
  typeForm.dictCode = ''
  typeForm.dictName = ''
  typeForm.statusFlag = 1
  typeForm.remarkText = ''
  typeDialogVisible.value = true
}

function openEditType(row: DictTypeVO): void {
  isTypeEdit.value = true
  isEditingBuiltinType.value = isBuiltinType(row)
  typeForm.id = row.id
  typeForm.dictCode = row.dictCode
  typeForm.dictName = row.dictName
  typeForm.statusFlag = row.statusFlag
  typeForm.remarkText = row.remarkText || ''
  typeDialogVisible.value = true
}

async function submitType(): Promise<void> {
  if (!typeFormRef.value) return
  const valid = await typeFormRef.value.validate().catch(() => false)
  if (!valid) return

  typeSaving.value = true
  try {
    const payload = {
      id: typeForm.id,
      dictCode: typeForm.dictCode.trim(),
      dictName: typeForm.dictName.trim(),
      statusFlag: typeForm.statusFlag,
      remarkText: typeForm.remarkText.trim()
    }
    if (isTypeEdit.value) {
      await updateDictTypeApi(payload)
      ElMessage.success('字典类型已更新')
    } else {
      await createDictTypeApi(payload)
      ElMessage.success('新增字典类型成功')
    }
    clearLocalDictCache(payload.dictCode)
    typeDialogVisible.value = false
    await loadDictTypes()
  } finally {
    typeSaving.value = false
  }
}

function handleDeleteType(row: DictTypeVO): void {
  ElMessageBox.confirm(
    `确定删除字典类型【${row.dictName} (${row.dictCode})】吗？`,
    '删除确认',
    { type: 'warning' }
  )
    .then(async () => {
      await deleteDictTypeApi(row.id)
      clearLocalDictCache(row.dictCode)
      if (currentType.value?.id === row.id) {
        currentType.value = null
      }
      ElMessage.success('字典类型已删除')
      await loadDictTypes()
    })
    .catch(() => {})
}

function openCreateItem(): void {
  if (!currentType.value) return
  isItemEdit.value = false
  isEditingBuiltinItem.value = false
  itemForm.id = undefined
  itemForm.dictCode = currentType.value.dictCode
  itemForm.itemLabel = ''
  itemForm.itemValue = ''
  itemForm.tagStyle = 'primary'
  itemForm.sortOrder = dictItems.value.length + 1
  itemForm.statusFlag = 1
  itemForm.remarkText = ''
  itemDialogVisible.value = true
}

function openEditItem(row: DictItemVO): void {
  isItemEdit.value = true
  isEditingBuiltinItem.value = isBuiltinItem(row)
  itemForm.id = row.id
  itemForm.dictCode = row.dictCode
  itemForm.itemLabel = row.itemLabel
  itemForm.itemValue = row.itemValue
  itemForm.tagStyle = row.tagStyle || 'primary'
  itemForm.sortOrder = row.sortOrder ?? 1
  itemForm.statusFlag = row.statusFlag ?? 1
  itemForm.remarkText = row.remarkText || ''
  itemDialogVisible.value = true
}

async function submitItem(): Promise<void> {
  if (!itemFormRef.value) return
  const valid = await itemFormRef.value.validate().catch(() => false)
  if (!valid) return

  itemSaving.value = true
  try {
    const payload = {
      id: itemForm.id,
      dictCode: itemForm.dictCode,
      itemLabel: itemForm.itemLabel.trim(),
      itemValue: itemForm.itemValue.trim(),
      tagStyle: itemForm.tagStyle,
      sortOrder: itemForm.sortOrder,
      statusFlag: itemForm.statusFlag,
      remarkText: itemForm.remarkText.trim()
    }
    if (isItemEdit.value) {
      await updateDictItemApi(payload)
      ElMessage.success('字典项修改成功')
    } else {
      await createDictItemApi(payload)
      ElMessage.success('新增字典项成功')
    }
    clearLocalDictCache(payload.dictCode)
    itemDialogVisible.value = false
    await loadDictItems(payload.dictCode)
  } finally {
    itemSaving.value = false
  }
}

function handleDeleteItem(row: DictItemVO): void {
  ElMessageBox.confirm(
    `确定删除字典项【${row.itemLabel} (${row.itemValue})】吗？若该键值已被历史业务数据引用，建议改用【停用】而非删除，以免历史记录无法正常翻译回显。`,
    '删除确认',
    { type: 'warning' }
  )
    .then(async () => {
      await deleteDictItemApi(row.id)
      clearLocalDictCache(row.dictCode)
      ElMessage.success('字典项已删除')
      await loadDictItems(row.dictCode)
    })
    .catch(() => {})
}

function safeTagType(style?: string): 'primary' | 'success' | 'warning' | 'danger' | 'info' {
  if (
    style === 'primary' ||
    style === 'success' ||
    style === 'warning' ||
    style === 'danger' ||
    style === 'info'
  ) {
    return style
  }
  return 'info'
}

onMounted(() => {
  void loadDictTypes()
})
</script>

<template>
  <div class="tpcm-page tpcm-page-full">
    <el-row :gutter="14" class="tpcm-split-row">
      <!-- 左栏：字典类型列表 -->
      <el-col :xs="24" :lg="10" class="tpcm-split-col">
        <div class="tpcm-card tpcm-card-fill">
          <div class="tpcm-toolbar" style="margin-bottom: 12px">
            <h3 class="tpcm-section-title">字典类型目录</h3>
            <div class="tpcm-toolbar-right">
              <el-button
                v-perm="'sys:dict:update'"
                :icon="Refresh"
                size="small"
                :loading="cacheRefreshing"
                @click="handleRefreshCache"
              >
                刷新缓存
              </el-button>
              <el-button
                v-perm="'sys:dict:create'"
                type="primary"
                size="small"
                :icon="Plus"
                @click="openCreateType"
              >
                新增类型
              </el-button>
            </div>
          </div>

          <div style="display: flex; gap: 8px; margin-bottom: 12px">
            <el-input
              v-model="typeKeyword"
              placeholder="输入字典名称或编码检索"
              clearable
              @keyup.enter="loadDictTypes"
              @clear="loadDictTypes"
            />
            <el-button :icon="Search" @click="loadDictTypes">搜索</el-button>
          </div>

          <div class="tpcm-table-wrap">
            <el-table
              v-loading="typeLoading"
              :data="dictTypes"
              border
              stripe
              height="100%"
              highlight-current-row
              row-key="id"
              :current-row-key="currentType?.id"
              @row-click="handleSelectType"
            >
            <el-table-column prop="dictName" label="字典名称" min-width="145">
              <template #default="{ row }">
                <div class="dict-name-cell">
                  <el-tooltip :content="row.dictName" placement="top" :show-after="300">
                    <span class="dict-name-text">{{ row.dictName }}</span>
                  </el-tooltip>
                  <el-tag
                    v-if="isBuiltinType(row)"
                    type="info"
                    size="small"
                    effect="plain"
                    class="dict-builtin-tag"
                  >
                    内置
                  </el-tag>
                </div>
              </template>
            </el-table-column>
            <el-table-column prop="dictCode" label="字典编码" min-width="135">
              <template #default="{ row }">
                <span class="tpcm-mono">{{ row.dictCode }}</span>
              </template>
            </el-table-column>
            <el-table-column label="状态" width="98" align="center">
              <template #default="{ row }">
                <DictTag
                  code="sys_common_status"
                  :value="row.statusFlag"
                  effect="plain"
                  :fallback-label="row.statusFlag === 1 ? '正常启用' : '已停用'"
                  :fallback-type="row.statusFlag === 1 ? 'success' : 'danger'"
                />
              </template>
            </el-table-column>
            <el-table-column label="操作" width="105" fixed="right">
              <template #default="{ row }">
                <el-button
                  v-perm="'sys:dict:update'"
                  type="primary"
                  link
                  size="small"
                  @click.stop="openEditType(row)"
                >
                  编辑
                </el-button>
                <el-button
                  v-if="!isBuiltinType(row)"
                  v-perm="'sys:dict:delete'"
                  type="danger"
                  link
                  size="small"
                  @click.stop="handleDeleteType(row)"
                >
                  删除
                </el-button>
              </template>
            </el-table-column>
          </el-table>
          </div>
        </div>
      </el-col>

      <!-- 右栏：选中类型的字典数据项列表 -->
      <el-col :xs="24" :lg="14" class="tpcm-split-col">
        <div class="tpcm-card tpcm-card-fill">
          <div class="tpcm-toolbar" style="margin-bottom: 12px">
            <div>
              <h3 class="tpcm-section-title">
                字典数据项明细
                <el-tag v-if="currentType" type="primary" effect="light" style="margin-left: 6px">
                  {{ currentType.dictName }} ({{ currentType.dictCode }})
                </el-tag>
              </h3>
            </div>

            <el-button
              v-if="currentType && !isBuiltinType(currentType)"
              v-perm="'sys:dict:create'"
              type="primary"
              :icon="Plus"
              @click="openCreateItem"
            >
              新增字典项
            </el-button>
          </div>

          <el-alert
            v-if="currentType && isBuiltinType(currentType)"
            type="info"
            :closable="false"
            show-icon
            style="margin-bottom: 12px"
            title="系统内置字典：键值与系统逻辑绑定，仅支持调整展示标签、标签颜色、排序与备注，不支持新增、停用或删除。"
          />
          <el-alert
            v-else-if="currentType && currentType.statusFlag === 0"
            type="warning"
            :closable="false"
            show-icon
            style="margin-bottom: 12px"
            title="当前字典类型已停用：业务端将暂不提供该字典的新选项（已有历史数据的回显与导出不受影响），重新启用该类型后将按各数据项自身状态恢复。"
          />

          <el-empty v-if="!currentType" description="请先在左侧点击选择一个字典类型" />

          <div v-else class="tpcm-table-wrap">
            <el-table v-loading="itemLoading" :data="dictItems" border stripe height="100%">
            <el-table-column label="字典标签" min-width="145">
              <template #default="{ row }">
                <div class="dict-name-cell">
                  <el-tag :type="safeTagType(row.tagStyle)" size="small" class="dict-label-tag">
                    {{ row.itemLabel }}
                  </el-tag>
                  <el-tag
                    v-if="isBuiltinItem(row)"
                    type="info"
                    size="small"
                    effect="plain"
                    class="dict-builtin-tag"
                  >
                    内置
                  </el-tag>
                </div>
              </template>
            </el-table-column>
            <el-table-column prop="itemValue" label="存储键值" min-width="100">
              <template #default="{ row }">
                <span class="tpcm-mono">{{ row.itemValue }}</span>
              </template>
            </el-table-column>
            <el-table-column prop="sortOrder" label="排序" width="70" align="center" />
            <el-table-column label="状态" width="108" align="center">
              <template #default="{ row }">
                <el-tooltip
                  v-if="currentType && currentType.statusFlag === 0 && row.statusFlag === 1"
                  content="数据项自身为启用态，因所属字典类型已停用而暂不对外生效（历史数据回显不受影响）；重新启用类型后自动恢复"
                  placement="top"
                >
                  <el-tag type="warning" size="small" effect="plain">随类型暂停</el-tag>
                </el-tooltip>
                <DictTag
                  v-else
                  code="sys_common_status"
                  :value="row.statusFlag"
                  effect="plain"
                  :fallback-label="row.statusFlag === 1 ? '正常启用' : '已停用'"
                  :fallback-type="row.statusFlag === 1 ? 'success' : 'danger'"
                />
              </template>
            </el-table-column>
            <el-table-column prop="remarkText" label="备注" min-width="120" show-overflow-tooltip />
            <el-table-column label="操作" width="110" fixed="right">
              <template #default="{ row }">
                <el-button
                  v-perm="'sys:dict:update'"
                  type="primary"
                  link
                  size="small"
                  @click="openEditItem(row)"
                >
                  编辑
                </el-button>
                <el-button
                  v-if="!isBuiltinItem(row)"
                  v-perm="'sys:dict:delete'"
                  type="danger"
                  link
                  size="small"
                  @click="handleDeleteItem(row)"
                >
                  删除
                </el-button>
              </template>
            </el-table-column>
          </el-table>
          </div>
        </div>
      </el-col>
    </el-row>

    <!-- 字典类型弹窗 -->
    <el-dialog
      v-model="typeDialogVisible"
      :title="isTypeEdit ? '编辑字典类型' : '新增字典类型'"
      width="460px"
      destroy-on-close
      :close-on-click-modal="false"
    >
      <el-form ref="typeFormRef" :model="typeForm" :rules="typeRules" label-width="90px">
        <el-form-item label="字典编码" prop="dictCode">
          <el-input
            v-model="typeForm.dictCode"
            :disabled="isTypeEdit"
            placeholder="例如：biz_pay_channel"
          />
          <div
            v-if="isTypeEdit"
            style="font-size: 12px; color: var(--el-text-color-secondary); margin-top: 4px"
          >
            字典编码创建后不可修改
          </div>
        </el-form-item>
        <el-form-item label="字典名称" prop="dictName">
          <el-input v-model="typeForm.dictName" maxlength="50" placeholder="例如：支付渠道类型" />
        </el-form-item>
        <el-form-item label="启用状态">
          <el-radio-group
            v-model="typeForm.statusFlag"
            :disabled="isTypeEdit && isEditingBuiltinType"
          >
            <el-radio :value="1">启用</el-radio>
            <el-radio :value="0">停用</el-radio>
          </el-radio-group>
          <div
            v-if="isTypeEdit && isEditingBuiltinType"
            style="font-size: 12px; color: var(--el-text-color-secondary); margin-top: 4px"
          >
            内置字典类型不允许修改编码、停用或删除
          </div>
        </el-form-item>
        <el-form-item label="备注说明">
          <el-input v-model="typeForm.remarkText" type="textarea" :rows="2" maxlength="200" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="typeDialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="typeSaving" @click="submitType">保存</el-button>
      </template>
    </el-dialog>

    <!-- 字典数据项弹窗 -->
    <el-dialog
      v-model="itemDialogVisible"
      :title="isItemEdit ? '编辑字典数据项' : '新增字典数据项'"
      width="520px"
      destroy-on-close
      :close-on-click-modal="false"
    >
      <el-form ref="itemFormRef" :model="itemForm" :rules="itemRules" label-width="90px">
        <el-alert
          v-if="currentType && !isBuiltinType(currentType) && currentType.statusFlag === 0"
          type="warning"
          :closable="false"
          show-icon
          style="margin-bottom: 14px"
          title="所属字典类型当前已停用，保存后暂不对外生效，待启用该类型后生效。"
        />
        <el-form-item label="所属字典">
          <span class="tpcm-mono">{{ itemForm.dictCode }}</span>
        </el-form-item>
        <el-form-item label="展示标签" prop="itemLabel">
          <el-input v-model="itemForm.itemLabel" maxlength="50" placeholder="例如：待审批" />
        </el-form-item>
        <el-form-item label="存储键值" prop="itemValue">
          <el-input
            v-model="itemForm.itemValue"
            :disabled="isItemEdit"
            maxlength="50"
            placeholder="例如：PENDING 或 1"
          />
          <div
            v-if="isItemEdit && isEditingBuiltinItem"
            style="font-size: 12px; color: var(--el-text-color-secondary); margin-top: 4px"
          >
            内置数据项锁定存储键值与启用状态，仅可修改展示标签、颜色、排序及备注
          </div>
          <div
            v-else-if="isItemEdit"
            style="font-size: 12px; color: var(--el-text-color-secondary); margin-top: 4px"
          >
            存储键值创建后不可修改；如需废弃请停用本项并新建，若误建且未使用可直接删除
          </div>
        </el-form-item>
        <el-form-item label="标签颜色" prop="tagStyle">
          <el-select v-model="itemForm.tagStyle" style="width: 100%">
            <el-option
              v-for="opt in TAG_STYLE_OPTIONS"
              :key="opt.value"
              :label="opt.label"
              :value="opt.value"
            >
              <div style="display: flex; align-items: center; justify-content: space-between">
                <span>{{ opt.label }}</span>
                <el-tag :type="opt.value" size="small">预览</el-tag>
              </div>
            </el-option>
          </el-select>
        </el-form-item>
        <el-row :gutter="12">
          <el-col :span="12">
            <el-form-item label="显示排序">
              <el-input-number v-model="itemForm.sortOrder" :min="1" :max="999" style="width: 100%" />
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="启用状态">
              <el-radio-group
                v-model="itemForm.statusFlag"
                class="tpcm-radio-inline"
                :disabled="isItemEdit && isEditingBuiltinItem"
              >
                <el-radio :value="1">启用</el-radio>
                <el-radio :value="0">停用</el-radio>
              </el-radio-group>
            </el-form-item>
          </el-col>
        </el-row>
        <el-form-item label="备注说明">
          <el-input v-model="itemForm.remarkText" type="textarea" :rows="2" maxlength="200" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="itemDialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="itemSaving" @click="submitItem">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.dict-name-cell {
  display: flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
}

.dict-name-text {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  min-width: 0;
}

.dict-builtin-tag,
.dict-label-tag {
  flex-shrink: 0;
}
</style>
