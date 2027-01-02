import { useEffect, useRef, useState, type ChangeEvent } from 'react'
import { Link, useParams } from 'react-router-dom'
import { ApiError, api, errorMessage } from '../api'
import type { Asset, Course, Finding, Job, Recap, Session, Timeline } from '../types'
import { findingLabel, formatBytes, formatDate, formatMs, jobLabel, kindLabel } from '../format'

const TYPE_BY_EXT: Record<string, string> = {
  mp3: 'audio/mpeg', m4a: 'audio/mp4', wav: 'audio/wav', webm: 'audio/webm', ogg: 'audio/ogg',
  pdf: 'application/pdf', png: 'image/png', jpg: 'image/jpeg', jpeg: 'image/jpeg', webp: 'image/webp',
  txt: 'text/plain', ppt: 'application/vnd.ms-powerpoint',
  pptx: 'application/vnd.openxmlformats-officedocument.presentationml.presentation',
}

function inferType(file: File): string {
  if (file.type) return file.type
  return TYPE_BY_EXT[file.name.split('.').pop()?.toLowerCase() || ''] || 'application/octet-stream'
}

export default function SessionPage() {
  const { sessionId = '' } = useParams()
  const [session, setSession] = useState<Session | null>(null)
  const [course, setCourse] = useState<Course | null>(null)
  const [assets, setAssets] = useState<Asset[]>([])
  const [jobs, setJobs] = useState<Job[]>([])
  const [timeline, setTimeline] = useState<Timeline>({ segments: [] })
  const [findings, setFindings] = useState<Finding[]>([])
  const [recap, setRecap] = useState<Recap | null>(null)
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState('')
  const [notice, setNotice] = useState('')
  const [busyAction, setBusyAction] = useState('')
  const fileInput = useRef<HTMLInputElement>(null)
  const latest = jobs[0]

  async function loadResults() {
    const [t, f, r] = await Promise.all([
      api.timeline(sessionId),
      api.findings(sessionId),
      api.recap(sessionId).catch((err: unknown) => {
        if (err instanceof ApiError && err.code === 'RECAP_NOT_READY') return null
        throw err
      }),
    ])
    setTimeline(t)
    setFindings(f)
    setRecap(r)
  }

  async function refresh(showLoader = false) {
    if (showLoader) setLoading(true)
    try {
      const [sessionValue, assetValues, jobValues] = await Promise.all([
        api.session(sessionId), api.assets(sessionId), api.jobs(sessionId),
      ])
      setSession(sessionValue)
      setAssets(assetValues)
      setJobs(jobValues)
      const courseValue = await api.course(sessionValue.courseId)
      setCourse(courseValue)
      // Only fetch result endpoints after a successful job; this also avoids noisy 404s while pending.
      if (jobValues[0]?.status === 'SUCCEEDED') {
        await loadResults()
      } else {
        setTimeline({ segments: [] })
        setFindings([])
        setRecap(null)
      }
      if (jobValues[0]?.status === 'SUCCEEDED' || jobValues[0]?.status === 'FAILED') {
        setNotice('')
      }
      setError('')
    } catch (err) {
      setError(errorMessage(err))
    } finally {
      setLoading(false)
    }
  }

  useEffect(() => { void refresh(true) }, [sessionId])

  useEffect(() => {
    if (!latest || (latest.status !== 'PENDING' && latest.status !== 'RUNNING')) return
    const timer = window.setTimeout(() => { void refresh() }, 1500)
    return () => window.clearTimeout(timer)
  }, [latest?.id, latest?.status, latest?.progress])

  async function upload(event: ChangeEvent<HTMLInputElement>) {
    const file = event.target.files?.[0]
    if (!file) return
    setError('')
    setNotice('')
    setBusyAction('upload')
    try {
      const ticket = await api.presignAsset(sessionId, {
        filename: file.name, contentType: inferType(file), sizeBytes: file.size,
      })
      let uploadResponse: Response
      try {
        uploadResponse = await fetch(ticket.uploadUrl, { method: ticket.method, headers: ticket.headers, body: file })
      } catch {
        throw new Error('直传对象存储失败：请确认 MinIO 正在运行，并允许当前网页来源跨域上传。')
      }
      if (!uploadResponse.ok) throw new Error(`直传对象存储失败（HTTP ${uploadResponse.status}）`)
      await api.completeAsset(ticket.assetId)
      setNotice(`已确认素材「${file.name}」上传成功。现在可以开始 Mock 分析。`)
      await refresh()
    } catch (err) {
      setError(errorMessage(err))
    } finally {
      setBusyAction('')
      if (fileInput.current) fileInput.current.value = ''
    }
  }

  async function startAnalysis() {
    setError('')
    setNotice('')
    setBusyAction('analysis')
    try {
      const uploaded = assets.filter(a => a.status === 'UPLOADED').map(a => a.id)
      const job = await api.createJob(sessionId, uploaded)
      setJobs(previous => [job, ...previous.filter(item => item.id !== job.id)])
      setNotice('分析任务已创建。Mock Worker 正在领取任务，页面会自动刷新状态。')
      await refresh()
    } catch (err) {
      setError(errorMessage(err))
    } finally {
      setBusyAction('')
    }
  }

  async function removeAsset(asset: Asset) {
    if (!window.confirm(`删除素材「${asset.filename}」？`)) return
    setError('')
    try {
      await api.deleteAsset(asset.id)
      await refresh()
    } catch (err) {
      setError(errorMessage(err))
    }
  }

  if (loading) return <div className="page"><div className="page-loader"><span className="spinner" />正在打开课次证据…</div></div>
  if (!session) return <div className="page"><Link className="back-link" to="/courses">← 返回课程</Link><div className="alert error">{error || '课次不存在'}</div></div>

  const uploaded = assets.filter(asset => asset.status === 'UPLOADED')
  const hasResult = latest?.status === 'SUCCEEDED' && recap !== null
  const active = latest && (latest.status === 'PENDING' || latest.status === 'RUNNING')
  const usedAssetIds = new Set(jobs.flatMap(job => job.assetIds))

  return (
    <div className="page session-page">
      <div className="breadcrumb">
        <Link to="/courses">课程</Link><span>/</span>
        {course && <Link to={`/courses/${course.id}`}>{course.name}</Link>}<span>/</span>
        <span>课次</span>
      </div>
      <section className="session-hero">
        <div>
          <span className="eyebrow">课堂证据工作台</span>
          <h1>{session.title}</h1>
          <div className="meta-line">
            <span>{session.startedAt ? formatDate(session.startedAt) : '未设置日期'}</span>
            <span className="dot-sep">·</span>
            <span>{session.location || '未设置地点'}</span>
          </div>
        </div>
        <div className="hero-stamp"><span>当前模式</span><strong>MOCK</strong><small>合成演示数据</small></div>
      </section>

      {error && <div className="alert error" role="alert">{error}</div>}
      {notice && <div className="alert info" role="status">{notice}</div>}

      <section className="pipeline-card">
        <div className="pipeline-head">
          <div><span className="eyebrow">01 · 原始素材</span><h2>上传课堂材料</h2><p>浏览器先向后端申请一次性上传地址，再直传私有 MinIO；文件不会经过后端内存。</p></div>
          <div className="upload-actions">
            <input ref={fileInput} id="asset-upload" type="file" onChange={upload} disabled={busyAction === 'upload'}
              accept=".mp3,.m4a,.wav,.webm,.ogg,.pdf,.png,.jpg,.jpeg,.webp,.txt,.ppt,.pptx" />
            <label htmlFor="asset-upload" className={`secondary-button upload-label ${busyAction === 'upload' ? 'disabled' : ''}`}>
              {busyAction === 'upload' ? <><span className="spinner dark" />正在上传并核验…</> : '＋ 上传素材'}
            </label>
          </div>
        </div>
        {assets.length === 0 ? (
          <div className="dropzone" onClick={() => fileInput.current?.click()} role="button" tabIndex={0} onKeyDown={e => { if (e.key === 'Enter') fileInput.current?.click() }}>
            <span className="upload-glyph">↑</span>
            <strong>从一段录音、一页课件或一份笔记开始</strong>
            <small>支持 MP3 / M4A / WAV / PDF / 图片 / 文本 / PPT，单文件不超过 500 MB；演示请使用合成材料。</small>
          </div>
        ) : (
          <div className="asset-list">
            {assets.map(asset => (
              <div className="asset-row" key={asset.id}>
                <span className={`file-kind kind-${asset.kind.toLowerCase()}`}>{kindLabel[asset.kind]}</span>
                <div className="asset-info"><strong>{asset.filename}</strong><span>{formatBytes(asset.sizeBytes)} · {asset.contentType}</span></div>
                <span className={`status-chip ${asset.status === 'UPLOADED' ? 'success' : 'waiting'}`}>{asset.status === 'UPLOADED' ? '已上传核验' : '等待上传'}</span>
                {asset.status === 'PENDING_UPLOAD' ? null : usedAssetIds.has(asset.id) ? (
                  <span className="asset-used">已用于任务</span>
                ) : (
                  <button className="text-button danger" onClick={() => void removeAsset(asset)}>删除</button>
                )}
              </div>
            ))}
          </div>
        )}
      </section>

      <section className="pipeline-card analysis-card">
        <div className="pipeline-head">
          <div>
            <span className="eyebrow">02 · 分析与证据</span>
            <h2>{latest ? jobLabel[latest.status] : '准备开始 Mock 分析'}</h2>
            <p>{latest ? (latest.status === 'SUCCEEDED' ? 'Worker 已写入中间结果，后端完成回调校验并生成演示结果。' : latest.status === 'FAILED' ? (latest.lastErrorMessage || '任务未完成，可重新发起。') : '任务由 Worker 领取；终态只由后端 JobService 写入。') : '上传并确认至少一个素材后，创建分析任务。'}</p>
          </div>
          {(!latest || latest.status === 'FAILED' || latest.status === 'SUCCEEDED') && (
            <button className="primary-button" disabled={uploaded.length === 0 || Boolean(active) || busyAction === 'analysis'} onClick={() => void startAnalysis()}>
              {busyAction === 'analysis' ? '正在创建…' : latest ? '再次运行 Mock 分析' : '开始 Mock 分析 →'}
            </button>
          )}
          {active && <div className="working-badge"><span className="spinner dark" />等待 Worker</div>}
        </div>
        {latest && (
          <div className="job-box">
            <div className="job-meta">
              <span className={`status-chip status-${latest.status.toLowerCase()}`}>{jobLabel[latest.status]}</span>
              <span>第 {latest.attemptCount} / {latest.maxAttempts} 次尝试</span>
              <span>任务 {latest.id.slice(0, 8)}…</span>
              {latest.mode === 'MOCK' && <span className="mock-chip">MOCK 演示</span>}
            </div>
            <div className="progress-track" aria-label={`任务进度 ${latest.progress}%`}><div style={{ width: `${Math.max(4, latest.progress)}%` }} /></div>
            <div className="progress-labels"><span>创建任务</span><span>Worker 认领</span><span>写入证据</span><span>后端定稿</span></div>
            {latest.lastErrorCode && <div className="job-error">错误代码：{latest.lastErrorCode}</div>}
          </div>
        )}
      </section>

      {hasResult && (
        <>
          <div className="mock-banner"><span>DEMO</span><p>以下内容由 Mock Worker + Mock AI 生成，用于验证数据流和界面展示。它们不是对真实课堂的识别或理解结论。</p></div>
          <div className="result-grid">
            <section className="recap-card">
              <div className="card-kicker"><span>03 · 一页课堂小结</span><span className="mock-chip">MOCK</span></div>
              <h2>这节课，先抓住这几件事</h2>
              <p className="recap-summary">{recap.summary}</p>
              <ol className="key-points">
                {recap.keyPoints.map((point, index) => (
                  <li key={point}><span>{String(index + 1).padStart(2, '0')}</span><p>{point}</p></li>
                ))}
              </ol>
              <div className="recap-foot">生成时间 {formatDate(recap.createdAt)} · 来源任务 {recap.jobId.slice(0, 8)}…</div>
            </section>

            <section className="finding-panel">
              <div className="panel-head">
                <div><span className="eyebrow">04 · 待确认发现项</span><h2>{findings.length} 处值得停下来核对</h2></div>
                <span className="count-badge">{findings.length}</span>
              </div>
              <div className="finding-list">
                {findings.map((finding, index) => (
                  <article className={`finding-card finding-${finding.type.toLowerCase()}`} key={finding.id}>
                    <div className="finding-top">
                      <span className="finding-type">{findingLabel[finding.type]}</span>
                      <span className="confidence">置信度 {Math.round(finding.confidence * 100)}%</span>
                    </div>
                    <h3><span>{String(index + 1).padStart(2, '0')}</span>{finding.title}</h3>
                    <p>{finding.detail}</p>
                    <div className="source-list">
                      {finding.sourceRefs.map((ref, i) => (
                        <div className="source-ref" key={`${finding.id}-${i}`}>
                          <span className="quote-mark">“</span>
                          <div><small>来源 · 转写片段 {ref.segmentSeq != null ? String(ref.segmentSeq).padStart(2, '0') : '—'} · {formatMs(ref.startMs || 0)}–{formatMs(ref.endMs || 0)}</small><p>{ref.quote}</p></div>
                        </div>
                      ))}
                    </div>
                    <div className="finding-foot"><span className="status-chip waiting">待学生确认</span><span>系统不替你判断对错，也不静默覆盖原文。</span></div>
                  </article>
                ))}
              </div>
            </section>
          </div>

          <section className="timeline-panel">
            <div className="panel-head">
              <div><span className="eyebrow">05 · 课堂证据时间线</span><h2>每一段转写，都能回到它在课堂里的位置</h2></div>
              <span className="mock-chip">合成转写</span>
            </div>
            <div className="timeline-list">
              {timeline.segments.map(segment => (
                <article className="timeline-item" key={segment.id}>
                  <div className="time-mark">{formatMs(segment.startMs)}</div>
                  <div className="timeline-line"><span /></div>
                  <div className="timeline-body">
                    <div className="timeline-meta"><span>片段 {String(segment.seq + 1).padStart(2, '0')}</span><span>{formatMs(segment.startMs)} – {formatMs(segment.endMs)}</span>{segment.confidence != null && <span>识别置信度 {Math.round(segment.confidence * 100)}%</span>}</div>
                    <p>{segment.text}</p>
                  </div>
                </article>
              ))}
            </div>
          </section>
        </>
      )}

      {!hasResult && !active && latest?.status !== 'FAILED' && (
        <div className="next-step-card"><span className="eyebrow">下一步</span><h3>上传一份合成素材，启动 Mock 处理。</h3><p>成功后，本页会出现课堂小结、三条带来源的待确认项，以及四段带时间戳的证据时间线。</p></div>
      )}
    </div>
  )
}
