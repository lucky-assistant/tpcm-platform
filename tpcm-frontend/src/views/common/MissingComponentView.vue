<script setup lang="ts">
import { useRoute, useRouter } from 'vue-router'

const route = useRoute()
const router = useRouter()
</script>

<template>
  <div class="tpcm-page">
    <div class="tpcm-card" style="padding: 48px 24px; text-align: center">
      <el-empty description="当前页面暂不可用">
        <p class="tpcm-section-desc" style="margin: 0 0 18px">
          请求路径：<span class="tpcm-mono">{{ route.path }}</span>
        </p>
        <el-button type="primary" @click="router.push('/dashboard')">返回工作台</el-button>
      </el-empty>
    </div>
  </div>
</template>
