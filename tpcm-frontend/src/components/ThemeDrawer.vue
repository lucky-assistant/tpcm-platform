<script setup lang="ts">
import { computed, watch } from 'vue'
import { Check, RefreshLeft } from '@element-plus/icons-vue'
import { useTheme } from '@/composables/useTheme'
import type { RadiusSize, ThemeAppearanceMode, ThemePalette } from '@/types/api'

/**
 * 界面主题与外观定制抽屉
 * 支持跟随系统 / 浅色（8 套）/ 深色（8 套）切换、悬停实时预览与点击锁定，
 * 并提供浅色深侧栏开关、可选品牌主色覆写与圆角尺寸设置。
 */

const {
  appearanceMode,
  effectiveCategory,
  activeThemeId,
  lightDarkSidebar,
  customPrimaryColor,
  primaryColor,
  borderRadius,
  drawerVisible,
  lightThemes,
  darkThemes,
  presets,
  setAppearanceMode,
  selectTheme,
  previewTheme,
  cancelPreview,
  setLightDarkSidebar,
  setPrimaryColor,
  resetPrimaryColor,
  setBorderRadius,
  resetDefaultTheme
} = useTheme()

const modeOptions: Array<{ value: ThemeAppearanceMode; label: string }> = [
  { value: 'system', label: '跟随系统' },
  { value: 'light', label: '浅色' },
  { value: 'dark', label: '深色' }
]

const radiusOptions: Array<{ value: RadiusSize; label: string }> = [
  { value: 4, label: '4px 紧凑方正' },
  { value: 8, label: '8px 标准商务' },
  { value: 12, label: '12px 柔和圆润' }
]

const displayedThemes = computed<readonly ThemePalette[]>(() =>
  effectiveCategory.value === 'dark' ? darkThemes : lightThemes
)

const sectionTitle = computed(() =>
  effectiveCategory.value === 'dark' ? '深色主题' : '浅色主题'
)

watch(drawerVisible, (visible) => {
  if (!visible) {
    cancelPreview()
  }
})

function handleColorPickerChange(val: string | null): void {
  if (val) {
    setPrimaryColor(val)
  }
}

function handleRadiusChange(val: unknown): void {
  if (val === 4 || val === 8 || val === 12) {
    setBorderRadius(val)
  }
}
</script>

<template>
  <el-drawer v-model="drawerVisible" title="界面外观与主题设置" size="440px" append-to-body>
    <div class="tpcm-theme-body">
      <!-- 1. 外观模式与 16 套调色盘网格 -->
      <section class="tpcm-theme-block">
        <div class="tpcm-theme-header">
          <div>
            <div class="tpcm-theme-heading">{{ sectionTitle }}</div>
            <div class="tpcm-theme-subtitle">悬停实时预览 · 点击锁定</div>
          </div>

          <div class="tpcm-mode-switch" role="tablist" aria-label="外观模式">
            <button
              v-for="opt in modeOptions"
              :key="opt.value"
              type="button"
              class="tpcm-mode-btn"
              :class="{ 'is-active': appearanceMode === opt.value }"
              @click="setAppearanceMode(opt.value)"
            >
              {{ opt.label }}
            </button>
          </div>
        </div>

        <div class="tpcm-palette-grid" @mouseleave="cancelPreview">
          <button
            v-for="item in displayedThemes"
            :key="item.id"
            type="button"
            class="tpcm-palette-card"
            :class="{ 'is-active': activeThemeId === item.id }"
            :style="{
              backgroundColor: item.bgPage,
              borderColor: activeThemeId === item.id ? item.defaultPrimary : item.borderColor
            }"
            @mouseenter="previewTheme(item.id)"
            @focus="previewTheme(item.id)"
            @click="selectTheme(item.id)"
          >
            <!-- 微缩界面示意图 -->
            <div
              class="tpcm-mini-window"
              :style="{
                backgroundColor: item.bgCard,
                borderColor: item.borderColor
              }"
            >
              <div
                class="tpcm-mini-aside"
                :style="{
                  backgroundColor: item.sidebarBg,
                  borderRightColor: item.borderColor
                }"
              >
                <span class="tpcm-mini-bar" :style="{ backgroundColor: item.defaultPrimary }" />
                <span class="tpcm-mini-bar is-muted" :style="{ backgroundColor: item.textSecondary }" />
                <span class="tpcm-mini-bar is-short" :style="{ backgroundColor: item.textSecondary }" />
              </div>

              <div class="tpcm-mini-main">
                <div class="tpcm-mini-lines">
                  <span class="tpcm-mini-pill" :style="{ backgroundColor: item.previewAccent2 }" />
                  <span class="tpcm-mini-pill is-wide" :style="{ backgroundColor: item.defaultPrimary }" />
                </div>
                <div class="tpcm-mini-footer">
                  <span
                    v-for="(dot, idx) in item.previewDots"
                    :key="idx"
                    class="tpcm-mini-dot"
                    :style="{ backgroundColor: dot }"
                  />
                  <span class="tpcm-mini-tail" :style="{ backgroundColor: item.textSecondary }" />
                </div>
              </div>
            </div>

            <div class="tpcm-palette-meta">
              <span class="tpcm-palette-name" :style="{ color: item.textPrimary }">
                {{ item.name }}
              </span>
              <el-icon
                v-if="activeThemeId === item.id"
                :size="14"
                :style="{ color: item.defaultPrimary }"
              >
                <Check />
              </el-icon>
            </div>
          </button>
        </div>
      </section>

      <!-- 2. 浅色模式侧边栏风格 -->
      <section v-if="effectiveCategory === 'light'" class="tpcm-theme-block">
        <div class="tpcm-switch-row">
          <div>
            <div class="tpcm-theme-label">深色商务侧边栏</div>
            <div class="tpcm-theme-desc">浅色主题下保持深藏青左侧导航栏</div>
          </div>
          <el-switch
            :model-value="lightDarkSidebar"
            @change="(v: string | number | boolean) => setLightDarkSidebar(Boolean(v))"
          />
        </div>
      </section>

      <!-- 3. 可选品牌主色覆写 -->
      <section class="tpcm-theme-block">
        <div class="tpcm-block-header">
          <div class="tpcm-theme-label">品牌主色调</div>
          <el-button
            v-if="customPrimaryColor"
            link
            type="primary"
            size="small"
            @click="resetPrimaryColor"
          >
            恢复主题推荐色
          </el-button>
        </div>

        <div class="tpcm-preset-grid">
          <button
            v-for="preset in presets"
            :key="preset.color"
            type="button"
            class="tpcm-preset-btn"
            :class="{ 'is-active': primaryColor.toUpperCase() === preset.color.toUpperCase() }"
            @click="setPrimaryColor(preset.color)"
          >
            <span class="tpcm-color-dot" :style="{ backgroundColor: preset.color }">
              <el-icon
                v-if="primaryColor.toUpperCase() === preset.color.toUpperCase()"
                :size="12"
              >
                <Check />
              </el-icon>
            </span>
            <span class="tpcm-preset-name">{{ preset.name }}</span>
          </button>
        </div>

        <div class="tpcm-custom-color">
          <span>自定义主色（{{ primaryColor }}）</span>
          <el-color-picker :model-value="primaryColor" @change="handleColorPickerChange" />
        </div>
      </section>

      <!-- 4. 卡片与控件圆角 -->
      <section class="tpcm-theme-block">
        <div class="tpcm-theme-label">组件圆角弧度</div>
        <el-radio-group
          :model-value="borderRadius"
          class="tpcm-radius-group"
          @change="handleRadiusChange"
        >
          <el-radio-button v-for="opt in radiusOptions" :key="opt.value" :value="opt.value">
            {{ opt.label }}
          </el-radio-button>
        </el-radio-group>
      </section>

      <el-button class="tpcm-reset-btn" :icon="RefreshLeft" @click="resetDefaultTheme">
        恢复默认外观
      </el-button>
    </div>
  </el-drawer>
</template>

<style scoped>
.tpcm-theme-body {
  display: flex;
  flex-direction: column;
  gap: 20px;
}

.tpcm-theme-block {
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.tpcm-theme-header {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 10px;
}

.tpcm-theme-heading {
  font-size: 15px;
  font-weight: 700;
  color: var(--tpcm-text-primary);
}

.tpcm-theme-subtitle {
  margin-top: 2px;
  font-size: 12px;
  color: var(--tpcm-text-secondary);
}

.tpcm-mode-switch {
  display: inline-flex;
  padding: 2px;
  border-radius: 8px;
  background: var(--tpcm-bg-subtle);
  border: 1px solid var(--tpcm-border-color);
  flex-shrink: 0;
}

.tpcm-mode-btn {
  border: none;
  background: transparent;
  color: var(--tpcm-text-regular);
  font-size: 12px;
  padding: 5px 10px;
  border-radius: 6px;
  cursor: pointer;
  transition: background-color 0.18s, color 0.18s;
}

.tpcm-mode-btn.is-active {
  background: var(--tpcm-bg-card);
  color: var(--tpcm-text-primary);
  font-weight: 600;
  box-shadow: 0 1px 2px rgba(0, 0, 0, 0.08);
}

.tpcm-palette-grid {
  display: grid;
  grid-template-columns: repeat(2, 1fr);
  gap: 10px;
}

.tpcm-palette-card {
  display: flex;
  flex-direction: column;
  gap: 8px;
  padding: 9px;
  border: 1.5px solid transparent;
  border-radius: 10px;
  cursor: pointer;
  text-align: left;
  transition: transform 0.16s ease, box-shadow 0.16s ease, border-color 0.16s ease;
}

.tpcm-palette-card:hover {
  transform: translateY(-1px);
  box-shadow: 0 4px 12px rgba(0, 0, 0, 0.12);
}

.tpcm-palette-card.is-active {
  box-shadow: 0 0 0 1px currentColor;
}

.tpcm-mini-window {
  display: flex;
  height: 46px;
  border-radius: 6px;
  border: 1px solid transparent;
  overflow: hidden;
}

.tpcm-mini-aside {
  width: 28px;
  padding: 7px 5px;
  border-right: 1px solid transparent;
  display: flex;
  flex-direction: column;
  gap: 4px;
  flex-shrink: 0;
}

.tpcm-mini-bar {
  display: block;
  height: 3px;
  border-radius: 2px;
  width: 100%;
}

.tpcm-mini-bar.is-muted {
  opacity: 0.55;
  width: 78%;
}

.tpcm-mini-bar.is-short {
  opacity: 0.4;
  width: 60%;
}

.tpcm-mini-main {
  flex: 1;
  padding: 7px 8px;
  display: flex;
  flex-direction: column;
  justify-content: space-between;
}

.tpcm-mini-lines {
  display: flex;
  gap: 6px;
}

.tpcm-mini-pill {
  height: 3.5px;
  width: 24px;
  border-radius: 2px;
}

.tpcm-mini-pill.is-wide {
  width: 34px;
}

.tpcm-mini-footer {
  display: flex;
  align-items: center;
  gap: 4px;
}

.tpcm-mini-dot {
  width: 5px;
  height: 5px;
  border-radius: 50%;
}

.tpcm-mini-tail {
  height: 3px;
  width: 26px;
  border-radius: 2px;
  opacity: 0.55;
  margin-left: 2px;
}

.tpcm-palette-meta {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 0 2px;
}

.tpcm-palette-name {
  font-size: 12.5px;
  font-weight: 600;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.tpcm-switch-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 10px 12px;
  border: 1px solid var(--tpcm-border-color);
  border-radius: var(--tpcm-radius);
  background: var(--tpcm-bg-subtle);
}

.tpcm-block-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.tpcm-theme-label {
  font-size: 13.5px;
  font-weight: 600;
  color: var(--tpcm-text-primary);
}

.tpcm-theme-desc {
  font-size: 12px;
  color: var(--tpcm-text-secondary);
  margin-top: 2px;
}

.tpcm-preset-grid {
  display: grid;
  grid-template-columns: repeat(3, 1fr);
  gap: 8px;
}

.tpcm-preset-btn {
  display: flex;
  align-items: center;
  gap: 6px;
  padding: 7px 8px;
  border: 1px solid var(--tpcm-border-color);
  border-radius: var(--tpcm-radius);
  background: var(--tpcm-bg-card);
  color: var(--tpcm-text-primary);
  cursor: pointer;
  font-size: 12.5px;
}

.tpcm-preset-btn.is-active {
  border-color: var(--tpcm-primary);
  font-weight: 600;
}

.tpcm-color-dot {
  width: 18px;
  height: 18px;
  border-radius: 50%;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  color: #ffffff;
  flex-shrink: 0;
}

.tpcm-custom-color {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 8px 12px;
  border: 1px dashed var(--tpcm-border-color);
  border-radius: var(--tpcm-radius);
  font-size: 13px;
  color: var(--tpcm-text-regular);
}

.tpcm-radius-group {
  display: flex;
  width: 100%;
}

.tpcm-radius-group :deep(.el-radio-button) {
  flex: 1;
}

.tpcm-radius-group :deep(.el-radio-button__inner) {
  width: 100%;
  padding: 8px 4px;
  font-size: 12px;
}

.tpcm-reset-btn {
  width: 100%;
}
</style>
