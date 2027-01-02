import { useState, type FormEvent } from 'react'
import { useLocation, useNavigate } from 'react-router-dom'
import { useAuth } from '../auth'
import { Brand } from '../components/Brand'
import { errorMessage } from '../api'

export default function LoginPage() {
  const auth = useAuth()
  const navigate = useNavigate()
  const location = useLocation()
  const [mode, setMode] = useState<'login' | 'register'>('login')
  const [email, setEmail] = useState('demo@retell.local')
  const [password, setPassword] = useState('RetellDemo123!')
  const [displayName, setDisplayName] = useState('')
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(false)

  async function submit(event: FormEvent) {
    event.preventDefault()
    setError('')
    setBusy(true)
    try {
      if (mode === 'login') await auth.login(email, password)
      else await auth.register(email, password, displayName)
      const from = (location.state as { from?: string } | null)?.from
      navigate(from || '/courses', { replace: true })
    } catch (err) {
      setError(errorMessage(err))
    } finally {
      setBusy(false)
    }
  }

  function useDemoAccount() {
    setMode('login')
    setEmail('demo@retell.local')
    setPassword('RetellDemo123!')
    setError('')
  }

  return (
    <div className="login-page">
      <section className="login-story">
        <div className="story-top"><Brand /></div>
        <div className="story-body">
          <span className="eyebrow light">AI 课堂证据与回讲式学习系统</span>
          <h1>学生讲，AI 听。<br /><em>讲得出来，才算学会。</em></h1>
          <p>把一节课变成可信内容，再让证据陪你完成「回讲」与「验证」。云端 MVP 负责收好每一份材料、每一步处理与每一条来源。</p>
          <div className="loop-row" aria-label="学习闭环">
            {['收', '校', '讲', '验', '忆', '见'].map((item, index) => (
              <div className="loop-step" key={item}>
                <span>{item}</span>
                {index < 5 && <i>→</i>}
              </div>
            ))}
          </div>
          <div className="story-note">
            <span className="soft-icon">i</span>
            <p>本演示不调用真实 AI、ASR 或 OCR。任务由 Mock Worker 处理，发现项与小结均明确标注为演示数据。</p>
          </div>
        </div>
        <div className="story-foot">RETEL MVP · 云端业务与数据工作台</div>
      </section>

      <section className="login-panel">
        <div className="login-card">
          <div className="login-heading">
            <span className="eyebrow">{mode === 'login' ? '欢迎回来' : '开始使用'}</span>
            <h2>{mode === 'login' ? '登录你的课程空间' : '创建一个学习账号'}</h2>
            <p>{mode === 'login' ? '继续整理上一节课的证据与发现。' : '注册只需邮箱、昵称和密码。'}</p>
          </div>
          <div className="segmented" role="tablist" aria-label="登录或注册">
            <button type="button" className={mode === 'login' ? 'active' : ''} onClick={() => { setMode('login'); setError('') }}>登录</button>
            <button type="button" className={mode === 'register' ? 'active' : ''} onClick={() => { setMode('register'); setError('') }}>注册</button>
          </div>
          <form onSubmit={submit} className="auth-form">
            {mode === 'register' && (
              <label>昵称<input value={displayName} onChange={e => setDisplayName(e.target.value)} placeholder="例如：小回" autoComplete="nickname" required maxLength={80} /></label>
            )}
            <label>邮箱<input type="email" value={email} onChange={e => setEmail(e.target.value)} placeholder="you@example.com" autoComplete="email" required /></label>
            <label>密码<input type="password" value={password} onChange={e => setPassword(e.target.value)} placeholder="至少 8 位" autoComplete={mode === 'login' ? 'current-password' : 'new-password'} minLength={8} maxLength={72} required /></label>
            {error && <div className="form-error" role="alert">{error}</div>}
            <button className="primary-button full" type="submit" disabled={busy}>
              {busy ? <><span className="spinner light" />请稍候…</> : mode === 'login' ? '进入课程工作台 →' : '注册并进入 →'}
            </button>
          </form>
          <div className="demo-hint">
            <div><strong>演示账号</strong><code>demo@retell.local</code><code>RetellDemo123!</code></div>
            <button type="button" className="text-button accent" onClick={useDemoAccount}>填入演示账号</button>
          </div>
          <p className="fine-print">登录即表示你仅使用合成演示材料；请勿向演示环境上传真实课堂录音或个人信息。</p>
        </div>
      </section>
    </div>
  )
}
