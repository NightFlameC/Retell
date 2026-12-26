import { useEffect, useState, type FormEvent } from 'react'
import { Link, useNavigate, useParams } from 'react-router-dom'
import { api, errorMessage } from '../api'
import type { Course, Session } from '../types'
import { formatDate } from '../format'

export default function CoursePage() {
  const { courseId = '' } = useParams()
  const navigate = useNavigate()
  const [course, setCourse] = useState<Course | null>(null)
  const [sessions, setSessions] = useState<Session[] | null>(null)
  const [error, setError] = useState('')
  const [title, setTitle] = useState('')
  const [location, setLocation] = useState('')
  const [busy, setBusy] = useState(false)

  async function load() {
    try {
      const [c, s] = await Promise.all([api.course(courseId), api.sessions(courseId)])
      setCourse(c)
      setSessions(s)
      setError('')
    } catch (err) {
      setError(errorMessage(err))
      setSessions([])
    }
  }
  useEffect(() => { void load() }, [courseId])

  async function create(event: FormEvent) {
    event.preventDefault()
    setBusy(true)
    setError('')
    try {
      await api.createSession(courseId, { title, location })
      setTitle('')
      setLocation('')
      await load()
    } catch (err) {
      setError(errorMessage(err))
    } finally {
      setBusy(false)
    }
  }

  async function remove(item: Session) {
    if (!window.confirm(`删除课次「${item.title}」及其素材与结果？`)) return
    try {
      await api.deleteSession(item.id)
      await load()
    } catch (err) {
      setError(errorMessage(err))
    }
  }

  if (!course && !error) return <div className="page"><div className="page-loader"><span className="spinner" />正在打开课程…</div></div>

  return (
    <div className="page narrow">
      <Link className="back-link" to="/courses">← 返回课程列表</Link>
      {course && (
        <section className="page-title-block">
          <span className="eyebrow">课程空间</span>
          <h1>{course.name}</h1>
          <p>{course.description || '这门课还没有说明。添加课次后即可上传课堂材料。'}</p>
          <div className="meta-line">
            <span>创建于 {formatDate(course.createdAt)}</span>
            <span className="dot-sep">·</span>
            <span>{sessions?.length ?? 0} 个课次</span>
          </div>
        </section>
      )}
      {error && <div className="alert error" role="alert">{error}</div>}

      <form className="inline-create" onSubmit={create}>
        <div>
          <span className="eyebrow">添加课次</span>
          <h2>记录一节课</h2>
        </div>
        <input aria-label="课次标题" value={title} onChange={e => setTitle(e.target.value)} placeholder="例如：第 4 讲 微分中值定理" maxLength={200} required />
        <input aria-label="上课地点" value={location} onChange={e => setLocation(e.target.value)} placeholder="地点（可选）" maxLength={200} />
        <button className="primary-button" disabled={busy}>{busy ? '正在创建…' : '添加课次'}</button>
      </form>

      <div className="section-heading compact">
        <div><span className="eyebrow">课堂记录</span><h2>{sessions ? `${sessions.length} 个课次` : '加载中…'}</h2></div>
      </div>
      {sessions?.length === 0 && (
        <div className="empty-card small">
          <h3>还没有课次</h3>
          <p>先添加一节课，再上传你的第一份课堂材料。</p>
        </div>
      )}
      <div className="session-list">
        {sessions?.map((item, index) => (
          <article className="session-card" key={item.id}>
            <div className="session-date">
              <strong>{String(index + 1).padStart(2, '0')}</strong>
              <span>{item.startedAt ? formatDate(item.startedAt) : '未设置日期'}</span>
            </div>
            <div className="session-content">
              <Link to={`/sessions/${item.id}`}><h3>{item.title}</h3></Link>
              <div className="session-tags">
                <span className="tag neutral">{item.location || '未设置地点'}</span>
                <span className="tag soft">等待上传素材</span>
              </div>
            </div>
            <div className="session-actions">
              <button className="text-button danger" onClick={() => void remove(item)}>删除</button>
              <Link className="secondary-button" to={`/sessions/${item.id}`}>打开课次 →</Link>
            </div>
          </article>
        ))}
      </div>
    </div>
  )
}
