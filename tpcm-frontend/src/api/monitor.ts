import http from '@/utils/request'
import type { DbPoolMetricsVO } from '@/types/api'

/**
 * 数据库连接池与服务器资源监控接口模块
 * 对应后端路径前缀：/tpcm/monitor
 */

export interface ServerResourceSnapshotVO {
  os: {
    osName: string
    osVersion: string
    osArch: string
    hostName: string
    hostIp: string
  }
  cpu: {
    logicalCores: number
    systemCpuLoadPercent: number
    processCpuLoadPercent: number
    systemLoadAverage: number
  }
  memory: {
    totalBytes: number
    usedBytes: number
    freeBytes: number
    usagePercent: number
    totalReadable: string
    usedReadable: string
    freeReadable: string
  }
  jvm: {
    pid: number
    heapMaxBytes: number
    heapCommittedBytes: number
    heapUsedBytes: number
    heapUsagePercent: number
    nonHeapUsedBytes: number
    gcCount: number
    gcTimeMillis: number
    threadCount: number
    peakThreadCount: number
    startTimeMillis: number
    uptimeMillis: number
    javaVersion: string
    jvmName: string
  }
  disks: Array<{
    mountPath: string
    storeName: string
    fileSystemType: string
    totalBytes: number
    usableBytes: number
    usedBytes: number
    usagePercent: number
    totalReadable: string
    usableReadable: string
    usedReadable: string
  }>
  sampledAtMillis: number
}

/** 采集数据库连接池实时状态与最近慢 SQL 列表（后台轮询需透传 X-Background-Poll 头避免续期空闲 Token） */
export function getDbPoolMetricsApi(backgroundPoll = false): Promise<DbPoolMetricsVO> {
  return http.get<DbPoolMetricsVO>('/monitor/db-pool', undefined, {
    headers: backgroundPoll ? { 'X-Background-Poll': '1' } : undefined
  })
}

/** 采集服务器 CPU、物理内存、JVM 与磁盘实时运行态快照 */
export function getServerMetricsApi(backgroundPoll = false): Promise<ServerResourceSnapshotVO> {
  return http.get<ServerResourceSnapshotVO>('/monitor/server', undefined, {
    headers: backgroundPoll ? { 'X-Background-Poll': '1' } : undefined
  })
}
