<script setup lang="ts">
import { onBeforeUnmount, watch } from 'vue'
import { useRouter } from 'vue-router'
import { storeToRefs } from 'pinia'
import {
  CircleCloseFilled,
  Close,
  InfoFilled,
  SuccessFilled,
  WarningFilled
} from '@element-plus/icons-vue'
import { useNotifyStore } from '@/stores/notify'
import type { CornerNotifyItem, CornerNotifyLevel } from '@/types/api'

/**
 * 屏幕右下角实时消息通知卡片栈 + 顶部历史通知抽屉组件
 * 交互设计：
 * 1. 右下角最多同时堆叠 4 张卡片（z-index: 3000），超出项在 FIFO 队列等待补位；
 * 2. 非 sticky 卡片默认 5 秒自动关闭，鼠标悬停在卡片上时暂停倒计时，移出后恢复；
 * 3. sticky: true 的重要安全提醒（如口令临期预警）常驻显示，直至用户手动关闭或点击操作按钮跳转；
 * 4. 内置“消息通知历史”抽屉，供顶部铃铛图标点击查阅最近 50 条记录。
 */

const AUTO_CLOSE_MS = 5000

const router = useRouter()
const notifyStore = useNotifyStore()
const { visibleList, waitingQueue, historyList, historyDrawerVisible } = storeToRefs(notifyStore)

/** 记录每张非固定卡片的自动关闭定时器与鼠标悬停暂停集合 */
const timerMap = new Map<string, number>()
const pausedIds = new Set<string>()

function startAutoCloseTimer(item: CornerNotifyItem): void {
  if (item.sticky || timerMap.has(item.id) || pausedIds.has(item.id)) {
    return
  }
  const timerId = window.setTimeout(() => {
    timerMap.delete(item.id)
    pausedIds.delete(item.id)
    notifyStore.closeCard(item.id)
  }, AUTO_CLOSE_MS)
  timerMap.set(item.id, timerId)
}

function pauseTimer(id: string): void {
  pausedIds.add(id)
  const timerId = timerMap.get(id)
  if (timerId !== undefined) {
    window.clearTimeout(timerId)
    timerMap.delete(id)
  }
}

function resumeTimer(item: CornerNotifyItem): void {
  pausedIds.delete(item.id)
  if (!item.sticky) {
    startAutoCloseTimer(item)
  }
}

function handleClose(id: string): void {
  pauseTimer(id)
  pausedIds.delete(id)
  notifyStore.closeCard(id)
}

function handleActionClick(item: CornerNotifyItem): void {
  const targetRoute = item.actionRoute
  handleClose(item.id)
  historyDrawerVisible.value = false
  if (targetRoute) {
    void router.push(targetRoute)
  }
}

// 监听可见列表变化，为新进入屏幕的非 sticky 卡片启动 5 秒自动关闭计时
watch(
  () => visibleList.value.map((i) => i.id),
  (currentIds) => {
    const idSet = new Set(currentIds)
    // 清理已移除卡片的残留定时器与悬停状态
    for (const [id, timerId] of timerMap.entries()) {
      if (!idSet.has(id)) {
        window.clearTimeout(timerId)
        timerMap.delete(id)
      }
    }
    for (const id of Array.from(pausedIds)) {
      if (!idSet.has(id)) {
        pausedIds.delete(id)
      }
    }
    // 为新增卡片挂载定时器
    for (const item of visibleList.value) {
      startAutoCloseTimer(item)
    }
  },
  { immediate: true }
)

onBeforeUnmount(() => {
  for (const timerId of timerMap.values()) {
    window.clearTimeout(timerId)
  }
  timerMap.clear()
})

function levelLabel(level: CornerNotifyLevel): string {
  const map: Record<CornerNotifyLevel, string> = {
    info: '消息提示',
    success: '执行成功',
    warning: '安全预警',
    danger: '紧急告警'
  }
  return map[level] || '消息提示'
}

function levelTagType(level: CornerNotifyLevel): 'primary' | 'success' | 'warning' | 'danger' {
  if (level === 'info') return 'primary'
  return level
}
</script>

<template>
  <!-- 1. 屏幕右下角堆叠通知浮层（最多展示 4 张） -->
  <div class="tpcm-corner-stack" aria-live="polite">
    <div v-if="waitingQueue.length > 0" class="tpcm-queue-badge">
      还有 {{ waitingQueue.length }} 条新通知排队等待展示...
    </div>

    <TransitionGroup name="tpcm-notify-slide">
      <div
        v-for="item in visibleList"
        :key="item.id"
        class="tpcm-notify-card"
        :class="`is-${item.level}`"
        @mouseenter="pauseTimer(item.id)"
        @mouseleave="resumeTimer(item)"
      >
        <div class="tpcm-notify-icon">
          <el-icon v-if="item.level === 'success'" :size="20"><SuccessFilled /></el-icon>
          <el-icon v-else-if="item.level === 'warning'" :size="20"><WarningFilled /></el-icon>
          <el-icon v-else-if="item.level === 'danger'" :size="20"><CircleCloseFilled /></el-icon>
          <el-icon v-else :size="20"><InfoFilled /></el-icon>
        </div>

        <div class="tpcm-notify-body">
          <div class="tpcm-notify-header">
            <span class="tpcm-notify-title">{{ item.title }}</span>
            <el-tag v-if="item.sticky" size="small" type="warning" effect="plain">常驻</el-tag>
          </div>
          <div class="tpcm-notify-content">{{ item.content }}</div>
          <div class="tpcm-notify-footer">
            <span class="tpcm-notify-time">{{ item.createdAt }}</span>
            <el-button
              v-if="item.actionText && item.actionRoute"
              type="primary"
              link
              size="small"
              @click="handleActionClick(item)"
            >
              {{ item.actionText }} &rarr;
            </el-button>
          </div>
        </div>

        <button class="tpcm-notify-close" title="关闭通知" @click="handleClose(item.id)">
          <el-icon :size="15"><Close /></el-icon>
        </button>
      </div>
    </TransitionGroup>
  </div>

  <!-- 2. 顶部铃铛打开的历史消息抽屉 -->
  <el-drawer
    v-model="historyDrawerVisible"
    title="系统消息与预警记录"
    size="390px"
    append-to-body
  >
    <div class="tpcm-history-actions">
      <span class="tpcm-section-desc">共保留最近 {{ historyList.length }} 条消息记录</span>
      <div>
        <el-button link type="primary" :disabled="!historyList.length" @click="notifyStore.markAllAsRead">
          全部已读
        </el-button>
        <el-button link type="danger" :disabled="!historyList.length" @click="notifyStore.clearHistory">
          清空记录
        </el-button>
      </div>
    </div>

    <el-empty v-if="historyList.length === 0" description="暂无系统通知记录" />

    <div v-else class="tpcm-history-list">
      <div
        v-for="item in historyList"
        :key="item.id"
        class="tpcm-history-item"
        :class="{ 'is-unread': !item.read }"
        @click="notifyStore.markAsRead(item.id)"
      >
        <div class="tpcm-history-top">
          <div class="tpcm-history-title-wrap">
            <span v-if="!item.read" class="tpcm-unread-dot" />
            <el-tag size="small" :type="levelTagType(item.level)" effect="light">
              {{ levelLabel(item.level) }}
            </el-tag>
            <span class="tpcm-history-title">{{ item.title }}</span>
          </div>
          <span class="tpcm-notify-time">{{ item.createdAt }}</span>
        </div>
        <div class="tpcm-history-content">{{ item.content }}</div>
        <div v-if="item.actionText && item.actionRoute" class="tpcm-history-btn">
          <el-button type="primary" link size="small" @click.stop="handleActionClick(item)">
            {{ item.actionText }} &rarr;
          </el-button>
        </div>
      </div>
    </div>
  </el-drawer>
</template>

<style scoped>
.tpcm-corner-stack {
  position: fixed;
  right: 20px;
  bottom: 20px;
  z-index: 3000;
  width: 356px;
  max-width: calc(100vw - 32px);
  display: flex;
  flex-direction: column;
  gap: 10px;
  pointer-events: none;
}

.tpcm-queue-badge {
  pointer-events: auto;
  align-self: flex-end;
  background: var(--tpcm-bg-card);
  color: var(--tpcm-text-secondary);
  border: 1px solid var(--tpcm-border-color);
  border-radius: 999px;
  padding: 4px 12px;
  font-size: 12px;
  box-shadow: var(--tpcm-shadow-card);
}

.tpcm-notify-card {
  pointer-events: auto;
  display: flex;
  align-items: flex-start;
  gap: 10px;
  padding: 13px 14px;
  background: var(--tpcm-bg-card);
  border: 1px solid var(--tpcm-border-color);
  border-left-width: 4px;
  border-radius: var(--tpcm-radius);
  box-shadow: var(--tpcm-shadow-float);
  transition: all 0.25s ease;
}

.tpcm-notify-card.is-info {
  border-left-color: var(--tpcm-info);
}
.tpcm-notify-card.is-info .tpcm-notify-icon {
  color: var(--tpcm-info);
}

.tpcm-notify-card.is-success {
  border-left-color: var(--tpcm-success);
}
.tpcm-notify-card.is-success .tpcm-notify-icon {
  color: var(--tpcm-success);
}

.tpcm-notify-card.is-warning {
  border-left-color: var(--tpcm-warning);
}
.tpcm-notify-card.is-warning .tpcm-notify-icon {
  color: var(--tpcm-warning);
}

.tpcm-notify-card.is-danger {
  border-left-color: var(--tpcm-danger);
}
.tpcm-notify-card.is-danger .tpcm-notify-icon {
  color: var(--tpcm-danger);
}

.tpcm-notify-icon {
  margin-top: 1px;
  flex-shrink: 0;
}

.tpcm-notify-body {
  flex: 1;
  min-width: 0;
}

.tpcm-notify-header {
  display: flex;
  align-items: center;
  gap: 6px;
  margin-bottom: 4px;
}

.tpcm-notify-title {
  font-size: 14px;
  font-weight: 600;
  color: var(--tpcm-text-primary);
  line-height: 1.35;
}

.tpcm-notify-content {
  font-size: 13px;
  color: var(--tpcm-text-regular);
  line-height: 1.5;
  word-break: break-word;
}

.tpcm-notify-footer {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-top: 8px;
}

.tpcm-notify-time {
  font-size: 12px;
  color: var(--tpcm-text-secondary);
}

.tpcm-notify-close {
  border: none;
  background: transparent;
  color: var(--tpcm-text-secondary);
  cursor: pointer;
  padding: 2px;
  line-height: 1;
  border-radius: 4px;
}

.tpcm-notify-close:hover {
  color: var(--tpcm-text-primary);
  background: var(--tpcm-bg-subtle);
}

/* 进出场过渡动画 */
.tpcm-notify-slide-enter-from,
.tpcm-notify-slide-leave-to {
  opacity: 0;
  transform: translateX(30px);
}
.tpcm-notify-slide-move {
  transition: transform 0.25s ease;
}

/* 历史消息抽屉列表样式 */
.tpcm-history-actions {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding-bottom: 12px;
  margin-bottom: 12px;
  border-bottom: 1px solid var(--tpcm-border-color);
}

.tpcm-history-list {
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.tpcm-history-item {
  padding: 12px;
  border: 1px solid var(--tpcm-border-color);
  border-radius: var(--tpcm-radius);
  background: var(--tpcm-bg-subtle);
  cursor: pointer;
}

.tpcm-history-item.is-unread {
  background: var(--tpcm-bg-card);
  border-color: var(--tpcm-primary);
}

.tpcm-history-top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  margin-bottom: 6px;
}

.tpcm-history-title-wrap {
  display: flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
}

.tpcm-unread-dot {
  width: 7px;
  height: 7px;
  border-radius: 50%;
  background: var(--tpcm-danger);
  flex-shrink: 0;
}

.tpcm-history-title {
  font-weight: 600;
  font-size: 13.5px;
  color: var(--tpcm-text-primary);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.tpcm-history-content {
  font-size: 13px;
  color: var(--tpcm-text-regular);
  line-height: 1.5;
}

.tpcm-history-btn {
  margin-top: 6px;
  text-align: right;
}
</style>
