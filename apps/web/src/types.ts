export interface User {
  id: string
  email: string
  displayName: string
  createdAt: string
}

export interface AuthResult {
  accessToken: string
  tokenType: string
  user: User
}

export interface Course {
  id: string
  name: string
  description?: string
  createdAt: string
  updatedAt: string
}

export interface Session {
  id: string
  courseId: string
  title: string
  startedAt?: string
  location?: string
  createdAt: string
  updatedAt: string
}

export type AssetKind = 'AUDIO' | 'SLIDE' | 'IMAGE' | 'NOTE'
export type AssetStatus = 'PENDING_UPLOAD' | 'UPLOADED'

export interface Asset {
  id: string
  sessionId: string
  kind: AssetKind
  filename: string
  contentType: string
  sizeBytes: number
  status: AssetStatus
  createdAt: string
  updatedAt: string
}

export interface UploadTicket {
  assetId: string
  uploadUrl: string
  method: string
  headers: Record<string, string>
  expiresAt: string
}

export type JobStatus = 'PENDING' | 'RUNNING' | 'SUCCEEDED' | 'FAILED'

export interface Job {
  id: string
  sessionId: string
  mode: 'MOCK' | 'REAL'
  status: JobStatus
  progress: number
  attemptCount: number
  maxAttempts: number
  assetIds: string[]
  lastErrorCode?: string
  lastErrorMessage?: string
  createdAt: string
  updatedAt: string
  finishedAt?: string
}

export interface Segment {
  id: string
  seq: number
  assetId?: string
  startMs: number
  endMs: number
  text: string
  confidence?: number
}

export interface Timeline {
  jobId?: string
  provenance?: 'MOCK' | 'REAL'
  segments: Segment[]
}

export interface SourceRef {
  kind: string
  segmentSeq?: number
  startMs?: number
  endMs?: number
  quote?: string
}

export interface Finding {
  id: string
  jobId: string
  type: 'CONFLICT' | 'GAP' | 'UNCERTAINTY'
  title: string
  detail: string
  sourceRefs: SourceRef[]
  confidence: number
  status: string
  provenance: 'MOCK' | 'REAL'
  createdAt: string
}

export interface Recap {
  id: string
  jobId: string
  summary: string
  keyPoints: string[]
  provenance: 'MOCK' | 'REAL'
  createdAt: string
}
