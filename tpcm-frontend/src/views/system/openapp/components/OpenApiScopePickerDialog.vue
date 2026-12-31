<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { Plus, Search } from '@element-plus/icons-vue'
import type { OpenApiScopeVO } from '@/types/api'

/**
 * 第三方 OpenAPI 接口权限范围（Scope）独立选择器弹窗
 * 设计原因：原下拉框固定 34px 行高导致中文说明被裁剪，且扁平列表无法支撑数十上百个接口；
 * 这里改为按模块分组、支持全文检索、仅看已选、分组全选，并保留自定义/历史权限码能力。
 */

interface ScopeItem {
  permCode: string
  httpMethod: string
  path: string
  desc: string
  groupKey: string
  isCustom: boolean
}

interface ScopeGroup {
  key: string
  label: string
  items: ScopeItem[]
  selectedCount: number
}

const CUSTOM_GROUP_KEY = '__custom__'
const KNOWN_GROUP_LABELS: Record<string, string> = {
  'open:audit': '审计日志 (open:audit)',
  'open:dict': '数据字典 (open:dict)',
  'open:notify': '消息通知 (open:notify)',
  [CUSTOM_GROUP_KEY]: '自定义 / 历史权限码'
}

const props = withDefaults(
  defineProps<{
    visible: boolean
    modelValue: string[]
    availableScopes: OpenApiScopeVO[]
    maxPermCodesLength?: number
  }>(),
  {
    maxPermCodesLength: 1000
  }
)

const emit = defineEmits<{
  (e: 'update:visible', value: boolean): void
  (e: 'update:modelValue', value: string[]): void
}>()

const keyword = ref('')
const viewMode = ref<'all' | 'selected'>('all')
const activeGroupKey = ref<string>('all')
const customCodeInput = ref('')
const draftSelected = ref<Set<string>>(new Set())

watch(
  () => props.visible,
  (vis) => {
    if (!vis) return
    const cleaned = (props.modelValue || [])
      .map((s) => s.trim())
      .filter((s) => s && s !== '*')
    draftSelected.value = new Set(cleaned)
    keyword.value = ''
    viewMode.value = 'all'
    activeGroupKey.value = 'all'
    customCodeInput.value = ''
  },
  { immediate: true }
)

function deriveGroupKey(permCode: string): string {
  const parts = permCode.split(':').filter(Boolean)
  if (parts.length >= 3) {
    return `${parts[0]}:${parts[1]}`
  }
  if (parts.length === 2) {
    return parts[0]
  }
  return 'other'
}

function getGroupLabel(key: string): string {
  return KNOWN_GROUP_LABELS[key] || (key === 'other' ? '其他接口' : key)
}

const allScopeItems = computed<ScopeItem[]>(() => {
  const byCode = new Map<string, ScopeItem>()

  for (const sc of props.availableScopes || []) {
    const code = (sc.permCode || '').trim()
    if (!code || byCode.has(code)) continue
    byCode.set(code, {
      permCode: code,
      httpMethod: (sc.httpMethod || 'ANY').trim(),
      path: (sc.path || '').trim(),
      desc: (sc.desc || '').trim(),
      groupKey: deriveGroupKey(code),
      isCustom: false
    })
  }

  // 保留历史/自定义权限码，避免弹窗编辑时被静默丢弃
  const preservedCodes = new Set<string>([
    ...(props.modelValue || []).map((s) => s.trim()).filter((s) => s && s !== '*'),
    ...draftSelected.value
  ])
  for (const code of preservedCodes) {
    if (byCode.has(code)) continue
    byCode.set(code, {
      permCode: code,
      httpMethod: 'CUSTOM',
      path: '',
      desc: '未在当前接口目录中注册（自定义或历史权限码）',
      groupKey: CUSTOM_GROUP_KEY,
      isCustom: true
    })
  }

  return Array.from(byCode.values()).sort((a, b) => a.permCode.localeCompare(b.permCode))
})

const sidebarGroups = computed<ScopeGroup[]>(() => {
  const map = new Map<string, ScopeItem[]>()
  for (const item of allScopeItems.value) {
    const list = map.get(item.groupKey)
    if (list) {
      list.push(item)
    } else {
      map.set(item.groupKey, [item])
    }
  }
  const keys = Array.from(map.keys()).sort((a, b) => {
    if (a === CUSTOM_GROUP_KEY) return 1
    if (b === CUSTOM_GROUP_KEY) return -1
    return a.localeCompare(b)
  })
  return keys.map((key) => {
    const items = map.get(key) || []
    const selectedCount = items.filter((item) => draftSelected.value.has(item.permCode)).length
    return {
      key,
      label: getGroupLabel(key),
      items,
      selectedCount
    }
  })
})

const filteredItems = computed<ScopeItem[]>(() => {
  const kw = keyword.value.trim().toLowerCase()
  return allScopeItems.value.filter((item) => {
    if (viewMode.value === 'selected' && !draftSelected.value.has(item.permCode)) {
      return false
    }
    if (activeGroupKey.value !== 'all' && item.groupKey !== activeGroupKey.value) {
      return false
    }
    if (!kw) return true
    return (
      item.permCode.toLowerCase().includes(kw) ||
      item.path.toLowerCase().includes(kw) ||
      item.httpMethod.toLowerCase().includes(kw) ||
      item.desc.toLowerCase().includes(kw)
    )
  })
})

const visibleGroups = computed<ScopeGroup[]>(() => {
  const map = new Map<string, ScopeItem[]>()
  for (const item of filteredItems.value) {
    const list = map.get(item.groupKey)
    if (list) {
      list.push(item)
    } else {
      map.set(item.groupKey, [item])
    }
  }
  const keys = Array.from(map.keys()).sort((a, b) => {
    if (a === CUSTOM_GROUP_KEY) return 1
    if (b === CUSTOM_GROUP_KEY) return -1
    return a.localeCompare(b)
  })
  return keys.map((key) => {
    const items = map.get(key) || []
    const selectedCount = items.filter((item) => draftSelected.value.has(item.permCode)).length
    return {
      key,
      label: getGroupLabel(key),
      items,
      selectedCount
    }
  })
})

const selectedCount = computed(() => draftSelected.value.size)
const joinedLength = computed(() => Array.from(draftSelected.value).join(',').length)
const isOverLength = computed(() => joinedLength.value > props.maxPermCodesLength)

function setItemSelected(permCode: string, checked: boolean): void {
  const next = new Set(draftSelected.value)
  if (checked) {
    next.add(permCode)
  } else {
    next.delete(permCode)
  }
  draftSelected.value = next
}

function toggleItem(permCode: string): void {
  setItemSelected(permCode, !draftSelected.value.has(permCode))
}

function toggleGroupVisible(group: ScopeGroup, checked: boolean): void {
  const next = new Set(draftSelected.value)
  for (const item of group.items) {
    if (checked) {
      next.add(item.permCode)
    } else {
      next.delete(item.permCode)
    }
  }
  draftSelected.value = next
}

function selectAllCurrent(): void {
  const next = new Set(draftSelected.value)
  for (const item of filteredItems.value) {
    next.add(item.permCode)
  }
  draftSelected.value = next
}

function clearAllSelected(): void {
  draftSelected.value = new Set()
}

function handleAddCustomScope(): void {
  const code = customCodeInput.value.trim()
  if (!code) {
    ElMessage.warning('请输入自定义权限码')
    return
  }
  if (code === '*') {
    ElMessage.warning('如需放行全部接口，请在上一层打开“放行全部开放接口 (*)”开关')
    return
  }
  if (/[\s,]/.test(code)) {
    ElMessage.warning('权限码不能包含空白字符或英文逗号')
    return
  }
  const next = new Set(draftSelected.value)
  next.add(code)
  draftSelected.value = next
  customCodeInput.value = ''
}

function methodTagType(method: string): 'success' | 'primary' | 'warning' | 'danger' | 'info' {
  const upper = method.toUpperCase()
  if (upper.includes('DELETE')) return 'danger'
  if (upper.includes('PUT') || upper.includes('PATCH')) return 'warning'
  if (upper.includes('POST')) return 'success'
  if (upper.includes('GET')) return 'primary'
  return 'info'
}

function handleCancel(): void {
  emit('update:visible', false)
}

function handleConfirm(): void {
  if (isOverLength.value) {
    ElMessage.warning(
      `已选权限码拼接后长度为 ${joinedLength.value} 字符，超出后端上限 ${props.maxPermCodesLength} 字符，请精简后再保存`
    )
    return
  }
  emit('update:modelValue', Array.from(draftSelected.value))
  emit('update:visible', false)
}
</script>

<template>
  <el-dialog
    :model-value="visible"
    title="选择开放接口权限范围"
    width="780px"
    top="6vh"
    destroy-on-close
    :close-on-click-modal="false"
    @update:model-value="emit('update:visible', $event)"
  >
    <div class="scope-picker">
      <!-- 顶部筛选与批量操作栏 -->
      <div class="scope-toolbar">
        <el-input
          v-model="keyword"
          placeholder="搜索权限码 / 接口路径 / 功能说明"
          clearable
          :prefix-icon="Search"
          class="scope-search"
        />
        <el-radio-group v-model="viewMode" size="small" class="scope-view-toggle">
          <el-radio-button value="all">全部 ({{ allScopeItems.length }})</el-radio-button>
          <el-radio-button value="selected">仅看已选 ({{ selectedCount }})</el-radio-button>
        </el-radio-group>
        <div class="scope-batch-actions">
          <el-button size="small" :disabled="filteredItems.length === 0" @click="selectAllCurrent">
            全选当前
          </el-button>
          <el-button size="small" :disabled="selectedCount === 0" @click="clearAllSelected">
            清空已选
          </el-button>
        </div>
      </div>

      <!-- 双栏主体：左侧模块导航 + 右侧分组接口列表 -->
      <div class="scope-body">
        <aside class="scope-sidebar" aria-label="接口模块分组">
          <button
            type="button"
            class="scope-nav-item"
            :class="{ 'is-active': activeGroupKey === 'all' }"
            @click="activeGroupKey = 'all'"
          >
            <span class="scope-nav-label">全部模块</span>
            <span class="scope-nav-count">{{ selectedCount }}/{{ allScopeItems.length }}</span>
          </button>
          <button
            v-for="group in sidebarGroups"
            :key="group.key"
            type="button"
            class="scope-nav-item"
            :class="{ 'is-active': activeGroupKey === group.key }"
            @click="activeGroupKey = group.key"
          >
            <span class="scope-nav-label" :title="group.label">{{ group.label }}</span>
            <span class="scope-nav-count">{{ group.selectedCount }}/{{ group.items.length }}</span>
          </button>
        </aside>

        <div class="scope-list">
          <el-empty
            v-if="visibleGroups.length === 0"
            description="没有匹配的开放接口"
            :image-size="64"
          />
          <section v-for="group in visibleGroups" :key="group.key" class="scope-group">
            <div class="scope-group-header">
              <el-checkbox
                :model-value="group.selectedCount === group.items.length && group.items.length > 0"
                :indeterminate="group.selectedCount > 0 && group.selectedCount < group.items.length"
                @change="(val: unknown) => toggleGroupVisible(group, Boolean(val))"
              >
                <span class="scope-group-title">{{ group.label }}</span>
              </el-checkbox>
              <span class="scope-group-count">{{ group.selectedCount }}/{{ group.items.length }}</span>
            </div>

            <div class="scope-items">
              <div
                v-for="item in group.items"
                :key="item.permCode"
                class="scope-item"
                :class="{ 'is-selected': draftSelected.has(item.permCode) }"
                role="checkbox"
                :aria-checked="draftSelected.has(item.permCode)"
                tabindex="0"
                @click="toggleItem(item.permCode)"
                @keydown.enter.prevent="toggleItem(item.permCode)"
                @keydown.space.prevent="toggleItem(item.permCode)"
              >
                <el-checkbox
                  :model-value="draftSelected.has(item.permCode)"
                  class="scope-item-checkbox"
                  @click.stop
                  @change="(val: unknown) => setItemSelected(item.permCode, Boolean(val))"
                />
                <div class="scope-item-content">
                  <div class="scope-item-head">
                    <strong class="tpcm-mono scope-code">{{ item.permCode }}</strong>
                    <el-tag
                      size="small"
                      :type="methodTagType(item.httpMethod)"
                      effect="plain"
                    >
                      {{ item.httpMethod }}
                    </el-tag>
                    <span v-if="item.path" class="tpcm-mono scope-path">{{ item.path }}</span>
                  </div>
                  <div class="scope-desc">{{ item.desc || '暂无接口说明' }}</div>
                </div>
              </div>
            </div>
          </section>
        </div>
      </div>

      <!-- 底部手动新增自定义权限码 -->
      <div class="scope-custom-bar">
        <el-input
          v-model="customCodeInput"
          size="small"
          placeholder="如需授权尚未注册的权限码，可在此手动添加（如 open:custom:sync）"
          clearable
          @keyup.enter="handleAddCustomScope"
        />
        <el-button size="small" :icon="Plus" @click="handleAddCustomScope">
          添加自定义权限码
        </el-button>
      </div>
    </div>

    <template #footer>
      <div class="scope-footer">
        <div class="scope-footer-summary">
          <span>已选 <strong>{{ selectedCount }}</strong> 项</span>
          <span class="scope-length" :class="{ 'is-danger': isOverLength }">
            {{ joinedLength }} / {{ maxPermCodesLength }} 字符
          </span>
        </div>
        <div class="scope-footer-actions">
          <el-button @click="handleCancel">取消</el-button>
          <el-button type="primary" @click="handleConfirm">确定</el-button>
        </div>
      </div>
    </template>
  </el-dialog>
</template>

<style scoped>
.scope-picker {
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.scope-toolbar {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
}

.scope-search {
  flex: 1;
  min-width: 220px;
}

.scope-batch-actions {
  display: inline-flex;
  align-items: center;
  gap: 6px;
}

.scope-batch-actions :deep(.el-button + .el-button) {
  margin-left: 0;
}

.scope-body {
  display: flex;
  height: 380px;
  border: 1px solid var(--tpcm-border-color);
  border-radius: var(--tpcm-radius);
  overflow: hidden;
  background: var(--tpcm-bg-card);
}

.scope-sidebar {
  width: 196px;
  flex-shrink: 0;
  border-right: 1px solid var(--tpcm-border-color);
  background: var(--tpcm-bg-subtle);
  overflow-y: auto;
  padding: 6px;
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.scope-nav-item {
  width: 100%;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  padding: 8px 10px;
  border: 1px solid transparent;
  border-radius: 6px;
  background: transparent;
  color: var(--tpcm-text-regular);
  font-size: 12.5px;
  text-align: left;
  cursor: pointer;
}

.scope-nav-item:hover {
  background: var(--el-fill-color-light);
}

.scope-nav-item.is-active {
  background: var(--el-color-primary-light-9);
  border-color: var(--el-color-primary-light-7);
  color: var(--el-color-primary);
  font-weight: 600;
}

.scope-nav-label {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.scope-nav-count {
  flex-shrink: 0;
  font-size: 11.5px;
  padding: 1px 6px;
  border-radius: 999px;
  background: var(--el-fill-color);
  color: var(--tpcm-text-secondary);
}

.scope-nav-item.is-active .scope-nav-count {
  background: var(--el-color-primary-light-8);
  color: var(--el-color-primary);
}

.scope-list {
  flex: 1;
  min-width: 0;
  overflow-y: auto;
  padding: 10px 12px;
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.scope-group {
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.scope-group-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 2px 4px;
  border-bottom: 1px dashed var(--tpcm-border-color);
}

.scope-group-title {
  font-size: 13px;
  font-weight: 600;
  color: var(--tpcm-text-primary);
}

.scope-group-count {
  font-size: 12px;
  color: var(--tpcm-text-secondary);
}

.scope-items {
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.scope-item {
  display: flex;
  align-items: flex-start;
  gap: 8px;
  padding: 8px 10px;
  border: 1px solid var(--tpcm-border-color);
  border-radius: 6px;
  line-height: 1.45;
  cursor: pointer;
  background: var(--tpcm-bg-card);
  transition: border-color 0.15s ease, background-color 0.15s ease;
}

.scope-item:hover {
  border-color: var(--el-color-primary-light-5);
  background: var(--el-fill-color-extra-light);
}

.scope-item.is-selected {
  border-color: var(--el-color-primary);
  background: var(--el-color-primary-light-9);
}

.scope-item-checkbox {
  height: 20px;
  flex-shrink: 0;
}

.scope-item-content {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.scope-item-head {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
}

.scope-code {
  color: var(--tpcm-text-primary);
  word-break: break-all;
}

.scope-path {
  font-size: 12px;
  color: var(--tpcm-text-secondary);
  word-break: break-all;
}

.scope-desc {
  font-size: 12px;
  color: var(--tpcm-text-secondary);
  line-height: 1.45;
  white-space: normal;
  word-break: break-word;
}

.scope-custom-bar {
  display: flex;
  align-items: center;
  gap: 8px;
}

.scope-footer {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}

.scope-footer-summary {
  display: flex;
  align-items: center;
  gap: 12px;
  font-size: 13px;
  color: var(--tpcm-text-regular);
}

.scope-length {
  font-size: 12px;
  color: var(--tpcm-text-secondary);
}

.scope-length.is-danger {
  color: var(--el-color-danger);
  font-weight: 600;
}

.scope-footer-actions {
  display: inline-flex;
  align-items: center;
  gap: 8px;
}

@media (max-width: 720px) {
  .scope-body {
    flex-direction: column;
    height: 440px;
  }

  .scope-sidebar {
    width: 100%;
    max-height: 120px;
    border-right: none;
    border-bottom: 1px solid var(--tpcm-border-color);
  }
}
</style>
