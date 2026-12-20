// The search bar's drop-down, like IntelliJ's Search Everywhere: matching commands (screens, create
// actions, tools and settings) with their shortcuts, matching notes, and the usual search suggestions.
// ↑ ↓ move through every row, Enter runs or opens the highlighted one, "> " searches commands only.
import { useEffect, useMemo, useRef, useState, type KeyboardEvent, type ReactNode } from 'react'
import * as store from '../store'
import * as prefsStore from '../insightsStore'
import { Icon } from './Icon'
import { openNote } from './common'
import { searchSuggestions } from '../domain/insights'
import { rankForSwitcher } from '../domain/timeSavers'
import { commandsOnly, searchCommands, stripCommandPrefix, type AppCommand } from '../commands'
import { isPrivate } from '../model'

export const GROUP_ICON: Record<string, string> = {
  Create: 'add', 'Go to': 'chevron_right', Tools: 'jump', Settings: 'settings', Help: 'info', 'Ask AI': 'sparkle',
}

export function shortcutLabel(k: string): string {
  return /Mac|iPhone|iPad/.test(navigator.platform) ? k.replace(/Ctrl\+/g, '⌘') : k
}

interface Row { key: string; section: string; run: () => void; node: (active: boolean) => ReactNode }

/** A command row, shared by the search bar and Ctrl+K. */
export function CommandRowBody({ c }: { c: AppCommand }) {
  return (
    <>
      <span className="cmd-icon" aria-hidden="true"><Icon name={GROUP_ICON[c.group] ?? 'chevron_right'} size={16} /></span>
      <span className="grow"><span className="title">{c.title}</span></span>
      <span className="cmd-group" title="Command">{c.group === 'Ask AI' ? 'Ask AI' : `${c.group} · command`}</span>
      {c.shortcut && <kbd>{shortcutLabel(c.shortcut)}</kbd>}
    </>
  )
}

/**
 * The rows and keyboard handling for the search bar. [onRun] runs a command id; [onPick] applies a
 * search suggestion. Returns the drop-down and a key handler for the input.
 */
export function useSearchEverywhere({ query, open, ai, onRun, onPick, onClose }: {
  query: string; open: boolean; ai: boolean
  onRun: (id: string) => void; onPick: (q: string) => void; onClose: () => void
}) {
  const notes = store.useNotes()
  const tags = store.useStore((s) => s.tags)
  const prefs = prefsStore.usePrefs()
  const only = commandsOnly(query)
  const q = stripCommandPrefix(query).trim()
  const commands = useMemo(() => searchCommands(query, { ai, limit: only ? 50 : 6 }), [query, ai, only])
  const noteHits = useMemo(() => (only || !q ? [] : rankForSwitcher(notes.filter((n) => !n.isTrashed), q, Date.now(), 5)), [notes, q, only])
  const suggestions = useMemo(() => (only ? [] : searchSuggestions(query, notes, tags, prefs.recentSearches, q ? 4 : 8)), [only, query, notes, tags, prefs.recentSearches])
  const [sel, setSel] = useState(-1)
  useEffect(() => { setSel(only ? 0 : -1) }, [query, only])
  const listRef = useRef<HTMLDivElement>(null)
  useEffect(() => { listRef.current?.querySelector<HTMLElement>(`[data-index="${sel}"]`)?.scrollIntoView({ block: 'nearest' }) }, [sel])

  const suggestIcon = { recent: 'history', tag: 'label', title: 'text', word: 'search' } as const
  const rows: Row[] = [
    ...commands.map((c): Row => ({ key: 'c:' + c.id, section: 'Commands', run: () => onRun(c.id), node: () => <CommandRowBody c={c} /> })),
    ...noteHits.map(({ note: n }): Row => {
      const masked = isPrivate(n) && !store.isOpen(store.getState().stored.find((x) => x.id === n.id) ?? n)
      const title = n.title.trim() || (masked ? 'Locked note' : n.body.split('\n')[0].slice(0, 60).trim() || n.checklist[0]?.text || 'Untitled note')
      return {
        key: 'n:' + n.id, section: 'Notes', run: () => { onClose(); openNote(n.id) },
        node: () => <><Icon name={n.noteType === 'CHECKLIST' ? 'checkbox' : isPrivate(n) ? 'lock' : 'text'} size={18} /><span className="grow"><span className="title">{title}</span></span>{n.isArchived && <span className="muted small">Archived</span>}</>,
      }
    }),
    ...suggestions.filter((s) => !(s.kind === 'title' && noteHits.length)).map((s): Row => ({
      key: 's:' + s.kind + s.text, section: q ? 'Search for' : 'Recent searches', run: () => { onPick(s.text); onClose() },
      node: () => <><Icon name={suggestIcon[s.kind]} size={18} /><span className="grow"><span className="title">{s.text}</span></span></>,
    })),
  ]

  /** Handles ↑ ↓ Enter; true when it used the key. */
  const onKeyDown = (e: KeyboardEvent<HTMLInputElement>): boolean => {
    if (!open || !rows.length) return false
    if (e.key === 'ArrowDown') { e.preventDefault(); setSel((s) => Math.min(s + 1, rows.length - 1)); return true }
    if (e.key === 'ArrowUp') { e.preventDefault(); setSel((s) => Math.max(s - 1, -1)); return true }
    if (e.key === 'Enter' && sel >= 0 && sel < rows.length) { e.preventDefault(); rows[sel].run(); return true }
    return false
  }

  const dropdown = open && (rows.length > 0 || q || only) ? (
    <div className="suggest search-suggest search-everywhere" role="listbox" id="search-everywhere" data-testid="search-suggestions" ref={listRef} onMouseDown={(e) => e.preventDefault()}>
      {rows.map((r, i) => (
        <div key={r.key} role="presentation">
          {(i === 0 || rows[i - 1].section !== r.section) && <div className="se-section" role="presentation">{r.section}</div>}
          <button type="button" role="option" id={`se-${i}`} data-index={i} aria-selected={i === sel} data-testid={r.section === 'Commands' ? 'command-row' : r.section === 'Notes' ? 'search-note-row' : undefined}
            className={`switcher-row${r.section === 'Commands' ? ' command-row' : ''}${i === sel ? ' on' : ''}`} onClick={r.run} onMouseMove={() => setSel(i)}>
            {r.node(i === sel)}
          </button>
        </div>
      ))}
      {only && !commands.length && <p className="muted small" style={{ margin: '6px 10px' }}>No command matches “{q}”.</p>}
      {prefs.recentSearches.length > 0 && !query && <button type="button" className="btn text sm" onClick={() => void prefsStore.updatePrefs({ recentSearches: [] })}>Clear recent searches</button>}
      <p className="muted small" style={{ margin: '6px 10px' }}><span className="se-keys">↑ ↓ and Enter to run a command or open a note. </span>Type &gt; for commands only. "quotes" for an exact phrase, in:all to include Archive and Trash. <a href={`#/ask?q=${encodeURIComponent(q)}`}>Ask MyKeep</a></p>
    </div>
  ) : null

  return { dropdown, onKeyDown, activeId: sel >= 0 ? `se-${sel}` : undefined }
}
