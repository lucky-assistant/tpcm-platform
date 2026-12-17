import { computed, ref } from 'vue'
import { defineStore } from 'pinia'
import type { CornerNotifyItem, CornerNotifyLevel, CornerNotifyPayload } from '@/types/api'
import { formatTime } from '@/utils/format'

/**
 * 右下角消息通知中心与排队队列 Store
 * 设计规则：
 * 1. 屏幕右下角同一时刻最多堆叠展示 4 张通知卡片（MAX_VISIBLE = 4），避免遮挡过多业务画面；
 * 2. 超出 4 张的新消息自动进入 FIFO 等待队列（waitingQueue），当可见卡片关闭后平滑补位弹出；
 * 3. 同时保留最近 50 条历史消息，可通过顶部导航栏铃铛按钮随时回看。
 */

const MAX_VISIBLE_CARDS = 4
const MAX_HISTORY_SIZE = 50

let notifySeq = 1

function formatNowTime(): string {
  return formatTime(new Date())
}

function normalizeLevel(level?: string): CornerNotifyLevel {
  if (level === 'success' || level === 'warning' || level === 'danger' || level === 'info') {
    return level
  }
  return 'info'
}

export const useNotifyStore = defineStore('tpcm-notify', () => {
  /** 当前正在屏幕右下角展示的卡片列表（最多 4 条） */
  const visibleList = ref<CornerNotifyItem[]>([])

  /** 超出最大展示数时的先进先出等待队列 */
  const waitingQueue = ref<CornerNotifyItem[]>([])

  /** 历史通知记录列表（顶部铃铛抽屉展示） */
  const historyList = ref<CornerNotifyItem[]>([])

  /** 顶部历史通知抽屉开关状态 */
  const historyDrawerVisible = ref<boolean>(false)

  /** 未读通知数量 */
  const unreadCount = computed(() => historyList.value.filter((item) => !item.read).length)

  /**
   * 推送一条新的右下角通知卡片
   */
  function pushNotify(payload: CornerNotifyPayload): string {
    const id = `notify_${Date.now()}_${notifySeq++}`
    const item: CornerNotifyItem = {
      id,
      level: normalizeLevel(payload.level),
      title: payload.title || '系统通知',
      content: payload.content || '',
      sticky: Boolean(payload.sticky),
      actionRoute: payload.actionRoute,
      actionText: payload.actionText,
      createdAt: formatNowTime(),
      read: false
    }

    // 写入历史记录头部并限制最大保留条数
    historyList.value.unshift({ ...item })
    if (historyList.value.length > MAX_HISTORY_SIZE) {
      historyList.value.length = MAX_HISTORY_SIZE
    }

    // 若屏幕可见数未满 4 张则直接显示，否则排入等待队列
    if (visibleList.value.length < MAX_VISIBLE_CARDS) {
      visibleList.value.push(item)
    } else {
      waitingQueue.value.push(item)
    }

    return id
  }

  /**
   * 关闭某张右下角卡片，并自动从等待队列补位下一张
   */
  function closeCard(id: string): void {
    const idx = visibleList.value.findIndex((item) => item.id === id)
    if (idx !== -1) {
      visibleList.value.splice(idx, 1)
    }
    markAsRead(id)

    while (visibleList.value.length < MAX_VISIBLE_CARDS && waitingQueue.value.length > 0) {
      const next = waitingQueue.value.shift()
      if (next) {
        visibleList.value.push(next)
      }
    }
  }

  /**
   * 将单条通知标为已读
   */
  function markAsRead(id: string): void {
    const target = historyList.value.find((item) => item.id === id)
    if (target) {
      target.read = true
    }
  }

  /**
   * 将全部历史通知标为已读
   */
  function markAllAsRead(): void {
    historyList.value.forEach((item) => {
      item.read = true
    })
  }

  /**
   * 清空屏幕浮层与全部历史记录（如退出登录时调用）
   */
  function clearAll(): void {
    visibleList.value = []
    waitingQueue.value = []
    historyList.value = []
    historyDrawerVisible.value = false
  }

  /**
   * 仅清空历史记录列表
   */
  function clearHistory(): void {
    historyList.value = []
  }

  return {
    visibleList,
    waitingQueue,
    historyList,
    historyDrawerVisible,
    unreadCount,
    pushNotify,
    closeCard,
    markAsRead,
    markAllAsRead,
    clearAll,
    clearHistory
  }
})
