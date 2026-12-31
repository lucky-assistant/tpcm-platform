<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox, type FormInstance, type FormRules } from 'element-plus'
import { CopyDocument, Key, Plus, Refresh, Search } from '@element-plus/icons-vue'
import {
  createOpenAppApi,
  deleteOpenAppApi,
  getOpenApiScopesApi,
  getOpenAppListApi,
  rotateOpenAppSecretApi,
  updateOpenAppApi
} from '@/api/openApp'
import DictTag from '@/components/DictTag.vue'
import { copyToClipboard } from '@/utils/clipboard'
import { createOptionalRule, isIpWhitelist } from '@/utils/validate'
import OpenApiScopePickerDialog from './components/OpenApiScopePickerDialog.vue'
import type { OpenApiScopeVO, OpenAppCredentialResultVO, OpenAppVO } from '@/types/api'

/**
 * 第三方应用接入凭证（OpenAPI）管理页面
 * 设计亮点：
 * 1. 极简零负担创建：仅【第三方应用名称】一项必填，其余 IP 白名单、QPS 限流、过期时间留空不限制；接口权限范围遵循 Fail-Closed（填 * 放行全部，留空默认拒绝带 Scope 要求的接口）；
 * 2. 列表页密钥自动脱敏展示（国密 SM4 加密落库），仅在新建或轮换密钥时一次性弹窗展示完整明文 AppSecret 供复制。
 */

const loading = ref(false)
const appList = ref<OpenAppVO[]>([])
const query = reactive({
  keyword: '',
  statusFlag: undefined as number | undefined
})
const MAX_PERM_CODES_LENGTH = 1000
const availableScopes = ref<OpenApiScopeVO[]>([])
const allowAllScopes = ref(false)
const selectedScopes = ref<string[]>([])
const scopePickerVisible = ref(false)

const scopeMetaMap = computed(() => {
  const map = new Map<string, OpenApiScopeVO>()
  for (const sc of availableScopes.value) {
    const code = (sc.permCode || '').trim()
    if (code && !map.has(code)) {
      map.set(code, sc)
    }
  }
  return map
})

const scopedAvailableCount = computed(() => scopeMetaMap.value.size)

function formatScopeTooltip(code: string): string {
  const meta = scopeMetaMap.value.get(code)
  if (!meta) return '自定义 / 未注册权限码'
  const head = `${meta.httpMethod} ${meta.path}`.trim()
  return meta.desc ? `${head} — ${meta.desc}` : head
}

function removeSelectedScope(code: string): void {
  selectedScopes.value = selectedScopes.value.filter((item) => item !== code)
}

function clearSelectedScopes(): void {
  selectedScopes.value = []
}

const dialogVisible = ref(false)
const isEdit = ref(false)
const saving = ref(false)
const formRef = ref<FormInstance>()

const appForm = reactive({
  id: '' as string | undefined,
  appName: '',
  ipWhitelist: '',
  permCodes: '',
  rateLimitQps: undefined as number | undefined,
  expireTime: '' as string | null,
  statusFlag: 1,
  remarkText: ''
})

const rules: FormRules = {
  appName: [{ required: true, message: '请输入第三方应用或对接系统名称', trigger: 'blur' }],
  ipWhitelist: [
    createOptionalRule(
      isIpWhitelist,
      'IP 白名单格式不正确，支持 *、IPv4/IPv6 或 CIDR 网段（英文逗号分隔）'
    )
  ]
}

function disablePastDate(date: Date): boolean {
  const todayStart = new Date()
  todayStart.setHours(0, 0, 0, 0)
  return date.getTime() < todayStart.getTime()
}

/* ---------------- 一次性明文密钥复制弹窗 ---------------- */
const credentialVisible = ref(false)
const issuedCredential = ref<OpenAppCredentialResultVO | null>(null)

async function loadList(): Promise<void> {
  loading.value = true
  try {
    const [apps, scopes] = await Promise.all([
      getOpenAppListApi({
        keyword: query.keyword.trim() || undefined,
        statusFlag: query.statusFlag
      }),
      getOpenApiScopesApi().catch(() => [] as OpenApiScopeVO[])
    ])
    appList.value = apps || []
    availableScopes.value = scopes || []
  } finally {
    loading.value = false
  }
}

function resetQuery(): void {
  query.keyword = ''
  query.statusFlag = undefined
  void loadList()
}

function openCreateDialog(): void {
  isEdit.value = false
  appForm.id = undefined
  appForm.appName = ''
  appForm.ipWhitelist = ''
  appForm.permCodes = ''
  allowAllScopes.value = false
  selectedScopes.value = []
  appForm.rateLimitQps = undefined
  appForm.expireTime = null
  appForm.statusFlag = 1
  appForm.remarkText = ''
  dialogVisible.value = true
}

function openEditDialog(row: OpenAppVO): void {
  isEdit.value = true
  appForm.id = row.id
  appForm.appName = row.appName
  appForm.ipWhitelist = row.ipWhitelist || ''
  appForm.permCodes = row.permCodes || ''
  const rawCodes = (row.permCodes || '').trim()
  if (rawCodes === '*') {
    allowAllScopes.value = true
    selectedScopes.value = []
  } else {
    allowAllScopes.value = false
    selectedScopes.value = rawCodes
      ? rawCodes
          .split(',')
          .map((s) => s.trim())
          .filter(Boolean)
      : []
  }
  appForm.rateLimitQps = row.rateLimitQps ?? undefined
  appForm.expireTime = row.expireTime || null
  appForm.statusFlag = row.statusFlag ?? 1
  appForm.remarkText = row.remarkText || ''
  dialogVisible.value = true
}

async function handleSubmit(): Promise<void> {
  if (!formRef.value) return
  const valid = await formRef.value.validate().catch(() => false)
  if (!valid) return

  const resolvedPermCodes = allowAllScopes.value
    ? '*'
    : selectedScopes.value
        .map((s) => s.trim())
        .filter(Boolean)
        .join(',')

  if (!allowAllScopes.value && resolvedPermCodes.length > MAX_PERM_CODES_LENGTH) {
    ElMessage.warning(
      `已选接口权限码总长度（${resolvedPermCodes.length} 字符）超出后端限制（${MAX_PERM_CODES_LENGTH} 字符），请精简后保存`
    )
    return
  }

  saving.value = true
  try {
    const payload = {
      id: appForm.id,
      appName: appForm.appName.trim(),
      ipWhitelist: appForm.ipWhitelist.trim() || undefined,
      permCodes: resolvedPermCodes || undefined,
      rateLimitQps: appForm.rateLimitQps ?? null,
      expireTime: appForm.expireTime || null,
      statusFlag: appForm.statusFlag,
      remarkText: appForm.remarkText.trim()
    }

    if (isEdit.value) {
      await updateOpenAppApi(payload)
      ElMessage.success('第三方应用配置已更新')
      dialogVisible.value = false
    } else {
      const cred = await createOpenAppApi(payload)
      dialogVisible.value = false
      issuedCredential.value = cred
      credentialVisible.value = true
    }
    await loadList()
  } finally {
    saving.value = false
  }
}

function handleRotateSecret(row: OpenAppVO): void {
  ElMessageBox.confirm(
    `确定为应用【${row.appName}】重新生成密钥吗？轮换后旧 AppSecret 将立即作废！`,
    '轮换重置密钥确认',
    { type: 'warning', confirmButtonText: '确定轮换' }
  )
    .then(async () => {
      const cred = await rotateOpenAppSecretApi(row.id)
      issuedCredential.value = cred
      credentialVisible.value = true
      await loadList()
    })
    .catch(() => {})
}

function handleDelete(row: OpenAppVO): void {
  ElMessageBox.confirm(`确定删除第三方接入应用【${row.appName}】吗？`, '删除确认', {
    type: 'warning'
  })
    .then(async () => {
      await deleteOpenAppApi(row.id)
      ElMessage.success('应用凭证已删除')
      await loadList()
    })
    .catch(() => {})
}

async function copyText(text: string, label: string): Promise<void> {
  const ok = await copyToClipboard(text)
  if (ok) {
    ElMessage.success(`${label} 已复制到剪贴板`)
  } else {
    ElMessage.warning('浏览器剪贴板受限，请手动选中复制')
  }
}

function copyFullBundle(): void {
  if (!issuedCredential.value) return
  const bundle = [
    `对接应用名称：${issuedCredential.value.appName}`,
    `AppKey：${issuedCredential.value.appKey}`,
    `AppSecret：${issuedCredential.value.plainAppSecret}`
  ].join('\n')
  void copyText(bundle, '完整接入凭证')
}

onMounted(() => {
  void loadList()
})
</script>

<template>
  <div class="tpcm-page tpcm-page-full">
    <!-- 顶部搜索与操作栏 -->
    <div class="tpcm-card">
      <div class="tpcm-toolbar" style="flex-wrap: wrap; gap: 10px">
        <el-form :inline="true" style="margin-bottom: -18px" @submit.prevent>
          <el-form-item label="关键字">
            <el-input
              v-model="query.keyword"
              placeholder="应用名称 / AppKey"
              clearable
              style="width: 220px"
              @keyup.enter="loadList"
            />
          </el-form-item>
          <el-form-item label="状态">
            <el-select
              v-model="query.statusFlag"
              placeholder="全部状态"
              clearable
              style="width: 120px"
              @change="loadList"
            >
              <el-option label="正常启用" :value="1" />
              <el-option label="已停用" :value="0" />
            </el-select>
          </el-form-item>
          <el-form-item>
            <el-button type="primary" :icon="Search" @click="loadList">查询</el-button>
            <el-button :icon="Refresh" @click="resetQuery">重置</el-button>
          </el-form-item>
        </el-form>
        <div class="tpcm-toolbar-right">
          <el-button :icon="Refresh" @click="loadList">刷新</el-button>
          <el-button
            v-perm="'sys:openapp:create'"
            type="primary"
            :icon="Plus"
            @click="openCreateDialog"
          >
            创建应用凭证
          </el-button>
        </div>
      </div>
    </div>

    <!-- 凭证列表 -->
    <div class="tpcm-card tpcm-card-fill">
      <div class="tpcm-table-wrap">
        <el-table v-loading="loading" :data="appList" border stripe height="100%">
        <el-table-column prop="appName" label="对接应用名称" min-width="145">
          <template #default="{ row }">
            <strong>{{ row.appName }}</strong>
          </template>
        </el-table-column>

        <el-table-column prop="appKey" label="应用标识 (AppKey)" min-width="185">
          <template #default="{ row }">
            <span class="tpcm-mono">{{ row.appKey }}</span>
            <el-button
              link
              type="primary"
              :icon="CopyDocument"
              title="复制 AppKey"
              @click="copyText(row.appKey, 'AppKey')"
            />
          </template>
        </el-table-column>

        <el-table-column label="IP 白名单" min-width="135" show-overflow-tooltip>
          <template #default="{ row }">
            <span v-if="row.ipWhitelist" class="tpcm-mono">{{ row.ipWhitelist }}</span>
            <el-tag v-else size="small" type="info" effect="plain">不限来源 IP</el-tag>
          </template>
        </el-table-column>

        <el-table-column label="QPS 限流" width="105" align="center">
          <template #default="{ row }">
            <el-tag v-if="row.rateLimitQps && row.rateLimitQps > 0" size="small" type="warning">
              {{ row.rateLimitQps }} 次/秒
            </el-tag>
            <span v-else class="tpcm-section-desc">不限制</span>
          </template>
        </el-table-column>

        <el-table-column label="有效期限" width="168">
          <template #default="{ row }">
            {{ row.expireTime || '长期有效' }}
          </template>
        </el-table-column>

        <el-table-column label="状态" width="100" align="center">
          <template #default="{ row }">
            <DictTag
              code="sys_common_status"
              :value="row.statusFlag"
              :fallback-label="row.statusFlag === 1 ? '正常启用' : '已停用'"
              :fallback-type="row.statusFlag === 1 ? 'success' : 'danger'"
            />
          </template>
        </el-table-column>

        <el-table-column label="操作" width="230" fixed="right">
          <template #default="{ row }">
            <div class="row-actions">
              <el-button
                v-perm="'sys:openapp:update'"
                type="primary"
                link
                size="small"
                @click="openEditDialog(row)"
              >
                配置策略
              </el-button>
              <el-button
                v-perm="'sys:openapp:update'"
                type="warning"
                link
                size="small"
                :icon="Key"
                @click="handleRotateSecret(row)"
              >
                重置密钥
              </el-button>
              <el-button
                v-perm="'sys:openapp:delete'"
                type="danger"
                link
                size="small"
                @click="handleDelete(row)"
              >
                删除
              </el-button>
            </div>
          </template>
        </el-table-column>
      </el-table>
      </div>
    </div>

    <!-- 创建 / 配置应用策略弹窗 -->
    <el-dialog
      v-model="dialogVisible"
      :title="isEdit ? '配置第三方应用访问策略' : '创建第三方应用接入凭证'"
      width="620px"
      top="6vh"
      destroy-on-close
      :close-on-click-modal="false"
    >
      <div class="openapp-dialog-body">
        <el-form ref="formRef" :model="appForm" :rules="rules" label-width="115px">
          <el-form-item label="应用名称" prop="appName">
            <el-input
              v-model="appForm.appName"
              maxlength="64"
              placeholder="必填，例如：集团ERP财务同步服务"
            />
          </el-form-item>

          <el-divider content-position="left">访问安全策略（按需配置）</el-divider>

          <el-form-item label="IP 白名单" prop="ipWhitelist">
            <el-input
              v-model="appForm.ipWhitelist"
              maxlength="500"
              placeholder="选填，多个 IP 或网段用英文逗号分隔，留空不限制"
            />
          </el-form-item>

          <el-form-item label="接口权限范围">
            <div style="width: 100%">
              <el-switch
                v-model="allowAllScopes"
                active-text="放行全部开放接口 (*)"
                inactive-text="按接口按需勾选"
                style="margin-bottom: 8px"
              />
              <div v-if="allowAllScopes" class="scope-all-tip">
                已放行全部开放接口（<code>*</code>），平台后续新增的开放接口也将自动放行。
              </div>
              <div v-else class="scope-summary-box">
                <div class="scope-summary-header">
                  <span class="scope-summary-count">
                    已选 <strong>{{ selectedScopes.length }}</strong> / {{ scopedAvailableCount }} 个接口
                  </span>
                  <div class="scope-summary-actions">
                    <el-button
                      v-if="selectedScopes.length > 0"
                      type="danger"
                      link
                      size="small"
                      @click="clearSelectedScopes"
                    >
                      清空
                    </el-button>
                    <el-button
                      type="primary"
                      plain
                      size="small"
                      @click="scopePickerVisible = true"
                    >
                      选择接口
                    </el-button>
                  </div>
                </div>
                <div v-if="selectedScopes.length > 0" class="scope-tag-list">
                  <el-tooltip
                    v-for="code in selectedScopes"
                    :key="code"
                    :content="formatScopeTooltip(code)"
                    placement="top"
                    :show-after="150"
                  >
                    <el-tag
                      size="small"
                      closable
                      class="tpcm-mono"
                      @close="removeSelectedScope(code)"
                    >
                      {{ code }}
                    </el-tag>
                  </el-tooltip>
                </div>
                <div v-else class="scope-empty-tip">
                  暂未勾选接口，默认拒绝访问带 Scope 要求的开放接口
                </div>
              </div>
            </div>
          </el-form-item>

          <el-form-item label="QPS 限流阈值">
            <el-input-number
              v-model="appForm.rateLimitQps"
              :min="0"
              :max="50000"
              placeholder="留空不限制"
              style="width: 220px"
            />
          </el-form-item>

          <el-form-item label="凭证过期时间">
            <el-date-picker
              v-model="appForm.expireTime"
              type="datetime"
              value-format="YYYY-MM-DD HH:mm:ss"
              :disabled-date="disablePastDate"
              :editable="false"
              placeholder="留空默认长期有效"
              style="width: 100%"
            />
          </el-form-item>

          <el-form-item label="凭证启停状态">
            <el-radio-group v-model="appForm.statusFlag">
              <el-radio :value="1">正常启用</el-radio>
              <el-radio :value="0">紧急熔断停用</el-radio>
            </el-radio-group>
          </el-form-item>

          <el-form-item label="对接备注说明">
            <el-input v-model="appForm.remarkText" type="textarea" :rows="2" maxlength="200" />
          </el-form-item>
        </el-form>
      </div>

      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="handleSubmit">
          {{ isEdit ? '保存策略' : '立即生成凭证' }}
        </el-button>
      </template>
    </el-dialog>

    <OpenApiScopePickerDialog
      v-model:visible="scopePickerVisible"
      v-model="selectedScopes"
      :available-scopes="availableScopes"
      :max-perm-codes-length="MAX_PERM_CODES_LENGTH"
    />

    <!-- 一次性明文 AppSecret 展示与复制弹窗（关闭后立即清空内存中的明文凭证） -->
    <el-dialog
      v-model="credentialVisible"
      title="请立即妥善保存第三方接入密钥（仅展示一次）"
      width="540px"
      :close-on-click-modal="false"
      @closed="issuedCredential = null"
    >
      <el-alert
        title="安全提示：出于安全合规要求，关闭本窗口后系统不再显示明文 AppSecret。若遗失可通过“重置密钥”重新生成。"
        type="warning"
        show-icon
        :closable="false"
        style="margin-bottom: 16px"
      />

      <el-descriptions v-if="issuedCredential" :column="1" border>
        <el-descriptions-item label="对接应用名称">
          <strong>{{ issuedCredential.appName }}</strong>
        </el-descriptions-item>
        <el-descriptions-item label="AppKey">
          <div class="tpcm-secret-row">
            <span class="tpcm-mono">{{ issuedCredential.appKey }}</span>
            <el-button
              size="small"
              link
              type="primary"
              :icon="CopyDocument"
              @click="copyText(issuedCredential.appKey, 'AppKey')"
            >
              复制
            </el-button>
          </div>
        </el-descriptions-item>
        <el-descriptions-item label="明文 AppSecret">
          <div class="tpcm-secret-row">
            <strong class="tpcm-mono" style="color: var(--tpcm-danger); word-break: break-all">
              {{ issuedCredential.plainAppSecret }}
            </strong>
            <el-button
              size="small"
              link
              type="primary"
              :icon="CopyDocument"
              @click="copyText(issuedCredential.plainAppSecret, 'AppSecret')"
            >
              复制
            </el-button>
          </div>
        </el-descriptions-item>
      </el-descriptions>

      <template #footer>
        <el-button type="primary" :icon="CopyDocument" @click="copyFullBundle">
          一键复制全套凭证
        </el-button>
        <el-button @click="credentialVisible = false">我已妥善保存，关闭</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.tpcm-secret-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.row-actions {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  white-space: nowrap;
}

.row-actions :deep(.el-button + .el-button) {
  margin-left: 0;
}

.openapp-dialog-body {
  max-height: calc(100vh - 220px);
  overflow-y: auto;
  padding-right: 6px;
}

.scope-all-tip {
  padding: 8px 12px;
  border-radius: 6px;
  border: 1px solid var(--el-color-success-light-7);
  background: var(--el-color-success-light-9);
  color: var(--el-color-success-dark-2);
  font-size: 12.5px;
  line-height: 1.5;
}

.scope-summary-box {
  padding: 8px 10px;
  border: 1px solid var(--tpcm-border-color);
  border-radius: 6px;
  background: var(--tpcm-bg-subtle);
}

.scope-summary-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.scope-summary-count {
  font-size: 12.5px;
  color: var(--tpcm-text-regular);
}

.scope-summary-actions {
  display: inline-flex;
  align-items: center;
  gap: 8px;
}

.scope-tag-list {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  margin-top: 8px;
  max-height: 96px;
  overflow-y: auto;
}

.scope-empty-tip {
  margin-top: 6px;
  font-size: 12px;
  line-height: 1.45;
  color: var(--tpcm-text-secondary);
}
</style>
