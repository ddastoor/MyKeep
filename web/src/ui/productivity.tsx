// Everyday productivity UI (1:1 with Android's ProductivityScreens.kt):
//  1. OpenTasksScreen        — interactive cross-note inbox of all open checklist & Markdown tasks.
//  2. QuickMathBar           — inline calculator & unit conversion suggestion chip.
//  3. FocusTimerBar          — quiet Pomodoro / countdown timer inside the note editor.
//  4. ReferencePickerDialog  — searchable picker for pinning a second note side by side.
//  5. ReferencePane          — scrollable read-only reference note pane.
//  6. TextCleanupDialog      — one-tap sort, deduplicate, blank-line, list style & case cleanup.
//  7. copyFormattedNote      — copies styled HTML + plain text for Gmail / Docs / Word / Slack.
import { useEffect, useMemo, useRef, useState } from 'react'
import * as store from '../store'
import { isPrivate, sortedChecklist, type Note } from '../model'
import {
  FOCUS_PRESETS,
  changeCase,
  cleanBlankLines,
  convertListStyle,
  deduplicateLines,
  extractOpenTasks,
  filterOpenTasks,
  formatCountdown,
  groupTasksByNote,
  noteToRichHtml,
  noteToRichPlainText,
  sortLines,
  tickMarkdownTaskLine,
  type ListStyle,
  type MathResult,
  type OpenTask,
} from '../domain/productivity'
import { Icon } from './Icon'
import { Markdown } from './Markdown'
import { Dialog, openNote } from './common'

// =============================================================================
// 1. All Open Tasks Inbox Screen
// =============================================================================

export function OpenTasksScreen() {
  const s = store.useStore((x) => x)
  const notes = store.displayNotes(s)
  const [query, setQuery] = useState('')
  const [selectedTag, setSelectedTag] = useState<string | null>(null)

  const allTasks = useMemo(() => extractOpenTasks(notes), [notes])
  const activeTagIds = useMemo(() => new Set(allTasks.flatMap((t) => t.tagIds)), [allTasks])
  const filterTags = useMemo(
    () => s.tags.filter((t) => activeTagIds.has(t.id)).sort((a, b) => a.name.localeCompare(b.name)),
    [s.tags, activeTagIds],
  )
  const tagScope = useMemo(() => (selectedTag ? store.descendantIds(selectedTag, s.tags) : null), [selectedTag, s.tags])
  const visible = useMemo(() => filterOpenTasks(allTasks, query, tagScope), [allTasks, query, tagScope])
  const groups = useMemo(() => groupTasksByNote(visible), [visible])

  const tickTask = async (task: OpenTask) => {
    const live = store.noteById(task.noteId)
    if (!live || live.isTrashed || isPrivate(live)) return
    const prev = live
    let next: Note
    if (task.kind === 'CHECKLIST' && task.itemId) {
      next = {
        ...live,
        checklist: live.checklist.map((c) => (c.id === task.itemId ? { ...c, isChecked: true } : c)),
      }
    } else if (task.kind === 'MARKDOWN' && task.lineIndex != null) {
      next = { ...live, body: tickMarkdownTaskLine(live.body, task.lineIndex) }
    } else {
      return
    }
    await store.saveNote(next, { recordVersion: true, label: 'Ticked task from Open tasks' })
    store.toast(`Done: ${task.text.slice(0, 60)}`, {
      label: 'Undo',
      run: () => { void store.saveNote(prev, { recordVersion: true, label: 'Undid ticked task' }) },
    })
  }

  return (
    <div className="tasks-screen" data-testid="open-tasks-screen">
      <div className="row" style={{ justifyContent: 'space-between', flexWrap: 'wrap', gap: 8 }}>
        <div>
          <h1 className="page-title">Open tasks</h1>
          <p className="muted small" style={{ margin: '0 0 8px' }} data-testid="open-tasks-count">
            {visible.length === 0
              ? 'All caught up'
              : `${visible.length} open task${visible.length === 1 ? '' : 's'} across ${groups.length} note${groups.length === 1 ? '' : 's'}`}
          </p>
        </div>
      </div>

      <div className="tasks-controls">
        <div className="tasks-search-wrap">
          <Icon name="search" size={18} />
          <input
            type="search"
            className="input tasks-search-input"
            placeholder="Filter open tasks…"
            aria-label="Filter open tasks"
            data-testid="open-tasks-search"
            value={query}
            onChange={(e) => setQuery(e.target.value)}
          />
          {query && (
            <button type="button" className="icon-btn sm" aria-label="Clear task filter" onClick={() => setQuery('')}>
              <Icon name="close" size={16} />
            </button>
          )}
        </div>

        {filterTags.length > 0 && (
          <div className="chips" role="toolbar" aria-label="Filter tasks by tag" data-testid="open-tasks-tags">
            <button
              type="button"
              className={`chip${selectedTag === null ? ' selected' : ''}`}
              aria-pressed={selectedTag === null}
              data-testid="open-tasks-tag-all"
              onClick={() => setSelectedTag(null)}
            >
              All ({allTasks.length})
            </button>
            {filterTags.map((tag) => (
              <button
                key={tag.id}
                type="button"
                className={`chip${selectedTag === tag.id ? ' selected' : ''}`}
                aria-pressed={selectedTag === tag.id}
                data-testid={`open-tasks-tag-${tag.id}`}
                onClick={() => setSelectedTag(selectedTag === tag.id ? null : tag.id)}
              >
                {tag.name}
              </button>
            ))}
          </div>
        )}
      </div>

      {groups.length === 0 ? (
        <div className="empty" data-testid="open-tasks-empty">
          <div className="empty-icon"><Icon name="done_circle" size={38} /></div>
          <h2>{allTasks.length === 0 ? 'No open tasks' : 'No matching tasks'}</h2>
          <p className="muted">
            {allTasks.length === 0
              ? 'Unticked items from your checklists and Markdown notes appear here.'
              : 'Try clearing your search or picking another tag.'}
          </p>
        </div>
      ) : (
        <div className="tasks-groups" data-testid="open-tasks-list">
          {groups.map((g) => (
            <section key={g.noteId} className="panel task-group" data-testid="open-tasks-group">
              <header className="task-group-head">
                <button type="button" className="task-group-title" onClick={() => openNote(g.noteId)}>
                  <span>{g.noteTitle}</span>
                  <Icon name="open_in_new" size={16} />
                </button>
                <span className="task-group-count">{g.tasks.length}</span>
              </header>
              <ul className="task-group-items">
                {g.tasks.map((task) => (
                  <li key={task.key} className="task-row" data-testid="open-task-row">
                    <label className="task-row-label">
                      <input
                        type="checkbox"
                        checked={false}
                        aria-label={`Mark done: ${task.text}`}
                        data-testid="open-task-check"
                        onChange={() => void tickTask(task)}
                      />
                      <span>{task.text}</span>
                    </label>
                  </li>
                ))}
              </ul>
            </section>
          ))}
        </div>
      )}
    </div>
  )
}

// =============================================================================
// 2. Inline Quick Calculator Suggestion Bar
// =============================================================================

export function QuickMathBar({
  result,
  onInsert,
  onDismiss,
}: {
  result: MathResult
  onInsert: () => void
  onDismiss: () => void
}) {
  return (
    <div className="smart-date quick-math-bar" data-testid="quick-math-bar">
      <Icon name="sparkle" size={18} />
      <span className="quick-math-text" data-testid="quick-math-preview">
        {result.expression} = <strong>{result.formattedValue}</strong>
      </span>
      <button type="button" className="btn text" data-testid="quick-math-insert" onClick={onInsert}>Insert</button>
      <button type="button" className="icon-btn sm" aria-label="Dismiss calculation" data-testid="quick-math-dismiss" onClick={onDismiss}>
        <Icon name="close" size={18} />
      </button>
    </div>
  )
}

// =============================================================================
// 3. Built-in Focus / Pomodoro Timer Bar
// =============================================================================

function playGentleChime() {
  try {
    const AudioCtx = window.AudioContext || (window as unknown as { webkitAudioContext?: typeof AudioContext }).webkitAudioContext
    if (!AudioCtx) return
    const ctx = new AudioCtx()
    const osc = ctx.createOscillator()
    const gain = ctx.createGain()
    osc.type = 'sine'
    osc.frequency.setValueAtTime(660, ctx.currentTime)
    gain.gain.setValueAtTime(0.08, ctx.currentTime)
    gain.gain.exponentialRampToValueAtTime(0.001, ctx.currentTime + 0.6)
    osc.connect(gain)
    gain.connect(ctx.destination)
    osc.start()
    osc.stop(ctx.currentTime + 0.6)
    setTimeout(() => { void ctx.close().catch(() => undefined) }, 800)
  } catch { /* audio optional */ }
}

export function FocusTimerBar({
  onLogSession,
  onClose,
}: {
  onLogSession: (minutes: number) => void
  onClose: () => void
}) {
  const [preset, setPreset] = useState<number>(25)
  const [remaining, setRemaining] = useState<number>(25 * 60)
  const [running, setRunning] = useState(false)
  const [completed, setCompleted] = useState(false)
  const doneAnnounced = useRef(false)

  useEffect(() => {
    if (!running) return
    const id = window.setInterval(() => {
      setRemaining((prev) => {
        if (prev <= 1) {
          window.clearInterval(id)
          setRunning(false)
          setCompleted(true)
          if (!doneAnnounced.current) {
            doneAnnounced.current = true
            playGentleChime()
            store.toast(`Focus session complete (${preset} min)`)
          }
          return 0
        }
        return prev - 1
      })
    }, 1000)
    return () => window.clearInterval(id)
  }, [running, preset])

  const pickPreset = (mins: number) => {
    setPreset(mins)
    setRemaining(mins * 60)
    setRunning(false)
    setCompleted(false)
    doneAnnounced.current = false
  }

  const toggle = () => {
    if (completed) {
      setRemaining(preset * 60)
      setCompleted(false)
      doneAnnounced.current = false
      setRunning(true)
    } else {
      setRunning((r) => !r)
    }
  }

  const reset = () => {
    setRunning(false)
    setCompleted(false)
    doneAnnounced.current = false
    setRemaining(preset * 60)
  }

  return (
    <div className="focus-timer-bar" role="region" aria-label="Focus timer" data-testid="focus-timer-bar">
      <div className="focus-timer-row">
        <Icon name="alarm" size={18} />
        <span className={`focus-timer-readout${completed ? ' done' : ''}`} data-testid="focus-timer-readout">
          {completed ? `Done! (${preset} min)` : formatCountdown(remaining)}
        </span>
        <button type="button" className="btn tonal sm" data-testid="focus-timer-toggle" onClick={toggle}>
          {running ? 'Pause' : completed ? 'Restart' : 'Start'}
        </button>
        <button type="button" className="icon-btn sm" aria-label="Reset timer" title="Reset timer" data-testid="focus-timer-reset" onClick={reset}>
          <Icon name="refresh" size={18} />
        </button>
        <button type="button" className="btn text sm" data-testid="focus-timer-log" onClick={() => onLogSession(preset)}>
          Log session
        </button>
        <button type="button" className="icon-btn sm" aria-label="Close focus timer" title="Close" data-testid="focus-timer-close" onClick={onClose}>
          <Icon name="close" size={18} />
        </button>
      </div>
      <div className="focus-timer-presets" role="group" aria-label="Timer presets">
        {FOCUS_PRESETS.map((m) => (
          <button
            key={m}
            type="button"
            className={`chip${preset === m ? ' selected' : ''}`}
            aria-pressed={preset === m}
            data-testid={`focus-preset-${m}`}
            onClick={() => pickPreset(m)}
          >
            {m}m
          </button>
        ))}
      </div>
    </div>
  )
}

// =============================================================================
// 4. Side-by-Side Reference Note Picker & Pane
// =============================================================================

export function ReferencePickerDialog({
  currentId,
  onSelect,
  onClose,
}: {
  currentId: string
  onSelect: (noteId: string) => void
  onClose: () => void
}) {
  const s = store.useStore((x) => x)
  const [query, setQuery] = useState('')
  const notes = useMemo(() => {
    const q = query.trim().toLowerCase()
    return store.displayNotes(s)
      .filter((n) => n.id !== currentId && !n.isTrashed && !isPrivate(n) && (!q || n.title.toLowerCase().includes(q) || n.body.toLowerCase().includes(q)))
      .sort((a, b) => b.updatedAt - a.updatedAt)
      .slice(0, 40)
  }, [s, currentId, query])

  return (
    <Dialog title="Open reference note" onClose={onClose} testId="reference-picker-dialog" footer={<button type="button" className="btn text" onClick={onClose}>Cancel</button>}>
      <input
        className="input"
        style={{ width: '100%', marginBottom: 10 }}
        placeholder="Search notes…"
        aria-label="Search reference notes"
        data-testid="reference-picker-search"
        value={query}
        onChange={(e) => setQuery(e.target.value)}
      />
      {notes.length === 0 ? (
        <p className="muted">No other notes available.</p>
      ) : (
        <div className="ref-picker-list">
          {notes.map((n) => {
            const preview = n.body.trim() || sortedChecklist(n).map((c) => c.text).filter(Boolean).join(', ')
            return (
              <button
                key={n.id}
                type="button"
                className="ref-picker-item"
                data-testid="reference-picker-item"
                onClick={() => onSelect(n.id)}
              >
                <strong>{n.title.trim() || 'Untitled'}</strong>
                {preview && <span className="muted small">{preview.slice(0, 120)}</span>}
              </button>
            )
          })}
        </div>
      )}
    </Dialog>
  )
}

export function ReferencePane({
  note,
  onOpenFull,
  onClose,
}: {
  note: Note
  onOpenFull: () => void
  onClose: () => void
}) {
  return (
    <aside className="ref-pane" aria-label="Reference note" data-testid="reference-pane">
      <header className="ref-pane-head">
        <span className="ref-pane-label">Reference</span>
        <button type="button" className="icon-btn sm" aria-label="Open reference note" title="Open note" data-testid="reference-open-full" onClick={onOpenFull}>
          <Icon name="open_in_new" size={18} />
        </button>
        <button type="button" className="icon-btn sm" aria-label="Close reference note" title="Close" data-testid="reference-close" onClick={onClose}>
          <Icon name="close" size={18} />
        </button>
      </header>
      <div className="ref-pane-body">
        <h3 className="ref-pane-title">{note.title.trim() || 'Untitled'}</h3>
        {note.body.trim() && <Markdown text={note.body} onOpenLink={(id) => openNote(id)} />}
        {(note.noteType === 'CHECKLIST' || note.checklist.length > 0) && (
          <ul className="ref-checklist">
            {sortedChecklist(note).filter((c) => c.text.trim()).map((c) => (
              <li key={c.id} className={c.isChecked ? 'done' : ''} style={c.indentLevel ? { marginLeft: c.indentLevel * 16 } : undefined}>
                <span>{c.isChecked ? '☑' : '☐'}</span>
                <span>{c.text}</span>
              </li>
            ))}
          </ul>
        )}
      </div>
    </aside>
  )
}

// =============================================================================
// 5. One-Tap Text Cleanup Dialog
// =============================================================================

export function TextCleanupDialog({
  initialText,
  onApply,
  onClose,
}: {
  initialText: string
  onApply: (nextText: string, label: string) => void
  onClose: () => void
}) {
  const [preview, setPreview] = useState(initialText)
  const [label, setLabel] = useState('Text cleanup')

  const ops: { id: string; name: string; run: (s: string) => string }[] = [
    { id: 'sort_az', name: 'Sort A–Z', run: (s) => sortLines(s, false) },
    { id: 'sort_za', name: 'Sort Z–A', run: (s) => sortLines(s, true) },
    { id: 'dedupe', name: 'Remove duplicates', run: deduplicateLines },
    { id: 'blank', name: 'Clean blank lines', run: cleanBlankLines },
    ...([
      ['bullets', 'Bullets'],
      ['numbered', 'Numbered'],
      ['tasks', 'Tasks'],
      ['plain', 'Plain lines'],
    ] as [ListStyle, string][]).map(([style, name]) => ({
      id: style,
      name,
      run: (s: string) => convertListStyle(s, style),
    })),
    { id: 'sentence', name: 'Sentence case', run: (s) => changeCase(s, 'sentence') },
    { id: 'title', name: 'Title Case', run: (s) => changeCase(s, 'title') },
  ]

  return (
    <Dialog
      title="Text cleanup"
      onClose={onClose}
      wide
      testId="text-cleanup-dialog"
      footer={
        <>
          {preview !== initialText && (
            <button type="button" className="btn text" onClick={() => setPreview(initialText)}>Reset</button>
          )}
          <button type="button" className="btn text" onClick={onClose}>Cancel</button>
          <button
            type="button"
            className="btn primary"
            disabled={preview === initialText}
            data-testid="text-cleanup-apply"
            onClick={() => { onApply(preview, label); onClose() }}
          >
            Apply
          </button>
        </>
      }
    >
      <div className="cleanup-actions">
        {ops.map((op) => (
          <button
            key={op.id}
            type="button"
            className="btn sm"
            data-testid={`cleanup-${op.id}`}
            onClick={() => { setPreview((p) => op.run(p)); setLabel(op.name) }}
          >
            {op.name}
          </button>
        ))}
      </div>
      <div className="section-label" style={{ marginTop: 12 }}>Preview</div>
      <pre className="cleanup-preview" data-testid="text-cleanup-preview">{preview || '(Empty)'}</pre>
    </Dialog>
  )
}

// =============================================================================
// 6. Copy Formatted (Rich HTML + Plain Text Clipboard)
// =============================================================================

export async function copyFormattedNote(note: Note) {
  const html = noteToRichHtml(note.title, note.body, note.noteType, note.checklist)
  const plain = noteToRichPlainText(note.title, note.body, note.checklist)
  try {
    if (typeof ClipboardItem !== 'undefined' && navigator.clipboard?.write) {
      await navigator.clipboard.write([
        new ClipboardItem({
          'text/html': new Blob([html], { type: 'text/html' }),
          'text/plain': new Blob([plain], { type: 'text/plain' }),
        }),
      ])
    } else {
      await navigator.clipboard.writeText(plain)
    }
    store.toast('Copied formatted note')
  } catch {
    try {
      await navigator.clipboard.writeText(plain)
      store.toast('Copied formatted note')
    } catch {
      store.toast("Couldn't copy. Your browser blocked clipboard access.")
    }
  }
}
