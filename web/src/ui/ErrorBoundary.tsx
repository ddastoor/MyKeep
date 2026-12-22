// Resilience against stale hashed chunks after a new deploy and unexpected screen render errors.
// Prevents React from ever unmounting to a blank page.
import { Component, lazy, type ComponentType, type ErrorInfo, type ReactNode } from 'react'

const RELOAD_KEY = 'mykeep-chunk-reload-ts'
const RELOAD_COOLDOWN_MS = 15_000

/** True when an error is a failed dynamic JS/CSS chunk import (typically right after a new deploy). */
export function isChunkLoadError(err: unknown): boolean {
  const msg = err instanceof Error ? `${err.name}: ${err.message}` : String(err ?? '')
  return /failed to fetch dynamically imported module|importing a module script failed|error loading dynamically imported module|loading chunk|unable to preload css|failed to load module script/i.test(msg)
}

/**
 * Reloads the page once (with a short cooldown so offline loads never infinite-loop) to fetch
 * the latest index.html and matching JS chunks after a deployment. Returns true if reload triggered.
 */
export function tryReloadForUpdate(): boolean {
  try {
    const last = Number(sessionStorage.getItem(RELOAD_KEY) || '0')
    if (Date.now() - last < RELOAD_COOLDOWN_MS) return false
    sessionStorage.setItem(RELOAD_KEY, String(Date.now()))
  } catch { /* sessionStorage unavailable in restricted contexts */ }
  window.location.reload()
  return true
}

/** React.lazy wrapper that automatically reloads once if a stale hashed chunk 404s after a deploy. */
export function lazyRetry<T extends ComponentType<any>>(loader: () => Promise<{ default: T }>) {
  return lazy(async () => {
    try {
      return await loader()
    } catch (err) {
      if (isChunkLoadError(err) && tryReloadForUpdate()) {
        // Keep Suspense pending cleanly while the browser reloads the fresh version.
        return await new Promise<{ default: T }>(() => undefined)
      }
      throw err
    }
  })
}

interface Props {
  children: ReactNode
  /** When this key changes (e.g. route navigation), any caught error resets automatically. */
  resetKey?: string
  /** Optional "Back to Notes" handler for screen-level boundaries. */
  onGoHome?: () => void
}

interface State {
  error: Error | null
}

export class ErrorBoundary extends Component<Props, State> {
  state: State = { error: null }

  static getDerivedStateFromError(error: Error): State {
    return { error }
  }

  componentDidCatch(error: Error, info: ErrorInfo) {
    console.error('MyKeep render error:', error, info.componentStack)
    if (isChunkLoadError(error)) tryReloadForUpdate()
  }

  componentDidUpdate(prevProps: Props) {
    if (this.state.error && prevProps.resetKey !== this.props.resetKey) {
      this.setState({ error: null })
    }
  }

  render() {
    const err = this.state.error
    if (!err) return this.props.children
    const chunk = isChunkLoadError(err)
    return (
      <div className="panel" role="alert" data-testid="error-boundary" style={{ maxWidth: 520, margin: '28px auto', padding: 24 }}>
        <h2 className="page-title" style={{ fontSize: 22, marginTop: 0 }}>
          {chunk ? 'MyKeep was just updated' : 'Something went wrong on this screen'}
        </h2>
        <p className="muted" style={{ marginTop: 8 }}>
          {chunk
            ? 'A newer version of MyKeep is ready. Reload to load the latest files — your notes are safe on this device.'
            : (err.message || 'An unexpected error occurred while rendering this view. Your notes are safe.')}
        </p>
        <div className="row" style={{ gap: 10, marginTop: 16, flexWrap: 'wrap' }}>
          <button type="button" className="btn primary" data-testid="error-reload" onClick={() => window.location.reload()}>
            Reload MyKeep
          </button>
          {this.props.onGoHome && (
            <button type="button" className="btn" data-testid="error-go-home" onClick={() => { this.setState({ error: null }); this.props.onGoHome?.() }}>
              Back to Notes
            </button>
          )}
        </div>
      </div>
    )
  }
}
