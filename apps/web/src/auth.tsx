import { createContext, useContext, useEffect, useMemo, useState, type ReactNode } from 'react'
import { api, getToken, setToken } from './api'
import type { User } from './types'

interface AuthValue {
  user: User | null
  ready: boolean
  login: (email: string, password: string) => Promise<void>
  register: (email: string, password: string, displayName: string) => Promise<void>
  logout: () => void
}

const AuthContext = createContext<AuthValue | null>(null)

export function AuthProvider({ children }: { children: ReactNode }) {
  const [user, setUser] = useState<User | null>(null)
  const [ready, setReady] = useState(false)

  useEffect(() => {
    if (!getToken()) {
      setReady(true)
      return
    }
    api.me().then(setUser).catch(() => {
      setToken(null)
      setUser(null)
    }).finally(() => setReady(true))
  }, [])

  useEffect(() => {
    const onUnauthorized = () => setUser(null)
    window.addEventListener('retell:unauthorized', onUnauthorized)
    return () => window.removeEventListener('retell:unauthorized', onUnauthorized)
  }, [])

  const value = useMemo<AuthValue>(() => ({
    user,
    ready,
    async login(email, password) {
      const result = await api.login({ email, password })
      setToken(result.accessToken)
      setUser(result.user)
    },
    async register(email, password, displayName) {
      const result = await api.register({ email, password, displayName })
      setToken(result.accessToken)
      setUser(result.user)
    },
    logout() {
      setToken(null)
      setUser(null)
    },
  }), [user, ready])

  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>
}

export function useAuth() {
  const value = useContext(AuthContext)
  if (!value) throw new Error('useAuth must be used within AuthProvider')
  return value
}
