<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { CopyDocument, Download, Refresh, Search, View } from '@element-plus/icons-vue'
import {
  checkOperAuditExportApi,
  exportOperAuditExcelApi,
  getLoginAuditPageApi,
  getOperAuditPageApi
} from '@/api/audit'
import DictSelect from '@/components/DictSelect.vue'
import DictTag from '@/components/DictTag.vue'
import TablePagination from '@/components/TablePagination.vue'
import { useTable } from '@/composables/useTable'
import { copyToClipboard } from '@/utils/clipboard'
import { formatUserAgentSummary } from '@/utils/format'
import type { LoginAuditQueryDTO, LoginAuditVO, OperAuditQueryDTO, OperAuditVO } from '@/types/api'

/**
 * 安全审计日志查询中心
 * 包含两大合规审计视图：
 * 1. 操作审计日志（Tab 1）：记录业务增删改查、权限变更、第三方 OpenAPI 调用，支持按时间段检索、导出 Excel，
 *    并可打开右侧详情抽屉查看全链路 traceId 与脱敏后的请求入参 JSON；
 * 2. 登录安全日志（Tab 2）：记录登录成功、密码错误、验证码失败、锁定期拦截、退登等全量安全事件。
 */

const activeTab = ref<'oper' | 'login'>('oper')

/* ---------------- Tab 1：操作审计日志 ---------------- */
const operExporting = ref(false)
const operDateRange = ref<[string, string] | null>(null)
const defaultOperTimeRange: [Date, Date] = [
  new Date(2000, 0, 1, 0, 0, 0),
  new Date(2000, 0, 1, 23, 59, 59)
]

function disableFutureDate(date: Date): boolean {
  const todayEnd = new Date()
  todayEnd.setHours(23, 59, 59, 999)
  return date.getTime() > todayEnd.getTime()
}

function syncOperDateRange(): void {
  if (operDateRange.value && operDateRange.value.length === 2) {
    operQuery.startTime = operDateRange.value[0]
    operQuery.endTime = operDateRange.value[1]
  } else {
    operQuery.startTime = undefined
    operQuery.endTime = undefined
  }
}

const {
  loading: operLoading,
  tableData: operList,
  total: operTotal,
  queryParams: operQuery,
  loadData: fetchOperPage,
  handleSearch: searchOper,
  handleReset: resetOperState
} = useTable<OperAuditVO, OperAuditQueryDTO>(
  (params) => {
    syncOperDateRange()
    return getOperAuditPageApi(params)
  },
  () => ({
    pageNum: 1,
    pageSize: 10,
    moduleTitle: '',
    operUserName: '',
    resultStatus: undefined,
    startTime: undefined,
    endTime: undefined
  })
)

const detailVisible = ref(false)
const currentOperDetail = ref<OperAuditVO | null>(null)

function resetOper(): void {
  operDateRange.value = null
  void resetOperState()
}

async function handleExportOper(): Promise<void> {
  operExporting.value = true
  try {
    syncOperDateRange()
    const check = await checkOperAuditExportApi(operQuery)
    const totalCount = Number(check.totalCount ?? 0)
    const maxExportRows = Number(check.maxExportRows ?? 0)
    if (totalCount <= 0) {
      ElMessage.warning('当前筛选条件下无可导出数据')
      return
    }
    if (!check.allowed || totalCount > maxExportRows) {
      await ElMessageBox.alert(
        `当前筛选条件下共命中 ${totalCount.toLocaleString()} 条记录，超出单次导出上限（${maxExportRows.toLocaleString()} 条）。请缩小时间范围或增加筛选条件后重新导出。`,
        '超出导出上限',
        { type: 'warning', confirmButtonText: '知道了' }
      )
      return
    }
    await exportOperAuditExcelApi(operQuery)
  } finally {
    operExporting.value = false
  }
}

function openDetailDrawer(row: OperAuditVO): void {
  currentOperDetail.value = row
  detailVisible.value = true
}

/**
 * 在 JSON.parse 前将字符串字面量外的 16+ 位裸整数包裹为字符串，
 * 避免历史审计快照里的 19 位雪花 ID 在前端美化时被 JS Number 截断末位精度。
 */
function quoteUnsafeBigIntegers(raw: string): string {
  let out = ''
  let i = 0
  let inString = false
  let escaped = false
  while (i < raw.length) {
    const ch = raw[i]
    if (inString) {
      out += ch
      if (escaped) {
        escaped = false
      } else if (ch === '\\') {
        escaped = true
      } else if (ch === '"') {
        inString = false
      }
      i += 1
      continue
    }
    if (ch === '"') {
      inString = true
      out += ch
      i += 1
      continue
    }
    if (ch === ':' || ch === '[' || ch === ',') {
      out += ch
      i += 1
      while (i < raw.length && /\s/.test(raw[i])) {
        out += raw[i]
        i += 1
      }
      let numEnd = i
      if (raw[numEnd] === '-') {
        numEnd += 1
      }
      const digitsStart = numEnd
      while (numEnd < raw.length && raw[numEnd] >= '0' && raw[numEnd] <= '9') {
        numEnd += 1
      }
      const digitLen = numEnd - digitsStart
      const nextCh = raw[numEnd]
      const isIntegerEnd = nextCh === undefined || /[\s,\]}]/.test(nextCh)
      if (digitLen >= 16 && isIntegerEnd) {
        out += `"${raw.slice(i, numEnd)}"`
        i = numEnd
      }
      continue
    }
    out += ch
    i += 1
  }
  return out
}

function formatJsonPretty(raw?: string): string {
  if (!raw) return '（无请求参数）'
  try {
    return JSON.stringify(JSON.parse(quoteUnsafeBigIntegers(raw)), null, 2)
  } catch {
    return raw
  }
}

async function copyTraceId(traceId?: string): Promise<void> {
  if (!traceId) return
  const ok = await copyToClipboard(traceId)
  if (ok) {
    ElMessage.success('链路追踪码 TraceId 已复制')
  } else {
    ElMessage.warning('请手动选中复制')
  }
}

/* ---------------- Tab 2：登录安全日志 ---------------- */
const {
  loading: loginLoading,
  tableData: loginList,
  total: loginTotal,
  queryParams: loginQuery,
  loadData: fetchLoginPage,
  handleSearch: searchLogin,
  handleReset: resetLogin
} = useTable<LoginAuditVO, LoginAuditQueryDTO>(getLoginAuditPageApi, () => ({
  pageNum: 1,
  pageSize: 10,
  userAccount: '',
  eventType: '',
  resultStatus: undefined
}))

function handleTabChange(name: string | number): void {
  if (name === 'login' && loginList.value.length === 0) {
    void fetchLoginPage()
  }
}

onMounted(() => {
  void fetchOperPage()
})
</script>

<template>
  <div class="tpcm-page tpcm-page-full">
    <div class="tpcm-card tpcm-card-fill">
      <el-tabs v-model="activeTab" class="tpcm-full-tabs" @tab-change="handleTabChange">
        <!-- ==================== Tab 1: 系统操作审计 ==================== -->
        <el-tab-pane label="业务操作审计日志" name="oper">
          <div class="tpcm-tab-panel">
          <div class="tpcm-toolbar" style="margin-bottom: 14px">
            <div class="tpcm-toolbar-left">
              <el-input
                v-model="operQuery.moduleTitle"
                placeholder="业务模块名称"
                clearable
                style="width: 165px"
                @keyup.enter="searchOper"
              />
              <el-input
                v-model="operQuery.operUserName"
                placeholder="操作人账号/姓名"
                clearable
                style="width: 155px"
                @keyup.enter="searchOper"
              />
              <DictSelect
                v-model="operQuery.resultStatus"
                code="sys_exec_result"
                value-type="number"
                placeholder="执行状态"
                style="width: 120px"
                @change="searchOper"
              />
              <el-date-picker
                v-model="operDateRange"
                type="datetimerange"
                value-format="YYYY-MM-DD HH:mm:ss"
                :default-time="defaultOperTimeRange"
                :disabled-date="disableFutureDate"
                :editable="false"
                range-separator="至"
                start-placeholder="开始时间"
                end-placeholder="结束时间"
                style="width: 340px"
                @change="searchOper"
              />
              <el-button type="primary" :icon="Search" @click="searchOper">查询</el-button>
              <el-button :icon="Refresh" @click="resetOper">重置</el-button>
            </div>

            <div class="tpcm-toolbar-right">
              <el-button
                v-perm="'sys:audit:export'"
                :icon="Download"
                :loading="operExporting"
                @click="handleExportOper"
              >
                导出审计报表
              </el-button>
            </div>
          </div>

          <div class="tpcm-table-wrap">
            <el-table v-loading="operLoading" :data="operList" border stripe size="small" height="100%">
            <el-table-column prop="traceId" label="链路追踪码 (TraceId)" width="175" show-overflow-tooltip>
              <template #default="{ row }">
                <span class="tpcm-mono">{{ row.traceId || '-' }}</span>
              </template>
            </el-table-column>

            <el-table-column prop="moduleTitle" label="业务模块" min-width="125" />

            <el-table-column prop="actionType" label="动作类型" width="100" align="center">
              <template #default="{ row }">
                <DictTag code="sys_audit_action" :value="row.actionType" effect="plain" />
              </template>
            </el-table-column>

            <el-table-column label="请求接口" min-width="210" show-overflow-tooltip>
              <template #default="{ row }">
                <el-tag size="small" type="info" style="margin-right: 6px">
                  {{ row.httpMethod }}
                </el-tag>
                <span class="tpcm-mono">{{ row.requestUri }}</span>
              </template>
            </el-table-column>

            <el-table-column prop="operUserName" label="操作身份" min-width="120" />
            <el-table-column prop="clientIp" label="来源 IP" width="130" />

            <el-table-column label="结果" width="75" align="center">
              <template #default="{ row }">
                <DictTag
                  code="sys_exec_result"
                  :value="row.resultStatus"
                  :fallback-label="row.resultStatus === 1 ? '成功' : '失败'"
                  :fallback-type="row.resultStatus === 1 ? 'success' : 'danger'"
                />
              </template>
            </el-table-column>

            <el-table-column prop="costMillis" label="耗时" width="85" align="right">
              <template #default="{ row }">{{ row.costMillis }} ms</template>
            </el-table-column>

            <el-table-column prop="operTime" label="操作时间" width="165" />

            <el-table-column label="详情" width="80" fixed="right" align="center">
              <template #default="{ row }">
                <el-button
                  type="primary"
                  link
                  size="small"
                  :icon="View"
                  @click="openDetailDrawer(row)"
                >
                  详情
                </el-button>
              </template>
            </el-table-column>
          </el-table>
          </div>

          <TablePagination
            v-model:page-num="operQuery.pageNum"
            v-model:page-size="operQuery.pageSize"
            :total="operTotal"
            layout="total, sizes, prev, pager, next"
            @change="fetchOperPage"
          />
          </div>
        </el-tab-pane>

        <!-- ==================== Tab 2: 登录安全审计 ==================== -->
        <el-tab-pane label="登录与会话安全日志" name="login">
          <div class="tpcm-tab-panel">
          <div class="tpcm-toolbar" style="margin-bottom: 14px">
            <div class="tpcm-toolbar-left">
              <el-input
                v-model="loginQuery.userAccount"
                placeholder="登录账号"
                clearable
                style="width: 170px"
                @keyup.enter="searchLogin"
              />
              <DictSelect
                v-model="loginQuery.eventType"
                code="sys_login_event"
                placeholder="安全事件类型"
                style="width: 185px"
                @change="searchLogin"
              />
              <el-select
                v-model="loginQuery.resultStatus"
                placeholder="认证结果"
                clearable
                style="width: 130px"
                @change="searchLogin"
              >
                <el-option label="通过" :value="1" />
                <el-option label="拦截/失败" :value="0" />
              </el-select>
              <el-button type="primary" :icon="Search" @click="searchLogin">查询</el-button>
              <el-button :icon="Refresh" @click="resetLogin">重置</el-button>
            </div>
          </div>

          <div class="tpcm-table-wrap">
            <el-table v-loading="loginLoading" :data="loginList" border stripe size="small" height="100%">
            <el-table-column prop="traceId" label="TraceId" width="175" show-overflow-tooltip>
              <template #default="{ row }">
                <span class="tpcm-mono">{{ row.traceId || '-' }}</span>
              </template>
            </el-table-column>
            <el-table-column prop="userAccount" label="目标账号" width="140" />
            <el-table-column prop="eventType" label="安全事件类型" width="135" align="center">
              <template #default="{ row }">
                <DictTag
                  code="sys_login_event"
                  :value="row.eventType"
                  :fallback-label="row.eventType"
                  effect="plain"
                />
              </template>
            </el-table-column>
            <el-table-column label="执行结果" width="95" align="center">
              <template #default="{ row }">
                <el-tag :type="row.resultStatus === 1 ? 'success' : 'danger'" size="small">
                  {{ row.resultStatus === 1 ? '通过' : '拦截/失败' }}
                </el-tag>
              </template>
            </el-table-column>
            <el-table-column prop="clientIp" label="客户端 IP" width="135" />
            <el-table-column prop="detailMsg" label="审计说明详情" min-width="210" show-overflow-tooltip />
            <el-table-column prop="userAgent" label="客户端环境" min-width="165">
              <template #default="{ row }">
                <el-tooltip
                  :content="row.userAgent"
                  placement="top"
                  :disabled="!row.userAgent"
                  :show-after="200"
                >
                  <span class="tpcm-ua-summary">{{ formatUserAgentSummary(row.userAgent) }}</span>
                </el-tooltip>
              </template>
            </el-table-column>
            <el-table-column prop="eventTime" label="发生时间" width="165" />
          </el-table>
          </div>

          <TablePagination
            v-model:page-num="loginQuery.pageNum"
            v-model:page-size="loginQuery.pageSize"
            :total="loginTotal"
            layout="total, sizes, prev, pager, next"
            @change="fetchLoginPage"
          />
          </div>
        </el-tab-pane>
      </el-tabs>
    </div>

    <!-- 操作审计详情抽屉 -->
    <el-drawer v-model="detailVisible" title="操作审计报文详情（敏感字段已自动脱敏）" size="520px">
      <template v-if="currentOperDetail">
        <el-descriptions :column="1" border size="small">
          <el-descriptions-item label="全链路追踪码 (TraceId)">
            <div style="display: flex; align-items: center; justify-content: space-between">
              <span class="tpcm-mono">{{ currentOperDetail.traceId || '-' }}</span>
              <el-button
                v-if="currentOperDetail.traceId"
                link
                type="primary"
                size="small"
                :icon="CopyDocument"
                @click="copyTraceId(currentOperDetail.traceId)"
              >
                复制
              </el-button>
            </div>
          </el-descriptions-item>
          <el-descriptions-item label="业务模块 / 动作">
            {{ currentOperDetail.moduleTitle }} /
            <DictTag code="sys_audit_action" :value="currentOperDetail.actionType" effect="plain" />
          </el-descriptions-item>
          <el-descriptions-item label="请求方式与地址">
            <span class="tpcm-mono">
              {{ currentOperDetail.httpMethod }} {{ currentOperDetail.requestUri }}
            </span>
          </el-descriptions-item>
          <el-descriptions-item label="操作人 / 来源 IP">
            {{ currentOperDetail.operUserName }}（{{ currentOperDetail.clientIp }}）
          </el-descriptions-item>
          <el-descriptions-item label="执行耗时 / 时间">
            {{ currentOperDetail.costMillis }} ms / {{ currentOperDetail.operTime }}
          </el-descriptions-item>
          <el-descriptions-item label="执行状态">
            <DictTag
              code="sys_exec_result"
              :value="currentOperDetail.resultStatus"
              :fallback-label="currentOperDetail.resultStatus === 1 ? '成功' : '失败'"
              :fallback-type="currentOperDetail.resultStatus === 1 ? 'success' : 'danger'"
            />
          </el-descriptions-item>
        </el-descriptions>

        <div class="tpcm-param-title">请求参数快照（密码、密钥等敏感字段已自动脱敏）：</div>
        <pre class="tpcm-json-pre tpcm-mono">{{ formatJsonPretty(currentOperDetail.requestParam) }}</pre>

        <template v-if="currentOperDetail.errorMsg">
          <div class="tpcm-param-title" style="color: var(--tpcm-danger)">失败原因摘要：</div>
          <pre class="tpcm-json-pre tpcm-mono is-err">{{ currentOperDetail.errorMsg }}</pre>
        </template>
      </template>
    </el-drawer>
  </div>
</template>

<style scoped>
.tpcm-full-tabs {
  flex: 1;
  min-height: 0;
  display: flex;
  flex-direction: column;
}

.tpcm-full-tabs :deep(.el-tabs__content) {
  flex: 1;
  min-height: 0;
}

.tpcm-full-tabs :deep(.el-tab-pane) {
  height: 100%;
}

.tpcm-tab-panel {
  height: 100%;
  display: flex;
  flex-direction: column;
}

.tpcm-param-title {
  margin: 16px 0 8px;
  font-size: 13px;
  font-weight: 600;
  color: var(--tpcm-text-primary);
}

.tpcm-json-pre {
  margin: 0;
  padding: 12px;
  border-radius: var(--tpcm-radius);
  border: 1px solid var(--tpcm-border-color);
  background: var(--tpcm-bg-subtle);
  color: var(--tpcm-text-primary);
  max-height: 300px;
  overflow: auto;
  white-space: pre-wrap;
  word-break: break-all;
  line-height: 1.5;
}

.tpcm-json-pre.is-err {
  border-color: var(--tpcm-danger);
  color: var(--tpcm-danger);
}

.tpcm-ua-summary {
  display: inline-block;
  max-width: 100%;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  vertical-align: bottom;
}
</style>
