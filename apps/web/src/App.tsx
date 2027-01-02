import { type ReactNode } from 'react'
import { Link, Navigate, NavLink, Route, Routes, useLocation } from 'react-router-dom'
import { useAuth } from './auth'
import { Brand } from './components/Brand'
import LoginPage from './pages/LoginPage'
import CoursesPage from './pages/CoursesPage'
import CoursePage from './pages/CoursePage'
import SessionPage from './pages/SessionPage'

function Protected({ children }: { children: ReactNode }) {
  const { user, ready, logout } = useAuth()
  const location = useLocation()
  if (!ready) return <div className="page-loader"><span className="spinner" />正在恢复登录状态…</div>
  if (!user) return <Navigate to="/login" replace state={{ from: location.pathname }} />
  return (
    <div className="app-shell">
      <header className="topbar">
        <Brand />
        <nav className="topnav" aria-label="主导航">
          <NavLink to="/courses" className={({ isActive }) => isActive ? 'active' : ''}>课程工作台</NavLink>
          <span className="mode-pill"><span className="dot" />Mock 云端 MVP</span>
        </nav>
        <div className="user-chip">
          <span className="avatar">{user.displayName.slice(0, 1)}</span>
          <span className="user-name">{user.displayName}</span>
          <button className="text-button" onClick={logout}>退出</button>
        </div>
      </header>
      <main>{children}</main>
      <footer className="footer">
        <span>回讲 Retell · 云端业务与数据演示</span>
        <span>当前结果均为合成演示数据，不代表真实课堂或真实模型效果。</span>
      </footer>
    </div>
  )
}

export default function App() {
  const { user } = useAuth()
  return (
    <Routes>
      <Route path="/login" element={user ? <Navigate to="/courses" replace /> : <LoginPage />} />
      <Route path="/courses" element={<Protected><CoursesPage /></Protected>} />
      <Route path="/courses/:courseId" element={<Protected><CoursePage /></Protected>} />
      <Route path="/sessions/:sessionId" element={<Protected><SessionPage /></Protected>} />
      <Route path="*" element={<Navigate to={user ? '/courses' : '/login'} replace />} />
    </Routes>
  )
}
