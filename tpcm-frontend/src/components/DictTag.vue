<script setup lang="ts">
import { computed } from 'vue'
import { useDict } from '@/composables/useDict'
import type { DictTagStyle } from '@/types/system'

/**
 * 全站统一数据字典标签渲染组件（复用 useDict 本地缓存，消除页面内硬编码三元判断）
 */
const props = withDefaults(
  defineProps<{
    /** 字典类型编码，例如 'sys_common_status'、'sys_exec_result'、'sys_audit_action' */
    code: string
    /** 当前记录字段值 */
    value: string | number | null | undefined
    size?: 'large' | 'default' | 'small'
    effect?: 'dark' | 'light' | 'plain'
    /** 字典未命中或空值时的兜底展示文案 */
    fallbackLabel?: string
    /** 字典未命中时的兜底标签样式 */
    fallbackType?: DictTagStyle
  }>(),
  {
    size: 'small',
    effect: 'light',
    fallbackLabel: '-',
    fallbackType: 'info'
  }
)

const { allItems, getLabel, getTagType } = useDict(() => props.code)

const matchedItem = computed(() => {
  if (props.value === undefined || props.value === null || props.value === '') {
    return undefined
  }
  const strVal = String(props.value)
  return allItems.value.find((item) => item.itemValue === strVal)
})

const displayLabel = computed(() => {
  if (props.value === undefined || props.value === null || props.value === '') {
    return props.fallbackLabel
  }
  return matchedItem.value ? getLabel(props.value) : props.fallbackLabel !== '-' ? props.fallbackLabel : String(props.value)
})

const displayType = computed<DictTagStyle>(() => {
  if (matchedItem.value) {
    return getTagType(props.value)
  }
  return props.fallbackType
})
</script>

<template>
  <el-tag :type="displayType" :size="size" :effect="effect">
    {{ displayLabel }}
  </el-tag>
</template>
