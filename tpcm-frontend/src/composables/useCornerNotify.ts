import { storeToRefs } from 'pinia'
import { useNotifyStore } from '@/stores/notify'
import type { CornerNotifyPayload } from '@/types/api'

/**
 * 右下角通知弹窗便捷调用组合式函数
 * 页面或业务模块无需直接操作底层队列，调用 notifyInfo / notifyWarning 等即可弹出卡片。
 */
export function useCornerNotify() {
  const notifyStore = useNotifyStore()
  const { visibleList, waitingQueue, historyList, historyDrawerVisible, unreadCount } =
    storeToRefs(notifyStore)

  function notify(payload: CornerNotifyPayload): string {
    return notifyStore.pushNotify(payload)
  }

  function notifyInfo(title: string, content: string, sticky = false): string {
    return notifyStore.pushNotify({ level: 'info', title, content, sticky })
  }

  function notifySuccess(title: string, content: string, sticky = false): string {
    return notifyStore.pushNotify({ level: 'success', title, content, sticky })
  }

  function notifyWarning(
    title: string,
    content: string,
    options?: { sticky?: boolean; actionRoute?: string; actionText?: string }
  ): string {
    return notifyStore.pushNotify({
      level: 'warning',
      title,
      content,
      sticky: options?.sticky ?? false,
      actionRoute: options?.actionRoute,
      actionText: options?.actionText
    })
  }

  function notifyDanger(
    title: string,
    content: string,
    options?: { sticky?: boolean; actionRoute?: string; actionText?: string }
  ): string {
    return notifyStore.pushNotify({
      level: 'danger',
      title,
      content,
      sticky: options?.sticky ?? true,
      actionRoute: options?.actionRoute,
      actionText: options?.actionText
    })
  }

  return {
    visibleList,
    waitingQueue,
    historyList,
    historyDrawerVisible,
    unreadCount,
    notify,
    notifyInfo,
    notifySuccess,
    notifyWarning,
    notifyDanger,
    closeCard: notifyStore.closeCard,
    markAllAsRead: notifyStore.markAllAsRead,
    clearHistory: notifyStore.clearHistory
  }
}
