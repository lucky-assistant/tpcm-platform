<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { ElMessage, ElMessageBox, type UploadFile } from 'element-plus'
import { Document, Refresh, RefreshLeft, Upload, VideoPlay } from '@element-plus/icons-vue'
import {
  deleteUpgradeRecordApi,
  executeUpgradeApi,
  getUpgradeLogApi,
  getUpgradeOverviewApi,
  rollbackUpgradeApi,
  uploadUpgradePackageApi,
  type UpgradeRecordVO
} from '@/api/upgrade'

/**
 * 系统版本升级管理页面
 * 功能：
 * 1. 展示当前平台运行版本号与最近一次可回退版本状态；
 * 2. 上传标准升级包（.tar.gz/.zip，含 manifest.json + 可选 backend/frontend/sql），自动校验 SHA-256；
 * 3. 一键触发受控升级脚本（自动备份 -> 执行 SQL -> 替换产物 -> 重启 -> 45s 探活，异常自动回滚）；
 * 4. 仅支持对最近一次成功升级执行一次“回退上一版”，防跨版本误回退。
 */

const loading = ref(false)
const currentVersion = ref('1.0.0.0')
const rollbackCandidate = ref<UpgradeRecordVO | null>(null)
const records = ref<UpgradeRecordVO[]>([])
const hasUpgrading = computed(() => records.value.some((r) => r.upgradeStatus === 'UPGRADING'))

/* ---------------- 上传升级包弹窗 ---------------- */
const uploadVisible = ref(false)
const uploading = ref(false)
const uploadPercent = ref(0)
const selectedFile = ref<File | null>(null)
const expectedSha256 = ref('')

/* ---------------- 日志抽屉 ---------------- */
const logDrawerVisible = ref(false)
const logLoading = ref(false)
const logContent = ref('')
const logTitle = ref('升级执行日志')

async function loadOverview(): Promise<void> {
  loading.value = true
  try {
    const res = await getUpgradeOverviewApi()
    currentVersion.value = res.currentVersion || '1.0.0.0'
    rollbackCandidate.value = res.rollbackCandidate || null
    records.value = res.records || []
  } finally {
    loading.value = false
  }
}

function openUploadDialog(): void {
  selectedFile.value = null
  expectedSha256.value = ''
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
    const rec = await uploadUpgradePackageApi(
      selectedFile.value,
      expectedSha256.value,
      (percent) => {
        uploadPercent.value = percent
      }
    )
    ElMessage.success(`升级包 V${rec.versionNo} 上传并校验通过`)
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
    `确定从当前版本 V${currentVersion.value} 升级到 V${row.versionNo} 吗？\n包含产物：${parts.join('、')}\n升级期间服务将短暂重启（约 15~30 秒），若新版本启动探活失败将自动回滚至当前版本。`,
    '执行系统升级确认',
    { type: 'warning', confirmButtonText: '确认立即升级', cancelButtonText: '取消' }
  )
    .then(async () => {
      await executeUpgradeApi(row.id)
      ElMessage.success('已触发受控升级脚本，请稍候约 20 秒后刷新页面查看升级结果')
      await loadOverview()
    })
    .catch(() => {})
}

function handleRollback(row: UpgradeRecordVO): void {
  const sqlTip =
    row.includesSql === 1
      ? '\n注意：该版本包含 SQL 变更，回退将自动恢复前后端程序，数据库结构变更请按需核对备份。'
      : ''
  ElMessageBox.confirm(
    `确定将当前版本 V${row.versionNo} 回退至上一版本 V${row.previousVersion || '旧版'} 吗？\n注意：每次升级仅允许回退一次，回退完成后不可再次回退。${sqlTip}`,
    '回退上一版本确认',
    { type: 'warning', confirmButtonText: '确认回退', cancelButtonText: '取消' }
  )
    .then(async () => {
      await rollbackUpgradeApi(row.id)
      ElMessage.success('已触发回退脚本，请稍候约 20 秒后刷新页面确认版本号')
      await loadOverview()
    })
    .catch(() => {})
}

async function openLogDrawer(row: UpgradeRecordVO): Promise<void> {
  logTitle.value = `升级日志 — V${row.versionNo}`
  // 打开前清空上一条记录的日志内容，避免请求失败时在新标题下串显旧日志
  logContent.value = ''
  logDrawerVisible.value = true
  logLoading.value = true
  try {
    logContent.value = await getUpgradeLogApi(row.id)
  } catch {
    logContent.value = '加载升级日志失败，请稍后重试。'
  } finally {
    logLoading.value = false
  }
}

function handleDelete(row: UpgradeRecordVO): void {
  ElMessageBox.confirm(`确定删除版本 V${row.versionNo} 的升级包记录吗？`, '删除确认', {
    type: 'warning'
  })
    .then(async () => {
      await deleteUpgradeRecordApi(row.id)
      ElMessage.success('升级记录已删除')
      await loadOverview()
    })
    .catch(() => {})
}

function statusTagType(status: string): 'info' | 'warning' | 'success' | 'danger' {
  switch (status) {
    case 'SUCCESS':
      return 'success'
    case 'UPGRADING':
      return 'warning'
    case 'FAILED':
    case 'AUTO_ROLLED_BACK':
      return 'danger'
    default:
      return 'info'
  }
}

function statusLabel(status: string): string {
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
            回退至 V{{ rollbackCandidate.previousVersion || '上一版' }}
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
        title="当前已有升级或回退任务正在执行，已临时锁定上传、升级与回退操作，请稍候点击“刷新状态”查看结果。"
      />
    </div>

    <!-- 升级包与历史记录表 -->
    <div class="tpcm-card tpcm-card-fill">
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
        <el-table-column prop="packageName" label="升级包文件" min-width="200" show-overflow-tooltip>
          <template #default="{ row }">
            <div>{{ row.packageName }}</div>
            <div class="tpcm-mono" style="font-size: 11px; color: var(--tpcm-text-secondary)">
              {{ formatSize(row.packageSize) }} · {{ row.checksumAlg }}: {{ row.checksumValue?.slice(0, 16) }}...
            </div>
          </template>
        </el-table-column>
        <el-table-column prop="releaseNotes" label="变更说明" min-width="180" show-overflow-tooltip />
        <el-table-column label="状态" width="130" align="center">
          <template #default="{ row }">
            <el-tag :type="statusTagType(row.upgradeStatus)" size="small">
              {{ statusLabel(row.upgradeStatus) }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="createTime" label="上传时间" width="165" />
        <el-table-column label="操作" width="210" fixed="right">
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
              v-if="row.upgradeStatus === 'SUCCESS' && row.rollbackAvailable === 1"
              v-perm="'sys:upgrade:rollback'"
              type="warning"
              link
              size="small"
              :icon="RefreshLeft"
              :disabled="hasUpgrading"
              @click="handleRollback(row)"
            >
              回退上一版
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
              v-if="row.upgradeStatus !== 'UPGRADING' && !(row.upgradeStatus === 'SUCCESS' && row.rollbackAvailable === 1)"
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
      <el-form label-width="110px">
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

        <el-form-item label="摘要校验">
          <el-input
            v-model="expectedSha256"
            clearable
            :disabled="uploading"
            placeholder="选填，输入 SHA-256 摘要用于校验文件完整性"
          />
        </el-form-item>

        <el-form-item v-if="uploading" label="上传进度">
          <div style="width: 100%">
            <el-progress :percentage="uploadPercent" :stroke-width="10" />
            <div class="tpcm-form-tip">
              {{
                uploadPercent < 100
                  ? '正在传输升级包，请勿关闭或刷新当前页面...'
                  : '文件传输完成，正在校验并解析升级包，请稍候...'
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
    <el-drawer v-model="logDrawerVisible" :title="logTitle" size="560px">
      <div v-loading="logLoading">
        <pre class="tpcm-upgrade-log">{{ logContent }}</pre>
      </div>
    </el-drawer>
  </div>
</template>

<style scoped>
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
