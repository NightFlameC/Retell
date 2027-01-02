import { Link } from 'react-router-dom'

export function Brand({ compact = false }: { compact?: boolean }) {
  return (
    <Link className="brand" to="/courses" aria-label="回讲 Retell 首页">
      <span className="brand-mark" aria-hidden="true">
        <span />
        <span />
      </span>
      {!compact && (
        <span className="brand-word">
          <strong>回讲</strong>
          <small>Retell</small>
        </span>
      )}
    </Link>
  )
}
