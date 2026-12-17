<script setup lang="ts">
import zhCn from 'element-plus/es/locale/lang/zh-cn'
import CornerNotify from '@/components/CornerNotify.vue'
import ThemeDrawer from '@/components/ThemeDrawer.vue'

/**
 * 应用根组件
 * 1. 全局注入 Element Plus 简体中文语言包（分页、日期选择器、确认框全部原生中文）；
 * 2. 全局挂载右下角消息通知卡片栈（CornerNotify）与主题定制抽屉（ThemeDrawer），登录页与内页均可使用。
 */
</script>

<template>
  <el-config-provider :locale="zhCn">
    <router-view />
    <CornerNotify />
    <ThemeDrawer />
  </el-config-provider>
</template>
