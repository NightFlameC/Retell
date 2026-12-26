export function formatDate(value?: string): string {
  if (!value) return '未设置'
  const date = new Date(value)
  if (Number.isNaN(date.getTime())) return '未设置'
  return new Intl.DateTimeFormat('zh-CN', { month: 'short', day: 'numeric', hour: '2-digit', minute: '2-digit' }).format(date)
}

export function formatBytes(bytes: number): string {
  if (bytes < 1024) return `${bytes} B`
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(0)} KB`
  return `${(bytes / 1024 / 1024).toFixed(1)} MB`
}

export function formatMs(ms: number): string {
  const total = Math.max(0, Math.round(ms / 1000))
  const minutes = Math.floor(total / 60).toString().padStart(2, '0')
  const seconds = (total % 60).toString().padStart(2, '0')
  return `${minutes}:${seconds}`
}

export const kindLabel: Record<string, string> = {
  AUDIO: '录音', SLIDE: '课件', IMAGE: '图片', NOTE: '笔记',
}

export const findingLabel: Record<string, string> = {
  CONFLICT: '可能冲突', GAP: '可能缺口', UNCERTAINTY: '待确认疑点',
}

export const jobLabel: Record<string, string> = {
  PENDING: '等待处理', RUNNING: '正在处理', SUCCEEDED: '处理完成', FAILED: '处理失败',
}
