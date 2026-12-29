<script setup lang="ts">
import { computed } from 'vue'
import { useDict } from '@/composables/useDict'

/**
 * 全站统一数据字典下拉选择组件（自动对接 useDict 缓存，支持 string / number 双向绑定）
 */
const props = withDefaults(
  defineProps<{
    modelValue: string | number | undefined | null
    /** 字典类型编码，例如 'sys_common_status' */
    code: string
    /** 绑定值类型：默认 'string'，数字状态字段（如 statusFlag）传 'number' */
    valueType?: 'string' | 'number'
    placeholder?: string
    clearable?: boolean
    disabled?: boolean
  }>(),
  {
    valueType: 'string',
    placeholder: '请选择',
    clearable: true,
    disabled: false
  }
)

const emit = defineEmits<{
  (e: 'update:modelValue', val: string | number | undefined): void
  (e: 'change', val: string | number | undefined): void
}>()

const { items, allItems, loading } = useDict(() => props.code)

const normalizedOptions = computed(() => {
  const options: Array<{ label: string; value: string | number; disabled: boolean }> =
    items.value.map((item) => ({
      label: item.itemLabel,
      value: props.valueType === 'number' ? Number(item.itemValue) : item.itemValue,
      disabled: false
    }))

  const hasModelValue =
    props.modelValue !== undefined && props.modelValue !== null && props.modelValue !== ''
  if (hasModelValue) {
    const modelStr = String(props.modelValue)
    const existsInEnabled = items.value.some((item) => item.itemValue === modelStr)
    if (!existsInEnabled) {
      const legacy = allItems.value.find((item) => item.itemValue === modelStr)
      if (legacy) {
        options.push({
          label: `${legacy.itemLabel}（已停用）`,
          value: props.valueType === 'number' ? Number(legacy.itemValue) : legacy.itemValue,
          disabled: true
        })
      }
    }
  }
  return options
})

function handleChange(val: string | number | undefined): void {
  const normalized = val === '' || val === null ? undefined : val
  emit('update:modelValue', normalized)
  emit('change', normalized)
}
</script>

<template>
  <el-select
    :model-value="modelValue ?? undefined"
    :placeholder="placeholder"
    :clearable="clearable"
    :disabled="disabled"
    :loading="loading"
    @update:model-value="handleChange"
  >
    <el-option
      v-for="opt in normalizedOptions"
      :key="String(opt.value)"
      :label="opt.label"
      :value="opt.value"
      :disabled="opt.disabled"
    />
  </el-select>
</template>
