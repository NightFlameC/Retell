import type {
  Asset, AuthResult, Course, Finding, Job, Recap, Session, Timeline, UploadTicket, User,
} from './types'

const API_BASE = (import.meta.env.VITE_API_BASE_URL || '/api/v1').replace(/\/$/, '')
const TOKEN_KEY = 'retell.accessToken'

export class ApiError extends Error {
  status: number
  code: string
  requestId?: string

  constructor(message: string, status: number, code = 'REQUEST_FAILED', requestId?: string) {
    super(message)
    this.name = 'ApiError'
    this.status = status
    this.code = code
    this.requestId = requestId
  }
}

export function getToken(): string | null {
  return localStorage.getItem(TOKEN_KEY)
}

export function setToken(token: string | null) {
  if (token) localStorage.setItem(TOKEN_KEY, token)
  else localStorage.removeItem(TOKEN_KEY)
}

async function request<T>(path: string, init: RequestInit = {}): Promise<T> {
  const headers = new Headers(init.headers)
  const token = getToken()
  if (token) headers.set('Authorization', `Bearer ${token}`)
  if (init.body && !(init.body instanceof FormData) && !headers.has('Content-Type')) {
    headers.set('Content-Type', 'application/json')
  }
  let response: Response
  try {
    response = await fetch(API_BASE + path, { ...init, headers })
  } catch {
    throw new ApiError('无法连接后端服务，请确认服务已经启动', 0, 'NETWORK_ERROR')
  }
  let payload: any = null
  try {
    payload = await response.json()
  } catch {
    // Error handled below with a stable fallback.
  }
  if (!response.ok) {
    const error = payload?.error
    if (response.status === 401 && !path.startsWith('/auth/')) {
      setToken(null)
      window.dispatchEvent(new Event('retell:unauthorized'))
    }
    throw new ApiError(error?.message || '请求失败，请稍后重试', response.status, error?.code, error?.requestId)
  }
  return payload?.data as T
}

function json(method: string, body?: unknown): RequestInit {
  return { method, body: body === undefined ? undefined : JSON.stringify(body) }
}

export const api = {
  register: (body: { email: string; password: string; displayName: string }) =>
    request<AuthResult>('/auth/register', json('POST', body)),
  login: (body: { email: string; password: string }) =>
    request<AuthResult>('/auth/login', json('POST', body)),
  me: () => request<User>('/auth/me'),

  courses: () => request<Course[]>('/courses'),
  course: (id: string) => request<Course>(`/courses/${id}`),
  createCourse: (body: { name: string; description?: string }) =>
    request<Course>('/courses', json('POST', body)),
  deleteCourse: (id: string) => request<{ deleted: boolean }>(`/courses/${id}`, { method: 'DELETE' }),

  sessions: (courseId: string) => request<Session[]>(`/courses/${courseId}/sessions`),
  session: (id: string) => request<Session>(`/sessions/${id}`),
  createSession: (courseId: string, body: { title: string; location?: string }) =>
    request<Session>(`/courses/${courseId}/sessions`, json('POST', body)),
  deleteSession: (id: string) => request<{ deleted: boolean }>(`/sessions/${id}`, { method: 'DELETE' }),

  assets: (sessionId: string) => request<Asset[]>(`/sessions/${sessionId}/assets`),
  presignAsset: (sessionId: string, body: { filename: string; contentType: string; sizeBytes: number }) =>
    request<UploadTicket>(`/sessions/${sessionId}/assets/presign`, json('POST', body)),
  completeAsset: (assetId: string) =>
    request<Asset>(`/assets/${assetId}/complete`, { method: 'POST' }),
  deleteAsset: (assetId: string) =>
    request<{ deleted: boolean }>(`/assets/${assetId}`, { method: 'DELETE' }),

  jobs: (sessionId: string) => request<Job[]>(`/sessions/${sessionId}/analysis-jobs`),
  createJob: (sessionId: string, assetIds: string[]) =>
    request<Job>(`/sessions/${sessionId}/analysis-jobs`, {
      ...json('POST', { assetIds }),
      headers: { 'Idempotency-Key': crypto.randomUUID() },
    }),
  timeline: (sessionId: string) => request<Timeline>(`/sessions/${sessionId}/timeline`),
  findings: (sessionId: string) => request<Finding[]>(`/sessions/${sessionId}/findings`),
  recap: (sessionId: string) => request<Recap>(`/sessions/${sessionId}/recap`),
}

export function errorMessage(error: unknown): string {
  if (error instanceof ApiError) {
    return error.requestId ? `${error.message}（请求 ID：${error.requestId.slice(0, 8)}…）` : error.message
  }
  return error instanceof Error ? error.message : '发生未知错误'
}
