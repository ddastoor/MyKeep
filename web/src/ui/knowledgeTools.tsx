// Quick-Peek linked notes dialog, /snippet picker dialog, and Templates -> Snippets manager.
import { useMemo, useState } from 'react'
import { uuid, type Note, type Tag } from '../model'
import { buildQuickPeek, filterSnippets, normalizeTrigger, type TextSnippet } from '../domain/knowledgeTools'
import * as snippetStore from '../snippetStore'
import * as store from '../store'
import { Dialog } from './common'
import { Icon } from './Icon'

// =============================================================================
// 1. Quick-Peek Linked Notes Dialog
// =============================================================================

export function QuickPeekDialog({
  note,
  tags,
  onOpenNote,
  onOpenSideBySide,
  onClose,
}: {
  note: Note
  tags: Tag[]
  onOpenNote: (id: string) => void
  onOpenSideBySide?: (id: string) => void
  onClose: () => void
}) {
  const preview = useMemo(() => buildQuickPeek(note, tags), [note, tags])
  const updatedLabel = preview.updatedAt > 0
    ? new Date(preview.updatedAt).toLocaleString(undefined, { month: 'short', day: 'numeric', year: 'numeric', hour: 'numeric', minute: '2-digit' })
    : ''

  return (
    <Dialog
      title={preview.isPrivate ? 'Locked note' : preview.title}
      onClose={onClose}
      testId="quick-peek-dialog"
      footer={
        <>
          <button type="button" className="btn text" data-testid="quick-peek-close" onClick={onClose}>Close</button>
          {!preview.isPrivate && onOpenSideBySide && (
            <button type="button" className="btn tonal" data-testid="quick-peek-reference" onClick={() => onOpenSideBySide(preview.noteId)}>
              Open side-by-side
            </button>
          )}
          <button type="button" className="btn primary" data-testid="quick-peek-open" onClick={() => onOpenNote(preview.noteId)}>
            Open note
          </button>
        </>
      }
    >
      {preview.isPrivate ? (
        <div className="quick-peek-locked" data-testid="quick-peek-locked">
          <Icon name="lock" size={20} />
          <span>This note is locked. Open it to unlock and view.</span>
        </div>
      ) : (
        <div className="quick-peek-content">
          {(updatedLabel || preview.attachmentCount > 0) && (
            <div className="muted small" style={{ display: 'flex', gap: 10, flexWrap: 'wrap', alignItems: 'center' }}>
              {updatedLabel && <span>{updatedLabel}</span>}
              {preview.attachmentCount > 0 && (
                <span style={{ display: 'inline-flex', alignItems: 'center', gap: 3 }}>
                  <Icon name="attach" size={14} />{preview.attachmentCount}
                </span>
              )}
            </div>
          )}
          {preview.tagNames.length > 0 && (
            <div className="chips" style={{ marginTop: 6 }}>
              {preview.tagNames.map((t) => <span key={t} className="badge">{t}</span>)}
            </div>
          )}
          <div className="quick-peek-body" data-testid="quick-peek-body">
            {preview.bodyPreview && <p style={{ whiteSpace: 'pre-wrap', margin: 0 }}>{preview.bodyPreview}</p>}
            {preview.checklistPreview.length > 0 && (
              <ul className="plain-list" style={{ marginTop: preview.bodyPreview ? 10 : 0 }}>
                {preview.checklistPreview.map((item, i) => (
                  <li key={i} className={item.isChecked ? 'muted' : undefined} style={{ textDecoration: item.isChecked ? 'line-through' : undefined }}>
                    {item.isChecked ? '☑ ' : '☐ '}{item.text}
                  </li>
                ))}
                {preview.totalChecklistCount > preview.checklistPreview.length && (
                  <li className="muted small">+{preview.totalChecklistCount - preview.checklistPreview.length} more item(s)</li>
                )}
              </ul>
            )}
            {!preview.bodyPreview && preview.checklistPreview.length === 0 && (
              <p className="muted" style={{ margin: 0 }}>This note has no text yet.</p>
            )}
          </div>
        </div>
      )}
    </Dialog>
  )
}

// =============================================================================
// 2. /snippet Picker Dialog
// =============================================================================

export function SlashSnippetDialog({
  onPick,
  onClose,
}: {
  onPick: (snippet: TextSnippet) => void
  onClose: () => void
}) {
  const snippets = snippetStore.useSnippets()
  const [query, setQuery] = useState('')
  const [creating, setCreating] = useState(false)
  const [title, setTitle] = useState('')
  const [trigger, setTrigger] = useState('')
  const [category, setCategory] = useState('Personal')
  const [body, setBody] = useState('')

  const filtered = useMemo(() => filterSnippets(snippets, query), [snippets, query])

  if (creating) {
    return (
      <Dialog
        title="New snippet"
        onClose={() => setCreating(false)}
        testId="slash-snippet-new-dialog"
        footer={
          <>
            <button type="button" className="btn text" onClick={() => setCreating(false)}>Back</button>
            <button
              type="button"
              className="btn primary"
              disabled={!title.trim() || !body.trim()}
              data-testid="snippet-save-insert"
              onClick={() => {
                const created: TextSnippet = {
                  id: `snip_${uuid().slice(0, 8)}`,
                  title: title.trim(),
                  trigger: normalizeTrigger(trigger) || normalizeTrigger(title),
                  body: body.replace(/\s+$/, ''),
                  category: category.trim() || 'Personal',
                  isBuiltIn: false,
                }
                snippetStore.saveSnippet(created)
                store.toast('Snippet saved')
                onPick(created)
              }}
            >
              Save &amp; insert
            </button>
          </>
        }
      >
        <label className="field"><span>Title</span><input className="input" autoFocus value={title} onChange={(e) => setTitle(e.target.value)} placeholder="Home address" data-testid="snippet-new-title" /></label>
        <label className="field"><span>Shortcut keyword (optional)</span><input className="input" value={trigger} onChange={(e) => setTrigger(e.target.value)} placeholder="address" data-testid="snippet-new-trigger" /></label>
        <label className="field"><span>Category</span><input className="input" value={category} onChange={(e) => setCategory(e.target.value)} data-testid="snippet-new-category" /></label>
        <label className="field"><span>Text to insert</span><textarea className="input" rows={4} value={body} onChange={(e) => setBody(e.target.value)} data-testid="snippet-new-body" /></label>
      </Dialog>
    )
  }

  return (
    <Dialog
      title="Insert a snippet"
      onClose={onClose}
      testId="slash-snippets"
      footer={
        <>
          <button type="button" className="btn tonal" data-testid="snippet-new-toggle" onClick={() => setCreating(true)}>
            <Icon name="add" size={16} /><span>New snippet</span>
          </button>
          <button type="button" className="btn text" onClick={onClose}>Cancel</button>
        </>
      }
    >
      <input
        className="input"
        autoFocus
        placeholder="Filter snippets…"
        aria-label="Filter snippets"
        value={query}
        onChange={(e) => setQuery(e.target.value)}
        data-testid="slash-snippet-search"
        style={{ width: '100%', marginBottom: 10 }}
      />
      <div className="snippet-picker-list">
        {filtered.length === 0 && <p className="muted small">No snippets match.</p>}
        {filtered.map((s) => (
          <button
            key={s.id}
            type="button"
            className="snippet-pick-row"
            data-testid={`slash-snippet-${s.id}`}
            onClick={() => onPick(s)}
          >
            <div className="row" style={{ justifyContent: 'space-between', gap: 8 }}>
              <strong>{s.title}</strong>
              {s.trigger && <code className="inline">/{s.trigger}</code>}
            </div>
            <div className="muted small snippet-pick-preview">{s.body}</div>
          </button>
        ))}
      </div>
    </Dialog>
  )
}

// =============================================================================
// 3. Snippets Manager Panel (inside TemplatesScreen)
// =============================================================================

export function SnippetsPanel({
  createOpen,
  onCloseCreate,
}: {
  createOpen: boolean
  onCloseCreate: () => void
}) {
  const snippets = snippetStore.useSnippets()
  const [query, setQuery] = useState('')
  const [editing, setEditing] = useState<TextSnippet | null>(null)
  const visible = useMemo(() => filterSnippets(snippets, query), [snippets, query])

  const editorTarget = editing ?? (createOpen
    ? { id: `snip_${uuid().slice(0, 8)}`, title: '', trigger: '', body: '', category: 'Personal', isBuiltIn: false }
    : null)

  return (
    <div data-testid="snippets-panel">
      <p className="page-sub">Type <code className="inline">/snippet</code> anywhere inside a note to drop in a reusable block of text.</p>
      <input
        className="input"
        placeholder="Search snippets…"
        aria-label="Search snippets"
        value={query}
        onChange={(e) => setQuery(e.target.value)}
        data-testid="snippets-search"
        style={{ width: '100%', maxWidth: 420, marginBottom: 14 }}
      />
      {visible.length === 0 && (
        <div className="panel">
          <p className="muted">{snippets.length === 0 ? 'No snippets yet. Click New snippet to create one.' : 'No snippets match.'}</p>
        </div>
      )}
      <div className="panels">
        {visible.map((s) => (
          <div key={s.id} className="template-card snippet-card" data-testid={`snippet-card-${s.id}`}>
            <div className="row" style={{ justifyContent: 'space-between', gap: 8 }}>
              <span className="small muted">{s.category}{s.trigger ? ` · /${s.trigger}` : ''}</span>
            </div>
            <h4>{s.title}</h4>
            <pre className="snippet-body-preview">{s.body}</pre>
            <div className="row" style={{ marginTop: 'auto', paddingTop: 6 }}>
              <button type="button" className="btn" data-testid={`edit-snippet-${s.id}`} onClick={() => setEditing(s)}>Edit</button>
              <button
                type="button"
                className="btn text"
                data-testid={`delete-snippet-${s.id}`}
                onClick={() => {
                  snippetStore.deleteSnippet(s.id)
                  store.toast('Snippet deleted')
                }}
              >
                Delete
              </button>
            </div>
          </div>
        ))}
      </div>
      {editorTarget && (
        <SnippetEditorDialog
          key={editorTarget.id + (editing ? '-edit' : '-new')}
          initial={editorTarget}
          isEdit={editing != null}
          onClose={() => { setEditing(null); onCloseCreate() }}
          onSave={(saved) => {
            snippetStore.saveSnippet(saved)
            store.toast('Snippet saved')
            setEditing(null)
            onCloseCreate()
          }}
        />
      )}
    </div>
  )
}

function SnippetEditorDialog({
  initial,
  isEdit,
  onSave,
  onClose,
}: {
  initial: TextSnippet
  isEdit: boolean
  onSave: (s: TextSnippet) => void
  onClose: () => void
}) {
  const [title, setTitle] = useState(initial.title)
  const [trigger, setTrigger] = useState(initial.trigger)
  const [category, setCategory] = useState(initial.category)
  const [body, setBody] = useState(initial.body)

  return (
    <Dialog
      title={isEdit ? 'Edit snippet' : 'New snippet'}
      onClose={onClose}
      testId="snippet-editor-dialog"
      footer={
        <>
          <button type="button" className="btn text" onClick={onClose}>Cancel</button>
          <button
            type="button"
            className="btn primary"
            disabled={!title.trim() || !body.trim()}
            data-testid="save-snippet"
            onClick={() => onSave({
              ...initial,
              title: title.trim(),
              trigger: normalizeTrigger(trigger) || normalizeTrigger(title),
              category: category.trim() || 'Personal',
              body: body.replace(/\s+$/, ''),
              isBuiltIn: false,
            })}
          >
            Save
          </button>
        </>
      }
    >
      <label className="field"><span>Title</span><input className="input" autoFocus value={title} onChange={(e) => setTitle(e.target.value)} data-testid="snippet-editor-title" /></label>
      <label className="field"><span>Shortcut keyword</span><input className="input" value={trigger} onChange={(e) => setTrigger(e.target.value)} placeholder="e.g. address" data-testid="snippet-editor-trigger" /></label>
      <label className="field"><span>Category</span><input className="input" value={category} onChange={(e) => setCategory(e.target.value)} data-testid="snippet-editor-category" /></label>
      <label className="field"><span>Reusable text</span><textarea className="input" rows={5} value={body} onChange={(e) => setBody(e.target.value)} data-testid="snippet-editor-body" /></label>
    </Dialog>
  )
}
