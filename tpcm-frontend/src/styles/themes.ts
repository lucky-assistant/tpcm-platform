/**
 * 16 套数据驱动主题调色盘配置表（8 浅 + 8 深）
 * 说明：
 * 1. 每套主题仅声明核心语义界面色值与协调默认主色，由 theme store 统一写入 CSS 变量并计算 Element Plus 衍生色阶；
 * 2. 新增或调整主题只需修改本配置表，业务页面无需改动任何样式代码。
 */

export type ThemeAppearanceMode = 'system' | 'light' | 'dark'

export type LightThemeId =
  | 'pure'
  | 'catppuccin-latte'
  | 'solarized-light'
  | 'silver'
  | 'porcelain'
  | 'lavender'
  | 'mint'
  | 'paper'

export type DarkThemeId =
  | 'catppuccin-mocha'
  | 'obsidian'
  | 'solarized-dark'
  | 'noir'
  | 'tokyo-night'
  | 'rose-pine'
  | 'forest'
  | 'espresso'

export type ThemeId = LightThemeId | DarkThemeId

export interface ThemePalette {
  id: ThemeId
  name: string
  category: 'light' | 'dark'
  bgPage: string
  bgCard: string
  bgSubtle: string
  bgHeader: string
  textPrimary: string
  textRegular: string
  textSecondary: string
  borderColor: string
  borderLighter: string
  sidebarBg: string
  sidebarBorder: string
  sidebarText: string
  sidebarHoverBg: string
  sidebarLogoText: string
  /** 当前主题协调的默认主色调（未手动覆写自定义品牌主色时生效） */
  defaultPrimary: string
  /** 预览卡片第二条色块辅助色 */
  previewAccent2: string
  /** 预览卡片左下角三色圆点 */
  previewDots: [string, string, string]
}

/** 8 套浅色主题 */
export const LIGHT_THEMES: readonly ThemePalette[] = [
  {
    id: 'pure',
    name: 'Pure',
    category: 'light',
    bgPage: '#F3F5F9',
    bgCard: '#FFFFFF',
    bgSubtle: '#F8FAFC',
    bgHeader: '#FFFFFF',
    textPrimary: '#1E293B',
    textRegular: '#475569',
    textSecondary: '#64748B',
    borderColor: '#E2E8F0',
    borderLighter: '#EEF2F6',
    sidebarBg: '#FFFFFF',
    sidebarBorder: '#E2E8F0',
    sidebarText: '#334155',
    sidebarHoverBg: '#F1F5F9',
    sidebarLogoText: '#0F172A',
    defaultPrimary: '#2563EB',
    previewAccent2: '#16A34A',
    previewDots: ['#2563EB', '#16A34A', '#DC2626']
  },
  {
    id: 'catppuccin-latte',
    name: 'Catppuccin Latte',
    category: 'light',
    bgPage: '#E6E9EF',
    bgCard: '#EFF1F5',
    bgSubtle: '#DCE0E8',
    bgHeader: '#EFF1F5',
    textPrimary: '#4C4F69',
    textRegular: '#5C5F77',
    textSecondary: '#6C6F85',
    borderColor: '#CCD0DA',
    borderLighter: '#DCE0E8',
    sidebarBg: '#E6E9EF',
    sidebarBorder: '#CCD0DA',
    sidebarText: '#4C4F69',
    sidebarHoverBg: '#DCE0E8',
    sidebarLogoText: '#4C4F69',
    defaultPrimary: '#1E66F5',
    previewAccent2: '#40A02B',
    previewDots: ['#1E66F5', '#40A02B', '#D20F39']
  },
  {
    id: 'solarized-light',
    name: 'Solarized Light',
    category: 'light',
    bgPage: '#EEE8D5',
    bgCard: '#FDF6E3',
    bgSubtle: '#F5EEDB',
    bgHeader: '#FDF6E3',
    textPrimary: '#073642',
    textRegular: '#586E75',
    textSecondary: '#657B83',
    borderColor: '#DDD4BC',
    borderLighter: '#EAE2CC',
    sidebarBg: '#EEE8D5',
    sidebarBorder: '#DDD4BC',
    sidebarText: '#586E75',
    sidebarHoverBg: '#E5DEC9',
    sidebarLogoText: '#073642',
    defaultPrimary: '#268BD2',
    previewAccent2: '#859900',
    previewDots: ['#268BD2', '#859900', '#DC322F']
  },
  {
    id: 'silver',
    name: 'Silver',
    category: 'light',
    bgPage: '#ECEEEF',
    bgCard: '#F9FAFB',
    bgSubtle: '#F1F3F5',
    bgHeader: '#F9FAFB',
    textPrimary: '#1F2937',
    textRegular: '#4B5563',
    textSecondary: '#6B7280',
    borderColor: '#D5D9DF',
    borderLighter: '#E5E7EB',
    sidebarBg: '#E7EAED',
    sidebarBorder: '#D5D9DF',
    sidebarText: '#374151',
    sidebarHoverBg: '#DDE1E6',
    sidebarLogoText: '#111827',
    defaultPrimary: '#4B5563',
    previewAccent2: '#15803D',
    previewDots: ['#4B5563', '#15803D', '#B91C1C']
  },
  {
    id: 'porcelain',
    name: 'Porcelain',
    category: 'light',
    bgPage: '#EDF2F7',
    bgCard: '#F8FBFF',
    bgSubtle: '#F0F6FC',
    bgHeader: '#F8FBFF',
    textPrimary: '#1A365D',
    textRegular: '#334E68',
    textSecondary: '#627D98',
    borderColor: '#D0DFEE',
    borderLighter: '#E2ECF6',
    sidebarBg: '#E6EFF8',
    sidebarBorder: '#D0DFEE',
    sidebarText: '#2D4059',
    sidebarHoverBg: '#DCE8F5',
    sidebarLogoText: '#1A365D',
    defaultPrimary: '#1D6FD8',
    previewAccent2: '#0F9D58',
    previewDots: ['#1D6FD8', '#0F9D58', '#D93025']
  },
  {
    id: 'lavender',
    name: 'Lavender',
    category: 'light',
    bgPage: '#F3EFFA',
    bgCard: '#FBF9FF',
    bgSubtle: '#F4EFFC',
    bgHeader: '#FBF9FF',
    textPrimary: '#2E1F4D',
    textRegular: '#4E3D6E',
    textSecondary: '#766596',
    borderColor: '#DDD2F2',
    borderLighter: '#EBE3F9',
    sidebarBg: '#EDE6F9',
    sidebarBorder: '#DDD2F2',
    sidebarText: '#4A3B69',
    sidebarHoverBg: '#E4D9F7',
    sidebarLogoText: '#2E1F4D',
    defaultPrimary: '#7C3AED',
    previewAccent2: '#059669',
    previewDots: ['#7C3AED', '#059669', '#E11D48']
  },
  {
    id: 'mint',
    name: 'Mint',
    category: 'light',
    bgPage: '#EBF6F1',
    bgCard: '#F7FCF9',
    bgSubtle: '#EEF9F4',
    bgHeader: '#F7FCF9',
    textPrimary: '#11382B',
    textRegular: '#2B5A49',
    textSecondary: '#557E6E',
    borderColor: '#C9E5D8',
    borderLighter: '#DCEEE6',
    sidebarBg: '#E3F3EC',
    sidebarBorder: '#C9E5D8',
    sidebarText: '#245242',
    sidebarHoverBg: '#D7EDE3',
    sidebarLogoText: '#11382B',
    defaultPrimary: '#047857',
    previewAccent2: '#0D9488',
    previewDots: ['#047857', '#0D9488', '#DC2626']
  },
  {
    id: 'paper',
    name: 'Paper',
    category: 'light',
    bgPage: '#F3ECE1',
    bgCard: '#FCF9F2',
    bgSubtle: '#F6F0E6',
    bgHeader: '#FCF9F2',
    textPrimary: '#2D2218',
    textRegular: '#524234',
    textSecondary: '#7D6A58',
    borderColor: '#DFD2BE',
    borderLighter: '#EDE3D3',
    sidebarBg: '#EFE6D8',
    sidebarBorder: '#DFD2BE',
    sidebarText: '#4A3B2C',
    sidebarHoverBg: '#E6DAC7',
    sidebarLogoText: '#2D2218',
    defaultPrimary: '#B45309',
    previewAccent2: '#15803D',
    previewDots: ['#B45309', '#15803D', '#B91C1C']
  }
]

/** 8 套深色主题 */
export const DARK_THEMES: readonly ThemePalette[] = [
  {
    id: 'catppuccin-mocha',
    name: 'Catppuccin Mocha',
    category: 'dark',
    bgPage: '#11111B',
    bgCard: '#1E1E2E',
    bgSubtle: '#181825',
    bgHeader: '#1E1E2E',
    textPrimary: '#CDD6F4',
    textRegular: '#BAC2DE',
    textSecondary: '#9399B2',
    borderColor: '#313244',
    borderLighter: '#262738',
    sidebarBg: '#181825',
    sidebarBorder: '#313244',
    sidebarText: '#BAC2DE',
    sidebarHoverBg: 'rgba(205, 214, 244, 0.08)',
    sidebarLogoText: '#CDD6F4',
    defaultPrimary: '#5B8DEF',
    previewAccent2: '#A6E3A1',
    previewDots: ['#89B4FA', '#A6E3A1', '#F38BA8']
  },
  {
    id: 'obsidian',
    name: 'Obsidian',
    category: 'dark',
    bgPage: '#0D0F12',
    bgCard: '#16191F',
    bgSubtle: '#1D2129',
    bgHeader: '#16191F',
    textPrimary: '#ECEFF4',
    textRegular: '#CBD2DC',
    textSecondary: '#8B95A5',
    borderColor: '#262B36',
    borderLighter: '#1E222B',
    sidebarBg: '#111419',
    sidebarBorder: '#262B36',
    sidebarText: '#B0B7C3',
    sidebarHoverBg: 'rgba(255, 255, 255, 0.06)',
    sidebarLogoText: '#F1F5F9',
    defaultPrimary: '#3B82F6',
    previewAccent2: '#22C55E',
    previewDots: ['#4F8CFF', '#22C55E', '#F87171']
  },
  {
    id: 'solarized-dark',
    name: 'Solarized Dark',
    category: 'dark',
    bgPage: '#002B36',
    bgCard: '#073642',
    bgSubtle: '#0A3F4D',
    bgHeader: '#073642',
    textPrimary: '#EEE8D5',
    textRegular: '#B7C3C2',
    textSecondary: '#839496',
    borderColor: '#134B59',
    borderLighter: '#0B3F4C',
    sidebarBg: '#00212B',
    sidebarBorder: '#134B59',
    sidebarText: '#93A1A1',
    sidebarHoverBg: 'rgba(147, 161, 161, 0.12)',
    sidebarLogoText: '#EEE8D5',
    defaultPrimary: '#218A82',
    previewAccent2: '#B58900',
    previewDots: ['#2AA198', '#859900', '#CB4B16']
  },
  {
    id: 'noir',
    name: 'Noir',
    category: 'dark',
    bgPage: '#050506',
    bgCard: '#111113',
    bgSubtle: '#18181B',
    bgHeader: '#0E0E10',
    textPrimary: '#F4F4F5',
    textRegular: '#D4D4D8',
    textSecondary: '#8E8E98',
    borderColor: '#27272A',
    borderLighter: '#1D1D20',
    sidebarBg: '#0A0A0C',
    sidebarBorder: '#222226',
    sidebarText: '#A1A1AA',
    sidebarHoverBg: 'rgba(255, 255, 255, 0.07)',
    sidebarLogoText: '#FAFAFA',
    defaultPrimary: '#DC2626',
    previewAccent2: '#10B981',
    previewDots: ['#EF4444', '#10B981', '#F59E0B']
  },
  {
    id: 'tokyo-night',
    name: 'Tokyo Night',
    category: 'dark',
    bgPage: '#1A1B26',
    bgCard: '#24283B',
    bgSubtle: '#1F2335',
    bgHeader: '#24283B',
    textPrimary: '#C0CAF5',
    textRegular: '#A9B1D6',
    textSecondary: '#787C99',
    borderColor: '#333A52',
    borderLighter: '#292E42',
    sidebarBg: '#16161E',
    sidebarBorder: '#2F3549',
    sidebarText: '#A9B1D6',
    sidebarHoverBg: 'rgba(122, 162, 247, 0.12)',
    sidebarLogoText: '#C0CAF5',
    defaultPrimary: '#5A82E6',
    previewAccent2: '#9ECE6A',
    previewDots: ['#7AA2F7', '#9ECE6A', '#F7768E']
  },
  {
    id: 'rose-pine',
    name: 'Rosé Pine',
    category: 'dark',
    bgPage: '#191724',
    bgCard: '#26233A',
    bgSubtle: '#1F1D2E',
    bgHeader: '#26233A',
    textPrimary: '#E0DEF4',
    textRegular: '#C4BFDB',
    textSecondary: '#908CAA',
    borderColor: '#393552',
    borderLighter: '#2D2A42',
    sidebarBg: '#1F1D2E',
    sidebarBorder: '#393552',
    sidebarText: '#C4BFDB',
    sidebarHoverBg: 'rgba(235, 188, 186, 0.1)',
    sidebarLogoText: '#E0DEF4',
    defaultPrimary: '#C46D7A',
    previewAccent2: '#9CCFD8',
    previewDots: ['#EA9A97', '#9CCFD8', '#F6C177']
  },
  {
    id: 'forest',
    name: 'Forest',
    category: 'dark',
    bgPage: '#0F1A14',
    bgCard: '#17251D',
    bgSubtle: '#1C2E24',
    bgHeader: '#17251D',
    textPrimary: '#E6F4EC',
    textRegular: '#BBD5C6',
    textSecondary: '#84A593',
    borderColor: '#263D30',
    borderLighter: '#1E3127',
    sidebarBg: '#111E17',
    sidebarBorder: '#263D30',
    sidebarText: '#A7C4B5',
    sidebarHoverBg: 'rgba(52, 211, 153, 0.1)',
    sidebarLogoText: '#E6F4EC',
    defaultPrimary: '#10B981',
    previewAccent2: '#6EE7B7',
    previewDots: ['#10B981', '#34D399', '#F59E0B']
  },
  {
    id: 'espresso',
    name: 'Espresso',
    category: 'dark',
    bgPage: '#18120E',
    bgCard: '#241C16',
    bgSubtle: '#2C221B',
    bgHeader: '#241C16',
    textPrimary: '#F5ECE4',
    textRegular: '#D6C5B8',
    textSecondary: '#9C8A7C',
    borderColor: '#3A2D24',
    borderLighter: '#2E241D',
    sidebarBg: '#1C1511',
    sidebarBorder: '#3A2D24',
    sidebarText: '#C9B8AA',
    sidebarHoverBg: 'rgba(245, 158, 11, 0.1)',
    sidebarLogoText: '#F5ECE4',
    defaultPrimary: '#D97706',
    previewAccent2: '#84CC16',
    previewDots: ['#F59E0B', '#84CC16', '#EF4444']
  }
]

export const ALL_THEMES: readonly ThemePalette[] = [...LIGHT_THEMES, ...DARK_THEMES]

const THEME_MAP = new Map<ThemeId, ThemePalette>(ALL_THEMES.map((t) => [t.id, t]))

export const DEFAULT_LIGHT_THEME_ID: LightThemeId = 'pure'
export const DEFAULT_DARK_THEME_ID: DarkThemeId = 'catppuccin-mocha'

export function isLightThemeId(val: unknown): val is LightThemeId {
  return typeof val === 'string' && LIGHT_THEMES.some((t) => t.id === val)
}

export function isDarkThemeId(val: unknown): val is DarkThemeId {
  return typeof val === 'string' && DARK_THEMES.some((t) => t.id === val)
}

export function getThemePalette(id: ThemeId): ThemePalette {
  return THEME_MAP.get(id) || LIGHT_THEMES[0]
}
