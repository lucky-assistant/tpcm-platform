import { beforeEach, describe, expect, it } from 'vitest'
import { createPinia, setActivePinia } from 'pinia'
import {
  applyThemeToDom,
  DEFAULT_THEME_SETTINGS,
  loadPersistedTheme,
  mixHexColor,
  THEME_STORAGE_KEY,
  useThemeStore
} from '@/stores/theme'
import { ALL_THEMES, DARK_THEMES, LIGHT_THEMES } from '@/styles/themes'
import { useNotifyStore } from '@/stores/notify'

describe('stores/theme & stores/notify', () => {
  beforeEach(() => {
    setActivePinia(createPinia())
    localStorage.clear()
    document.documentElement.removeAttribute('data-skin')
    document.documentElement.removeAttribute('data-theme')
    document.documentElement.classList.remove('dark')
  })

  it('computes hex color mix and applies DOM CSS variables', () => {
    expect(mixHexColor('#000000', '#FFFFFF', 0.5)).toBe('#808080')
    expect(mixHexColor('#2563EB', '#FFFFFF', 0)).toBe('#2563eb')

    applyThemeToDom({ ...DEFAULT_THEME_SETTINGS, skinMode: 'dark', borderRadius: 12 })
    expect(document.documentElement.getAttribute('data-skin')).toBe('dark')
    expect(document.documentElement.classList.contains('dark')).toBe(true)
    expect(document.documentElement.style.getPropertyValue('--tpcm-radius')).toBe('12px')
  })

  it('supports all 16 themes, hover preview rollback without persistence, and legacy cache migration', () => {
    expect(LIGHT_THEMES.length).toBe(8)
    expect(DARK_THEMES.length).toBe(8)
    expect(ALL_THEMES.length).toBe(16)

    // 1. 兼容迁移旧版 tpcm_theme_settings
    localStorage.setItem(
      THEME_STORAGE_KEY,
      JSON.stringify({ skinMode: 'dark', primaryColor: '#DC2626', borderRadius: 4 })
    )
    const migrated = loadPersistedTheme()
    expect(migrated.appearanceMode).toBe('dark')
    expect(migrated.customPrimaryColor).toBe('#DC2626')
    expect(migrated.borderRadius).toBe(4)

    // 2. 悬停实时预览不落盘、移出自动还原
    localStorage.clear()
    setActivePinia(createPinia())
    const store = useThemeStore()
    store.setAppearanceMode('dark')
    store.selectTheme('catppuccin-mocha')
    expect(document.documentElement.getAttribute('data-theme')).toBe('catppuccin-mocha')
    const savedBeforeHover = localStorage.getItem(THEME_STORAGE_KEY)

    store.previewTheme('tokyo-night')
    expect(document.documentElement.getAttribute('data-theme')).toBe('tokyo-night')
    expect(store.activeThemeId).toBe('catppuccin-mocha')
    expect(localStorage.getItem(THEME_STORAGE_KEY)).toBe(savedBeforeHover)

    store.cancelPreview()
    expect(document.documentElement.getAttribute('data-theme')).toBe('catppuccin-mocha')

    // 3. 16 套主题全量应用无异常，且暗黑模式全量覆盖 Element Plus 填充表面变量
    for (const theme of ALL_THEMES) {
      applyThemeToDom(DEFAULT_THEME_SETTINGS, { previewThemeId: theme.id })
      expect(document.documentElement.getAttribute('data-theme')).toBe(theme.id)
      expect(document.documentElement.style.getPropertyValue('--tpcm-bg-page')).toBe(theme.bgPage)
      expect(document.documentElement.style.getPropertyValue('--el-fill-color')).toBe(theme.bgSubtle)
      expect(document.documentElement.style.getPropertyValue('--el-disabled-bg-color')).toBe(
        theme.bgSubtle
      )
      expect(document.documentElement.classList.contains('dark')).toBe(theme.category === 'dark')
      if (theme.category === 'dark') {
        expect(document.documentElement.style.getPropertyValue('--tpcm-sidebar-active-bg')).not.toBe(
          theme.defaultPrimary.toUpperCase()
        )
      }
    }
  })

  it('enforces 4-card visible cap with FIFO queue promotion in notifyStore', () => {
    const store = useNotifyStore()
    const ids: string[] = []
    for (let i = 1; i <= 6; i++) {
      ids.push(store.pushNotify({ title: `通知${i}`, content: `内容${i}` }))
    }

    expect(store.visibleList.length).toBe(4)
    expect(store.waitingQueue.length).toBe(2)
    expect(store.historyList.length).toBe(6)
    expect(store.unreadCount).toBe(6)

    // 关闭首张卡片后，等待队列中的第 5 张自动补位
    store.closeCard(ids[0])
    expect(store.visibleList.length).toBe(4)
    expect(store.waitingQueue.length).toBe(1)
    expect(store.visibleList[3].title).toBe('通知5')
    expect(store.unreadCount).toBe(5)

    store.markAllAsRead()
    expect(store.unreadCount).toBe(0)
  })
})
