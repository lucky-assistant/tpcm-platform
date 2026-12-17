import js from '@eslint/js'
import globals from 'globals'
import tseslint from 'typescript-eslint'
import pluginVue from 'eslint-plugin-vue'
import eslintConfigPrettier from 'eslint-config-prettier'

/**
 * 前端 ESLint 配置（Flat Config）
 * 定位：只开启防错级 recommended 规则 + Prettier 冲突关闭，不强加风格强迫症规则。
 */
export default [
  {
    ignores: ['dist/**', 'node_modules/**', 'coverage/**']
  },
  js.configs.recommended,
  ...tseslint.configs.recommended,
  ...pluginVue.configs['flat/essential'],
  {
    files: ['**/*.{ts,mts,tsx,vue}'],
    languageOptions: {
      globals: {
        ...globals.browser,
        ...globals.node
      },
      parserOptions: {
        parser: tseslint.parser,
        ecmaVersion: 'latest',
        sourceType: 'module'
      }
    },
    rules: {
      // 允许单字组件名（如页面视图或通用弹窗）
      'vue/multi-word-component-names': 'off',
      // 允许以 _ 开头的占位参数（如 Element Plus 校验器 _rule）
      '@typescript-eslint/no-unused-vars': [
        'warn',
        { argsIgnorePattern: '^_', varsIgnorePattern: '^_' }
      ],
      // 保留防错级提醒但不强行卡死少量灵活泛型
      '@typescript-eslint/no-explicit-any': 'off'
    }
  },
  eslintConfigPrettier
]
