import type { AxiosProgressEvent } from 'axios'
import http from '@/utils/request'

export interface UpgradeRecordVO {
  id: string
  versionNo: string
  previousVersion?: string
  packageName: string
  packagePath: string
  packageSize: number
  checksumAlg: string
  checksumValue: string
  includesBackend: number
  includesFrontend: number
  includesSql: number
  releaseNotes?: string
  upgradeStatus: 'READY' | 'UPGRADING' | 'SUCCESS' | 'FAILED' | 'AUTO_ROLLED_BACK' | 'ROLLED_BACK'
  backupDir?: string
  rollbackAvailable: number
  execLog?: string
  execTime?: string
  finishTime?: string
  createTime: string
}

export interface UpgradeOverviewVO {
  currentVersion: string
  rollbackCandidate: UpgradeRecordVO | null
  records: UpgradeRecordVO[]
}

export function getUpgradeOverviewApi(): Promise<UpgradeOverviewVO> {
  return http.get<UpgradeOverviewVO>('/system/upgrades/overview')
}

export function uploadUpgradePackageApi(
  file: File,
  expectedSha256?: string,
  onProgress?: (percent: number, event: AxiosProgressEvent) => void
): Promise<UpgradeRecordVO> {
  const formData = new FormData()
  formData.append('file', file)
  if (expectedSha256 && expectedSha256.trim()) {
    formData.append('expectedSha256', expectedSha256.trim())
  }
  return http.post<UpgradeRecordVO>('/system/upgrades/upload', formData, {
    headers: { 'Content-Type': 'multipart/form-data' },
    timeout: 600000,
    onUploadProgress: (event: AxiosProgressEvent) => {
      if (onProgress && event.total) {
        const percent = Math.min(100, Math.round((event.loaded * 100) / event.total))
        onProgress(percent, event)
      }
    }
  })
}

export function executeUpgradeApi(id: string): Promise<void> {
  return http.post<void>(`/system/upgrades/${id}/execute`)
}

export function rollbackUpgradeApi(id: string): Promise<void> {
  return http.post<void>(`/system/upgrades/${id}/rollback`)
}

export function getUpgradeLogApi(id: string): Promise<string> {
  return http.get<string>(`/system/upgrades/${id}/log`)
}

export function deleteUpgradeRecordApi(id: string): Promise<void> {
  return http.delete<void>(`/system/upgrades/${id}`)
}
