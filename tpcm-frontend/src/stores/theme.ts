import { computed, ref } from 'vue'
import { defineStore } from 'pinia'
import type {
  DarkThemeId,
  LightThemeId,
  RadiusSize,
  SkinMode,
  ThemeAppearanceMode,
  ThemeId,
  ThemePalette,
  ThemePreset
} from '@/types/api'
import {
  DARK_THEMES,
  DEFAULT_DARK_THEME_ID,
  DEFAULT_LIGHT_THEME_ID,
  getThemePalette,
  isDarkThemeId,
  isLightThemeId,
  LIGHT_THEMES
} from '@/styles/themes'
import { getStorageJson, setStorageJson } from '@/utils/storage'

/**
 * 全局主题与界面外观配置 Store
 * 支持 16 套数据驱动主题（8 浅 + 8 深）、跟随系统、悬停实时预览、浅色深侧栏开关与可选主色覆写。
 */

export const THEME_STORAGE_KEY = 'tpcm_theme_settings'

/** 企业高频预设品牌主色（用于可选主色覆写） */
export const ENTERPRISE_THEME_PRESETS: ThemePreset[] = [
  { name: '科技蓝', color: '#2563EB' },
  { name: '政务红', color: '#DC2626' },
  { name: '翡翠绿', color: '#059669' },
  { name: '典雅紫', color: '#7C3AED' },
  { name: '琥珀橙', color: '#D97706' },
  { name: '极客青', color: '#0891B2' }
]

export interface PersistedThemeSettings {
  appearanceMode: ThemeAppearanceMode
  lightThemeId: LightThemeId
  darkThemeId: DarkThemeId
  /** 仅在浅色系主题下生效：是否使用深色商务侧边栏 */
  lightDarkSidebar: boolean
  /** 手动覆写的自定义品牌主色；为 null 时自动跟随当前主题推荐主色 */
  customPrimaryColor: string | null
  borderRadius: RadiusSize
  sidebarCollapsed?: boolean
  /** 兼容旧版调用方的可选字段（非主数据源，持久化时由当前模式推导写入） */
  skinMode?: SkinMode
  primaryColor?: string
}

export const DEFAULT_THEME_SETTINGS: PersistedThemeSettings = {
  appearanceMode: 'light',
  lightThemeId: DEFAULT_LIGHT_THEME_ID,
  darkThemeId: DEFAULT_DARK_THEME_ID,
  lightDarkSidebar: false,
  customPrimaryColor: null,
  borderRadius: 8,
  sidebarCollapsed: false
}

/** 检测操作系统当前是否偏好深色外观 */
export function detectSystemPrefersDark(): boolean {
  if (typeof window === 'undefined' || typeof window.matchMedia !== 'function') {
    return false
  }
  return window.matchMedia('(prefers-color-scheme: dark)').matches
}

/**
 * RGB 线性混色算法：按权重生成 Element Plus 衍生色阶
 * @param color1 主色 Hex（如 #2563EB）
 * @param color2 混合目标色 Hex（如当前卡片底色或 #000000）
 * @param weight color2 所占比例（0 ~ 1）
 */
export function mixHexColor(color1: string, color2: string, weight: number): string {
  const c1 = normalizeHex(color1)
  const c2 = normalizeHex(color2)
  const w = Math.max(0, Math.min(1, weight))

  const r1 = parseInt(c1.slice(1, 3), 16)
  const g1 = parseInt(c1.slice(3, 5), 16)
  const b1 = parseInt(c1.slice(5, 7), 16)

  const r2 = parseInt(c2.slice(1, 3), 16)
  const g2 = parseInt(c2.slice(3, 5), 16)
  const b2 = parseInt(c2.slice(5, 7), 16)

  const r = Math.round(r1 * (1 - w) + r2 * w)
  const g = Math.round(g1 * (1 - w) + g2 * w)
  const b = Math.round(b1 * (1 - w) + b2 * w)

  const toHex = (n: number) => n.toString(16).padStart(2, '0')
  return `#${toHex(r)}${toHex(g)}${toHex(b)}`
}

function normalizeHex(hex: string | null | undefined, fallback = '#2563EB'): string {
  const clean = (hex || '').trim()
  if (/^#[0-9a-fA-F]{6}$/.test(clean)) {
    return clean.toUpperCase()
  }
  if (/^#[0-9a-fA-F]{3}$/.test(clean)) {
    const r = clean[1]
    const g = clean[2]
    const b = clean[3]
    return `#${r}${r}${g}${g}${b}${b}`.toUpperCase()
  }
  return fallback.toUpperCase()
}

function resolveEffectiveCategory(
  settings: PersistedThemeSettings,
  systemPrefersDark: boolean
): 'light' | 'dark' {
  if (settings.skinMode === 'dark') {
    return 'dark'
  }
  if (settings.appearanceMode === 'dark') {
    return 'dark'
  }
  if (settings.appearanceMode === 'system') {
    return systemPrefersDark ? 'dark' : 'light'
  }
  return 'light'
}

function resolveEffectivePalette(
  settings: PersistedThemeSettings,
  systemPrefersDark: boolean,
  previewThemeId?: ThemeId | null
): ThemePalette {
  if (previewThemeId) {
    return getThemePalette(previewThemeId)
  }
  const category = resolveEffectiveCategory(settings, systemPrefersDark)
  return category === 'dark'
    ? getThemePalette(settings.darkThemeId)
    : getThemePalette(settings.lightThemeId)
}

/**
 * 将主题色值与圆角实时写入根节点 CSS 变量（挂载前可独立调用，消除首屏闪烁）
 */
export function applyThemeToDom(
  settings: PersistedThemeSettings,
  options?: { systemPrefersDark?: boolean; previewThemeId?: ThemeId | null }
): void {
  const htmlEl = document.documentElement
  const sysDark = options?.systemPrefersDark ?? detectSystemPrefersDark()
  const palette = resolveEffectivePalette(settings, sysDark, options?.previewThemeId)
  const isDark = palette.category === 'dark'
  const useDarkSidebar = !isDark && (settings.skinMode ? settings.skinMode === 'dark-sidebar' : settings.lightDarkSidebar)
  const resolvedSkin: SkinMode = isDark ? 'dark' : useDarkSidebar ? 'dark-sidebar' : 'light'

  // 若未处于显式单色覆盖，优先使用主题自带协调主色
  const rawPrimary = settings.customPrimaryColor
    ? normalizeHex(settings.customPrimaryColor, palette.defaultPrimary)
    : settings.primaryColor && settings.primaryColor !== DEFAULT_THEME_SETTINGS.primaryColor
      ? normalizeHex(settings.primaryColor, palette.defaultPrimary)
      : normalizeHex(palette.defaultPrimary)

  // 1. 写入语义属性与 Element Plus 暗黑类名
  htmlEl.setAttribute('data-skin', resolvedSkin)
  htmlEl.setAttribute('data-theme', palette.id)
  if (isDark) {
    htmlEl.classList.add('dark')
  } else {
    htmlEl.classList.remove('dark')
  }

  // 2. 写入基础页面表面、文字、边框与阴影令牌
  htmlEl.style.setProperty('--tpcm-primary', rawPrimary)
  htmlEl.style.setProperty('--tpcm-radius', `${settings.borderRadius}px`)
  htmlEl.style.setProperty('--el-border-radius-base', `${settings.borderRadius}px`)

  htmlEl.style.setProperty('--tpcm-bg-page', palette.bgPage)
  htmlEl.style.setProperty('--tpcm-bg-card', palette.bgCard)
  htmlEl.style.setProperty('--tpcm-bg-subtle', palette.bgSubtle)
  htmlEl.style.setProperty('--tpcm-bg-header', palette.bgHeader)
  htmlEl.style.setProperty('--tpcm-text-primary', palette.textPrimary)
  htmlEl.style.setProperty('--tpcm-text-regular', palette.textRegular)
  htmlEl.style.setProperty('--tpcm-text-secondary', palette.textSecondary)
  htmlEl.style.setProperty('--tpcm-border-color', palette.borderColor)
  htmlEl.style.setProperty(
    '--tpcm-shadow-card',
    isDark ? '0 1px 4px rgba(0, 0, 0, 0.35)' : '0 1px 3px rgba(15, 23, 42, 0.05)'
  )
  htmlEl.style.setProperty(
    '--tpcm-shadow-float',
    isDark ? '0 12px 32px rgba(0, 0, 0, 0.55)' : '0 10px 28px rgba(15, 23, 42, 0.14)'
  )

  // 3. 写入侧边栏令牌（浅色开启商务深侧栏时保持深藏青风格；深色采用柔和半透明高亮底，避免刺眼实心块）
  if (useDarkSidebar) {
    htmlEl.style.setProperty('--tpcm-sidebar-bg', '#0f172a')
    htmlEl.style.setProperty('--tpcm-sidebar-border', '#1e293b')
    htmlEl.style.setProperty('--tpcm-sidebar-text', '#cbd5e1')
    htmlEl.style.setProperty('--tpcm-sidebar-hover-bg', 'rgba(255, 255, 255, 0.07)')
    htmlEl.style.setProperty('--tpcm-sidebar-active-bg', rawPrimary)
    htmlEl.style.setProperty('--tpcm-sidebar-active-text', '#ffffff')
    htmlEl.style.setProperty('--tpcm-sidebar-active-indicator', 'transparent')
    htmlEl.style.setProperty('--tpcm-sidebar-logo-text', '#f8fafc')
  } else {
    htmlEl.style.setProperty('--tpcm-sidebar-bg', palette.sidebarBg)
    htmlEl.style.setProperty('--tpcm-sidebar-border', palette.sidebarBorder)
    htmlEl.style.setProperty('--tpcm-sidebar-text', palette.sidebarText)
    htmlEl.style.setProperty('--tpcm-sidebar-hover-bg', palette.sidebarHoverBg)
    htmlEl.style.setProperty(
      '--tpcm-sidebar-active-bg',
      isDark
        ? mixHexColor(rawPrimary, palette.sidebarBg, 0.8)
        : mixHexColor(rawPrimary, palette.bgCard, 0.86)
    )
    htmlEl.style.setProperty(
      '--tpcm-sidebar-active-text',
      isDark ? mixHexColor(rawPrimary, '#FFFFFF', 0.3) : rawPrimary
    )
    htmlEl.style.setProperty('--tpcm-sidebar-active-indicator', rawPrimary)
    htmlEl.style.setProperty('--tpcm-sidebar-logo-text', palette.sidebarLogoText)
  }

  // 4. 全量联动 Element Plus 表面、填充、文字、边框、禁用与主色衍生色阶，消除暗黑模式中性灰补丁感
  htmlEl.style.setProperty('--el-bg-color', palette.bgCard)
  htmlEl.style.setProperty('--el-bg-color-page', palette.bgPage)
  htmlEl.style.setProperty(
    '--el-bg-color-overlay',
    isDark ? mixHexColor(palette.bgCard, '#FFFFFF', 0.05) : palette.bgCard
  )
  htmlEl.style.setProperty('--el-text-color-primary', palette.textPrimary)
  htmlEl.style.setProperty('--el-text-color-regular', palette.textRegular)
  htmlEl.style.setProperty('--el-text-color-secondary', palette.textSecondary)
  htmlEl.style.setProperty('--el-text-color-placeholder', palette.textSecondary)
  htmlEl.style.setProperty('--el-border-color', palette.borderColor)
  htmlEl.style.setProperty('--el-border-color-light', palette.borderColor)
  htmlEl.style.setProperty('--el-border-color-lighter', palette.borderLighter)
  htmlEl.style.setProperty('--el-border-color-extra-light', palette.borderLighter)
  htmlEl.style.setProperty(
    '--el-border-color-dark',
    isDark
      ? mixHexColor(palette.borderColor, '#FFFFFF', 0.12)
      : mixHexColor(palette.borderColor, '#000000', 0.08)
  )
  htmlEl.style.setProperty(
    '--el-border-color-darker',
    isDark
      ? mixHexColor(palette.borderColor, '#FFFFFF', 0.2)
      : mixHexColor(palette.borderColor, '#000000', 0.14)
  )
  htmlEl.style.setProperty('--el-fill-color', palette.bgSubtle)
  htmlEl.style.setProperty(
    '--el-fill-color-light',
    isDark ? mixHexColor(palette.bgCard, '#FFFFFF', 0.04) : palette.bgSubtle
  )
  htmlEl.style.setProperty(
    '--el-fill-color-lighter',
    isDark
      ? mixHexColor(palette.bgCard, '#FFFFFF', 0.025)
      : mixHexColor(palette.bgCard, palette.bgSubtle, 0.55)
  )
  htmlEl.style.setProperty(
    '--el-fill-color-extra-light',
    isDark
      ? mixHexColor(palette.bgCard, '#FFFFFF', 0.015)
      : mixHexColor(palette.bgCard, palette.bgSubtle, 0.3)
  )
  htmlEl.style.setProperty(
    '--el-fill-color-dark',
    isDark
      ? mixHexColor(palette.bgSubtle, '#FFFFFF', 0.06)
      : mixHexColor(palette.bgSubtle, '#000000', 0.04)
  )
  htmlEl.style.setProperty(
    '--el-fill-color-darker',
    isDark
      ? mixHexColor(palette.bgSubtle, '#FFFFFF', 0.1)
      : mixHexColor(palette.bgSubtle, '#000000', 0.08)
  )
  htmlEl.style.setProperty('--el-fill-color-blank', palette.bgCard)
  htmlEl.style.setProperty('--el-disabled-bg-color', palette.bgSubtle)
  htmlEl.style.setProperty('--el-disabled-border-color', palette.borderLighter)
  htmlEl.style.setProperty('--el-disabled-text-color', palette.textSecondary)
  htmlEl.style.setProperty(
    '--el-mask-color',
    isDark ? 'rgba(0, 0, 0, 0.55)' : 'rgba(255, 255, 255, 0.72)'
  )

  htmlEl.style.setProperty('--el-color-primary', rawPrimary)
  const mixBase = palette.bgCard
  for (const level of [3, 5, 7, 8, 9]) {
    htmlEl.style.setProperty(
      `--el-color-primary-light-${level}`,
      mixHexColor(rawPrimary, mixBase, level / 10)
    )
  }
  htmlEl.style.setProperty(
    '--el-color-primary-dark-2',
    mixHexColor(rawPrimary, isDark ? '#FFFFFF' : '#000000', 0.2)
  )
}

/**
 * 从 localStorage 读取主题配置（自动平滑迁移旧版 skinMode / primaryColor 字段）
 */
export function loadPersistedTheme(): PersistedThemeSettings {
  const parsed = getStorageJson<Partial<PersistedThemeSettings> | null>(THEME_STORAGE_KEY, null)
  if (!parsed) {
    return { ...DEFAULT_THEME_SETTINGS }
  }

  let appearanceMode: ThemeAppearanceMode = DEFAULT_THEME_SETTINGS.appearanceMode
  if (parsed.appearanceMode === 'system' || parsed.appearanceMode === 'light' || parsed.appearanceMode === 'dark') {
    appearanceMode = parsed.appearanceMode
  } else if (parsed.skinMode === 'dark') {
    appearanceMode = 'dark'
  } else if (parsed.skinMode === 'light' || parsed.skinMode === 'dark-sidebar') {
    appearanceMode = 'light'
  }

  const lightThemeId: LightThemeId = isLightThemeId(parsed.lightThemeId)
    ? parsed.lightThemeId
    : DEFAULT_LIGHT_THEME_ID
  const darkThemeId: DarkThemeId = isDarkThemeId(parsed.darkThemeId)
    ? parsed.darkThemeId
    : DEFAULT_DARK_THEME_ID

  let lightDarkSidebar = DEFAULT_THEME_SETTINGS.lightDarkSidebar
  if (typeof parsed.lightDarkSidebar === 'boolean') {
    lightDarkSidebar = parsed.lightDarkSidebar
  } else if (parsed.skinMode === 'light') {
    lightDarkSidebar = false
  } else if (parsed.skinMode === 'dark-sidebar') {
    lightDarkSidebar = true
  }

  let customPrimaryColor: string | null = null
  if (typeof parsed.customPrimaryColor === 'string' && parsed.customPrimaryColor.trim()) {
    customPrimaryColor = normalizeHex(parsed.customPrimaryColor)
  } else if (
    parsed.customPrimaryColor === undefined &&
    typeof parsed.primaryColor === 'string' &&
    normalizeHex(parsed.primaryColor) !== '#2563EB'
  ) {
    // 兼容旧版缓存：若旧版用户改过非默认科技蓝，则保留为主色覆写
    customPrimaryColor = normalizeHex(parsed.primaryColor)
  }

  const borderRadius: RadiusSize =
    parsed.borderRadius === 4 || parsed.borderRadius === 8 || parsed.borderRadius === 12
      ? parsed.borderRadius
      : DEFAULT_THEME_SETTINGS.borderRadius

  return {
    appearanceMode,
    lightThemeId,
    darkThemeId,
    lightDarkSidebar,
    customPrimaryColor,
    borderRadius,
    sidebarCollapsed: Boolean(parsed.sidebarCollapsed)
  }
}

/**
 * 在 main.ts 应用挂载前调用，确保首屏即应用用户上次保存的主题皮肤
 */
export function initThemeBeforeMount(): void {
  applyThemeToDom(loadPersistedTheme())
}

export const useThemeStore = defineStore('tpcm-theme', () => {
  const initial = loadPersistedTheme()

  const appearanceMode = ref<ThemeAppearanceMode>(initial.appearanceMode)
  const lightThemeId = ref<LightThemeId>(initial.lightThemeId)
  const darkThemeId = ref<DarkThemeId>(initial.darkThemeId)
  const lightDarkSidebar = ref<boolean>(initial.lightDarkSidebar)
  const customPrimaryColor = ref<string | null>(initial.customPrimaryColor)
  const borderRadius = ref<RadiusSize>(initial.borderRadius)
  const sidebarCollapsed = ref<boolean>(Boolean(initial.sidebarCollapsed))
  const drawerVisible = ref<boolean>(false)
  const systemPrefersDark = ref<boolean>(detectSystemPrefersDark())
  const previewThemeId = ref<ThemeId | null>(null)

  // 监听操作系统明暗切换，跟随系统模式实时响应
  if (typeof window !== 'undefined' && typeof window.matchMedia === 'function') {
    const mediaQuery = window.matchMedia('(prefers-color-scheme: dark)')
    const handleMediaChange = (event: MediaQueryListEvent) => {
      systemPrefersDark.value = event.matches
      if (appearanceMode.value === 'system' && !previewThemeId.value) {
        applyThemeToDom(snapshotSettings(), { systemPrefersDark: systemPrefersDark.value })
      }
    }
    if (typeof mediaQuery.addEventListener === 'function') {
      mediaQuery.addEventListener('change', handleMediaChange)
    }
  }

  /** 当前生效的深浅分类（跟随系统时按操作系统偏好实时计算） */
  const effectiveCategory = computed<'light' | 'dark'>(() => {
    if (appearanceMode.value === 'dark') return 'dark'
    if (appearanceMode.value === 'light') return 'light'
    return systemPrefersDark.value ? 'dark' : 'light'
  })

  /** 当前锁定的主题 ID */
  const activeThemeId = computed<ThemeId>(() =>
    effectiveCategory.value === 'dark' ? darkThemeId.value : lightThemeId.value
  )

  /** 当前锁定的主题调色盘 */
  const activePalette = computed<ThemePalette>(() => getThemePalette(activeThemeId.value))

  /** 当前实际生效主色（自定义覆写优先，否则取当前主题推荐色） */
  const primaryColor = computed<string>(
    () => customPrimaryColor.value || activePalette.value.defaultPrimary
  )

  /** 兼容读取旧版 skinMode 语义 */
  const skinMode = computed<SkinMode>(() => {
    if (effectiveCategory.value === 'dark') return 'dark'
    return lightDarkSidebar.value ? 'dark-sidebar' : 'light'
  })

  function snapshotSettings(): PersistedThemeSettings {
    return {
      appearanceMode: appearanceMode.value,
      lightThemeId: lightThemeId.value,
      darkThemeId: darkThemeId.value,
      lightDarkSidebar: lightDarkSidebar.value,
      customPrimaryColor: customPrimaryColor.value,
      borderRadius: borderRadius.value,
      sidebarCollapsed: sidebarCollapsed.value
    }
  }

  function syncAndPersist(): void {
    const current = snapshotSettings()
    applyThemeToDom(current, {
      systemPrefersDark: systemPrefersDark.value,
      previewThemeId: null
    })
    setStorageJson(THEME_STORAGE_KEY, current)
  }

  function setAppearanceMode(mode: ThemeAppearanceMode): void {
    appearanceMode.value = mode
    previewThemeId.value = null
    syncAndPersist()
  }

  /** 点击锁定主题并持久化 */
  function selectTheme(id: ThemeId): void {
    if (isDarkThemeId(id)) {
      darkThemeId.value = id
    } else if (isLightThemeId(id)) {
      lightThemeId.value = id
    }
    previewThemeId.value = null
    syncAndPersist()
  }

  /** 鼠标悬停实时预览（仅临时写 DOM 变量，不改锁定状态、不落盘 localStorage） */
  function previewTheme(id: ThemeId): void {
    previewThemeId.value = id
    applyThemeToDom(snapshotSettings(), {
      systemPrefersDark: systemPrefersDark.value,
      previewThemeId: id
    })
  }

  /** 鼠标移出或关闭抽屉时取消预览，还原已锁定主题 */
  function cancelPreview(): void {
    if (previewThemeId.value === null) return
    previewThemeId.value = null
    applyThemeToDom(snapshotSettings(), {
      systemPrefersDark: systemPrefersDark.value,
      previewThemeId: null
    })
  }

  function setLightDarkSidebar(enabled: boolean): void {
    lightDarkSidebar.value = enabled
    syncAndPersist()
  }

  function setPrimaryColor(color: string | null): void {
    customPrimaryColor.value = color ? normalizeHex(color) : null
    syncAndPersist()
  }

  function resetPrimaryColor(): void {
    customPrimaryColor.value = null
    syncAndPersist()
  }

  /** 兼容旧版 skinMode 切换调用 */
  function setSkinMode(mode: SkinMode): void {
    if (mode === 'dark') {
      appearanceMode.value = 'dark'
    } else {
      appearanceMode.value = 'light'
      lightDarkSidebar.value = mode === 'dark-sidebar'
    }
    previewThemeId.value = null
    syncAndPersist()
  }

  function setBorderRadius(radius: RadiusSize): void {
    borderRadius.value = radius
    syncAndPersist()
  }

  function toggleSidebar(): void {
    sidebarCollapsed.value = !sidebarCollapsed.value
    syncAndPersist()
  }

  function resetDefaultTheme(): void {
    appearanceMode.value = DEFAULT_THEME_SETTINGS.appearanceMode
    lightThemeId.value = DEFAULT_THEME_SETTINGS.lightThemeId
    darkThemeId.value = DEFAULT_THEME_SETTINGS.darkThemeId
    lightDarkSidebar.value = DEFAULT_THEME_SETTINGS.lightDarkSidebar
    customPrimaryColor.value = null
    borderRadius.value = DEFAULT_THEME_SETTINGS.borderRadius
    previewThemeId.value = null
    syncAndPersist()
  }

  return {
    appearanceMode,
    effectiveCategory,
    lightThemeId,
    darkThemeId,
    activeThemeId,
    activePalette,
    previewThemeId,
    lightDarkSidebar,
    customPrimaryColor,
    primaryColor,
    skinMode,
    borderRadius,
    sidebarCollapsed,
    drawerVisible,
    lightThemes: LIGHT_THEMES,
    darkThemes: DARK_THEMES,
    presets: ENTERPRISE_THEME_PRESETS,
    setAppearanceMode,
    selectTheme,
    previewTheme,
    cancelPreview,
    setLightDarkSidebar,
    setPrimaryColor,
    resetPrimaryColor,
    setSkinMode,
    setBorderRadius,
    toggleSidebar,
    resetDefaultTheme
  }
})
