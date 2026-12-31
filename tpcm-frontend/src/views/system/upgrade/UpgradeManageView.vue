<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref } from 'vue'
import { ElMessage, ElMessageBox, type UploadFile } from 'element-plus'
import {
  CopyDocument,
  Document,
  Refresh,
  RefreshLeft,
  Search,
  Upload,
  VideoPlay
} from '@element-plus/icons-vue'
import {
  deleteUpgradeRecordApi,
  executeUpgradeApi,
  getUpgradeLogApi,
  getUpgradeOverviewApi,
  rollbackUpgradeApi,
  uploadUpgradePackageApi,
  type UpgradeRecordVO,
  type UpgradeStatus
} from '@/api/upgrade'

/**
 * 系统版本升级管理页面
 * 功能：
 * 1. 展示当前平台运行版本号与最近一次可回退版本状态；
 * 2. 上传标准升级包（.tar.gz/.zip，含 manifest.json 内嵌逐文件 SHA-256 清单 + 可选 backend/frontend/sql），由后端自动校验完整性；
 * 3. 一键触发受控升级脚本（自动备份 -> 执行 SQL -> 替换产物 -> 重启 -> 探活，异常自动回滚），页面自动静默轮询恢复；
 * 4. 仅允许物理删除待升级（READY）和升级失败（FAILED）记录，其余终态永久保留作审计履历；
 * 5. 回退失败使用独立 ROLLBACK_FAILED 状态，不可误删或重执行升级，允许排查后重试回退。
 */

const POLL_INTERVAL_MS = 3000
const MAX_POLL_ATTEMPTS = 80

const loading = ref(false)
const currentVersion = ref('1.0.0.0')
const rollbackCandidate = ref<UpgradeRecordVO | null>(null)
const records = ref<UpgradeRecordVO[]>([])
const filterVersionNo = ref('')
const filterStatus = ref('')
const hasUpgrading = computed(() => records.value.some((r) => r.upgradeStatus === 'UPGRADING'))

/* ---------------- 自动静默轮询 ---------------- */
let pollTimer: ReturnType<typeof setInterval> | null = null
let pollAttempts = 0
let pollingInFlight = false
const trackingRecordId = ref<string | null>(null)
const trackingAction = ref<'upgrade' | 'rollback' | null>(null)

/* ---------------- 上传升级包弹窗 ---------------- */
const uploadVisible = ref(false)
const uploading = ref(false)
const uploadPercent = ref(0)
const selectedFile = ref<File | null>(null)

/* ---------------- 日志抽屉 ---------------- */
const logDrawerVisible = ref(false)
const logLoading = ref(false)
const logContent = ref('')
const logTitle = ref('升级执行日志')
const activeLogRecordId = ref<string | null>(null)

function canDeleteRecord(row: UpgradeRecordVO): boolean {
  return row.upgradeStatus === 'READY' || row.upgradeStatus === 'FAILED'
}

function canRollbackRecord(row: UpgradeRecordVO): boolean {
  return (
    row.rollbackAvailable === 1 &&
    (row.upgradeStatus === 'SUCCESS' || row.upgradeStatus === 'ROLLBACK_FAILED')
  )
}

function stopPolling(): void {
  if (pollTimer !== null) {
    clearInterval(pollTimer)
    pollTimer = null
  }
  pollAttempts = 0
  pollingInFlight = false
}

function notifyTrackingFinished(record: UpgradeRecordVO): void {
  const actionText = trackingAction.value === 'rollback' ? '回退' : '升级'
  switch (record.upgradeStatus) {
    case 'SUCCESS':
      ElMessage.success(`系统已成功升级至 V${record.versionNo}`)
      break
    case 'ROLLED_BACK':
      ElMessage.success(`已成功回退至上一版本 V${record.previousVersion || currentVersion.value}`)
      break
    case 'AUTO_ROLLED_BACK':
      ElMessage.warning(`版本 V${record.versionNo} 启动探活失败，已自动回滚至原版本`)
      break
    case 'ROLLBACK_FAILED':
      ElMessage.error(`版本 V${record.versionNo} 回退失败，已保留备份快照，请查看日志后重试`)
      break
    case 'FAILED':
      ElMessage.error(`版本 V${record.versionNo} ${actionText}失败，请查看执行日志`)
      break
    default:
      break
  }
  trackingRecordId.value = null
  trackingAction.value = null
}

function startPolling(recordId?: string, action?: 'upgrade' | 'rollback'): void {
  if (recordId) {
    trackingRecordId.value = recordId
  }
  if (action) {
    trackingAction.value = action
  }
  if (pollTimer !== null) {
    return
  }
  pollAttempts = 0
  pollTimer = setInterval(() => {
    void pollOnce()
  }, POLL_INTERVAL_MS)
}

async function pollOnce(): Promise<void> {
  if (pollingInFlight) return
  pollAttempts += 1
  if (pollAttempts > MAX_POLL_ATTEMPTS) {
    stopPolling()
    ElMessage.warning('后台任务等待时间较长，已停止自动轮询，请稍后手动点击“刷新状态”查看结果')
    return
  }
  pollingInFlight = true
  try {
    const res = await getUpgradeOverviewApi({
      versionNo: filterVersionNo.value.trim() || undefined,
      upgradeStatus: filterStatus.value || undefined,
      backgroundPoll: true,
      silentError: true
    })
    currentVersion.value = res.currentVersion || currentVersion.value
    rollbackCandidate.value = res.rollbackCandidate || null
    records.value = res.records || []

    const tracked = trackingRecordId.value
      ? records.value.find((r) => r.id === trackingRecordId.value)
      : undefined
    const stillUpgrading = records.value.some((r) => r.upgradeStatus === 'UPGRADING')

    if (tracked && tracked.upgradeStatus !== 'UPGRADING') {
      stopPolling()
      notifyTrackingFinished(tracked)
    } else if (!stillUpgrading && !tracked) {
      stopPolling()
    }
  } catch {
    // 后端重启窗口期内可能出现短暂 502/连接中断，静默忽略并等待下一次轮询
  } finally {
    pollingInFlight = false
  }
}

async function loadOverview(): Promise<void> {
  loading.value = true
  try {
    const res = await getUpgradeOverviewApi({
      versionNo: filterVersionNo.value.trim() || undefined,
      upgradeStatus: filterStatus.value || undefined
    })
    currentVersion.value = res.currentVersion || '1.0.0.0'
    rollbackCandidate.value = res.rollbackCandidate || null
    records.value = res.records || []
    if (records.value.some((r) => r.upgradeStatus === 'UPGRADING')) {
      startPolling()
    }
  } finally {
    loading.value = false
  }
}

function resetFilter(): void {
  filterVersionNo.value = ''
  filterStatus.value = ''
  void loadOverview()
}

function openUploadDialog(): void {
  selectedFile.value = null
  uploadPercent.value = 0
  uploadVisible.value = true
}

function handleFileChange(uploadFile: UploadFile): void {
  selectedFile.value = uploadFile.raw || null
}

async function handleUploadSubmit(): Promise<void> {
  if (!selectedFile.value) {
    ElMessage.warning('请先选择升级包文件（.tar.gz 或 .zip）')
    return
  }
  uploading.value = true
  uploadPercent.value = 0
  try {
    const rec = await uploadUpgradePackageApi(selectedFile.value, (percent) => {
      uploadPercent.value = percent
    })
    ElMessage.success(`升级包 V${rec.versionNo} 上传并完成完整性自动校验`)
    uploadVisible.value = false
    await loadOverview()
  } finally {
    uploading.value = false
  }
}

function handleExecute(row: UpgradeRecordVO): void {
  const parts: string[] = []
  if (row.includesBackend === 1) parts.push('后端服务 (JAR)')
  if (row.includesFrontend === 1) parts.push('前端静态资源 (dist)')
  if (row.includesSql === 1) parts.push('增量数据库脚本 (upgrade.sql)')

  ElMessageBox.confirm(
    `确定从当前版本 V${currentVersion.value} 升级到 V${row.versionNo} 吗？\n包含产物：${parts.join('、')}\n升级期间服务将短暂重启，页面将自动轮询等待服务恢复；若新版本启动探活失败将自动回滚至当前版本。`,
    '执行系统升级确认',
    { type: 'warning', confirmButtonText: '确认立即升级', cancelButtonText: '取消' }
  )
    .then(async () => {
      await executeUpgradeApi(row.id)
      ElMessage.success('已触发受控升级脚本，正在后台执行并自动轮询状态...')
      await loadOverview()
      startPolling(row.id, 'upgrade')
    })
    .catch(() => {})
}

function handleRollback(row: UpgradeRecordVO): void {
  const isRetry = row.upgradeStatus === 'ROLLBACK_FAILED'
  const sqlTip =
    row.includesSql === 1
      ? '\n注意：该版本包含 SQL 变更，回退将自动恢复前后端程序，数据库结构变更请按需核对备份。'
      : ''
  ElMessageBox.confirm(
    `确定将版本 V${row.versionNo} ${isRetry ? '再次尝试回退' : '回退'}至上一版本 V${row.previousVersion || '旧版'} 吗？\n回退成功后将自动清理备份快照，不可再次回退。${sqlTip}`,
    isRetry ? '重试回退上一版本确认' : '回退上一版本确认',
    { type: 'warning', confirmButtonText: isRetry ? '确认重试回退' : '确认回退', cancelButtonText: '取消' }
  )
    .then(async () => {
      await rollbackUpgradeApi(row.id)
      ElMessage.success('已触发回退脚本，正在恢复上一版本并自动轮询状态...')
      await loadOverview()
      startPolling(row.id, 'rollback')
    })
    .catch(() => {})
}

async function fetchLog(recordId: string): Promise<void> {
  logLoading.value = true
  try {
    logContent.value = await getUpgradeLogApi(recordId)
  } catch {
    logContent.value = '加载升级日志失败，请稍后重试。'
  } finally {
    logLoading.value = false
  }
}

async function openLogDrawer(row: UpgradeRecordVO): Promise<void> {
  activeLogRecordId.value = row.id
  logTitle.value = `升级日志 — V${row.versionNo}`
  // 打开前清空上一条记录的日志内容，避免请求失败时在新标题下串显旧日志
  logContent.value = ''
  logDrawerVisible.value = true
  await fetchLog(row.id)
}

async function refreshActiveLog(): Promise<void> {
  if (!activeLogRecordId.value) return
  await fetchLog(activeLogRecordId.value)
}

async function copyText(text: string | undefined, label: string): Promise<void> {
  if (!text) return
  try {
    await navigator.clipboard.writeText(text)
    ElMessage.success(`${label}已复制`)
  } catch {
    ElMessage.warning(`当前环境不支持剪贴板写入，请手动复制${label}`)
  }
}

function handleDelete(row: UpgradeRecordVO): void {
  ElMessageBox.confirm(
    `确定物理删除版本 V${row.versionNo} 的记录吗？\n删除后将同步清理服务器上的升级包文件与执行日志，不可恢复。`,
    '物理删除确认',
    { type: 'warning', confirmButtonText: '确认删除', cancelButtonText: '取消' }
  )
    .then(async () => {
      await deleteUpgradeRecordApi(row.id)
      ElMessage.success('升级记录及对应包文件已删除')
      await loadOverview()
    })
    .catch(() => {})
}

function statusTagType(status: UpgradeStatus | string): 'info' | 'warning' | 'success' | 'danger' {
  switch (status) {
    case 'SUCCESS':
      return 'success'
    case 'UPGRADING':
      return 'warning'
    case 'FAILED':
    case 'AUTO_ROLLED_BACK':
    case 'ROLLBACK_FAILED':
      return 'danger'
    default:
      return 'info'
  }
}

function statusLabel(status: UpgradeStatus | string): string {
  switch (status) {
    case 'READY':
      return '待升级'
    case 'UPGRADING':
      return '执行中'
    case 'SUCCESS':
      return '升级成功'
    case 'FAILED':
      return '升级失败'
    case 'AUTO_ROLLED_BACK':
      return '异常已自动回滚'
    case 'ROLLED_BACK':
      return '已手动回退'
    case 'ROLLBACK_FAILED':
      return '回退失败'
    default:
      return status
  }
}

function formatSize(bytes?: number): string {
  if (!bytes || bytes <= 0) return '0 B'
  if (bytes < 1024) return `${bytes} B`
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KB`
  return `${(bytes / (1024 * 1024)).toFixed(2)} MB`
}

onMounted(() => {
  void loadOverview()
})

onUnmounted(() => {
  stopPolling()
})
</script>

<template>
  <div class="tpcm-page tpcm-page-full">
    <!-- 顶部版本状态概览卡片 -->
    <div class="tpcm-card">
      <div class="tpcm-toolbar">
        <div>
          <h3 class="tpcm-section-title">
            当前平台运行版本：
            <el-tag type="primary" effect="dark" size="large" style="margin-left: 6px">
              V{{ currentVersion }}
            </el-tag>
          </h3>
        </div>

        <div style="display: flex; gap: 10px; flex-wrap: wrap">
          <el-button :icon="Refresh" @click="loadOverview">刷新状态</el-button>
          <el-button
            v-if="rollbackCandidate"
            v-perm="'sys:upgrade:rollback'"
            type="warning"
            plain
            :icon="RefreshLeft"
            :disabled="hasUpgrading"
            @click="handleRollback(rollbackCandidate)"
          >
            {{
              rollbackCandidate.upgradeStatus === 'ROLLBACK_FAILED'
                ? `重试回退至 V${rollbackCandidate.previousVersion || '上一版'}`
                : `回退至 V${rollbackCandidate.previousVersion || '上一版'}`
            }}
          </el-button>
          <el-button
            v-perm="'sys:upgrade:upload'"
            type="primary"
            :icon="Upload"
            :disabled="hasUpgrading"
            @click="openUploadDialog"
          >
            上传升级包
          </el-button>
        </div>
      </div>

      <el-alert
        v-if="hasUpgrading"
        type="warning"
        show-icon
        :closable="false"
        style="margin-top: 12px"
        title="当前已有升级或回退任务正在执行，已临时锁定操作。页面正在自动轮询服务状态，重启恢复后将自动刷新结果。"
      />
    </div>

    <!-- 升级包与历史记录表 -->
    <div class="tpcm-card tpcm-card-fill">
      <el-form :inline="true" style="margin-bottom: 10px" @submit.prevent>
        <el-form-item label="版本号">
          <el-input
            v-model="filterVersionNo"
            placeholder="例如 1.0.1"
            clearable
            style="width: 180px"
            @keyup.enter="loadOverview"
          />
        </el-form-item>
        <el-form-item label="状态">
          <el-select
            v-model="filterStatus"
            placeholder="全部状态"
            clearable
            style="width: 150px"
            @change="loadOverview"
          >
            <el-option label="待升级" value="READY" />
            <el-option label="升级中" value="UPGRADING" />
            <el-option label="升级成功" value="SUCCESS" />
            <el-option label="升级失败" value="FAILED" />
            <el-option label="自动回滚" value="AUTO_ROLLED_BACK" />
            <el-option label="已回退" value="ROLLED_BACK" />
            <el-option label="回退失败" value="ROLLBACK_FAILED" />
          </el-select>
        </el-form-item>
        <el-form-item>
          <el-button type="primary" :icon="Search" @click="loadOverview">查询</el-button>
          <el-button :icon="Refresh" @click="resetFilter">重置</el-button>
        </el-form-item>
      </el-form>
      <div class="tpcm-table-wrap">
        <el-table v-loading="loading" :data="records" border stripe height="100%">
          <el-table-column label="目标版本" width="120">
            <template #default="{ row }">
              <strong class="tpcm-mono">V{{ row.versionNo }}</strong>
            </template>
          </el-table-column>
          <el-table-column label="升级前版本" width="110">
            <template #default="{ row }">
              <span class="tpcm-mono">{{ row.previousVersion ? `V${row.previousVersion}` : '-' }}</span>
            </template>
          </el-table-column>
          <el-table-column label="包含产物" width="195">
            <template #default="{ row }">
              <el-tag v-if="row.includesBackend === 1" size="small" type="primary" style="margin-right: 4px">
                后端 JAR
              </el-tag>
              <el-tag v-if="row.includesFrontend === 1" size="small" type="success" style="margin-right: 4px">
                前端 dist
              </el-tag>
              <el-tag v-if="row.includesSql === 1" size="small" type="warning">
                增量 SQL
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column prop="packageName" label="升级包与自动校验摘要" min-width="230" show-overflow-tooltip>
            <template #default="{ row }">
              <div>{{ row.packageName }}</div>
              <div class="tpcm-checksum-line tpcm-mono">
                <span>{{ formatSize(row.packageSize) }}</span>
                <template v-if="row.checksumValue">
                  <span>·</span>
                  <el-tooltip :content="`${row.checksumAlg}: ${row.checksumValue}（点击复制）`" placement="top">
                    <button
                      type="button"
                      class="tpcm-copy-hash-btn"
                      @click="copyText(row.checksumValue, '摘要值')"
                    >
                      {{ row.checksumAlg }}: {{ row.checksumValue.slice(0, 14) }}...
                    </button>
                  </el-tooltip>
                </template>
              </div>
            </template>
          </el-table-column>
          <el-table-column prop="releaseNotes" label="变更说明" min-width="160" show-overflow-tooltip />
          <el-table-column label="状态" width="130" align="center">
            <template #default="{ row }">
              <el-tag :type="statusTagType(row.upgradeStatus)" size="small">
                {{ statusLabel(row.upgradeStatus) }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column label="时间信息" width="190">
            <template #default="{ row }">
              <div class="tpcm-time-line">上传：{{ row.createTime || '-' }}</div>
              <div v-if="row.execTime" class="tpcm-time-line">执行：{{ row.execTime }}</div>
              <div v-if="row.finishTime" class="tpcm-time-line">完成：{{ row.finishTime }}</div>
            </template>
          </el-table-column>
          <el-table-column label="操作" width="220" fixed="right">
            <template #default="{ row }">
              <el-button
                v-if="row.upgradeStatus === 'READY' || row.upgradeStatus === 'FAILED'"
                v-perm="'sys:upgrade:exec'"
                type="primary"
                link
                size="small"
                :icon="VideoPlay"
                :disabled="hasUpgrading"
                @click="handleExecute(row)"
              >
                执行升级
              </el-button>
              <el-button
                v-if="canRollbackRecord(row)"
                v-perm="'sys:upgrade:rollback'"
                type="warning"
                link
                size="small"
                :icon="RefreshLeft"
                :disabled="hasUpgrading"
                @click="handleRollback(row)"
              >
                {{ row.upgradeStatus === 'ROLLBACK_FAILED' ? '重试回退' : '回退上一版' }}
              </el-button>
              <el-button
                type="info"
                link
                size="small"
                :icon="Document"
                @click="openLogDrawer(row)"
              >
                日志
              </el-button>
              <el-button
                v-if="canDeleteRecord(row)"
                v-perm="'sys:upgrade:upload'"
                type="danger"
                link
                size="small"
                :disabled="hasUpgrading"
                @click="handleDelete(row)"
              >
                删除
              </el-button>
            </template>
          </el-table-column>
        </el-table>
      </div>
    </div>

    <!-- 上传升级包弹窗（上传期间锁定遮罩禁止误关或切页） -->
    <el-dialog
      v-model="uploadVisible"
      title="上传标准系统升级包"
      width="520px"
      destroy-on-close
      :close-on-click-modal="false"
      :close-on-press-escape="!uploading"
      :show-close="!uploading"
    >
      <el-alert
        type="info"
        show-icon
        :closable="false"
        style="margin-bottom: 14px"
        title="无需手动填写校验摘要：上传后服务端将自动核验升级包内 manifest.json 文件摘要清单及整包完整性。"
      />
      <el-form label-width="100px">
        <el-form-item label="选择升级包" required>
          <el-upload
            drag
            :auto-upload="false"
            :limit="1"
            :disabled="uploading"
            accept=".tar.gz,.tgz,.zip"
            :on-change="handleFileChange"
            style="width: 100%"
          >
            <el-icon style="font-size: 36px; color: var(--tpcm-primary)"><Upload /></el-icon>
            <div class="el-upload__text">将升级包文件（<em>.tar.gz / .zip</em>）拖到此处，或点击选择</div>
          </el-upload>
        </el-form-item>

        <el-form-item v-if="uploading" label="上传进度">
          <div style="width: 100%">
            <el-progress :percentage="uploadPercent" :stroke-width="10" />
            <div class="tpcm-form-tip">
              {{
                uploadPercent < 100
                  ? '正在传输升级包，请勿关闭或刷新当前页面...'
                  : '文件传输完成，正在自动校验文件摘要并解析升级包，请稍候...'
              }}
            </div>
          </div>
        </el-form-item>
      </el-form>

      <template #footer>
        <el-button :disabled="uploading" @click="uploadVisible = false">取消</el-button>
        <el-button type="primary" :loading="uploading" @click="handleUploadSubmit">
          上传并校验
        </el-button>
      </template>
    </el-dialog>

    <!-- 执行日志抽屉 -->
    <el-drawer v-model="logDrawerVisible" :title="logTitle" size="600px">
      <div class="tpcm-log-actions">
        <el-button size="small" :icon="Refresh" :loading="logLoading" @click="refreshActiveLog">
          刷新日志
        </el-button>
        <el-button
          size="small"
          :icon="CopyDocument"
          :disabled="!logContent"
          @click="copyText(logContent, '日志')"
        >
          复制日志
        </el-button>
      </div>
      <div v-loading="logLoading">
        <pre class="tpcm-upgrade-log">{{ logContent }}</pre>
      </div>
    </el-drawer>
  </div>
</template>

<style scoped>
.tpcm-checksum-line {
  display: flex;
  align-items: center;
  gap: 4px;
  font-size: 11px;
  color: var(--tpcm-text-secondary);
}

.tpcm-copy-hash-btn {
  padding: 0;
  border: 0;
  background: transparent;
  color: var(--tpcm-primary);
  font: inherit;
  cursor: pointer;
}

.tpcm-copy-hash-btn:hover {
  text-decoration: underline;
}

.tpcm-time-line {
  font-size: 12px;
  line-height: 1.5;
  color: var(--tpcm-text-secondary);
}

.tpcm-log-actions {
  display: flex;
  justify-content: flex-end;
  gap: 8px;
  margin-bottom: 10px;
}

.tpcm-upgrade-log {
  margin: 0;
  padding: 14px;
  border-radius: var(--tpcm-radius);
  background: #0f172a;
  color: #e2e8f0;
  font-family: ui-monospace, SFMono-Regular, Menlo, Monaco, Consolas, monospace;
  font-size: 12px;
  line-height: 1.6;
  white-space: pre-wrap;
  word-break: break-all;
  min-height: 360px;
}
</style>
