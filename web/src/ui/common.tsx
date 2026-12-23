import { useEffect, useLayoutEffect, useRef, useState, type KeyboardEvent as ReactKeyboardEvent, type ReactNode } from 'react'
import { createPortal } from 'react-dom'
import { Icon } from './Icon'
import * as store from '../store'

// ---------------- Routing (hash based, so GitHub Pages needs no rewrites) ----------------
export interface Route { path: string[]; note: string | null; params: URLSearchParams }
function parseHash(hash: string): Route {
  const [p, q] = hash.replace(/^#\/?/, '').split('?')
  const params = new URLSearchParams(q ?? '')
  const note = params.get('note')
  return { path: p.split('/').filter(Boolean).map(decodeURIComponent), note, params }
}
export function useRoute(): Route {
  const [hash, setHash] = useState(location.hash)
  useEffect(() => {
    const on = () => setHash(location.hash)
    window.addEventListener('hashchange', on)
    return () => window.removeEventListener('hashchange', on)
  }, [])
  return parseHash(hash)
}
/** The screen in the address bar right now, which can be ahead of [useRoute] until the next render. */
export const currentView = () => parseHash(location.hash).path[0] ?? 'notes'
export function go(path: string) {
  location.hash = '#/' + path.replace(/^\//, '')
}
/** Notes created by "Take a note" open in EDIT mode, and are discarded if left empty. */
export const freshNotes = new Set<string>()
/** Notes opened immediately after appending from the capture bar scroll to their newly added content. */
export const pendingScrollBottom = new Set<string>()

/** Opens a note over the current screen; Back closes it. */
export function openNote(id: string, opts?: { scrollToBottom?: boolean }) {
  if (opts?.scrollToBottom) pendingScrollBottom.add(id)
  const { path } = parseHash(location.hash)
  const url = '#/' + path.map(encodeURIComponent).join('/') + '?note=' + encodeURIComponent(id)
  if (parseHash(location.hash).note) history.replaceState(history.state, '', url)
  else history.pushState({ mykeepOpened: true }, '', url)
  window.dispatchEvent(new HashChangeEvent('hashchange'))
}
export function closeNote() {
  const { path, note } = parseHash(location.hash)
  if (!note) return
  if (history.state?.mykeepOpened) history.back()
  else {
    history.replaceState(null, '', '#/' + path.map(encodeURIComponent).join('/'))
    window.dispatchEvent(new HashChangeEvent('hashchange'))
  }
}

export function useMediaQuery(q: string): boolean {
  const [m, setM] = useState(() => matchMedia(q).matches)
  useEffect(() => {
    const mq = matchMedia(q)
    const on = () => setM(mq.matches)
    mq.addEventListener('change', on)
    return () => mq.removeEventListener('change', on)
  }, [q])
  return m
}

// ---------------- Dialog ----------------
export function Dialog({ title, onClose, children, footer, wide, testId }: {
  title: ReactNode
  onClose: () => void
  children: ReactNode
  footer?: ReactNode
  wide?: boolean
  testId?: string
}) {
  const ref = useRef<HTMLDivElement>(null)
  // The latest onClose, so a parent passing a new function on every render doesn't re-run the
  // focus effect below. Re-running it moved focus out of the dialog and back on every render,
  // which with a field that saves on blur became an endless loop and froze the page.
  const close = useRef(onClose)
  close.current = onClose
  useEffect(() => {
    const prev = document.activeElement as HTMLElement | null
    const first = ref.current?.querySelector<HTMLElement>('[autofocus], input, textarea, select, button:not([aria-label="Close"])')
    first?.focus()
    const onKey = (e: KeyboardEvent) => {
      if (e.key !== 'Escape') return
      const modals = document.querySelectorAll('[aria-modal="true"]')
      if (modals.length && modals[modals.length - 1] !== ref.current) return
      e.stopPropagation()
      close.current()
    }
    window.addEventListener('keydown', onKey, true)
    return () => { window.removeEventListener('keydown', onKey, true); prev?.focus?.() }
  }, [])
  return createPortal(
    <div className="dialog-wrap" onMouseDown={(e) => { if (e.target === e.currentTarget) onClose() }}>
      <div className={`dialog${wide ? ' wide' : ''}`} role="dialog" aria-modal="true" aria-label={typeof title === 'string' ? title : undefined} ref={ref} data-testid={testId}>
        <header>
          <h2>{title}</h2>
          <button type="button" className="icon-btn" aria-label="Close" onClick={onClose}><Icon name="close" /></button>
        </header>
        <div className="dialog-body">{children}</div>
        {footer && <footer>{footer}</footer>}
      </div>
    </div>,
    document.body,
  )
}

// ---------------- Menu ----------------
export interface MenuItem { label: string; icon?: string; onClick: () => void; danger?: boolean; divider?: boolean; testId?: string }

export function Menu({ anchor, items, onClose }: { anchor: HTMLElement; items: MenuItem[]; onClose: () => void }) {
  const ref = useRef<HTMLDivElement>(null)
  const [pos, setPos] = useState<{ top: number; left: number }>({ top: -9999, left: -9999 })
  useLayoutEffect(() => {
    const r = anchor.getBoundingClientRect()
    const m = ref.current!.getBoundingClientRect()
    const left = Math.max(8, Math.min(r.right - m.width, window.innerWidth - m.width - 8))
    let top = r.bottom + 4
    if (top + m.height > window.innerHeight - 8) top = Math.max(8, r.top - m.height - 4)
    setPos({ top, left })
    ref.current?.querySelector<HTMLElement>('button')?.focus()
  }, [anchor])
  useEffect(() => {
    const onDown = (e: MouseEvent) => { if (!ref.current?.contains(e.target as Node)) onClose() }
    const onKey = (e: KeyboardEvent) => {
      if (e.key === 'Escape') { e.stopPropagation(); onClose() }
      if (e.key === 'ArrowDown' || e.key === 'ArrowUp') {
        e.preventDefault()
        const bs = [...ref.current!.querySelectorAll<HTMLElement>('button')]
        const i = bs.indexOf(document.activeElement as HTMLElement)
        bs[(i + (e.key === 'ArrowDown' ? 1 : bs.length - 1)) % bs.length]?.focus()
      }
    }
    setTimeout(() => window.addEventListener('mousedown', onDown), 0)
    window.addEventListener('keydown', onKey, true)
    window.addEventListener('resize', onClose)
    return () => { window.removeEventListener('mousedown', onDown); window.removeEventListener('keydown', onKey, true); window.removeEventListener('resize', onClose) }
  }, [onClose])
  return createPortal(
    <div className="menu" role="menu" ref={ref} style={pos}>
      {items.map((it, i) => (
        <div key={i}>
          {it.divider && <hr />}
          <button type="button" role="menuitem" className={it.danger ? 'danger' : ''} data-testid={it.testId} onClick={() => { onClose(); it.onClick() }}>
            {it.icon && <Icon name={it.icon} size={20} />}
            <span>{it.label}</span>
          </button>
        </div>
      ))}
    </div>,
    document.body,
  )
}

export function useMenu() {
  const [menu, setMenu] = useState<{ anchor: HTMLElement; items: MenuItem[] } | null>(null)
  return {
    open: (anchor: HTMLElement, items: MenuItem[]) => setMenu({ anchor, items }),
    node: menu ? <Menu anchor={menu.anchor} items={menu.items} onClose={() => setMenu(null)} /> : null,
  }
}

// ---------------- Toasts ----------------
export function Toasts() {
  const toasts = store.useStore((s) => s.toasts)
  return (
    <div className="toasts" aria-live="polite">
      {toasts.map((t) => (
        <div key={t.id} className="toast" role="status">
          <span>{t.message}</span>
          {t.action && <button type="button" className="btn text" onClick={() => { store.dismissToast(t.id); t.action!.run() }}>{t.action.label}</button>}
          <button type="button" className="icon-btn sm" aria-label="Dismiss" style={{ color: 'inherit' }} onClick={() => store.dismissToast(t.id)}><Icon name="close" size={18} /></button>
        </div>
      ))}
    </div>
  )
}

// ---------------- Misc ----------------
/** For a <label> that wraps a hidden file input: Enter or Space opens the file picker, like a button. */
export function keyOpensFilePicker(e: ReactKeyboardEvent<HTMLElement>) {
  if (e.key !== 'Enter' && e.key !== ' ') return
  e.preventDefault()
  e.currentTarget.querySelector('input')?.click()
}

export function VersionChip() {
  const v = __APP_VERSION__
  const url = `https://github.com/${__GITHUB_REPO__}/releases/download/v${v}/MyKeep-v${v}.apk`
  return (
    <a className="version-chip" href={url} target="_blank" rel="noopener noreferrer" data-testid="app-version-link"
      title={`Version ${v}. Downloads the Android APK for this version from GitHub.`}
      aria-label={`v${v}: opens the Android APK download for this version on GitHub`}>
      v{v}
    </a>
  )
}

export function formatWhen(ms: number): string {
  const d = new Date(ms)
  const now = new Date()
  const sameDay = d.toDateString() === now.toDateString()
  const tomorrow = new Date(now.getTime() + 86_400_000).toDateString() === d.toDateString()
  const time = d.toLocaleTimeString([], { hour: 'numeric', minute: '2-digit' })
  if (sameDay) return `Today, ${time}`
  if (tomorrow) return `Tomorrow, ${time}`
  return d.toLocaleDateString([], { month: 'short', day: 'numeric', year: d.getFullYear() !== now.getFullYear() ? 'numeric' : undefined }) + `, ${time}`
}

export function formatDuration(ms: number): string {
  const s = Math.round(ms / 1000)
  return `${Math.floor(s / 60)}:${String(s % 60).padStart(2, '0')}`
}

export function useObjectUrl(attId: string | null, fallbackMime?: string): string | null {
  const [entry, setEntry] = useState<{ key: string; url: string } | null>(null)
  const rev = store.useStore((s) => s.blobRevision)
  const key = attId ? `${attId}|${fallbackMime ?? ''}` : ''
  useEffect(() => {
    let live = true
    if (!attId) return
    if (entry?.key === key) return
    store.attachmentUrl(attId, fallbackMime).then((u) => {
      if (live && u) setEntry({ key, url: u })
    })
    return () => { live = false }
  }, [attId, fallbackMime, key, rev, entry])
  return entry?.key === key ? entry.url : null
}

export async function copyText(text: string, what = 'Copied to clipboard') {
  try {
    await navigator.clipboard.writeText(text)
    store.toast(what)
  } catch {
    store.toast("Couldn't copy. Your browser blocked clipboard access.")
  }
}

/** A textarea that grows with its content, so the page scrolls instead of the field. */
export function useAutoGrow(ref: React.RefObject<HTMLTextAreaElement | null>, value: string) {
  useLayoutEffect(() => {
    const el = ref.current
    if (!el) return
    const fit = () => {
      el.style.height = '0px'
      el.style.height = el.scrollHeight + 'px'
    }
    fit()
    if (typeof ResizeObserver === 'undefined') return
    let lastWidth = el.clientWidth
    const ro = new ResizeObserver(() => {
      if (el.clientWidth !== lastWidth) {
        lastWidth = el.clientWidth
        fit()
      }
    })
    ro.observe(el)
    return () => ro.disconnect()
  }, [ref, value])
}

/** An in-app yes/no question, used instead of the browser's confirm(). */
export function ConfirmDialog({ title, message, confirmLabel, danger, onConfirm, onClose }: {
  title: string
  message: ReactNode
  confirmLabel: string
  danger?: boolean
  onConfirm: () => void
  onClose: () => void
}) {
  return (
    <Dialog title={title} onClose={onClose} testId="confirm-dialog" footer={<>
      <button type="button" className="btn text" onClick={onClose}>Cancel</button>
      <button type="button" className={`btn ${danger ? 'danger' : 'primary'}`} data-testid="confirm-ok" onClick={() => { onConfirm(); onClose() }}>{confirmLabel}</button>
    </>}>
      <p>{message}</p>
    </Dialog>
  )
}
