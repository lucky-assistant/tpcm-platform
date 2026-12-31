<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox, type FormInstance, type FormRules } from 'element-plus'
import { CaretRight, Edit, Refresh, Search, Warning } from '@element-plus/icons-vue'
import {
  changeScheduleJobStatusApi,
  getScheduleJobsApi,
  previewCronApi,
  reloadScheduleJobsApi,
  runScheduleJobOnceApi,
  updateScheduleJobApi
} from '@/api/job'
import DictSelect from '@/components/DictSelect.vue'
import DictTag from '@/components/DictTag.vue'
import type { ScheduleJobUpdateDTO, ScheduleJobVO } from '@/types/system'

/**
 * 定时任务受控运维页面
 * 安全边界：仅纳管数据库预置的固定处理器 Bean（handlerName 只读不可改，禁止网页新增/删除任务），
 * 仅提供快照监控、启停、调周期与入参（含 Cron 未来 5 次预览）、手动触发与集群重载。
 */

const loading = ref(false)
const reloading = ref(false)
const jobList = ref<ScheduleJobVO[]>([])

const query = reactive({
  keyword: '',
  jobStatus: undefined as number | undefined
})

/* ---------------- 受控编辑弹窗 ---------------- */
const editVisible = ref(false)
const saving = ref(false)
const formRef = ref<FormInstance>()
const currentJob = ref<ScheduleJobVO | null>(null)
const cronPreviewLoading = ref(false)
const cronPreviewTimes = ref<string[]>([])
const cronPreviewError = ref('')

const editForm = reactive<ScheduleJobUpdateDTO>({
  jobName: '',
  cronExpression: '',
  intervalMillis: 60000,
  jobParams: '',
  concurrentFlag: 0,
  misfirePolicy: 1,
  retryMaxCount: 0,
  remarkText: ''
})

let runOnceRefreshTimer: number | undefined

const editRules = computed<FormRules>(() => ({
  jobName: [
    { required: true, message: '请输入任务展示名称', trigger: 'blur' },
    { max: 100, message: '任务名称长度不能超过 100 个字符', trigger: 'blur' }
  ],
  cronExpression:
    currentJob.value?.triggerType === 'CRON'
      ? [
          { required: true, message: '请输入 6/7 位 Cron 表达式', trigger: 'blur' },
          { max: 100, message: 'Cron 表达式长度不能超过 100 个字符', trigger: 'blur' }
        ]
      : [],
  intervalMillis:
    currentJob.value?.triggerType === 'FIXED_RATE'
      ? [{ required: true, message: '请输入固定间隔毫秒数（不少于 1000）', trigger: 'change' }]
      : [],
  jobParams: [{ max: 1000, message: '任务参数长度不能超过 1000 个字符', trigger: 'blur' }]
}))

onBeforeUnmount(() => {
  if (runOnceRefreshTimer !== undefined) {
    window.clearTimeout(runOnceRefreshTimer)
    runOnceRefreshTimer = undefined
  }
})

/* ---------------- 异常详情弹窗 ---------------- */
const errorVisible = ref(false)
const errorDetailJob = ref<ScheduleJobVO | null>(null)

async function loadJobs(): Promise<void> {
  loading.value = true
  try {
    jobList.value =
      (await getScheduleJobsApi({
        keyword: query.keyword.trim() || undefined,
        jobStatus: query.jobStatus
      })) || []
  } finally {
    loading.value = false
  }
}

function handleReset(): void {
  query.keyword = ''
  query.jobStatus = undefined
  void loadJobs()
}

function openEdit(row: ScheduleJobVO): void {
  currentJob.value = row
  editForm.jobName = row.jobName
  editForm.cronExpression = row.cronExpression || ''
  editForm.intervalMillis = row.intervalMillis ? Number(row.intervalMillis) : 60000
  editForm.jobParams = row.jobParams || ''
  editForm.concurrentFlag = row.concurrentFlag ?? 0
  editForm.misfirePolicy = row.misfirePolicy ?? 1
  editForm.retryMaxCount = row.retryMaxCount ?? 0
  editForm.remarkText = row.remarkText || ''
  cronPreviewTimes.value = []
  cronPreviewError.value = ''
  editVisible.value = true
  if (row.triggerType === 'CRON' && editForm.cronExpression) {
    void handlePreviewCron()
  }
}

async function handlePreviewCron(): Promise<void> {
  const expr = (editForm.cronExpression || '').trim()
  if (!expr) {
    cronPreviewTimes.value = []
    cronPreviewError.value = '请先输入 Cron 表达式'
    return
  }
  cronPreviewLoading.value = true
  cronPreviewError.value = ''
  try {
    cronPreviewTimes.value = (await previewCronApi(expr, 5)) || []
  } catch (err) {
    cronPreviewTimes.value = []
    cronPreviewError.value = err instanceof Error ? err.message : 'Cron 表达式校验失败'
  } finally {
    cronPreviewLoading.value = false
  }
}

async function handleSubmitEdit(): Promise<void> {
  if (!formRef.value || !currentJob.value) return
  const valid = await formRef.value.validate().catch(() => false)
  if (!valid) return

  const rawParams = (editForm.jobParams || '').trim()
  if (rawParams) {
    try {
      JSON.parse(rawParams)
    } catch {
      ElMessage.warning('动态入参必须为合法的 JSON 字符串')
      return
    }
  }

  saving.value = true
  try {
    await updateScheduleJobApi(currentJob.value.id, {
      jobName: editForm.jobName.trim(),
      cronExpression: currentJob.value.triggerType === 'CRON' ? (editForm.cronExpression || '').trim() : undefined,
      intervalMillis: currentJob.value.triggerType === 'FIXED_RATE' ? editForm.intervalMillis : undefined,
      jobParams: rawParams,
      concurrentFlag: editForm.concurrentFlag,
      misfirePolicy: editForm.misfirePolicy,
      retryMaxCount: editForm.retryMaxCount,
      remarkText: (editForm.remarkText || '').trim()
    })
    ElMessage.success('定时任务配置已保存并广播同步至集群节点')
    editVisible.value = false
    await loadJobs()
  } finally {
    saving.value = false
  }
}

function handleToggleStatus(row: ScheduleJobVO): void {
  const targetStatus = row.jobStatus === 1 ? 0 : 1
  const actionLabel = targetStatus === 1 ? '启用' : '暂停'
  ElMessageBox.confirm(`确定要${actionLabel}定时任务【${row.jobName}】吗？`, `${actionLabel}确认`, {
    type: 'warning'
  })
    .then(async () => {
      await changeScheduleJobStatusApi(row.id, targetStatus)
      ElMessage.success(`任务已${actionLabel}并同步至集群`)
      await loadJobs()
    })
    .catch(() => {})
}

function handleRunOnce(row: ScheduleJobVO): void {
  ElMessageBox.confirm(
    `确定立即手动触发一次定时任务【${row.jobName}】吗？（将正常记录执行日志与状态快照）`,
    '手动触发确认',
    { type: 'warning' }
  )
    .then(async () => {
      await runScheduleJobOnceApi(row.id)
      ElMessage.success('已提交立即执行请求，请稍后刷新查看最新执行快照')
      if (runOnceRefreshTimer !== undefined) {
        window.clearTimeout(runOnceRefreshTimer)
      }
      runOnceRefreshTimer = window.setTimeout(() => {
        runOnceRefreshTimer = undefined
        void loadJobs()
      }, 800)
    })
    .catch(() => {})
}

async function handleReloadAll(): Promise<void> {
  reloading.value = true
  try {
    await reloadScheduleJobsApi()
    ElMessage.success('定时任务已重新加载')
    await loadJobs()
  } finally {
    reloading.value = false
  }
}

function openErrorDetail(row: ScheduleJobVO): void {
  errorDetailJob.value = row
  errorVisible.value = true
}

function runtimeTagType(state?: string): 'success' | 'warning' | 'danger' | 'info' | 'primary' {
  switch (state) {
    case 'NORMAL':
      return 'success'
    case 'BLOCKED':
      return 'primary'
    case 'PAUSED':
    case 'STOPPED':
      return 'info'
    case 'ERROR':
    case 'UNLOADED':
      return 'danger'
    default:
      return 'warning'
  }
}

onMounted(() => {
  void loadJobs()
})
</script>

<template>
  <div class="tpcm-page tpcm-page-full">
    <div class="tpcm-card tpcm-toolbar">
      <div class="tpcm-toolbar-left">
        <el-input
          v-model="query.keyword"
          placeholder="搜索任务编码或名称"
          clearable
          style="width: 260px"
          @keyup.enter="loadJobs"
        />
        <DictSelect
          v-model="query.jobStatus"
          code="sys_common_status"
          value-type="number"
          placeholder="启停状态"
          style="width: 140px"
          @change="loadJobs"
        />
        <el-button type="primary" :icon="Search" @click="loadJobs">查询</el-button>
        <el-button :icon="Refresh" @click="handleReset">重置</el-button>
      </div>

      <div class="tpcm-toolbar-right">
        <el-button
          v-perm="'sys:job:update'"
          :icon="Refresh"
          :loading="reloading"
          @click="handleReloadAll"
        >
          重新加载任务
        </el-button>
      </div>
    </div>

    <div class="tpcm-card tpcm-card-fill">
      <div class="tpcm-table-wrap">
        <el-table v-loading="loading" :data="jobList" border stripe size="small" height="100%">
        <el-table-column prop="jobName" label="任务名称" min-width="180" show-overflow-tooltip />
        <el-table-column label="任务编码 / 执行器" min-width="200">
          <template #default="{ row }">
            <div class="tpcm-mono">{{ row.jobCode }}</div>
            <div class="tpcm-section-desc tpcm-mono" style="font-size: 12px">执行器: {{ row.handlerName }}</div>
          </template>
        </el-table-column>

        <el-table-column label="调度规则" min-width="155">
          <template #default="{ row }">
            <el-tag size="small" effect="plain" style="margin-right: 6px">{{ row.triggerType }}</el-tag>
            <span class="tpcm-mono">
              {{ row.triggerType === 'FIXED_RATE' ? `${row.intervalMillis} ms` : row.cronExpression || '-' }}
            </span>
          </template>
        </el-table-column>

        <el-table-column label="配置 / 调度态" width="150" align="center">
          <template #default="{ row }">
            <DictTag
              code="sys_common_status"
              :value="row.jobStatus"
              :fallback-label="row.jobStatus === 1 ? '正常启用' : '已停用'"
              :fallback-type="row.jobStatus === 1 ? 'success' : 'danger'"
            />
            <el-tag
              :type="runtimeTagType(row.runtimeState)"
              size="small"
              effect="plain"
              style="margin-left: 6px"
            >
              {{ row.runtimeState }}
            </el-tag>
          </template>
        </el-table-column>

        <el-table-column prop="nextFireTime" label="下次预计触发" width="165">
          <template #default="{ row }">{{ row.nextFireTime || '-' }}</template>
        </el-table-column>

        <el-table-column label="最近执行快照" min-width="200">
          <template #default="{ row }">
            <template v-if="row.lastRunTime">
              <div style="display: flex; align-items: center; gap: 6px">
                <DictTag
                  code="sys_exec_result"
                  :value="row.lastExecStatus"
                  :fallback-label="row.lastExecStatus === 1 ? '成功' : '失败'"
                  :fallback-type="row.lastExecStatus === 1 ? 'success' : 'danger'"
                />
                <span>{{ row.lastCostMillis ?? 0 }} ms</span>
                <el-button
                  v-if="row.lastErrorMsg"
                  type="danger"
                  link
                  size="small"
                  :icon="Warning"
                  @click="openErrorDetail(row)"
                >
                  异常详情
                </el-button>
              </div>
              <div class="tpcm-section-desc" style="font-size: 12px; margin-top: 2px">
                {{ row.lastRunTime }}
              </div>
            </template>
            <span v-else class="tpcm-section-desc">尚未触发过</span>
          </template>
        </el-table-column>

        <el-table-column label="操作" width="210" fixed="right">
          <template #default="{ row }">
            <el-button
              v-perm="'sys:job:update'"
              type="primary"
              link
              size="small"
              :icon="Edit"
              @click="openEdit(row)"
            >
              调参
            </el-button>
            <el-button
              v-perm="'sys:job:update'"
              :type="row.jobStatus === 1 ? 'warning' : 'success'"
              link
              size="small"
              @click="handleToggleStatus(row)"
            >
              {{ row.jobStatus === 1 ? '暂停' : '启用' }}
            </el-button>
            <el-button
              v-perm="'sys:job:run'"
              type="primary"
              link
              size="small"
              :icon="CaretRight"
              :disabled="row.jobStatus !== 1"
              @click="handleRunOnce(row)"
            >
              执行一次
            </el-button>
          </template>
        </el-table-column>
      </el-table>
      </div>
    </div>

    <!-- 受控编辑弹窗 -->
    <el-dialog
      v-model="editVisible"
      title="调整定时任务配置"
      width="640px"
      top="6vh"
      destroy-on-close
      :close-on-click-modal="false"
    >
      <div class="job-edit-body">
        <el-form
          v-if="currentJob"
          ref="formRef"
          :model="editForm"
          :rules="editRules"
          :validate-on-rule-change="false"
          label-width="110px"
        >
          <el-row :gutter="12">
            <el-col :span="12">
              <el-form-item label="任务编码">
                <el-input :model-value="currentJob.jobCode" disabled />
              </el-form-item>
            </el-col>
            <el-col :span="12">
              <el-form-item label="处理器 Bean">
                <el-input :model-value="currentJob.handlerName" disabled />
              </el-form-item>
            </el-col>
          </el-row>

          <el-form-item label="任务展示名称" prop="jobName">
            <el-input v-model="editForm.jobName" maxlength="100" />
          </el-form-item>

          <el-form-item v-if="currentJob.triggerType === 'CRON'" label="Cron 表达式" prop="cronExpression">
            <div style="display: flex; gap: 8px; width: 100%">
              <el-input v-model="editForm.cronExpression" maxlength="100" placeholder="如：0 30 2 * * ?" />
              <el-button :loading="cronPreviewLoading" @click="handlePreviewCron">预览 5 次</el-button>
            </div>
            <div v-if="cronPreviewError" style="color: var(--el-color-danger); font-size: 12px; margin-top: 6px">
              {{ cronPreviewError }}
            </div>
            <div v-else-if="cronPreviewTimes.length" class="cron-preview-box">
              <div class="cron-preview-title">未来 5 次预计触发时间：</div>
              <div class="cron-preview-grid">
                <div v-for="(ts, idx) in cronPreviewTimes" :key="ts" class="tpcm-mono">
                  {{ idx + 1 }}. {{ ts }}
                </div>
              </div>
            </div>
          </el-form-item>

          <el-form-item v-else label="固定间隔 (ms)" prop="intervalMillis">
            <el-input-number v-model="editForm.intervalMillis" :min="1000" :step="1000" />
          </el-form-item>

          <el-form-item label="动态入参 JSON" prop="jobParams">
            <el-input
              v-model="editForm.jobParams"
              type="textarea"
              :rows="2"
              maxlength="1000"
              show-word-limit
              placeholder='可选，如：{"retainDays": 90}'
            />
          </el-form-item>

          <el-row :gutter="12">
            <el-col :span="14">
              <el-form-item label="允许并发重入">
                <el-radio-group v-model="editForm.concurrentFlag" class="tpcm-radio-inline">
                  <el-radio :value="0">禁止并发（推荐）</el-radio>
                  <el-radio :value="1">允许并发</el-radio>
                </el-radio-group>
              </el-form-item>
            </el-col>
            <el-col :span="10">
              <el-form-item label="失败重试次数">
                <el-input-number v-model="editForm.retryMaxCount" :min="0" :max="5" style="width: 100%" />
              </el-form-item>
            </el-col>
          </el-row>

          <el-form-item label="错失补偿策略">
            <el-select v-model="editForm.misfirePolicy" style="width: 100%">
              <el-option :value="1" label="1 - 忽略错失按正常下一次触发（推荐）" />
              <el-option :value="2" label="2 - 立即补偿触发一次" />
              <el-option :value="3" label="3 - 全部补齐错失触发" />
            </el-select>
          </el-form-item>

          <el-form-item label="备注说明">
            <el-input v-model="editForm.remarkText" type="textarea" :rows="2" maxlength="500" />
          </el-form-item>
        </el-form>
      </div>

      <template #footer>
        <el-button @click="editVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="handleSubmitEdit">保存并同步集群</el-button>
      </template>
    </el-dialog>

    <!-- 最近异常堆栈详情 -->
    <el-dialog v-model="errorVisible" title="最近执行异常详情" width="580px">
      <template v-if="errorDetailJob">
        <div style="margin-bottom: 10px">
          <strong>{{ errorDetailJob.jobName }}</strong>（{{ errorDetailJob.lastRunTime }}）
        </div>
        <pre
          class="tpcm-mono"
          style="background: var(--el-fill-color-light); padding: 12px; border-radius: 6px; white-space: pre-wrap; word-break: break-all; max-height: 360px; overflow: auto"
        >{{ errorDetailJob.lastErrorMsg }}</pre>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.job-edit-body {
  max-height: calc(100vh - 220px);
  overflow-y: auto;
  padding-right: 6px;
}

.cron-preview-box {
  margin-top: 8px;
  width: 100%;
  background: var(--el-fill-color-light);
  padding: 6px 10px;
  border-radius: 6px;
  font-size: 12px;
  line-height: 1.5;
}

.cron-preview-title {
  font-weight: 600;
  margin-bottom: 4px;
}

.cron-preview-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 4px 16px;
}
</style>
