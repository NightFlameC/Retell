import { useEffect, useState, type FormEvent } from 'react'
import { Link } from 'react-router-dom'
import { api, errorMessage } from '../api'
import type { Course } from '../types'
import { formatDate } from '../format'

export default function CoursesPage() {
  const [courses, setCourses] = useState<Course[] | null>(null)
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(false)
  const [name, setName] = useState('')
  const [description, setDescription] = useState('')
  const [showForm, setShowForm] = useState(false)

  async function load() {
    try {
      setCourses(await api.courses())
      setError('')
    } catch (err) {
      setError(errorMessage(err))
    }
  }

  useEffect(() => { void load() }, [])

  async function create(event: FormEvent) {
    event.preventDefault()
    setBusy(true)
    setError('')
    try {
      await api.createCourse({ name, description })
      setName('')
      setDescription('')
      setShowForm(false)
      await load()
    } catch (err) {
      setError(errorMessage(err))
    } finally {
      setBusy(false)
    }
  }

  async function remove(course: Course) {
    if (!window.confirm(`删除课程「${course.name}」？其课次、素材和演示结果也会被删除。`)) return
    try {
      await api.deleteCourse(course.id)
      await load()
    } catch (err) {
      setError(errorMessage(err))
    }
  }

  return (
    <div className="page">
      <section className="dashboard-hero">
        <div>
          <span className="eyebrow">云端业务与数据 · 演示工作台</span>
          <h1>把一节课，收进可信的轨道。</h1>
          <p>建立课程与课次，上传录音或课件，让 Mock Worker 跑完整条处理链路；每一条发现都能回到课堂证据。</p>
        </div>
        <button className="primary-button" onClick={() => setShowForm(v => !v)}>
          {showForm ? '收起表单' : '＋ 新建课程'}
        </button>
      </section>

      <section className="overview-strip" aria-label="系统能力概览">
        <div><span className="step-no">01</span><div><strong>课程与课次</strong><small>把资料放到正确的学习上下文</small></div></div>
        <i>→</i>
        <div><span className="step-no">02</span><div><strong>私有素材上传</strong><small>后端签名，直传对象存储</small></div></div>
        <i>→</i>
        <div><span className="step-no">03</span><div><strong>可追溯的 Mock 结果</strong><small>带来源、置信度与演示标识</small></div></div>
      </section>

      {error && <div className="alert error" role="alert">{error}</div>}

      {showForm && (
        <form className="create-card" onSubmit={create}>
          <div className="create-card-head">
            <div><span className="eyebrow">新课程</span><h2>给这门课一个清晰的开始</h2></div>
            <button type="button" className="icon-button" onClick={() => setShowForm(false)} aria-label="关闭">×</button>
          </div>
          <div className="form-row">
            <label>课程名称<input autoFocus value={name} onChange={e => setName(e.target.value)} placeholder="例如：高等数学（演示）" maxLength={160} required /></label>
            <label>课程说明<input value={description} onChange={e => setDescription(e.target.value)} placeholder="一句话说明这门课，可选" maxLength={1000} /></label>
          </div>
          <div className="form-actions"><button className="primary-button" disabled={busy}>{busy ? '创建中…' : '创建课程'}</button></div>
        </form>
      )}

      <div className="section-heading">
        <div><span className="eyebrow">我的课程</span><h2>{courses ? `${courses.length} 门课程` : '加载中…'}</h2></div>
        <span className="muted">所有课堂材料仅属于当前账号</span>
      </div>

      {courses === null && <div className="empty-card"><span className="spinner" />正在读取课程…</div>}
      {courses?.length === 0 && (
        <div className="empty-card">
          <div className="empty-glyph">＋</div>
          <h3>还没有课程</h3>
          <p>新建第一门课，再添加一个课次开始演示。</p>
          <button className="primary-button" onClick={() => setShowForm(true)}>新建课程</button>
        </div>
      )}
      <div className="course-grid">
        {courses?.map((course, index) => (
          <article className="course-card" key={course.id} style={{ animationDelay: `${index * 60}ms` }}>
            <div className="course-accent" />
            <div className="course-card-top">
              <span className="course-index">{String(index + 1).padStart(2, '0')}</span>
              <button className="text-button danger" onClick={() => void remove(course)}>删除</button>
            </div>
            <h3><Link to={`/courses/${course.id}`}>{course.name}</Link></h3>
            <p>{course.description || '还没有课程说明。进入课程后可以添加课堂记录。'}</p>
            <div className="course-card-foot">
              <span>更新于 {formatDate(course.updatedAt)}</span>
              <Link className="circle-arrow" to={`/courses/${course.id}`} aria-label={`进入${course.name}`}>→</Link>
            </div>
          </article>
        ))}
      </div>
      <div className="page-note"><strong>验收边界</strong><span>目前交付的是云端演示切片：成功链路为 Mock，未实现真实 ASR/OCR、真实模型与回讲验证流程。</span></div>
    </div>
  )
}
