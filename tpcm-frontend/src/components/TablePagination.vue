<script setup lang="ts">
/**
 * 全站统一表格分页组件（基于原生 Element Plus <el-pagination> 薄封装）
 */
withDefaults(
  defineProps<{
    total: number
    pageNum?: number
    pageSize?: number
    pageSizes?: number[]
    layout?: string
  }>(),
  {
    pageNum: 1,
    pageSize: 10,
    pageSizes: () => [10, 20, 50, 100],
    layout: 'total, sizes, prev, pager, next, jumper'
  }
)

const emit = defineEmits<{
  (e: 'update:pageNum', val: number): void
  (e: 'update:pageSize', val: number): void
  (e: 'change'): void
}>()

function onCurrentChange(val: number): void {
  emit('update:pageNum', val)
  emit('change')
}

function onSizeChange(val: number): void {
  emit('update:pageSize', val)
  emit('update:pageNum', 1)
  emit('change')
}
</script>

<template>
  <div class="tpcm-table-pagination">
    <el-pagination
      background
      :current-page="pageNum"
      :page-size="pageSize"
      :page-sizes="pageSizes"
      :total="total"
      :layout="layout"
      @current-change="onCurrentChange"
      @size-change="onSizeChange"
    />
  </div>
</template>

<style scoped>
.tpcm-table-pagination {
  margin-top: 16px;
  display: flex;
  justify-content: flex-end;
}
</style>
