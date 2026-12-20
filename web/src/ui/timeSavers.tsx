// Web UI for the time savers: quick switcher, keyboard shortcut list, read aloud, install,
// web clipper and the daily note. Logic shared with Android lives in domain/timeSavers.ts.
import { useEffect, useMemo, useRef, useState } from 'react'
import * as store from '../store'
import { isPrivate, type Note } from '../model'
import { rankForSwitcher, readAloudChunks } from '../domain/timeSavers'
import { Dialog, copyText, openNote } from './common'
import { Icon } from './Icon'
import { commandsFirst, commandsOnly, searchCommands } from '../commands'
import { CommandRowBody } from './SearchEverywhere'

// ---------------- Quick switcher (Ctrl+K) ----------------
export function QuickSwitcher({ onClose, onCreate, onRun, initial = '', ai = false }: { onClose: () => void; onCreate: (title: string) => void; onRun: (id: string) => void; initial?: string; ai?: boolean }) {
  const notes = store.useNotes()
  const [q, setQ] = useState(initial)
  const [sel, setSel] = useState(0)
  const only = commandsOnly(q)
  const hits = useMemo(() => (only ? [] : rankForSwitcher(notes, q)), [notes, q, only])
  const commands = useMemo(() => (q.trim() ? searchCommands(q, { ai, limit: only ? 50 : 5 }) : []), [q, ai, only])
  // Commands go first when one matches well or no note title has the text; otherwise after the notes.
  const cmdFirst = only || commandsFirst(q, commands, hits.map((h) => h.note.title))
  const noteBase = cmdFirst ? commands.length : 0
  const cmdBase = cmdFirst ? 0 : hits.length
  const listRef = useRef<HTMLDivElement>(null)
  const canCreate = !only && q.trim().length > 0
  const total = hits.length + commands.length + (canCreate ? 1 : 0)
  useEffect(() => { setSel(0) }, [q])
  useEffect(() => { listRef.current?.querySelector<HTMLElement>(`[data-index="${sel}"]`)?.scrollIntoView({ block: 'nearest' }) }, [sel])
  const choose = (i: number) => {
    onClose()
    if (i >= noteBase && i < noteBase + hits.length) openNote(hits[i - noteBase].note.id)
    else if (i >= cmdBase && i < cmdBase + commands.length) onRun(commands[i - cmdBase].id)
    else if (canCreate) onCreate(q.trim())
  }
  const createIndex = hits.length + commands.length
  return (
    <Dialog title={only ? 'Find a command' : 'Jump to a note or command'} onClose={onClose} testId="quick-switcher">
      <input className="input" autoFocus placeholder="Type a few letters of a note, or > for commands…" value={q} aria-label="Find a note or command" data-testid="switcher-input"
        role="combobox" aria-expanded="true" aria-controls="switcher-list" aria-activedescendant={total ? `switcher-${sel}` : undefined}
        onChange={(e) => setQ(e.target.value)}
        onKeyDown={(e) => {
          if (e.key === 'ArrowDown') { e.preventDefault(); setSel((s) => (total ? (s + 1) % total : 0)) }
          else if (e.key === 'ArrowUp') { e.preventDefault(); setSel((s) => (total ? (s - 1 + total) % total : 0)) }
          else if (e.key === 'Enter') { e.preventDefault(); if (total) choose(sel) }
        }} />
      <div className="switcher-list" id="switcher-list" role="listbox" ref={listRef} aria-label="Notes and commands">
        {(() => {
          const noteRows = hits.length > 0 && (
            <div key="notes" role="presentation">
              {q.trim() && <div className="se-section" role="presentation">Notes</div>}
              {hits.map((h, j) => <SwitcherRow key={h.note.id} n={h.note} index={noteBase + j} active={noteBase + j === sel} onPick={() => choose(noteBase + j)} onHover={() => setSel(noteBase + j)} />)}
            </div>
          )
          const commandRows = commands.length > 0 && (
            <div key="commands" role="presentation">
              <div className="se-section" role="presentation">Commands</div>
              {commands.map((c, j) => {
                const i = cmdBase + j
                return (
                  <button key={c.id} type="button" role="option" id={`switcher-${i}`} data-index={i} aria-selected={sel === i} data-testid="switcher-command"
                    className={`switcher-row command-row${sel === i ? ' on' : ''}`} onClick={() => choose(i)} onMouseMove={() => setSel(i)}>
                    <CommandRowBody c={c} />
                  </button>
                )
              })}
            </div>
          )
          return cmdFirst ? [commandRows, noteRows] : [noteRows, commandRows]
        })()}
        {canCreate && (
          <button type="button" role="option" id={`switcher-${createIndex}`} data-index={createIndex} aria-selected={sel === createIndex}
            className={`switcher-row${sel === createIndex ? ' on' : ''}`} onClick={() => choose(createIndex)} onMouseMove={() => setSel(createIndex)}>
            <Icon name="add" size={20} /><span className="grow">Create note “{q.trim()}”</span>
          </button>
        )}
        {!hits.length && !commands.length && !canCreate && <p className="muted small">{only ? 'Type to find a command.' : 'No notes yet.'}</p>}
      </div>
      <p className="muted small" style={{ marginBottom: 0 }}>↑ ↓ to move, Enter to open or run, Esc to close. Ctrl+K opens this anywhere; Ctrl+Shift+A finds a command.</p>
    </Dialog>
  )
}

function SwitcherRow({ n, index, active, onPick, onHover }: { n: Note; index: number; active: boolean; onPick: () => void; onHover: () => void }) {
  const masked = isPrivate(n) && !store.isOpen(store.getState().stored.find((x) => x.id === n.id) ?? n)
  const title = n.title.trim() || (masked ? 'Locked note' : n.body.split('\n')[0].slice(0, 60).trim() || n.checklist[0]?.text || 'Untitled note')
  const sub = masked ? '' : (n.title.trim() ? n.body.replace(/\s+/g, ' ').slice(0, 80) : '')
  const where = n.isArchived ? 'Archived' : n.isPinned ? 'Pinned' : ''
  return (
    <button type="button" role="option" id={`switcher-${index}`} data-index={index} aria-selected={active} data-testid="switcher-row"
      className={`switcher-row${active ? ' on' : ''}`} onClick={onPick} onMouseMove={onHover}>
      <Icon name={n.noteType === 'CHECKLIST' ? 'checkbox' : isPrivate(n) ? 'lock' : 'text'} size={20} />
      <span className="grow">
        <span className="title">{title}</span>
        {sub && <span className="muted small sub">{sub}</span>}
      </span>
      {where && <span className="muted small">{where}</span>}
    </button>
  )
}

// ---------------- Keyboard shortcuts ----------------
export const SHORTCUTS: { group: string; keys: [string, string][] }[] = [
  { group: 'Anywhere', keys: [['Ctrl + K', 'Jump to a note'], ['Ctrl + Shift + A', 'Find a command (screens, actions, settings)'], ['Ctrl + J', 'AI assistant (or add an AI key)'], ['?', 'Show these shortcuts']] },
  {
    group: 'Notes list', keys: [
      ['c', 'New note'], ['l', 'New checklist'], ['t', "Today's daily note"], ['/', 'Search notes and commands'],
      ['j / k', 'Next / previous note'], ['Enter', 'Open the note'], ['x', 'Select the note'],
      ['e', 'Archive (selected or focused)'], ['f', 'Pin or unpin'], ['#', 'Move to Trash'], ['Esc', 'Clear the selection'],
    ],
  },
  {
    group: 'Open note', keys: [
      ['i  or  Ctrl + Enter', 'Edit (READ mode)'], ['Esc  or  Ctrl + Enter', 'Back to READ, then close'],
      ['p', 'Pin or unpin (READ mode)'], ['a', 'Archive (READ mode)'], ['#', 'Move to Trash (READ mode)'], ['s', 'Read aloud (READ mode)'],
      ['Ctrl + Shift + 8', 'Tick or untick the list item you are in'], ['Alt + ↑ / ↓', 'Move a list item'], ['Tab / Shift + Tab', 'Indent a list item'],
      ['Ctrl + Z / Ctrl + Shift + Z', 'Undo / redo'], ['Ctrl + S', 'Save a version now'],
    ],
  },
]

export function ShortcutsDialog({ onClose }: { onClose: () => void }) {
  const mac = /Mac|iPhone|iPad/.test(navigator.platform)
  return (
    <Dialog title="Keyboard shortcuts" onClose={onClose} wide testId="shortcuts-dialog">
      {SHORTCUTS.map((g) => (
        <section key={g.group}>
          <h3 style={{ margin: '8px 0 4px' }}>{g.group}</h3>
          <table className="shortcuts"><tbody>
            {g.keys.map(([k, what]) => (
              <tr key={k + what}><td><kbd>{mac ? k.replace(/Ctrl/g, '⌘') : k}</kbd></td><td>{what}</td></tr>
            ))}
          </tbody></table>
        </section>
      ))}
    </Dialog>
  )
}

// ---------------- Read aloud ----------------
type SpeechState = 'idle' | 'playing' | 'paused'
const RATES = [1, 1.25, 1.5, 0.85]

export function readAloudSupported(): boolean {
  return typeof window !== 'undefined' && 'speechSynthesis' in window && typeof SpeechSynthesisUtterance !== 'undefined'
}

/** Reads a note aloud with the browser's speech synthesis, piece by piece. */
export function useReadAloud() {
  const [state, setState] = useState<SpeechState>('idle')
  const [rate, setRate] = useState(1)
  const run = useRef(0)
  const stop = () => {
    run.current++
    if (readAloudSupported()) window.speechSynthesis.cancel()
    setState('idle')
  }
  useEffect(() => () => { if (readAloudSupported()) window.speechSynthesis.cancel() }, [])
  const start = (n: Note, r = rate) => {
    if (!readAloudSupported()) { store.toast("This browser can't read aloud"); return }
    const chunks = readAloudChunks(n)
    if (!chunks.length) { store.toast('Nothing to read in this note'); return }
    window.speechSynthesis.cancel()
    const id = ++run.current
    chunks.forEach((text, i) => {
      const u = new SpeechSynthesisUtterance(text)
      u.rate = r
      if (i === chunks.length - 1) u.onend = () => { if (run.current === id) setState('idle') }
      u.onerror = () => { if (run.current === id && i === chunks.length - 1) setState('idle') }
      window.speechSynthesis.speak(u)
    })
    setState('playing')
  }
  return {
    state, rate, start, stop,
    pause: () => { window.speechSynthesis.pause(); setState('paused') },
    resume: () => { window.speechSynthesis.resume(); setState('playing') },
    cycleRate: (n: Note) => { const next = RATES[(RATES.indexOf(rate) + 1) % RATES.length]; setRate(next); if (state !== 'idle') start(n, next) },
  }
}

export function ReadAloudBar({ speech, note }: { speech: ReturnType<typeof useReadAloud>; note: Note }) {
  if (speech.state === 'idle') return null
  return (
    <div className="read-aloud" role="region" aria-label="Read aloud" data-testid="read-aloud-bar">
      <Icon name="volume" size={20} />
      <span className="grow">{speech.state === 'paused' ? 'Paused' : 'Reading aloud…'}</span>
      <button type="button" className="chip" aria-label="Reading speed" onClick={() => speech.cycleRate(note)}>{speech.rate}×</button>
      {speech.state === 'playing'
        ? <button type="button" className="icon-btn sm" aria-label="Pause reading" onClick={speech.pause}><Icon name="pause" size={20} /></button>
        : <button type="button" className="icon-btn sm" aria-label="Resume reading" onClick={speech.resume}><Icon name="play" size={20} /></button>}
      <button type="button" className="icon-btn sm" aria-label="Stop reading" onClick={speech.stop}><Icon name="stop" size={20} /></button>
    </div>
  )
}

// ---------------- Install the web app ----------------
interface InstallPromptEvent extends Event { prompt: () => Promise<void>; userChoice: Promise<{ outcome: string }> }
let deferredPrompt: InstallPromptEvent | null = null
const installListeners = new Set<() => void>()
if (typeof window !== 'undefined') {
  window.addEventListener('beforeinstallprompt', (e) => { e.preventDefault(); deferredPrompt = e as InstallPromptEvent; installListeners.forEach((l) => l()) })
  window.addEventListener('appinstalled', () => { deferredPrompt = null; installListeners.forEach((l) => l()); store.toast('MyKeep is installed. Open it from your apps.') })
}

export function isInstalled(): boolean {
  return typeof matchMedia !== 'undefined' && (matchMedia('(display-mode: standalone)').matches || matchMedia('(display-mode: window-controls-overlay)').matches)
}

export function useInstall() {
  const [, force] = useState(0)
  useEffect(() => { const l = () => force((x) => x + 1); installListeners.add(l); return () => { installListeners.delete(l) } }, [])
  return {
    canPrompt: !!deferredPrompt,
    installed: isInstalled(),
    install: async () => {
      if (!deferredPrompt) return false
      const p = deferredPrompt
      deferredPrompt = null
      await p.prompt()
      const choice = await p.userChoice.catch(() => ({ outcome: 'dismissed' }))
      force((x) => x + 1)
      return choice.outcome === 'accepted'
    },
  }
}

export function InstallPanel() {
  const inst = useInstall()
  const ua = navigator.userAgent
  const how = /iPhone|iPad/.test(ua) ? 'In Safari, tap Share, then “Add to Home Screen”.'
    : /Firefox/.test(ua) ? 'Firefox on computers cannot install web apps; use Chrome, Edge or Safari, or keep MyKeep as a pinned tab.'
    : /Safari/.test(ua) && !/Chrome/.test(ua) ? 'In Safari on a Mac, choose File › Add to Dock.'
    : 'Use the install icon at the right of the address bar, or the browser menu › “Install MyKeep”.'
  return (
    <div className="panel" data-testid="install-panel">
      <h3>Install the app</h3>
      <p className="muted small">Installed, MyKeep opens in its own window like a desktop app, starts from your dock or Start menu, and works offline. Your notes stay in this browser and sync with your phone as before.</p>
      {inst.installed ? <p><Icon name="check" size={18} /> Installed. You are using the app now.</p>
        : inst.canPrompt ? <button type="button" className="btn primary" data-testid="install-button" onClick={() => void inst.install()}><Icon name="install" size={18} /><span>Install MyKeep</span></button>
        : <p className="small">{how}</p>}
    </div>
  )
}

// ---------------- Web clipper ----------------
export function clipperBookmarklet(appUrl: string): string {
  const code = `(()=>{const s=String(getSelection()||'').trim().slice(0,6000);`
    + `const u=${JSON.stringify(appUrl)}+'?clip=1&title='+encodeURIComponent(document.title)+'&text='+encodeURIComponent(s)+'&url='+encodeURIComponent(location.href);`
    + `if(!window.open(u,'mykeep_clip','width=520,height=760'))location.href=u})()`
  return 'javascript:' + encodeURI(code).replace(/#/g, '%23')
}

export function ClipperPanel() {
  const appUrl = location.origin + import.meta.env.BASE_URL
  const href = clipperBookmarklet(appUrl)
  const linkRef = useRef<HTMLAnchorElement>(null)
  // React blocks javascript: links in JSX, so the bookmarklet's address is set directly.
  useEffect(() => { linkRef.current?.setAttribute('href', href) }, [href])
  return (
    <div className="panel" data-testid="clipper-panel">
      <h3>Web clipper</h3>
      <p className="muted small">Drag this button to your bookmarks bar. On any web page, click it to save the page (and any text you selected) as a new note.</p>
      <p><a ref={linkRef} className="btn primary" data-testid="clipper-link" draggable onClick={(e) => { e.preventDefault(); store.toast('Drag the button to your bookmarks bar, then click it on any page') }}>
        <Icon name="bookmark" size={18} /><span>Save to MyKeep</span>
      </a></p>
      <p className="row"><button type="button" className="btn text" onClick={() => void copyText(href, 'Bookmarklet copied. Paste it as the address of a new bookmark.')}>Copy the bookmarklet instead</button></p>
      <p className="muted small" data-testid="extension-info">Prefer a browser extension? The MyKeep clipper for Chrome and Edge also saves links, images and screenshots, and shows your notes in the side panel. <a href="https://github.com/ddastoor/MyKeep/releases/latest" target="_blank" rel="noopener noreferrer">Download it from the latest release</a> (computers only).</p>
      <p className="muted small">On your phone, use Share › MyKeep from any app, or select text and choose “Save to MyKeep”.</p>
    </div>
  )
}
