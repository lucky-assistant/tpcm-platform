import { createApp, nextTick } from 'vue'
import ElementPlus from 'element-plus'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import type { UpgradeOverviewVO, UpgradeRecordVO } from '@/api/upgrade'

const mockOverviewRef = vi.hoisted(() => ({
  current: {
    currentVersion: '2.0.0',
    rollbackCandidate: null,
    records: []
  } as UpgradeOverviewVO
}))

vi.mock('@/api/upgrade', () => ({
  getUpgradeOverviewApi: vi.fn(async () => mockOverviewRef.current),
  uploadUpgradePackageApi: vi.fn(async () => mockOverviewRef.current.records[0]),
  executeUpgradeApi: vi.fn(async () => undefined),
  rollbackUpgradeApi: vi.fn(async () => undefined),
  getUpgradeLogApi: vi.fn(async () => 'mock log'),
  deleteUpgradeRecordApi: vi.fn(async () => undefined)
}))

import UpgradeManageView from '@/views/system/upgrade/UpgradeManageView.vue'
import { getUpgradeOverviewApi } from '@/api/upgrade'

function makeRecord(overrides: Partial<UpgradeRecordVO>): UpgradeRecordVO {
  return {
    id: '1',
    versionNo: '2.1.0',
    previousVersion: '2.0.0',
    packageName: 'tpcm-upgrade-2.1.0.tar.gz',
    packagePath: '/opt/trusttpcm/data/upgrades/2.1.0.tar.gz',
    packageSize: 2048,
    checksumAlg: 'SHA-256',
    checksumValue: 'abcdef1234567890abcdef1234567890',
    includesBackend: 1,
    includesFrontend: 1,
    includesSql: 0,
    releaseNotes: '测试升级包',
    upgradeStatus: 'READY',
    rollbackAvailable: 0,
    createTime: '2026-12-30 10:00:00',
    ...overrides
  }
}

describe('views/system/upgrade/UpgradeManageView', () => {
  let host: HTMLDivElement

  beforeEach(() => {
    vi.clearAllMocks()
    host = document.createElement('div')
    document.body.appendChild(host)
  })

  afterEach(() => {
    vi.useRealTimers()
    document.body.innerHTML = ''
  })

  it('removes manual digest input, restricts delete to READY/FAILED, and renders ROLLBACK_FAILED retry', async () => {
    const rbFailed = makeRecord({
      id: '3',
      versionNo: '2.0.0',
      upgradeStatus: 'ROLLBACK_FAILED',
      rollbackAvailable: 1,
      backupDir: '/opt/trusttpcm/data/backups/upg_3'
    })
    mockOverviewRef.current = {
      currentVersion: '2.0.0',
      rollbackCandidate: rbFailed,
      records: [
        makeRecord({ id: '1', versionNo: '2.1.0', upgradeStatus: 'READY' }),
        makeRecord({ id: '2', versionNo: '2.0.5', upgradeStatus: 'FAILED' }),
        rbFailed,
        makeRecord({ id: '4', versionNo: '1.9.0', upgradeStatus: 'SUCCESS', rollbackAvailable: 0 }),
        makeRecord({ id: '5', versionNo: '1.8.0', upgradeStatus: 'AUTO_ROLLED_BACK', rollbackAvailable: 0 }),
        makeRecord({ id: '6', versionNo: '1.7.0', upgradeStatus: 'ROLLED_BACK', rollbackAvailable: 0 })
      ]
    }

    const app = createApp(UpgradeManageView)
    app.use(ElementPlus)
    app.directive('perm', () => undefined)
    app.mount(host)

    await vi.waitFor(() => {
      const rows = host.querySelectorAll('.el-table__row')
      expect(rows.length).toBe(6)
    })

    const rows = Array.from(host.querySelectorAll('.el-table__row'))
    const rowHasText = (idx: number, text: string) => rows[idx].textContent?.includes(text)

    // 仅 READY (0) 与 FAILED (1) 显示“删除”按钮
    expect(rowHasText(0, '删除')).toBe(true)
    expect(rowHasText(1, '删除')).toBe(true)
    expect(rowHasText(2, '删除')).toBe(false)
    expect(rowHasText(3, '删除')).toBe(false)
    expect(rowHasText(4, '删除')).toBe(false)
    expect(rowHasText(5, '删除')).toBe(false)

    // ROLLBACK_FAILED 行显示“回退失败”和“重试回退”，不显示“执行升级”
    expect(rowHasText(2, '回退失败')).toBe(true)
    expect(rowHasText(2, '重试回退')).toBe(true)
    expect(rowHasText(2, '执行升级')).toBe(false)

    // 打开上传弹窗：不存在手填摘要输入框，展示自动校验提示
    const uploadBtn = Array.from(host.querySelectorAll('button')).find((b) =>
      b.textContent?.includes('上传升级包')
    ) as HTMLElement
    expect(uploadBtn).toBeDefined()
    uploadBtn.click()
    await nextTick()

    await vi.waitFor(() => {
      const dialog = document.body.querySelector('.el-dialog')
      expect(dialog).not.toBeNull()
      expect(dialog?.textContent).toContain('无需手动填写校验摘要')
      expect(dialog?.textContent).not.toContain('摘要校验')
      expect(dialog?.querySelector('input[placeholder*="摘要"]')).toBeNull()
    })

    app.unmount()
  })

  it('auto-polls silently when UPGRADING is present and clears timer on unmount', async () => {
    vi.useFakeTimers()
    mockOverviewRef.current = {
      currentVersion: '2.0.0',
      rollbackCandidate: null,
      records: [makeRecord({ id: '9', versionNo: '2.1.0', upgradeStatus: 'UPGRADING' })]
    }

    const app = createApp(UpgradeManageView)
    app.use(ElementPlus)
    app.directive('perm', () => undefined)
    app.mount(host)

    await Promise.resolve()
    await nextTick()
    expect(getUpgradeOverviewApi).toHaveBeenCalledTimes(1)

    await vi.advanceTimersByTimeAsync(3100)
    expect(getUpgradeOverviewApi).toHaveBeenCalledTimes(2)
    expect(getUpgradeOverviewApi).toHaveBeenLastCalledWith({
      backgroundPoll: true,
      silentError: true
    })

    app.unmount()
    await vi.advanceTimersByTimeAsync(10000)
    expect(getUpgradeOverviewApi).toHaveBeenCalledTimes(2)
  })
})
