<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref, watch, type Component } from 'vue'
import { useRouter } from 'vue-router'
import { Coin, Cpu, Grid, Refresh } from '@element-plus/icons-vue'
import {
  getDbPoolMetricsApi,
  getServerMetricsApi,
  type ServerResourceSnapshotVO
} from '@/api/monitor'
import { useAuthStore } from '@/stores/auth'
import { resolveMenuIcon } from '@/utils/icons'
import type { DbPoolMetricsVO, MenuTreeVO } from '@/types/api'

/**
 * 工作台首页
 * - 有 sys:monitor:view 权限时展示服务器资源与数据库连接池实时监控；
 * - 普通业务用户展示清爽欢迎区与已授权菜单快捷入口；0 菜单用户展示友好空状态引导。
 */

interface QuickMenuEntry {
  id: string
  title: string
  path: string
  icon: Component
  external: boolean
  groupTitle: string
}

const router = useRouter()
const authStore = useAuthStore()

const canViewMonitor = computed(() => authStore.hasPerm('sys:monitor:view'))

const displayRoles = computed<string[]>(() => {
  const names = authStore.userInfo?.roleNames
  if (names && names.length > 0) return names
  return authStore.userInfo?.roleCodes || []
})

/** 提取当前用户已授权且侧边栏可见的业务页面菜单作为快捷入口（排除隐藏节点与 /dashboard 自身） */
const quickMenuEntries = computed<QuickMenuEntry[]>(() => {
  const result: QuickMenuEntry[] = []
  const normalizePath = (raw: string): { path: string; external: boolean } => {
    const trimmed = raw.trim()
    if (/^https?:\/\//i.test(trimmed)) {
      return { path: trimmed, external: true }
    }
    return { path: '/' + trimmed.replace(/^\/+|\/+$/g, ''), external: false }
  }
  const walk = (nodes: MenuTreeVO[], groupTitle: string) => {
    for (const node of nodes) {
      if (node.visibleFlag === 0) continue
      const nextGroup = node.menuType === 1 ? node.menuName : groupTitle
      if (node.menuType === 2 && node.routePath) {
        const { path, external } = normalizePath(node.routePath)
        if (external || (path !== '/dashboard' && path !== '/profile')) {
          result.push({
            id: String(node.id),
            title: node.menuName,
            path,
            icon: resolveMenuIcon(node.iconName),
            external,
            groupTitle: nextGroup || '业务功能'
          })
        }
      }
      if (node.children && node.children.length > 0) {
        walk(node.children, nextGroup)
      }
    }
  }
  walk(authStore.menus || [], '')
  return result
})

function openQuickEntry(entry: QuickMenuEntry): void {
  if (entry.external) {
    window.open(entry.path, '_blank', 'noopener,noreferrer')
    return
  }
  void router.push(entry.path)
}

const metricsLoading = ref(false)
const metricsLoadError = ref('')
const dbMetrics = ref<DbPoolMetricsVO | null>(null)
const serverMetrics = ref<ServerResourceSnapshotVO | null>(null)
const autoRefresh = ref(false)
let autoRefreshTimer: ReturnType<typeof setInterval> | null = null

const primaryDisk = computed(() => {
  const list = serverMetrics.value?.disks || []
  return list.find((d) => d.mountPath === '/') || list[0] || null
})

function formatBytesMB(bytes?: number): string {
  if (!bytes || bytes < 0) return '-'
  if (bytes >= 1024 * 1024 * 1024) return `${(bytes / (1024 * 1024 * 1024)).toFixed(2)} GB`
  return `${(bytes / (1024 * 1024)).toFixed(0)} MB`
}

function formatUptime(ms?: number): string {
  if (!ms || ms < 0) return '-'
  const totalSec = Math.floor(ms / 1000)
  const days = Math.floor(totalSec / 86400)
  const hours = Math.floor((totalSec % 86400) / 3600)
  const mins = Math.floor((totalSec % 3600) / 60)
  if (days > 0) return `${days}天 ${hours}小时 ${mins}分`
  if (hours > 0) return `${hours}小时 ${mins}分`
  return `${mins}分钟`
}

function percentStatus(pct?: number): '' | 'success' | 'warning' | 'exception' {
  if (pct === undefined || pct < 0) return ''
  if (pct >= 85) return 'exception'
  if (pct >= 70) return 'warning'
  return 'success'
}

async function fetchAllMetrics(backgroundPoll = false): Promise<void> {
  metricsLoading.value = true
  metricsLoadError.value = ''
  try {
    const [dbRes, srvRes] = await Promise.all([
      getDbPoolMetricsApi(backgroundPoll),
      getServerMetricsApi(backgroundPoll).catch(() => null)
    ])
    dbMetrics.value = dbRes
    if (srvRes) {
      serverMetrics.value = srvRes
    }
  } catch (err: unknown) {
    metricsLoadError.value = (err as Error)?.message || '暂无法获取系统监控指标'
  } finally {
    metricsLoading.value = false
  }
}

function stopAutoRefreshTimer(): void {
  if (autoRefreshTimer !== null) {
    clearInterval(autoRefreshTimer)
    autoRefreshTimer = null
  }
}

watch(autoRefresh, (enabled) => {
  stopAutoRefreshTimer()
  if (enabled && canViewMonitor.value) {
    autoRefreshTimer = setInterval(() => {
      if (!document.hidden && !metricsLoading.value) {
        // 定时轮询附带 X-Background-Poll: 1，避免误顺延会话空闲超时
        void fetchAllMetrics(true)
      }
    }, 15000)
  }
})

onMounted(() => {
  if (canViewMonitor.value) {
    void fetchAllMetrics(false)
  }
})

onUnmounted(() => {
  stopAutoRefreshTimer()
})
</script>

<template>
  <div class="tpcm-page">
    <!-- 1. 欢迎横幅 -->
    <div class="tpcm-card tpcm-welcome-card">
      <div>
        <h2 class="tpcm-welcome-title">
          欢迎回来，{{ authStore.userInfo?.userName || authStore.userInfo?.userAccount }}
        </h2>
        <p class="tpcm-section-desc">
          当前账号：<strong>{{ authStore.userInfo?.userAccount }}</strong>
          <el-divider direction="vertical" />
          所属角色：
          <template v-if="displayRoles.length > 0">
            <el-tag
              v-for="roleName in displayRoles"
              :key="roleName"
              size="small"
              type="primary"
              effect="plain"
              style="margin-right: 6px"
            >
              {{ roleName }}
            </el-tag>
          </template>
          <span v-else>暂未分配角色</span>
        </p>
      </div>
    </div>

    <!-- 2. 无监控权限的普通业务用户视图：快捷功能入口 / 0 菜单友好兜底 -->
    <div v-if="!canViewMonitor" class="tpcm-card">
      <div class="tpcm-toolbar" style="margin-bottom: 14px">
        <div>
          <h3 class="tpcm-section-title">
            <el-icon style="vertical-align: -2px; margin-right: 4px"><Grid /></el-icon>
            快捷功能入口
          </h3>
          <p class="tpcm-section-desc">以下为您当前已授权访问的业务功能模块，点击即可快速进入</p>
        </div>
      </div>

      <div v-if="quickMenuEntries.length > 0" class="tpcm-quick-grid">
        <button
          v-for="entry in quickMenuEntries"
          :key="entry.id"
          type="button"
          class="tpcm-quick-item"
          @click="openQuickEntry(entry)"
        >
          <span class="tpcm-quick-icon">
            <el-icon :size="20"><component :is="entry.icon" /></el-icon>
          </span>
          <span class="tpcm-quick-info">
            <span class="tpcm-quick-title">{{ entry.title }}</span>
            <span class="tpcm-quick-group">{{ entry.groupTitle }}</span>
          </span>
        </button>
      </div>

      <el-empty
        v-else
        description="当前账号暂未分配业务功能菜单，请联系系统管理员为您配置角色权限"
      >
        <el-button type="primary" @click="router.push('/profile')">前往个人中心</el-button>
      </el-empty>
    </div>

    <!-- 3. 服务器运行态资源实时监控（需 sys:monitor:view 权限） -->
    <div v-if="canViewMonitor" class="tpcm-card">
      <div class="tpcm-toolbar" style="margin-bottom: 14px">
        <div>
          <h3 class="tpcm-section-title">
            <el-icon style="vertical-align: -2px; margin-right: 4px"><Cpu /></el-icon>
            服务器资源实时监控
          </h3>
          <p v-if="serverMetrics" class="tpcm-section-desc">
            主机：<strong>{{ serverMetrics.os.hostName }}</strong> ({{ serverMetrics.os.hostIp }})
            <el-divider direction="vertical" />
            系统：{{ serverMetrics.os.osName }} {{ serverMetrics.os.osArch }}
            <el-divider direction="vertical" />
            服务已持续运行 {{ formatUptime(serverMetrics.jvm.uptimeMillis) }}
          </p>
        </div>
        <div style="display: flex; align-items: center; gap: 12px">
          <el-switch
            v-model="autoRefresh"
            active-text="自动刷新 (15s)"
            inactive-text="手动刷新"
            size="small"
          />
          <el-button :icon="Refresh" :loading="metricsLoading" @click="fetchAllMetrics(false)">
            刷新全部指标
          </el-button>
        </div>
      </div>

      <div v-if="serverMetrics" class="tpcm-metric-grid">
        <div class="tpcm-metric-item">
          <span class="tpcm-metric-label">CPU 使用率 ({{ serverMetrics.cpu.logicalCores }} 核)</span>
          <strong class="tpcm-metric-val">
            {{
              serverMetrics.cpu.systemCpuLoadPercent >= 0
                ? `${serverMetrics.cpu.systemCpuLoadPercent.toFixed(1)}%`
                : '采样中'
            }}
          </strong>
          <el-progress
            :percentage="Math.max(0, Math.min(100, Math.round(serverMetrics.cpu.systemCpuLoadPercent || 0)))"
            :status="percentStatus(serverMetrics.cpu.systemCpuLoadPercent)"
            :show-text="false"
            :stroke-width="6"
            style="margin: 6px 0"
          />
          <span class="tpcm-metric-sub">
            1分钟负载：{{ serverMetrics.cpu.systemLoadAverage >= 0 ? serverMetrics.cpu.systemLoadAverage.toFixed(2) : '-' }}
          </span>
        </div>

        <div class="tpcm-metric-item">
          <span class="tpcm-metric-label">宿主机物理内存</span>
          <strong class="tpcm-metric-val">
            {{
              serverMetrics.memory.usagePercent >= 0
                ? `${serverMetrics.memory.usagePercent.toFixed(1)}%`
                : '-'
            }}
          </strong>
          <el-progress
            :percentage="Math.max(0, Math.min(100, Math.round(serverMetrics.memory.usagePercent || 0)))"
            :status="percentStatus(serverMetrics.memory.usagePercent)"
            :show-text="false"
            :stroke-width="6"
            style="margin: 6px 0"
          />
          <span class="tpcm-metric-sub">
            {{ serverMetrics.memory.usedReadable }} / {{ serverMetrics.memory.totalReadable }}
          </span>
        </div>

        <div class="tpcm-metric-item">
          <span class="tpcm-metric-label">JVM 堆内存 (PID {{ serverMetrics.jvm.pid }})</span>
          <strong class="tpcm-metric-val">
            {{ serverMetrics.jvm.heapUsagePercent.toFixed(1) }}%
          </strong>
          <el-progress
            :percentage="Math.max(0, Math.min(100, Math.round(serverMetrics.jvm.heapUsagePercent || 0)))"
            :status="percentStatus(serverMetrics.jvm.heapUsagePercent)"
            :show-text="false"
            :stroke-width="6"
            style="margin: 6px 0"
          />
          <span class="tpcm-metric-sub">
            {{ formatBytesMB(serverMetrics.jvm.heapUsedBytes) }} / {{ formatBytesMB(serverMetrics.jvm.heapMaxBytes) }} · 线程 {{ serverMetrics.jvm.threadCount }}
          </span>
        </div>

        <div class="tpcm-metric-item">
          <span class="tpcm-metric-label">
            磁盘空间 ({{ primaryDisk?.mountPath || '/' }})
          </span>
          <strong class="tpcm-metric-val">
            {{ primaryDisk ? `${primaryDisk.usagePercent.toFixed(1)}%` : '-' }}
          </strong>
          <el-progress
            :percentage="Math.max(0, Math.min(100, Math.round(primaryDisk?.usagePercent || 0)))"
            :status="percentStatus(primaryDisk?.usagePercent)"
            :show-text="false"
            :stroke-width="6"
            style="margin: 6px 0"
          />
          <span class="tpcm-metric-sub">
            可用 {{ primaryDisk?.usableReadable || '-' }} / 共 {{ primaryDisk?.totalReadable || '-' }}
          </span>
        </div>
      </div>
    </div>

    <!-- 4. 数据库连接池监控 -->
    <div v-if="canViewMonitor" class="tpcm-card">
      <div class="tpcm-toolbar" style="margin-bottom: 14px">
        <div>
          <h3 class="tpcm-section-title">
            <el-icon style="vertical-align: -2px; margin-right: 4px"><Coin /></el-icon>
            数据库连接池监控
          </h3>
        </div>
        <el-button :icon="Refresh" :loading="metricsLoading" @click="fetchAllMetrics(false)">
          刷新指标
        </el-button>
      </div>

      <el-alert
        v-if="metricsLoadError"
        :title="metricsLoadError"
        type="warning"
        show-icon
        :closable="false"
        style="margin-bottom: 12px"
      />

      <div v-if="dbMetrics" class="tpcm-metric-grid">
        <div class="tpcm-metric-item">
          <span class="tpcm-metric-label">底层数据库引擎</span>
          <strong class="tpcm-metric-val">{{ dbMetrics.databaseProductName || '-' }}</strong>
          <span class="tpcm-metric-sub">{{ dbMetrics.poolName || dbMetrics.poolType }}</span>
        </div>
        <div class="tpcm-metric-item">
          <span class="tpcm-metric-label">活跃连接 / 总连接</span>
          <strong class="tpcm-metric-val">
            {{ dbMetrics.activeConnections ?? 0 }} / {{ dbMetrics.totalConnections ?? 0 }}
          </strong>
          <span class="tpcm-metric-sub">最大上限 {{ dbMetrics.maximumPoolSize ?? '-' }}</span>
        </div>
        <div class="tpcm-metric-item">
          <span class="tpcm-metric-label">空闲待命连接</span>
          <strong class="tpcm-metric-val is-ok">{{ dbMetrics.idleConnections ?? 0 }}</strong>
          <span class="tpcm-metric-sub">最小空闲 {{ dbMetrics.minimumIdle ?? '-' }}</span>
        </div>
        <div class="tpcm-metric-item">
          <span class="tpcm-metric-label">排队等待线程 / 慢SQL</span>
          <strong
            class="tpcm-metric-val"
            :class="{ 'is-warn': (dbMetrics.recentSlowSqlCount || 0) > 0 }"
          >
            {{ dbMetrics.threadsAwaitingConnection ?? 0 }} /
            {{ dbMetrics.recentSlowSqlCount ?? 0 }}
          </strong>
          <span class="tpcm-metric-sub">超过阈值自动捕获</span>
        </div>
      </div>

      <div style="margin-top: 16px">
        <div class="tpcm-sub-header">最近慢 SQL 快照记录</div>
        <el-table
          :data="dbMetrics?.recentSlowSqlList || []"
          border
          size="small"
          max-height="230"
          empty-text="当前数据库运行健康，暂无慢 SQL 记录"
        >
          <el-table-column prop="occurredTime" label="捕获时间" width="165" />
          <el-table-column prop="costMillis" label="耗时(ms)" width="95" align="right">
            <template #default="{ row }">
              <el-tag type="danger" size="small">{{ row.costMillis }} ms</el-tag>
            </template>
          </el-table-column>
          <el-table-column
            prop="sqlSummary"
            label="SQL 摘要"
            min-width="220"
            show-overflow-tooltip
          />
        </el-table>
      </div>
    </div>
  </div>
</template>

<style scoped>
.tpcm-welcome-card {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}

.tpcm-welcome-title {
  margin: 0 0 6px;
  font-size: 18px;
  font-weight: 700;
  color: var(--tpcm-text-primary);
}

.tpcm-quick-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(210px, 1fr));
  gap: 12px;
}

.tpcm-quick-item {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 14px;
  border: 1px solid var(--tpcm-border-color);
  border-radius: var(--tpcm-radius);
  background: var(--tpcm-bg-subtle);
  cursor: pointer;
  text-align: left;
  transition: border-color 0.18s ease, transform 0.18s ease;
}

.tpcm-quick-item:hover {
  border-color: var(--tpcm-primary);
  transform: translateY(-1px);
}

.tpcm-quick-icon {
  width: 38px;
  height: 38px;
  border-radius: var(--tpcm-radius);
  background: var(--el-color-primary-light-9);
  color: var(--tpcm-primary);
  display: inline-flex;
  align-items: center;
  justify-content: center;
  flex-shrink: 0;
}

.tpcm-quick-info {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
}

.tpcm-quick-title {
  font-size: 14px;
  font-weight: 600;
  color: var(--tpcm-text-primary);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.tpcm-quick-group {
  font-size: 12px;
  color: var(--tpcm-text-secondary);
}

.tpcm-metric-grid {
  display: grid;
  grid-template-columns: repeat(4, 1fr);
  gap: 10px;
}

.tpcm-metric-item {
  padding: 12px;
  border: 1px solid var(--tpcm-border-color);
  border-radius: var(--tpcm-radius);
  background: var(--tpcm-bg-subtle);
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.tpcm-metric-label {
  font-size: 12px;
  color: var(--tpcm-text-secondary);
}

.tpcm-metric-val {
  font-size: 18px;
  font-weight: 700;
  color: var(--tpcm-text-primary);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.tpcm-metric-val.is-ok {
  color: var(--tpcm-success);
}

.tpcm-metric-val.is-warn {
  color: var(--tpcm-danger);
}

.tpcm-metric-sub {
  font-size: 11.5px;
  color: var(--tpcm-text-secondary);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.tpcm-sub-header {
  font-size: 13px;
  font-weight: 600;
  color: var(--tpcm-text-regular);
  margin-bottom: 8px;
}

.tpcm-notify-btn-row {
  display: flex;
  flex-wrap: wrap;
  gap: 10px;
  margin-top: 6px;
}

@media (max-width: 992px) {
  .tpcm-metric-grid {
    grid-template-columns: repeat(2, 1fr);
  }
}
</style>
