import { http } from '@/utils/request'
import type { ScheduleJobUpdateDTO, ScheduleJobVO } from '@/types/system'

/** 查询所有已纳管定时任务（合并实时调度状态与执行快照） */
export function getScheduleJobsApi(params?: { keyword?: string; jobStatus?: number }) {
  return http.get<ScheduleJobVO[]>('/system/jobs', params)
}

/** 预览指定 Cron 表达式未来 N 次触发时间（防误配高频周期） */
export function previewCronApi(cron: string, count = 5) {
  return http.get<string[]>('/system/jobs/cron-preview', { cron, count })
}

/** 受控更新定时任务周期、动态参数与重试策略（不含 handlerName） */
export function updateScheduleJobApi(id: string, data: ScheduleJobUpdateDTO) {
  return http.put<void>(`/system/jobs/${id}`, data)
}

/** 切换定时任务启停状态（1-启用 0-停用） */
export function changeScheduleJobStatusApi(id: string, jobStatus: number) {
  return http.put<void>(`/system/jobs/${id}/status`, undefined, { params: { jobStatus } })
}

/** 手动触发已启用任务立即执行一次 */
export function runScheduleJobOnceApi(id: string) {
  return http.post<void>(`/system/jobs/${id}/run-once`)
}

/** 触发全集群从数据库重新装配定时任务 */
export function reloadScheduleJobsApi() {
  return http.post<void>('/system/jobs/reload')
}
