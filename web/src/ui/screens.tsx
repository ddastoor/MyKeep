import { ClipperPanel, InstallPanel } from './timeSavers'
import { backupNow, hasCalendarAccess, meetingEvents, verifyBackupNow } from '../sync/googleExtras'
import { buildMeetingDraft, meetingStatus, type MeetingEvent } from '../domain/integrations'
import { useEffect, useMemo, useRef, useState, useSyncExternalStore } from 'react'
import * as store from '../store'
import * as drive from '../sync/drive'
import { DEFAULT_TAG_COLOR, NOTE_COLORS, isPrivate, noteColor, tagColorCss, uuid, type Note, type NoteTemplate, type Tag } from '../model'
import { findDuplicates, groupTimeline, staleNotes } from '../domain/notes'
import { suggest as suggestMerges } from '../domain/mergeSuggestions'
import { DRIVE_READONLY_SCOPE, downloadDriveFile, findTakeoutFiles, formatSize, type DriveZip } from '../sync/driveTakeout'
import { exportJsonBundle, exportMarkdownZip, importJsonBundle, importTakeoutFile, type ImportSummary } from '../domain/takeout'
import { Icon } from './Icon'
import { ConfirmDialog, Dialog, VersionChip, formatWhen, freshNotes, go, openNote, useMenu } from './common'
import { NoteCard } from './NoteCard'
import { TagColorPicker, flattenTags } from './pickers'
import { AppLockSettings, ClipboardPanel, SecureExportPanel } from './privacy'
import { SnippetsPanel } from './knowledgeTools'
import { useSnippets } from '../snippetStore'

// ---------------- Tags ----------------

export function TagsScreen() {
  const tags = store.useStore((s) => s.tags)
  const stored = store.useStore((s) => s.stored)
  const flat = useMemo(() => flattenTags(tags), [tags])
  const [editing, setEditing] = useState<Tag | 'new' | { parentId: string } | null>(null)
  const [deleting, setDeleting] = useState<Tag | null>(null)
  const menu = useMenu()
  const counts = useMemo(() => {
    const m = new Map<string, number>()
    for (const n of stored) if (!n.isTrashed) for (const t of n.tagIds) m.set(t, (m.get(t) ?? 0) + 1)
    return m
  }, [stored])
  return (
    <div>
      <div className="row" style={{ justifyContent: 'space-between' }}>
        <h1 className="page-title">Tags</h1>
        <button type="button" className="btn primary" data-testid="new-tag" onClick={() => setEditing('new')}><Icon name="add" size={18} /><span>New tag</span></button>
      </div>
      <p className="page-sub">Nest tags like folders: a note tagged <em>Work › Projects</em> also shows under <em>Work</em>. Type <code className="inline">Work/Projects/Q4</code> to create a whole path.</p>
      <div className="panel">
        {flat.length === 0 && <p className="muted">No tags yet.</p>}
        {flat.map(({ tag, depth }) => (
          <div key={tag.id} className="tag-row" style={{ paddingInlineStart: 8 + depth * 22 }}>
            <span className="tag-dot" style={{ background: tagColorCss(tag.colorHex) }} />
            <button type="button" className="name" style={{ border: 'none', background: 'none', textAlign: 'start', padding: '6px 0' }} onClick={() => go(`tag/${tag.id}`)}>{tag.name}</button>
            <span className="count">{counts.get(tag.id) ?? 0}</span>
            <button type="button" className="icon-btn sm" aria-label={`Actions for ${tag.name}`} onClick={(e) => menu.open(e.currentTarget, [
              { label: 'Show notes', icon: 'bulb', onClick: () => go(`tag/${tag.id}`) },
              { label: 'Edit', icon: 'edit', onClick: () => setEditing(tag) },
              { label: 'Add sub-tag', icon: 'add', onClick: () => setEditing({ parentId: tag.id }) },
              { label: 'Delete', icon: 'delete', danger: true, onClick: () => setDeleting(tag) },
            ])}><Icon name="more" size={18} /></button>
          </div>
        ))}
      </div>
      {editing && <TagEditDialog
        tag={editing === 'new' || !('id' in editing) ? null : editing}
        parentId={editing !== 'new' && !('id' in editing) ? editing.parentId : undefined}
        tags={tags}
        onClose={() => setEditing(null)} />}
      {deleting && <ConfirmDialog
        title="Delete tag?"
        message={<>Delete “{deleting.name}”? Notes keep their other tags, and sub-tags move up a level.</>}
        confirmLabel="Delete" danger
        onConfirm={() => void store.deleteTag(deleting.id)}
        onClose={() => setDeleting(null)} />}
      {menu.node}
    </div>
  )
}

function TagEditDialog({ tag, parentId, tags, onClose }: { tag: Tag | null; parentId?: string; tags: Tag[]; onClose: () => void }) {
  const [name, setName] = useState(tag?.name ?? '')
  const [parent, setParent] = useState<string>(tag?.parentId ?? parentId ?? '')
  const [color, setColor] = useState(tag?.colorHex ?? tags.find((t) => t.id === parentId)?.colorHex ?? DEFAULT_TAG_COLOR)
  const banned = tag ? store.descendantIds(tag.id, tags) : new Set<string>()
  return (
    <Dialog title={tag ? 'Edit tag' : 'New tag'} onClose={onClose} footer={<>
      <button type="button" className="btn text" onClick={onClose}>Cancel</button>
      <button type="button" className="btn primary" disabled={!name.trim()} data-testid="save-tag" onClick={async () => {
        if (tag) await store.updateTag(tag.id, { name, parentId: parent || null, colorHex: color })
        else if (name.includes('/') && !parent) await store.ensureTagPath(name, color)
        else await store.createTag(name, parent || null, color)
        onClose()
      }}>Save</button>
    </>}>
      <label className="field"><span>Name</span><input className="input" value={name} autoFocus onChange={(e) => setName(e.target.value)} data-testid="tag-name" /></label>
      <label className="field"><span>Inside</span>
        <select className="input" value={parent} onChange={(e) => setParent(e.target.value)}>
          <option value="">Top level</option>
          {flattenTags(tags).filter(({ tag: t }) => !banned.has(t.id)).map(({ tag: t, depth }) => <option key={t.id} value={t.id}>{'— '.repeat(depth)}{t.name}</option>)}
        </select>
      </label>
      <div className="field"><span>Color</span><TagColorPicker value={color} onPick={setColor} /></div>
    </Dialog>
  )
}

// ---------------- Templates ----------------
export function TemplatesScreen({ dark }: { dark: boolean }) {
  const templates = store.useStore((s) => s.templates)
  const snippets = useSnippets()
  const [tab, setTab] = useState<'templates' | 'snippets'>('templates')
  const [editing, setEditing] = useState<NoteTemplate | null>(null)
  const [createSnippetOpen, setCreateSnippetOpen] = useState(false)
  const cats = [...new Set(templates.map((t) => t.category))]
  return (
    <div>
      <div className="row" style={{ justifyContent: 'space-between', flexWrap: 'wrap', gap: 8 }}>
        <h1 className="page-title">{tab === 'snippets' ? 'Snippets' : 'Templates'}</h1>
        <div className="row" style={{ gap: 8, flexWrap: 'wrap' }}>
          {tab === 'templates' && (
            <button type="button" className="btn tonal" data-testid="templates-meeting-notes" onClick={() => go('meeting_notes')}>
              <Icon name="event" size={18} /><span>Meeting notes</span>
            </button>
          )}
          {tab === 'templates' ? (
            <button type="button" className="btn primary" onClick={() => setEditing({ id: uuid(), name: '', description: '', category: 'Personal', defaultTitle: '', defaultBody: '', defaultNoteType: 'TEXT', defaultChecklistJson: '[]', defaultColorKey: 'DEFAULT', isBuiltIn: false })}>
              <Icon name="add" size={18} /><span>New template</span>
            </button>
          ) : (
            <button type="button" className="btn primary" data-testid="new-snippet-btn" onClick={() => setCreateSnippetOpen(true)}>
              <Icon name="add" size={18} /><span>New snippet</span>
            </button>
          )}
        </div>
      </div>
      <div className="chips" role="tablist" aria-label="Templates and snippets" style={{ marginBottom: 14 }}>
        <button type="button" role="tab" aria-selected={tab === 'templates'} className={`chip${tab === 'templates' ? ' selected' : ''}`} data-testid="templates-tab-templates" onClick={() => setTab('templates')}>Templates</button>
        <button type="button" role="tab" aria-selected={tab === 'snippets'} className={`chip${tab === 'snippets' ? ' selected' : ''}`} data-testid="templates-tab-snippets" onClick={() => setTab('snippets')}>Snippets ({snippets.length})</button>
      </div>
      {tab === 'snippets' ? (
        <SnippetsPanel createOpen={createSnippetOpen} onCloseCreate={() => setCreateSnippetOpen(false)} />
      ) : cats.map((cat) => (
        <div key={cat}>
          <div className="section-label">{cat}</div>
          <div className="panels">
            {templates.filter((t) => t.category === cat).map((t) => {
              const c = noteColor(t.defaultColorKey)
              return (
                <div key={t.id} className="template-card" style={{ ['--note-bg' as string]: dark ? c.darkBg : c.lightBg, ['--note-border' as string]: dark ? c.darkBorder : c.lightBorder }}>
                  <h4>{t.name}</h4>
                  <span className="muted small">{t.description}</span>
                  <div className="row" style={{ marginTop: 8 }}>
                    <button type="button" className="btn primary" data-testid="use-template" onClick={async () => { const n = await store.createFromTemplate(t); freshNotes.add(n.id); go('notes'); openNote(n.id) }}>Use</button>
                    {!t.isBuiltIn && <button type="button" className="btn" onClick={() => setEditing(t)}>Edit</button>}
                    {!t.isBuiltIn && <button type="button" className="btn text" onClick={() => store.deleteTemplate(t.id)}>Delete</button>}
                  </div>
                </div>
              )
            })}
          </div>
        </div>
      ))}
      {editing && (
        <Dialog title={editing.name ? 'Edit template' : 'New template'} onClose={() => setEditing(null)} footer={<>
          <button type="button" className="btn text" onClick={() => setEditing(null)}>Cancel</button>
          <button type="button" className="btn primary" disabled={!editing.name.trim()} onClick={async () => { await store.saveTemplate(editing); setEditing(null) }}>Save</button>
        </>}>
          <label className="field"><span>Name</span><input className="input" value={editing.name} onChange={(e) => setEditing({ ...editing, name: e.target.value })} /></label>
          <label className="field"><span>Description</span><input className="input" value={editing.description} onChange={(e) => setEditing({ ...editing, description: e.target.value })} /></label>
          <label className="field"><span>Category</span><input className="input" value={editing.category} onChange={(e) => setEditing({ ...editing, category: e.target.value })} /></label>
          <label className="field"><span>Note title</span><input className="input" value={editing.defaultTitle} onChange={(e) => setEditing({ ...editing, defaultTitle: e.target.value })} /></label>
          <label className="field"><span>Note text (Markdown)</span><textarea className="input" value={editing.defaultBody} onChange={(e) => setEditing({ ...editing, defaultBody: e.target.value })} /></label>
          <label className="field"><span>Checklist items, one per line (makes it a checklist)</span>
            <textarea className="input" value={(JSON.parse(editing.defaultChecklistJson) as { text: string }[]).map((i) => i.text).join('\n')}
              onChange={(e) => {
                const lines = e.target.value.split('\n')
                setEditing({ ...editing, defaultNoteType: lines.some((l) => l.trim()) ? 'CHECKLIST' : 'TEXT', defaultChecklistJson: JSON.stringify(lines.map((text) => ({ text, isChecked: false, indentLevel: 0 }))) })
              }} />
          </label>
          <label className="field"><span>Color</span>
            <select className="input" value={editing.defaultColorKey} onChange={(e) => setEditing({ ...editing, defaultColorKey: e.target.value })}>
              {NOTE_COLORS.map((c) => <option key={c.key} value={c.key}>{c.name}</option>)}
            </select>
          </label>
        </Dialog>
      )}
    </div>
  )
}

// ---------------- Timeline ----------------
export function TimelineScreen({ dark }: { dark: boolean }) {
  const s = store.useStore((x) => x)
  const notes = store.displayNotes(s)
  const [field, setField] = useState<'CREATED' | 'EDITED'>('EDITED')
  const days = useMemo(() => groupTimeline(notes, field), [notes, field])
  const storedById = new Map(s.stored.map((n) => [n.id, n]))
  return (
    <div>
      <h1 className="page-title">Timeline</h1>
      <div className="chips">
        <button type="button" className={`chip${field === 'EDITED' ? ' selected' : ''}`} onClick={() => setField('EDITED')}>Last edited</button>
        <button type="button" className={`chip${field === 'CREATED' ? ' selected' : ''}`} onClick={() => setField('CREATED')}>Created</button>
      </div>
      {days.length === 0 && <p className="muted">No notes yet.</p>}
      {days.map((d) => (
        <section key={d.dayStart}>
          <div className="timeline-day">
            <h3>{new Date(d.dayStart).toLocaleDateString([], { weekday: 'long', month: 'long', day: 'numeric', year: 'numeric' })}</h3>
            <span className="muted small">{d.notes.length} note{d.notes.length === 1 ? '' : 's'}</span>
          </div>
          <div className="grid">
            {d.notes.map((n) => <NoteCard key={n.id} note={n} open={store.isOpen(storedById.get(n.id)!, s)} tags={s.tags} dark={dark} selected={false} selecting={false} onOpen={(x) => openNote(x.id)} onToggleSelect={() => undefined} />)}
          </div>
        </section>
      ))}
    </div>
  )
}

// ---------------- Duplicates ----------------
/** Asks for the merged note's title and whether to keep the originals, like Android's merge dialog. */
export function MergeNotesDialog({ noteIds, defaultTitle, onClose, onMerged }: { noteIds: string[]; defaultTitle: string; onClose: () => void; onMerged?: (id: string) => void }) {
  const [title, setTitle] = useState(defaultTitle)
  const [keep, setKeep] = useState(false)
  return (
    <Dialog title={`Merge ${noteIds.length} notes`} onClose={onClose} testId="merge-dialog" footer={<>
      <button type="button" className="btn text" onClick={onClose}>Cancel</button>
      <button type="button" className="btn primary" data-testid="merge-confirm" disabled={!title.trim()} onClick={async () => {
        const merged = await store.mergeIntoNewNote(noteIds, title, keep)
        onClose()
        if (merged) onMerged?.(merged.id)
        else store.toast("Locked and password-protected notes can't be merged")
      }}>Merge</button>
    </>}>
      <p className="muted" style={{ marginTop: 0 }}>Makes one new note with everything in them, oldest first. Nothing is dropped.</p>
      <label className="field"><span>Title of the merged note</span><input className="input" value={title} autoFocus data-testid="merge-title" onChange={(e) => setTitle(e.target.value)} /></label>
      <div className="chips">
        <button type="button" className={`chip${!keep ? ' selected' : ''}`} aria-pressed={!keep} data-testid="merge-trash-originals" onClick={() => setKeep(false)}>Move the originals to Trash</button>
        <button type="button" className={`chip${keep ? ' selected' : ''}`} aria-pressed={keep} data-testid="merge-keep-originals" onClick={() => setKeep(true)}>Keep the originals</button>
      </div>
    </Dialog>
  )
}

/** Case-insensitive multi-word AND matching across title, body, checklist items, and tag names. */
export function matchesPickNotesQuery(n: Note, tagById: Map<string, { name: string }>, query: string): boolean {
  const terms = query.trim().toLowerCase().split(/\s+/).filter(Boolean)
  if (!terms.length) return true
  const hay = [
    n.title,
    n.body,
    ...n.checklist.map((c) => c.text),
    ...n.tagIds.map((tid) => tagById.get(tid)?.name ?? ''),
  ].join('\n').toLowerCase()
  return terms.every((t) => hay.includes(t))
}

export function DuplicatesScreen({ dark }: { dark: boolean }) {
  const s = store.useStore((x) => x)
  const notes = store.displayNotes(s)
  const [tab, setTab] = useState<'duplicates' | 'suggestions' | 'pick'>('duplicates')
  const [threshold, setThreshold] = useState(0.8)
  const [merging, setMerging] = useState<{ noteIds: string[]; defaultTitle: string } | null>(null)
  const [excludedBySuggestion, setExcludedBySuggestion] = useState<Record<string, string[]>>({})
  const [keepByGroup, setKeepByGroup] = useState<Record<string, string>>({})
  const [pickedIds, setPickedIds] = useState<string[]>([])
  const [pickQuery, setPickQuery] = useState('')
  const [pickFilter, setPickFilter] = useState<string>('all')
  const [pickSortAlpha, setPickSortAlpha] = useState(false)
  const [pickingMergeOpen, setPickingMergeOpen] = useState(false)
  const groups = useMemo(() => findDuplicates(notes, threshold), [notes, threshold])
  const suggestions = useMemo(() => suggestMerges(notes, s.tags), [notes, s.tags])
  const settings = s.settings
  const stale = useMemo(() => staleNotes(notes, settings.autoArchiveMonths), [notes, settings.autoArchiveMonths])
  const activeMergeable = useMemo(() => notes.filter((n) => !n.isTrashed && !isPrivate(n)), [notes])
  const tagById = useMemo(() => new Map(s.tags.map((t) => [t.id, t])), [s.tags])
  const activeById = useMemo(() => new Map(activeMergeable.map((n) => [n.id, n])), [activeMergeable])
  const validPickSet = useMemo(() => new Set(activeMergeable.map((n) => n.id)), [activeMergeable])
  const cleanPickedIds = pickedIds.filter((id) => validPickSet.has(id))
  const cleanPickedSet = useMemo(() => new Set(cleanPickedIds), [cleanPickedIds])
  const effectivePickFilter = pickFilter === 'selected' && cleanPickedIds.length === 0 ? 'all' : pickFilter
  const topPickTags = useMemo(() => {
    const counts = new Map<string, number>()
    for (const n of activeMergeable) for (const tid of n.tagIds) counts.set(tid, (counts.get(tid) ?? 0) + 1)
    return [...counts.entries()]
      .sort((a, b) => b[1] - a[1])
      .slice(0, 8)
      .map(([tid]) => s.tags.find((t) => t.id === tid))
      .filter((t): t is NonNullable<typeof t> => !!t)
  }, [activeMergeable, s.tags])
  const filteredPickNotes = useMemo(() => {
    const list = activeMergeable.filter((n) => {
      const kindOk = effectivePickFilter === 'selected'
        ? cleanPickedSet.has(n.id)
        : effectivePickFilter === 'pinned'
          ? n.isPinned
          : effectivePickFilter === 'checklists'
            ? (n.noteType === 'CHECKLIST' || n.checklist.length > 0)
            : effectivePickFilter.startsWith('tag:')
              ? n.tagIds.includes(effectivePickFilter.slice(4))
              : true
      return kindOk && matchesPickNotesQuery(n, tagById, pickQuery)
    })
    return [...list].sort((a, b) => (pickSortAlpha
      ? (a.title || a.body || '').toLowerCase().localeCompare((b.title || b.body || '').toLowerCase())
      : b.updatedAt - a.updatedAt))
  }, [activeMergeable, effectivePickFilter, pickSortAlpha, pickQuery, cleanPickedSet, tagById])
  const togglePicked = (id: string) => setPickedIds((prev) => (prev.includes(id) ? prev.filter((x) => x !== id) : [...prev, id]))
  const hasPickQueryOrFilter = pickQuery.trim().length > 0 || effectivePickFilter !== 'all'
  const allVisiblePicked = filteredPickNotes.length > 0 && filteredPickNotes.every((n) => cleanPickedSet.has(n.id))
  const toggleSelectVisibleMatches = () => {
    const visibleIds = filteredPickNotes.map((n) => n.id)
    if (allVisiblePicked) {
      const visSet = new Set(visibleIds)
      setPickedIds((prev) => prev.filter((id) => !visSet.has(id)))
    } else {
      setPickedIds((prev) => {
        const next = [...prev]
        const cur = new Set(prev)
        for (const id of visibleIds) {
          if (!cur.has(id)) { cur.add(id); next.push(id) }
        }
        return next
      })
    }
  }
  const toggleSuggestionNote = (sgKey: string, noteId: string) => {
    setExcludedBySuggestion((prev) => {
      const cur = prev[sgKey] ?? []
      return {
        ...prev,
        [sgKey]: cur.includes(noteId) ? cur.filter((id) => id !== noteId) : [...cur, noteId],
      }
    })
  }
  const card = (
    n: Note,
    selected = false,
    onToggleSelect: (x: Note) => void = () => undefined,
    selectTestId?: string,
    selectLabel?: string,
  ) => (
    <NoteCard
      key={n.id}
      note={n}
      open
      tags={s.tags}
      dark={dark}
      selected={selected}
      selecting={false}
      onOpen={(x) => openNote(x.id)}
      onToggleSelect={onToggleSelect}
      selectTestId={selectTestId}
      selectLabel={selectLabel}
    />
  )
  return (
    <div>
      <h1 className="page-title">Duplicates &amp; merges</h1>
      <div className="chips" role="tablist" style={{ marginBottom: 12 }}>
        <button type="button" role="tab" aria-selected={tab === 'duplicates'} className={`chip${tab === 'duplicates' ? ' selected' : ''}`} data-testid="duplicates-tab" onClick={() => setTab('duplicates')}>Duplicates</button>
        <button type="button" role="tab" aria-selected={tab === 'suggestions'} className={`chip${tab === 'suggestions' ? ' selected' : ''}`} data-testid="merge-suggestions-tab" onClick={() => setTab('suggestions')}>Suggested merges{suggestions.length ? ` (${suggestions.length})` : ''}</button>
        <button type="button" role="tab" aria-selected={tab === 'pick'} className={`chip${tab === 'pick' ? ' selected' : ''}`} data-testid="pick-merge-tab" onClick={() => setTab('pick')}>Pick notes</button>
      </div>
      {tab === 'duplicates' ? (<>
        <p className="page-sub">Notes that say (nearly) the same thing. Tick the note you want to keep; lines and items only in the copies are merged into it, and the copies go to Trash.</p>
        <label className="field" style={{ maxWidth: 420 }}><span>How similar: {Math.round(threshold * 100)}%</span>
          <input type="range" min={0.5} max={1} step={0.05} value={threshold} onChange={(e) => setThreshold(Number(e.target.value))} />
        </label>
        {groups.length === 0 && <div className="panel"><p className="muted">No duplicates found.</p></div>}
        {groups.map((g) => {
          const allGroupNotes = [g.primary, ...g.duplicates]
          const gKey = allGroupNotes.map((n) => n.id).sort().join(',')
          const keepId = allGroupNotes.some((n) => n.id === keepByGroup[gKey]) ? keepByGroup[gKey] : g.primary.id
          const otherIds = allGroupNotes.filter((n) => n.id !== keepId).map((n) => n.id)
          return (
            <div key={gKey} className="panel">
              <div className="row" style={{ justifyContent: 'space-between' }}>
                <strong>{allGroupNotes.length} notes, {Math.round(g.similarity * 100)}% alike</strong>
                <button type="button" className="btn primary" onClick={() => store.mergeInto(keepId, otherIds)}><Icon name="merge" size={18} /><span>Merge into kept note</span></button>
              </div>
              <div className="grid dup-keep-grid" style={{ marginTop: 12 }}>
                {allGroupNotes.map((n) => card(
                  n,
                  n.id === keepId,
                  (x) => setKeepByGroup((prev) => ({ ...prev, [gKey]: x.id })),
                  `dup-keep-${n.id}`,
                  n.id === keepId ? `Keeping ${n.title.trim() || 'Untitled note'}` : `Keep ${n.title.trim() || 'Untitled note'} instead`,
                ))}
              </div>
            </div>
          )
        })}
      </>) : tab === 'suggestions' ? (<>
        <p className="page-sub">Notes that belong together: they share a number (Aadhaar, PAN, an account), an email address, a word in their titles, or a small tag. Untick any that don&apos;t belong, then merge the rest into one new note.</p>
        {suggestions.length === 0 && <div className="panel"><p className="muted">No suggestions right now.</p></div>}
        {suggestions.map((sg) => {
          const sgKey = sg.notes.map((n) => n.id).sort().join(',')
          const offSet = new Set(excludedBySuggestion[sgKey] ?? [])
          const chosen = sg.notes.filter((n) => !offSet.has(n.id))
          const canMerge = chosen.length >= 2
          const subtitleCount = chosen.length === sg.notes.length
            ? `${sg.notes.length} notes`
            : `${chosen.length} of ${sg.notes.length} selected`
          return (
            <div key={sgKey} className="panel" data-testid="merge-suggestion">
              <div className="row" style={{ justifyContent: 'space-between' }}>
                <div style={{ minWidth: 0 }}><strong>{sg.label}</strong><div className="muted small">{sg.reason} · {subtitleCount}</div></div>
                <button
                  type="button"
                  className="btn primary"
                  data-testid="merge-suggestion-button"
                  disabled={!canMerge}
                  onClick={() => setMerging({
                    noteIds: chosen.map((n) => n.id),
                    defaultTitle: sg.defaultTitle,
                  })}
                >
                  <Icon name="merge" size={18} />
                  <span>{canMerge ? `Merge ${chosen.length} notes…` : 'Pick 2 or more'}</span>
                </button>
              </div>
              <div className="grid merge-selectable-grid" style={{ marginTop: 12 }}>
                {sg.notes.map((n) => {
                  const included = !offSet.has(n.id)
                  return card(
                    n,
                    included,
                    (x) => toggleSuggestionNote(sgKey, x.id),
                    `merge-suggestion-pick-${n.id}`,
                    included ? `Exclude ${n.title.trim() || 'Untitled note'} from merge` : `Include ${n.title.trim() || 'Untitled note'} in merge`,
                  )
                })}
              </div>
            </div>
          )
        })}
        {merging && <MergeNotesDialog noteIds={merging.noteIds} defaultTitle={merging.defaultTitle} onClose={() => setMerging(null)} onMerged={(id) => openNote(id)} />}
      </>) : (<>
        <p className="page-sub">Tick any 2 or more notes below to merge — browse, filter, or run multiple keyword searches while keeping your picks.</p>
        <div className="pick-merge-search-row">
          <div className="pick-merge-search-box">
            <Icon name="search" size={18} />
            <input
              type="search"
              className="pick-merge-search-input"
              value={pickQuery}
              placeholder="Search notes to pick (title, text, checklist, tags)…"
              aria-label="Search notes to pick for merging"
              data-testid="pick-merge-search"
              onChange={(e) => setPickQuery(e.target.value)}
            />
            {pickQuery && (
              <button
                type="button"
                className="icon-btn sm"
                aria-label="Clear search"
                data-testid="pick-merge-search-clear"
                onClick={() => setPickQuery('')}
              >
                <Icon name="close" size={16} />
              </button>
            )}
          </div>
          {hasPickQueryOrFilter && filteredPickNotes.length > 0 && (
            <button
              type="button"
              className="btn tonal sm"
              data-testid="pick-merge-select-matches"
              onClick={toggleSelectVisibleMatches}
            >
              {allVisiblePicked ? `Deselect matches (${filteredPickNotes.length})` : `Select all (${filteredPickNotes.length})`}
            </button>
          )}
        </div>
        <div className="chips" style={{ marginBottom: 8 }}>
          <button type="button" className={`chip${effectivePickFilter === 'all' ? ' selected' : ''}`} data-testid="pick-merge-filter-all" onClick={() => setPickFilter('all')}>All ({activeMergeable.length})</button>
          {cleanPickedIds.length > 0 && (
            <button type="button" className={`chip${effectivePickFilter === 'selected' ? ' selected' : ''}`} data-testid="pick-merge-filter-selected" onClick={() => setPickFilter(effectivePickFilter === 'selected' ? 'all' : 'selected')}>Selected ({cleanPickedIds.length})</button>
          )}
          <button type="button" className={`chip${effectivePickFilter === 'pinned' ? ' selected' : ''}`} data-testid="pick-merge-filter-pinned" onClick={() => setPickFilter(effectivePickFilter === 'pinned' ? 'all' : 'pinned')}>Pinned</button>
          <button type="button" className={`chip${effectivePickFilter === 'checklists' ? ' selected' : ''}`} data-testid="pick-merge-filter-checklists" onClick={() => setPickFilter(effectivePickFilter === 'checklists' ? 'all' : 'checklists')}>Checklists</button>
          <button type="button" className={`chip${pickSortAlpha ? ' selected' : ''}`} data-testid="pick-merge-sort" onClick={() => setPickSortAlpha((v) => !v)}><Icon name="sort" size={16} />{pickSortAlpha ? 'A–Z' : 'Recent'}</button>
          {topPickTags.map((t) => {
            const key = `tag:${t.id}`
            return <button key={t.id} type="button" className={`chip${effectivePickFilter === key ? ' selected' : ''}`} onClick={() => setPickFilter(effectivePickFilter === key ? 'all' : key)}>{t.name}</button>
          })}
        </div>
        {cleanPickedIds.length > 0 && (
          <div className="pick-merge-selected-tray" data-testid="pick-merge-selected-tray" aria-label="Selected notes to merge">
            {cleanPickedIds.map((id) => {
              const title = activeById.get(id)?.title.trim() || 'Untitled'
              return (
                <button
                  key={id}
                  type="button"
                  className="chip selected pick-merge-sel-chip"
                  data-testid={`pick-merge-selected-chip-${id}`}
                  aria-label={`Remove ${title} from merge selection`}
                  onClick={() => togglePicked(id)}
                >
                  <span>{title.length > 28 ? `${title.slice(0, 27)}…` : title}</span>
                  <Icon name="close" size={14} />
                </button>
              )
            })}
          </div>
        )}
        {filteredPickNotes.length === 0 ? (
          <div className="panel" data-testid="pick-merge-empty"><p className="muted">{activeMergeable.length === 0 ? 'No notes available to merge.' : pickQuery.trim() ? `No notes match “${pickQuery.trim()}”.` : 'No notes match this filter.'}</p></div>
        ) : (
          <div className="pick-merge-list" data-testid="pick-merge-list">
            {filteredPickNotes.map((n) => {
              const checked = cleanPickedIds.includes(n.id)
              const snippet = [n.body, ...n.checklist.map((c) => c.text)].join(' ').replace(/\s+/g, ' ').trim().slice(0, 140)
              const meta = [
                new Date(n.updatedAt).toLocaleDateString([], { month: 'short', day: 'numeric', year: 'numeric' }),
                ...(n.isArchived ? ['Archived'] : []),
                ...n.tagIds.slice(0, 2).map((tid) => tagById.get(tid)?.name).filter(Boolean).map((name) => `#${name}`),
              ].join(' · ')
              return (
                <label key={n.id} className={`pick-merge-row${checked ? ' selected' : ''}`} data-testid="pick-merge-row" data-note-id={n.id}>
                  <input type="checkbox" checked={checked} onChange={() => togglePicked(n.id)} aria-label={`Select ${n.title || 'Untitled'}`} />
                  <span className="pick-merge-body">
                    <strong className="pick-merge-title">{n.title.trim() || 'Untitled'}</strong>
                    {snippet && <span className="pick-merge-snippet muted small">{snippet}</span>}
                    <span className="muted small">{meta}</span>
                  </span>
                </label>
              )
            })}
          </div>
        )}
        <div className="pick-merge-bar" data-testid="pick-merge-bar">
          <span className="muted small pick-merge-count">{cleanPickedIds.length ? `${cleanPickedIds.length} selected` : 'Pick 2+ notes'}</span>
          <span className="row" style={{ gap: 6, flexWrap: 'nowrap' }}>
            {cleanPickedIds.length > 0 && <button type="button" className="btn text sm" data-testid="pick-merge-clear" onClick={() => setPickedIds([])}>Clear</button>}
            <button type="button" className="btn primary sm" disabled={cleanPickedIds.length < 2} data-testid="pick-merge-button" onClick={() => setPickingMergeOpen(true)}>
              <Icon name="merge" size={16} /><span>{cleanPickedIds.length >= 2 ? `Merge ${cleanPickedIds.length}…` : 'Merge…'}</span>
            </button>
          </span>
        </div>
        {pickingMergeOpen && cleanPickedIds.length >= 2 && (
          <MergeNotesDialog
            noteIds={cleanPickedIds}
            defaultTitle={activeMergeable.find((n) => cleanPickedIds.includes(n.id) && n.title.trim())?.title ?? 'Merged note'}
            onClose={() => setPickingMergeOpen(false)}
            onMerged={(id) => { setPickingMergeOpen(false); setPickedIds([]); openNote(id) }}
          />
        )}
      </>)}
      <h2 className="page-title" style={{ fontSize: 22, marginTop: 24 }}>Auto-archive</h2>
      <div className="panel">
        <label className="field" style={{ maxWidth: 420 }}><span>Archive notes nobody opened or edited for</span>
          <select className="input" value={settings.autoArchiveMonths} onChange={(e) => store.updateSettings({ autoArchiveMonths: Number(e.target.value) })}>
            <option value={0}>Off</option><option value={3}>3 months</option><option value={6}>6 months</option><option value={12}>12 months</option>
          </select>
        </label>
        {stale.length > 0 && (
          <div className="row">
            <span className="muted">{stale.length} note{stale.length === 1 ? '' : 's'} would be archived now.</span>
            <button type="button" className="btn" onClick={() => store.archiveNotes(stale.map((n) => n.id))}>Archive them</button>
          </div>
        )}
      </div>
    </div>
  )
}

// ---------------- Import / export ----------------
export function ImportScreen() {
  const [busy, setBusy] = useState('')
  const [progress, setProgress] = useState<{ done: number; total: number } | null>(null)
  const [picking, setPicking] = useState(false)
  const runImport = async (f: File) => {
    setErr(''); setResult(null); setProgress(null); setBusy('Reading the file…')
    try {
      setResult(await importTakeoutFile(f, (msg, done, total) => { setBusy(msg); if (total) setProgress({ done: done ?? 0, total }) }))
    } catch (x) { setErr(x instanceof Error ? x.message : String(x)) }
    setBusy(''); setProgress(null)
  }
  const fromDrive = async (f: DriveZip) => {
    setPicking(false)
    setErr(''); setResult(null); setBusy(`Downloading ${f.name} from Google Drive…`); setProgress({ done: 0, total: f.size })
    try {
      const file = await downloadDriveFile(f, (done, total) => { setProgress({ done, total }); setBusy(`Downloading from Google Drive: ${formatSize(done)}${total ? ` of ${formatSize(total)}` : ''}`) })
      await runImport(file)
    } catch (x) { setErr(x instanceof Error ? x.message : String(x)); setBusy(''); setProgress(null) }
  }
  const [result, setResult] = useState<ImportSummary | null>(null)
  const [err, setErr] = useState('')
  const takeout = useRef<HTMLInputElement>(null)
  const backup = useRef<HTMLInputElement>(null)
  return (
    <div>
      <h1 className="page-title">Import from Google Keep</h1>
      <p className="page-sub">Bring all your Google Keep notes into MyKeep with Google Takeout. It takes a few minutes, and nothing in Google Keep changes.</p>
      <div className="panels">
        <div className="panel" data-testid="takeout-panel">
          <img src={`${import.meta.env.BASE_URL}takeout-banner.jpg`} alt="" style={{ width: '100%', borderRadius: 14, marginBottom: 10 }} />
          <h3>Google Keep Takeout</h3>
          <ol className="steps">
            <li>Open <a href="https://takeout.google.com/" target="_blank" rel="noopener noreferrer">takeout.google.com</a> and press <strong>Deselect all</strong>.</li>
            <li>Tick only <strong>Keep</strong> and press <strong>Next step</strong>.</li>
            <li>Under <strong>Destination</strong>, choose <strong>Add to Drive</strong>, then <strong>Create export</strong>.</li>
            <li>When Google emails you that it's ready, press <strong>Import from Google Drive</strong> below and pick the Takeout file.</li>
          </ol>
          <div className="row" style={{ gap: 8, flexWrap: 'wrap' }}>
            <button type="button" className="btn primary" disabled={!!busy} data-testid="takeout-drive" onClick={async () => {
              // Ask for Drive access straight from the click, so the browser allows Google's popup.
              setErr('')
              try { await drive.authorize([DRIVE_READONLY_SCOPE]); setPicking(true) } catch (x) { setErr(x instanceof Error ? x.message : String(x)) }
            }}><Icon name="cloud" size={18} /><span>Import from Google Drive</span></button>
            <button type="button" className="btn" disabled={!!busy} data-testid="takeout-choose" onClick={() => takeout.current?.click()}><Icon name="upload" size={18} /><span>Choose a downloaded .zip</span></button>
          </div>
          <p className="muted small">Labels become tags (<em>Work/Q4</em> nests), images and audio come along, and notes already imported are skipped. Your notes then sync to your phone through Google Drive.</p>
          <input ref={takeout} type="file" accept=".zip,.json,application/zip,application/json" hidden data-testid="takeout-input" onChange={async (e) => {
            const f = e.target.files?.[0]
            e.target.value = ''
            if (!f) return
            await runImport(f)
          }} />
          {picking && <DriveTakeoutPicker onPick={(f) => void fromDrive(f)} onClose={() => setPicking(false)} />}
          {busy && (
            <div className="import-progress" data-testid="import-progress" role="status">
              <progress max={progress?.total ?? undefined} value={progress?.done ?? undefined} />
              <span className="small muted">{busy}</span>
            </div>
          )}
          {result && (
            <div className="smart-date" style={{ display: 'block' }} data-testid="import-result">
              Imported <strong>{result.importedNotes}</strong> notes, skipped {result.skippedDuplicates} already imported, created {result.tagsCreated} tags and {result.attachmentsExtracted} attachments.
              {result.errors.map((e2, i) => <div key={i} className="error-text">{e2}</div>)}
              <div style={{ marginTop: 8 }}><a href="#/notes" className="btn text">See your notes</a></div>
            </div>
          )}
          {err && <p className="error-text">{err}</p>}
        </div>
        <div className="panel">
          <h3>MyKeep backup and export</h3>
          <h3 style={{ fontSize: 16 }}>Backup</h3>
          <p className="muted">A JSON backup has every note and tag in the same format as Google Drive sync. Locked and sensitive notes stay encrypted.</p>
          <div className="row">
            <button type="button" className="btn" onClick={exportJsonBundle}><Icon name="download" size={18} /><span>Download backup</span></button>
            <button type="button" className="btn" onClick={() => backup.current?.click()}><Icon name="upload" size={18} /><span>Restore backup</span></button>
          </div>
          <input ref={backup} type="file" accept=".json,application/json" hidden onChange={async (e) => {
            const f = e.target.files?.[0]
            e.target.value = ''
            if (!f) return
            try { const n = await importJsonBundle(f); store.toast(`Restored ${n} notes`) } catch { store.toast("That file isn't a MyKeep backup") }
          }} />
          <h3 style={{ marginTop: 18 }}>Markdown</h3>
          <p className="muted">Every note as a Markdown file (Obsidian-friendly), with images, recordings and videos in an attachments folder. Plain files any app can open, so your notes outlive MyKeep.</p>
          <button type="button" className="btn" onClick={async () => { const skipped = await exportMarkdownZip(); if (skipped) store.toast(`${skipped} locked note${skipped === 1 ? ' was' : 's were'} left out. Unlock them to include them.`) }}>
            <Icon name="download" size={18} /><span>Download Markdown .zip</span>
          </button>
        </div>
        <SecureExportPanel />
      </div>
    </div>
  )
}

/** Lists the Takeout archives in Google Drive to pick one, like Android's Drive import sheet. */
function DriveTakeoutPicker({ onPick, onClose }: { onPick: (f: DriveZip) => void; onClose: () => void }) {
  const [files, setFiles] = useState<DriveZip[] | null>(null)
  const [error, setError] = useState('')
  const [search, setSearch] = useState('')
  const load = async (q = search) => {
    setError(''); setFiles(null)
    try { setFiles(await findTakeoutFiles(q)) } catch (e) { setError(e instanceof Error ? e.message : String(e)); setFiles([]) }
  }
  // eslint-disable-next-line react-hooks/exhaustive-deps
  useEffect(() => { void load('') }, [])
  return (
    <Dialog title="Import from Google Drive" onClose={onClose} wide testId="drive-takeout-picker" footer={<button type="button" className="btn text" onClick={onClose}>Cancel</button>}>
      <p className="muted" style={{ marginTop: 0 }}>Takeout files in your Google Drive, newest first. Takeout puts them in a folder called Takeout.</p>
      <form className="row" style={{ gap: 8, marginBottom: 8 }} onSubmit={(e) => { e.preventDefault(); void load() }}>
        <input className="input" style={{ flex: 1, minWidth: 0 }} placeholder="Search by file name" aria-label="Search by file name" value={search} onChange={(e) => setSearch(e.target.value)} />
        <button type="submit" className="btn">Search</button>
      </form>
      {error && <p className="error-text" role="alert">{error}</p>}
      {files === null && <p className="muted">Looking in your Google Drive…</p>}
      {files?.length === 0 && !error && <p className="muted" data-testid="drive-takeout-empty">No .zip files found. If your export is still being made, wait for Google's email, then try again.</p>}
      <div className="drive-files">
        {files?.map((f) => (
          <button key={f.id} type="button" className="drive-file" data-testid="drive-takeout-file" onClick={() => onPick(f)}>
            <Icon name="upload" size={20} />
            <span><strong>{f.name}</strong><span className="muted small">{formatSize(f.size)} · {new Date(f.modifiedTime).toLocaleString()}</span></span>
          </button>
        ))}
      </div>
    </Dialog>
  )
}

// ---------------- Sync ----------------
export function SyncScreen() {
  const sync = store.useStore((s) => s.sync)
  const account = store.useStore((s) => s.account)
  const overviewState = store.useStore((s) => drive.overviewOf(s).state)
  const overviewLabel = store.useStore((s) => drive.overviewOf(s).label)
  const history = useSyncExternalStore(drive.subscribeSyncHistory, drive.getSyncHistory)
  const [err, setErr] = useState('')
  const [cid, setCid] = useState(drive.clientId())
  const signedIn = drive.hasValidToken()
  const configured = !!drive.clientId()
  const origin = location.origin
  return (
    <div>
      <h1 className="page-title">Google Drive sync</h1>
      <p className="page-sub">The web app and the Android app share one copy of your notes in your Google Drive's hidden app folder. Edits on either side show up on the other after a sync. Images, sketches and voice notes sync too.</p>
      <div className="panel" data-testid="sync-panel">
        <div className="status-line">
          <Icon name={sync.kind === 'synced' ? 'cloud_done' : sync.kind === 'error' || sync.kind === 'setup' ? 'cloud_off' : 'cloud'} />
          <strong style={{ flex: 1, minWidth: 160 }}>
            {sync.kind === 'syncing' ? 'Syncing…' : sync.kind === 'synced' ? `Synced ${formatWhen(sync.at)}` : signedIn ? 'Signed in' : account.email ? 'Sign in again to sync' : 'Not connected'}
          </strong>
          {signedIn ? (
            <>
              <button type="button" className="btn primary" disabled={sync.kind === 'syncing'} onClick={() => drive.syncNow()}><Icon name="sync" size={18} /><span>Sync now</span></button>
              <button type="button" className="btn" onClick={() => drive.signOut()}>Sign out</button>
            </>
          ) : (
            <button type="button" className="btn primary" disabled={!configured} data-testid="google-sign-in" onClick={async () => {
              setErr('')
              try { await drive.signIn(!account.email); await drive.syncNow() } catch (e) { setErr(e instanceof Error ? e.message : String(e)) }
            }}>Sign in with Google</button>
          )}
        </div>
        {account.email && <p className="muted small">Account: {account.email}{account.lastSyncedAt ? ` · last synced ${formatWhen(account.lastSyncedAt)}` : ''}</p>}
        {sync.kind === 'synced' && <p className="muted small">{sync.downloaded} change{sync.downloaded === 1 ? '' : 's'} pulled from Drive, {sync.uploaded} notes saved to Drive.</p>}
        {overviewState !== 'off' && (
          <p className={`sync-overview ${overviewState}`} data-testid="sync-overview" data-state={overviewState}>
            <Icon name={drive.OVERVIEW_ICON[overviewState]} size={18} /><span>{overviewLabel}</span>
          </p>
        )}
        {sync.kind === 'error' && <p className="error-text">{sync.message}</p>}
        {err && <p className="error-text">{err}</p>}
        <p className="muted small">Use the same Google account as the phone app. Sync runs on its own a few seconds after each change, when you come back to the tab or window, every two minutes while it's open, and as soon as you're back online. A failed sync is retried with growing waits. Changes are always saved in this browser first, so nothing is lost while offline. Google asks you to sign in again after about an hour; the sync button then shows “Sign in again to sync” and one click picks up where it left off.</p>
      </div>
      {!configured && (
        <div className="panel">
          <h3>One-time setup</h3>
          <p>Google sign-in for the web needs a “Web application” OAuth client in MyKeep's Google Cloud project, with this site as an authorized JavaScript origin:</p>
          <p><code className="inline">{origin}</code></p>
        </div>
      )}
      <details className="panel" data-testid="sync-history">
        <summary style={{ cursor: 'pointer', fontWeight: 600 }}>Recent sync activity{history.length ? ` (${history.length})` : ''}</summary>
        {history.length === 0 ? (
          <p className="muted small" style={{ marginBottom: 0 }}>No sync runs recorded yet.</p>
        ) : (
          <div style={{ marginTop: 10 }}>
            <div className="row" style={{ justifyContent: 'flex-end', marginBottom: 6 }}>
              <button type="button" className="btn text sm" data-testid="sync-history-clear" onClick={() => drive.clearSyncHistory()}>Clear</button>
            </div>
            <ul className="dash-list" style={{ margin: 0 }}>
              {history.map((h, i) => (
                <li key={`${h.at}-${i}`} className="small" style={{ wordBreak: 'break-word' }}>
                  <strong>{h.status === 'synced' ? 'Synced' : 'Failed'}</strong>
                  <span className="muted"> · {formatWhen(h.at)}</span>
                  <div className={h.status === 'failed' ? 'error-text' : 'muted'}>{h.summary}</div>
                </li>
              ))}
            </ul>
          </div>
        )}
      </details>
      <details className="panel">
        <summary style={{ cursor: 'pointer', fontWeight: 600 }}>Advanced: OAuth client ID</summary>
        <p className="muted small">Leave this empty to use the client built into this version. Paste a different Web client ID to test another Google Cloud project.</p>
        <div className="row">
          <input className="input" value={cid} placeholder="xxxxxxxx.apps.googleusercontent.com" onChange={(e) => setCid(e.target.value)} />
          <button type="button" className="btn" onClick={() => { drive.setClientId(cid); store.toast('Client ID saved'); location.reload() }}>Save</button>
        </div>
      </details>
    </div>
  )
}

// ---------------- Settings ----------------
export function SettingsScreen() {
  const settings = store.useStore((s) => s.settings)
  const count = store.useStore((s) => s.stored.length)
  const perm = typeof Notification !== 'undefined' ? Notification.permission : 'unsupported'
  const [, force] = useState(0)
  const [clearing, setClearing] = useState(false)
  return (
    <div>
      <h1 className="page-title">Settings</h1>
      <div className="panels">
        <AppLockSettings />
        <ClipboardPanel />
        <div className="panel" data-testid="appearance-panel">
          <h3>Appearance</h3>
          <label className="field"><span>Theme</span>
            <select className="input" value={settings.theme} onChange={(e) => store.updateSettings({ theme: e.target.value as store.Theme })} data-testid="theme-select">
              <option value="system">Match the system</option><option value="light">Light paper</option><option value="dark">Dark paper</option>
            </select>
          </label>
          <label className="field"><span>Notes layout</span>
            <select className="input" value={settings.layout} onChange={(e) => store.updateSettings({ layout: e.target.value as 'grid' | 'list' })}>
              <option value="grid">Grid</option><option value="list">List</option>
            </select>
          </label>
          <hr style={{ border: 'none', borderTop: '1px solid var(--outline-subtle)', margin: '12px 0' }} />
          <div className="row" style={{ justifyContent: 'space-between', alignItems: 'center' }}>
            <strong style={{ fontSize: 14 }}>Note text</strong>
            <button
              type="button"
              className="btn text sm"
              disabled={settings.noteFontScale === 1 && settings.noteFontWeight === 400}
              data-testid="typography-reset"
              onClick={() => void store.updateSettings({ noteFontScale: 1, noteFontWeight: 400 })}
            >Reset to default</button>
          </div>
          <label className="field">
            <span className="row" style={{ justifyContent: 'space-between' }}>
              <span>Text size</span>
              <span style={{ color: 'var(--primary)' }} data-testid="font-scale-value">{store.noteFontScaleLabel(settings.noteFontScale)}</span>
            </span>
            <input
              type="range"
              min={store.NOTE_FONT_SCALE_MIN}
              max={store.NOTE_FONT_SCALE_MAX}
              step={store.NOTE_FONT_SCALE_STEP}
              value={settings.noteFontScale}
              aria-label="Note text size"
              data-testid="font-scale-slider"
              onChange={(e) => void store.updateSettings({ noteFontScale: Number(e.target.value) })}
            />
          </label>
          <label className="field">
            <span className="row" style={{ justifyContent: 'space-between' }}>
              <span>Boldness</span>
              <span style={{ color: 'var(--primary)' }} data-testid="font-weight-value">{store.noteFontWeightLabel(settings.noteFontWeight)}</span>
            </span>
            <input
              type="range"
              min={store.NOTE_FONT_WEIGHT_MIN}
              max={store.NOTE_FONT_WEIGHT_MAX}
              step={store.NOTE_FONT_WEIGHT_STEP}
              value={settings.noteFontWeight}
              aria-label="Note text boldness"
              data-testid="font-weight-slider"
              onChange={(e) => void store.updateSettings({ noteFontWeight: Number(e.target.value) })}
            />
          </label>
          <div className="typography-preview" data-testid="typography-preview">
            <div className="typography-preview-title">Sample note preview</div>
            <p className="typography-preview-body">Adjusts open notes, checklists, and Home card previews while <strong>bold words</strong> stay clear.</p>
            <div className="typography-preview-check"><Icon name="checkbox_blank" size={16} /><span>Checklist item preview</span></div>
          </div>
        </div>
        <InstallPanel />
        <ClipperPanel />
        <div className="panel">
          <h3>Saved searches</h3>
          {settings.savedSearches.length === 0
            ? <p className="muted small">Set filters on the notes page (type, color, tag, date or words), then press “Save search”.</p>
            : settings.savedSearches.map((x) => (
              <p key={x.id} className="row" style={{ justifyContent: 'space-between' }}>
                <span><Icon name="bookmark" size={16} /> {x.name}</span>
                <button type="button" className="icon-btn sm" aria-label={`Delete saved search ${x.name}`} onClick={() => void store.updateSettings({ savedSearches: settings.savedSearches.filter((y) => y.id !== x.id) })}><Icon name="delete" size={18} /></button>
              </p>
            ))}
          <h3 style={{ marginTop: 16 }}>Keyboard</h3>
          <p className="muted small">Press <kbd>?</kbd> anywhere for the list of shortcuts, <kbd>Ctrl</kbd> + <kbd>K</kbd> to jump to any note, and <kbd>Ctrl</kbd> + <kbd>J</kbd> for the AI assistant.</p>
        </div>
        <div className="panel" data-testid="writing-panel">
          <h3>Writing</h3>
          <label className="row"><input type="checkbox" checked={settings.spellCheck} data-testid="spellcheck-toggle" onChange={(e) => store.updateSettings({ spellCheck: e.target.checked })} /> <span>Check spelling as I type</span></label>
          <label className="row"><input type="checkbox" checked={settings.autoCapitalize} data-testid="autocap-toggle" onChange={(e) => store.updateSettings({ autoCapitalize: e.target.checked })} /> <span>Start sentences with a capital letter</span></label>
          <p className="muted small">In a note: <kbd>Ctrl</kbd> + <kbd>F</kbd> finds and replaces. <a href="#/replace">Find and replace in all notes</a>.</p>
        </div>
        <div className="panel" data-testid="privacy-panel">
          <h3>Privacy</h3>
          <label className="row"><input type="checkbox" checked={settings.hidePreviews} data-testid="hide-previews-toggle" onChange={(e) => store.updateSettings({ hidePreviews: e.target.checked })} /> <span>Hide note previews (cards show only titles)</span></label>
          <label className="field"><span>Lock the vault and sensitive notes after</span>
            <select className="input" value={settings.vaultAutoLockMinutes} data-testid="autolock-select" onChange={(e) => store.updateSettings({ vaultAutoLockMinutes: Number(e.target.value) })}>
              <option value={0}>Only when the page reloads</option><option value={1}>1 minute idle</option><option value={2}>2 minutes idle</option><option value={5}>5 minutes idle</option><option value={15}>15 minutes idle</option><option value={30}>30 minutes idle</option>
            </select>
          </label>
          <p className="muted small">Idle means no typing, clicks or scrolling here, or the tab being hidden. <a href="#/activity">Activity log</a> shows which device last changed each note.</p>
        </div>
        <BackupPanel />
        <div className="panel">
          <h3>Checklists</h3>
          <label className="row"><input type="checkbox" checked={settings.moveCheckedToBottom} onChange={(e) => store.updateSettings({ moveCheckedToBottom: e.target.checked })} /> <span>Move ticked items to the bottom</span></label>
        </div>
        <div className="panel">
          <h3>Reminders</h3>
          <p className="muted small">Browser notifications appear while MyKeep is open in a tab (it can be in the background).</p>
          <p>Notifications: <strong>{perm === 'granted' ? 'allowed' : perm === 'denied' ? 'blocked in browser settings' : perm === 'unsupported' ? 'not supported here' : 'not asked yet'}</strong></p>
          {perm === 'default' && <button type="button" className="btn" onClick={async () => { await Notification.requestPermission(); force((x) => x + 1) }}>Allow notifications</button>}
        </div>
        <div className="panel">
          <h3>About</h3>
          <p className="row">MyKeep for the web <VersionChip /></p>
          <p className="muted small">The version matches the Android app. The chip downloads that version's APK from GitHub Releases.</p>
          <p className="row"><a className="btn" href={`https://github.com/${__GITHUB_REPO__}`} target="_blank" rel="noopener noreferrer"><Icon name="github" size={18} /><span>Source on GitHub</span></a></p>
          <p className="muted small">{count} notes stored in this browser.</p>
          <p className="small" data-testid="legal-links"><a href="./privacy.html" target="_blank" rel="noopener">Privacy policy</a> · <a href="./terms.html" target="_blank" rel="noopener">Terms of service</a></p>
        </div>
        <div className="panel">
          <h3>This browser</h3>
          <p className="muted small">Removes every note, attachment and setting from this browser. Notes already synced to Google Drive stay there.</p>
          <button type="button" className="btn danger" onClick={() => setClearing(true)}>Clear local data</button>
          {clearing && <ConfirmDialog title="Clear local data?" message="Remove all MyKeep data from this browser? Notes already synced to Google Drive stay there."
            confirmLabel="Clear" danger onConfirm={() => void store.signOutAndForget()} onClose={() => setClearing(false)} />}
        </div>
      </div>
    </div>
  )
}


// ---------------- Scheduled backups ----------------
function BackupPanel() {
  const settings = store.useStore((s) => s.settings)
  const [busy, setBusy] = useState(false)
  const [folderUrl, setFolderUrl] = useState<string | null>(null)
  const [checking, setChecking] = useState(false)
  return (
    <div className="panel" data-testid="backup-panel">
      <h3>Scheduled backups</h3>
      <label className="row"><input type="checkbox" checked={settings.backupWeekly} data-testid="backup-toggle" onChange={(e) => store.updateSettings({ backupWeekly: e.target.checked })} /> <span>Back up to Google Drive every week</span></label>
      <label className="field"><span>Drive folder</span>
        <input className="input" value={settings.backupFolder} maxLength={80} data-testid="backup-folder" onChange={(e) => store.updateSettings({ backupFolder: e.target.value })} />
      </label>
      <p className="muted small">A JSON backup (the same file as Download backup) goes into this folder in your Drive, and only the newest 8 are kept. The browser can only back up while MyKeep is open; the phone app backs up in the background.</p>
      <p className="small">Last backup: <strong>{settings.lastBackupAt ? formatWhen(settings.lastBackupAt) : 'never'}</strong>{settings.lastBackupError ? <span className="error-text"> · {settings.lastBackupError}</span> : null}</p>
      <div className="row" style={{ gap: 8 }}>
        <button type="button" className="btn" disabled={busy} data-testid="backup-now" onClick={async () => {
          setBusy(true)
          try {
            const r = await backupNow(true)
            setFolderUrl(r.folderUrl)
            store.toast(`Saved ${r.name}${r.pruned ? `; removed ${r.pruned} older backup${r.pruned === 1 ? '' : 's'}` : ''}`)
          } catch (e) {
            const msg = e instanceof Error ? e.message : String(e)
            await store.updateSettings({ lastBackupError: msg })
            store.toast(msg)
          } finally { setBusy(false) }
        }}><Icon name="backup" size={18} /><span>{busy ? 'Backing up…' : 'Back up now'}</span></button>
        <button type="button" className="btn" disabled={checking || !settings.lastBackupAt} data-testid="backup-verify" onClick={async () => {
          setChecking(true)
          try {
            const r = await verifyBackupNow(true)
            store.toast(r.message)
          } catch (e) {
            store.toast(e instanceof Error ? e.message : String(e))
          } finally { setChecking(false) }
        }}><Icon name="done_circle" size={18} /><span>{checking ? 'Checking…' : 'Check backup'}</span></button>
        {folderUrl && <a className="btn text" href={folderUrl} target="_blank" rel="noopener noreferrer">Open folder</a>}
      </div>
      <h4 style={{ margin: '14px 0 4px' }}>Backup health check</h4>
      <p className="muted small">Once a month MyKeep downloads the newest backup and test-restores it, without changing your notes, to make sure it could really bring them back.</p>
      <p className="small" data-testid="backup-verify-status">Last verified: <strong>{settings.lastBackupVerifiedAt ? formatWhen(settings.lastBackupVerifiedAt) : 'never'}</strong>
        {settings.lastBackupVerifyMessage ? <span className={settings.lastBackupVerifyOk ? '' : 'error-text'}> · {settings.lastBackupVerifyMessage}</span> : null}</p>
    </div>
  )
}

// ---------------- Meeting notes from Calendar (mirrors Android MeetingNotesScreen) ----------------
export function MeetingNotesScreen() {
  const [authorized, setAuthorized] = useState(() => hasCalendarAccess())
  const [events, setEvents] = useState<MeetingEvent[] | null>(null)
  const [loading, setLoading] = useState(false)
  const [error, setError] = useState('')
  const [creatingId, setCreatingId] = useState<string | null>(null)

  const load = async (interactive: boolean) => {
    setError('')
    setLoading(true)
    try {
      const list = await meetingEvents(Date.now(), interactive)
      setAuthorized(true)
      setEvents(list)
    } catch (e) {
      setError(e instanceof Error ? e.message : "Couldn't read Google Calendar.")
      if (interactive) setAuthorized(hasCalendarAccess())
    } finally {
      setLoading(false)
    }
  }

  useEffect(() => {
    if (hasCalendarAccess()) void load(false)
  }, [])

  const createNoteFor = async (event: MeetingEvent) => {
    if (creatingId) return
    setCreatingId(`${event.eventId}_${event.startMillis}`)
    try {
      const draft = buildMeetingDraft(event)
      const n = await store.createNote(
        { title: draft.title, body: draft.body, sourceLabel: 'Google Calendar', sourceUrl: 'https://calendar.google.com/calendar/r/day' },
        'Meeting note',
      )
      freshNotes.add(n.id)
      go('notes')
      openNote(n.id)
    } finally {
      setCreatingId(null)
    }
  }

  const fmtTime = (ms: number) => new Date(ms).toLocaleTimeString([], { hour: 'numeric', minute: '2-digit' })

  return (
    <div className="meeting-screen" data-testid="meeting-notes-screen">
      <div className="row" style={{ justifyContent: 'space-between', flexWrap: 'wrap', gap: 8 }}>
        <h1 className="page-title">Meeting notes</h1>
        {authorized && (
          <button type="button" className="btn" disabled={loading} data-testid="meeting-notes-refresh" onClick={() => void load(false)}>
            <Icon name="sync" size={18} /><span>Refresh</span>
          </button>
        )}
      </div>

      {!authorized && !loading ? (
        <div className="panel meeting-panel" data-testid="meeting-notes-connect">
          <p style={{ marginTop: 0 }}>
            MyKeep needs to read your Google Calendar to fill meeting notes with the event&apos;s time, place, attendees and agenda. Nothing is sent anywhere else.
          </p>
          {error && <p className="error-text" role="alert" data-testid="meeting-notes-error">{error}</p>}
          <button type="button" className="btn primary" data-testid="meeting-notes-grant" onClick={() => void load(true)}>
            <Icon name="event" size={18} /><span>Allow calendar access</span>
          </button>
        </div>
      ) : loading && events === null ? (
        <div className="panel meeting-panel" role="status" data-testid="meeting-notes-loading">
          <p className="muted" style={{ margin: 0 }}>Loading your meetings…</p>
        </div>
      ) : error ? (
        <div className="panel meeting-panel" data-testid="meeting-notes-error-panel">
          <p className="error-text" role="alert" data-testid="meeting-notes-error" style={{ marginTop: 0 }}>{error}</p>
          <button type="button" className="btn" data-testid="meeting-notes-retry" onClick={() => void load(true)}>Try again</button>
        </div>
      ) : events && events.length === 0 ? (
        <div className="panel meeting-panel" data-testid="meeting-notes-empty">
          <p style={{ marginTop: 0 }}>No meetings now or in the next 12 hours.</p>
          <button type="button" className="btn" data-testid="meeting-notes-check-again" onClick={() => void load(false)}>Check again</button>
        </div>
      ) : (
        <div className="meeting-list" data-testid="meeting-notes-list">
          <p className="muted small" style={{ margin: '0 0 4px' }}>
            Pick a meeting to start a note filled with its time, place, attendees and agenda.
          </p>
          {(events ?? []).map((event) => {
            const key = `${event.eventId}_${event.startMillis}`
            const status = meetingStatus(event)
            const details = [
              event.location.trim(),
              event.attendees.length ? `${event.attendees.length} attendee${event.attendees.length === 1 ? '' : 's'}` : '',
            ].filter(Boolean).join(' · ')
            return (
              <button
                key={key}
                type="button"
                className="meeting-card"
                disabled={creatingId === key}
                data-testid="meeting-event"
                data-event-id={event.eventId}
                onClick={() => void createNoteFor(event)}
              >
                <span className={`meeting-status${status === 'NOW' ? ' now' : ''}`}>
                  {status} · {fmtTime(event.startMillis)} – {fmtTime(event.endMillis)}
                </span>
                <strong className="meeting-title">{event.title || 'Untitled meeting'}</strong>
                {details && <span className="muted small meeting-meta">{details}</span>}
              </button>
            )
          })}
        </div>
      )}
    </div>
  )
}
