import { storeToRefs } from 'pinia'
import { useThemeStore } from '@/stores/theme'

/**
 * 主题定制组合式函数（Composable）
 * 封装对 useThemeStore 的响应式读取与操作，供顶栏换肤按钮及 ThemeDrawer 调用。
 */
export function useTheme() {
  const themeStore = useThemeStore()
  const {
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
    drawerVisible
  } = storeToRefs(themeStore)

  function openThemeDrawer(): void {
    drawerVisible.value = true
  }

  function closeThemeDrawer(): void {
    themeStore.cancelPreview()
    drawerVisible.value = false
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
    lightThemes: themeStore.lightThemes,
    darkThemes: themeStore.darkThemes,
    presets: themeStore.presets,
    openThemeDrawer,
    closeThemeDrawer,
    setAppearanceMode: themeStore.setAppearanceMode,
    selectTheme: themeStore.selectTheme,
    previewTheme: themeStore.previewTheme,
    cancelPreview: themeStore.cancelPreview,
    setLightDarkSidebar: themeStore.setLightDarkSidebar,
    setPrimaryColor: themeStore.setPrimaryColor,
    resetPrimaryColor: themeStore.resetPrimaryColor,
    setSkinMode: themeStore.setSkinMode,
    setBorderRadius: themeStore.setBorderRadius,
    toggleSidebar: themeStore.toggleSidebar,
    resetDefaultTheme: themeStore.resetDefaultTheme
  }
}
