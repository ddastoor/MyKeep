// Reusable dialogs for appending any bottom-capture-bar entity to an existing note:
// - ExistingNotePickerDialog: searchable list of active notes (with optional "Include archived"),
//   excluding Trash and locked/sensitive notes.
// - QuickAppendTextDialog: fast mini-composer for appending text to a chosen existing note.
// - QuickAppendChecklistDialog: fast mini-composer for appending checklist items to a chosen note.
// Same flows on Android (CaptureAppendDialogs.kt).
import { useMemo, useState } from 'react'
import * as store from '../store'
import type { Note } from '../model'
import { appendTargetLabel, filterAppendableNotes, parseAppendLines } from '../domain/captureAppend'
import { fullText, noteTitle } from '../domain/insights'
import { Icon } from './Icon'
import { Dialog } from './common'

export function ExistingNotePickerDialog({
  title = 'Choose an existing note',
  subtitle = 'Appended neatly at the end of the note.',
  onPick,
  onClose,
}: {
  title?: string
  subtitle?: string
  onPick: (note: Note) => void
  onClose: () => void
}) {
  const s = store.useStore((x) => x)
  const notes = store.displayNotes(s)
  const [query, setQuery] = useState('')
  const [includeArchived, setIncludeArchived] = useState(false)

  const tagById = useMemo(() => new Map(s.tags.map((t) => [t.id, t.name])), [s.tags])
  const matches = useMemo(
    () => filterAppendableNotes(notes, s.tags, query, includeArchived),
    [notes, s.tags, query, includeArchived],
  )

  return (
    <Dialog
      title={title}
      onClose={onClose}
      testId="existing-note-picker"
      footer={<button type="button" className="btn text" onClick={onClose}>Cancel</button>}
    >
      <p className="muted small" style={{ marginTop: 0 }}>{subtitle}</p>
      <input
        className="input"
        style={{ width: '100%', marginBottom: 8 }}
        value={query}
        autoFocus
        placeholder="Search existing notes by title, text or tag…"
        aria-label="Search existing notes"
        data-testid="existing-note-search"
        onChange={(e) => setQuery(e.target.value)}
      />
      <label className="row small" style={{ gap: 8, marginBottom: 10 }}>
        <input
          type="checkbox"
          checked={includeArchived}
          data-testid="existing-note-include-archived"
          onChange={(e) => setIncludeArchived(e.target.checked)}
        />
        Include archived notes
      </label>

      {matches.length === 0 ? (
        <p className="muted small" data-testid="existing-note-empty">
          {query.trim() ? `No notes match “${query.trim()}”.` : 'No existing notes available yet.'}
        </p>
      ) : (
        <div className="append-note-list" role="listbox" aria-label="Existing notes" data-testid="existing-note-list">
          {matches.slice(0, 60).map((n) => {
            const snippet = fullText({ ...n, title: '' }).replace(/\s+/g, ' ').trim().slice(0, 110)
            const tagNames = n.tagIds.map((id) => tagById.get(id)).filter((x): x is string => !!x).slice(0, 3)
            return (
              <button
                key={n.id}
                type="button"
                className="append-note-row"
                role="option"
                data-testid={`existing-note-option-${n.id}`}
                onClick={() => onPick(n)}
              >
                <div className="row" style={{ gap: 6, alignItems: 'center', minWidth: 0 }}>
                  <Icon name={n.noteType === 'CHECKLIST' ? 'checkbox' : 'text'} size={16} />
                  <strong className="append-note-title">{noteTitle(n)}</strong>
                  {n.isArchived && <span className="badge"><span>Archived</span></span>}
                </div>
                {snippet && <span className="muted small append-note-snippet">{snippet}</span>}
                {tagNames.length > 0 && (
                  <span className="muted small">{tagNames.map((t) => `#${t}`).join('  ')}</span>
                )}
              </button>
            )
          })}
        </div>
      )}
    </Dialog>
  )
}

export function QuickAppendTextDialog({
  note,
  onAppend,
  onClose,
}: {
  note: Note
  onAppend: (text: string) => Promise<void> | void
  onClose: () => void
}) {
  const [text, setText] = useState('')
  const [busy, setBusy] = useState(false)
  const submit = async () => {
    if (!text.trim() || busy) return
    setBusy(true)
    try {
      await onAppend(text)
    } finally {
      setBusy(false)
    }
  }
  return (
    <Dialog
      title={`Append to ${appendTargetLabel(note)}`}
      onClose={onClose}
      testId="quick-append-text-dialog"
      footer={
        <>
          <button type="button" className="btn text" onClick={onClose}>Cancel</button>
          <button
            type="button"
            className="btn primary"
            disabled={!text.trim() || busy}
            data-testid="quick-append-text-submit"
            onClick={() => void submit()}
          >
            Append
          </button>
        </>
      }
    >
      <p className="muted small" style={{ marginTop: 0 }}>
        {note.noteType === 'CHECKLIST'
          ? 'Each line will be added as a new unchecked item at the end of this checklist.'
          : 'Added neatly at the bottom of this note (Ctrl+Enter to save).'}
      </p>
      <textarea
        className="input"
        rows={5}
        style={{ width: '100%', resize: 'vertical' }}
        value={text}
        autoFocus
        placeholder="Type text to append…"
        aria-label="Text to append"
        data-testid="quick-append-text-input"
        onChange={(e) => setText(e.target.value)}
        onKeyDown={(e) => { if ((e.ctrlKey || e.metaKey) && e.key === 'Enter') { e.preventDefault(); void submit() } }}
      />
    </Dialog>
  )
}

export function QuickAppendChecklistDialog({
  note,
  onAppend,
  onClose,
}: {
  note: Note
  onAppend: (items: string[]) => Promise<void> | void
  onClose: () => void
}) {
  const [raw, setRaw] = useState('')
  const [busy, setBusy] = useState(false)
  const items = useMemo(() => parseAppendLines(raw), [raw])
  const submit = async () => {
    if (!items.length || busy) return
    setBusy(true)
    try {
      await onAppend(items)
    } finally {
      setBusy(false)
    }
  }
  return (
    <Dialog
      title={`Add items to ${appendTargetLabel(note)}`}
      onClose={onClose}
      testId="quick-append-checklist-dialog"
      footer={
        <>
          <button type="button" className="btn text" onClick={onClose}>Cancel</button>
          <button
            type="button"
            className="btn primary"
            disabled={!items.length || busy}
            data-testid="quick-append-checklist-submit"
            onClick={() => void submit()}
          >
            Add {items.length || ''} {items.length === 1 ? 'item' : 'items'}
          </button>
        </>
      }
    >
      <p className="muted small" style={{ marginTop: 0 }}>
        {note.noteType === 'CHECKLIST'
          ? 'Type one item per line — added to the end of this checklist.'
          : 'Type one item per line — added neatly as - [ ] tasks at the end of this note.'}
      </p>
      <textarea
        className="input"
        rows={5}
        style={{ width: '100%', resize: 'vertical' }}
        value={raw}
        autoFocus
        placeholder={'Milk\nEggs\nBread'}
        aria-label="Checklist items to append"
        data-testid="quick-append-checklist-input"
        onChange={(e) => setRaw(e.target.value)}
        onKeyDown={(e) => { if ((e.ctrlKey || e.metaKey) && e.key === 'Enter') { e.preventDefault(); void submit() } }}
      />
    </Dialog>
  )
}
