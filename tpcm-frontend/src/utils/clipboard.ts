/**
 * 跨环境剪贴板复制工具（兼容 HTTPS Clipboard API 与内网纯 HTTP 降级）
 * 说明：在内网非 HTTPS 环境下，浏览器不会暴露 navigator.clipboard，
 * 本工具自动降级使用离屏 textarea + document.execCommand('copy') 完成复制。
 */

/**
 * 将文本复制到系统剪贴板
 * @param text 待复制内容
 * @returns true 表示复制成功，false 表示被浏览器策略拦截
 */
export async function copyToClipboard(text: string): Promise<boolean> {
  if (!text) return false

  // 1. 优先使用现代异步 Clipboard API（HTTPS 或 localhost 环境）
  if (typeof navigator !== 'undefined' && navigator.clipboard && window.isSecureContext) {
    try {
      await navigator.clipboard.writeText(text)
      return true
    } catch {
      // 权限受限时继续尝试下方降级方案
    }
  }

  // 2. 非安全上下文（内网 HTTP）降级方案
  if (typeof document === 'undefined') return false
  const textarea = document.createElement('textarea')
  textarea.value = text
  textarea.setAttribute('readonly', 'true')
  textarea.style.position = 'fixed'
  textarea.style.top = '-9999px'
  textarea.style.left = '-9999px'
  textarea.style.opacity = '0'
  document.body.appendChild(textarea)
  try {
    textarea.focus()
    textarea.select()
    textarea.setSelectionRange(0, text.length)
    return document.execCommand('copy')
  } catch {
    return false
  } finally {
    document.body.removeChild(textarea)
  }
}
