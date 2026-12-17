/**
 * 常用前端函数式与树形数据辅助工具（防抖 / 节流 / 安全 JSON 解析 / 树遍历）
 */

/**
 * 函数防抖：高频触发（如搜索输入、窗口缩放）仅在静默等待 waitMs 后执行最后一次
 */
export function debounce<T extends (...args: never[]) => void>(
  fn: T,
  waitMs = 300
): ((...args: Parameters<T>) => void) & { cancel: () => void } {
  let timer: ReturnType<typeof setTimeout> | null = null

  const debounced = (...args: Parameters<T>) => {
    if (timer !== null) {
      clearTimeout(timer)
    }
    timer = setTimeout(() => {
      timer = null
      fn(...args)
    }, waitMs)
  }

  debounced.cancel = () => {
    if (timer !== null) {
      clearTimeout(timer)
      timer = null
    }
  }

  return debounced
}

/**
 * 函数节流：在 intervalMs 时间窗内最多触发一次（适用于滚动监听、高频按钮点击保护）
 */
export function throttle<T extends (...args: never[]) => void>(
  fn: T,
  intervalMs = 300
): (...args: Parameters<T>) => void {
  let lastRunTime = 0
  return (...args: Parameters<T>) => {
    const now = Date.now()
    if (now - lastRunTime >= intervalMs) {
      lastRunTime = now
      fn(...args)
    }
  }
}

/**
 * 安全 JSON 解析（解析失败返回 fallback，不抛异常）
 */
export function safeJsonParse<T>(raw: string | null | undefined, fallback: T): T {
  if (!raw || !raw.trim()) return fallback
  try {
    return JSON.parse(raw) as T
  } catch {
    return fallback
  }
}

export interface TreeLikeNode {
  children?: this[]
}

/**
 * 深度优先在树结构中查找首个满足条件的节点
 */
export function findTreeNode<T extends TreeLikeNode>(
  tree: T[] | null | undefined,
  predicate: (node: T) => boolean
): T | null {
  if (!tree || tree.length === 0) return null
  for (const node of tree) {
    if (predicate(node)) {
      return node
    }
    if (node.children && node.children.length > 0) {
      const found = findTreeNode(node.children, predicate)
      if (found) return found
    }
  }
  return null
}

/**
 * 将树形结构按前序深度优先拍平为一维数组
 */
export function flattenTree<T extends TreeLikeNode>(tree: T[] | null | undefined): T[] {
  if (!tree || tree.length === 0) return []
  const result: T[] = []
  const walk = (nodes: T[]) => {
    for (const node of nodes) {
      result.push(node)
      if (node.children && node.children.length > 0) {
        walk(node.children)
      }
    }
  }
  walk(tree)
  return result
}
