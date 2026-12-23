import * as whenDone from '../domain/whenDone'
import { memo } from 'react'
import { hasLocation, isPrivate, noteColor, sortedChecklist, tagColorCss, type Attachment, type Note, type Tag } from '../model'
import { parseRecurrence, recurrenceShortLabel } from '../domain/notes'
import { parseCover } from '../domain/insights'
import { Markdown } from './Markdown'
import { usePower } from '../power'
import { effectiveColor } from '../domain/powerLists'
import { Icon } from './Icon'
import { formatDuration, formatWhen, useObjectUrl } from './common'
import { SyncDot } from './editingTools'
import type { NoteSyncState } from '../domain/reliability'

function Thumb({ id, alt }: { id: string; alt: string }) {
  const url = useObjectUrl(id)
  return url ? <img src={url} alt={alt} loading="lazy" /> : <div style={{ aspectRatio: '4 / 3', background: 'var(--surface-variant)' }} />
}

/** The first frame of a video, with a play mark. */
function VideoThumb({ att }: { att: Attachment }) {
  const url = useObjectUrl(att.id)
  return (
    <div className="card-video" data-testid="card-video">
      {url ? <video src={`${url}#t=0.5`} muted playsInline preload="metadata" aria-label={att.caption || 'Video'} /> : <div style={{ aspectRatio: '16 / 9' }} />}
      <Icon name="play" size={40} />
    </div>
  )
}

function CoverImage({ id }: { id: string }) {
  const url = useObjectUrl(id)
  return <div className="cover" data-testid="card-cover" style={{ backgroundImage: url ? `url("${url}")` : undefined, background: url ? undefined : 'var(--surface-variant)' }} />
}

export const NoteCard = memo(function NoteCard({ note, open, tags, dark, selected, selecting, onOpen, onToggleSelect, titleOnly, syncState, pinnedHere, drag, selectTestId, selectLabel }: {
  /** Drag-to-reorder handlers, in Sort: Custom. */
  drag?: React.HTMLAttributes<HTMLDivElement> & { draggable?: boolean }
  note: Note
  /** Hide previews: only the title shows (for use in public). */
  titleOnly?: boolean
  syncState?: NoteSyncState
  /** Pinned inside the tag being viewed. */
  pinnedHere?: boolean
  open: boolean
  tags: Tag[]
  dark: boolean
  selected: boolean
  selecting: boolean
  onOpen: (n: Note) => void
  onToggleSelect: (n: Note) => void
  selectTestId?: string
  selectLabel?: string
}) {
  // Note colors by rule: notes left in the default color take the first matching rule's color.
  const rules = usePower((p) => p.colorRules)
  const c = noteColor(isPrivate(note) ? note.colorKey : effectiveColor(note, rules))
  const visuals = note.attachments.filter((a) => a.type === 'IMAGE' || a.type === 'DRAWING')
  const voices = note.attachments.filter((a) => a.type === 'VOICE')
  const videos = note.attachments.filter((a) => a.type === 'VIDEO')
  const items = sortedChecklist(note)
  const shownItems = items.slice(0, 8)
  const tagById = new Map(tags.map((t) => [t.id, t]))
  const rec = parseRecurrence(note.recurrenceRule)
  const masked = isPrivate(note) && !open
  const cover = parseCover(note.coverKey, note)
  const hidden = !masked && !!titleOnly
  const label = note.title || (masked ? 'Locked note' : note.body.slice(0, 60) || 'Untitled note')
  return (
    <div
      className={`card${selected ? ' selected' : ''}`}
      style={{ ['--note-bg' as string]: dark ? c.darkBg : c.lightBg, ['--note-border' as string]: dark ? c.darkBorder : c.lightBorder }}
      // An article, not a button: it holds its own select button, and buttons can't nest. Enter or
      // Space opens it, as before.
      role="article"
      tabIndex={0}
      aria-label={label}
      aria-keyshortcuts="Enter"
      data-testid="note-card"
      data-note-id={note.id}
      {...drag}
      onClick={(e) => { if (selecting || e.ctrlKey || e.metaKey || e.shiftKey) onToggleSelect(note); else onOpen(note) }}
      onKeyDown={(e) => { if (e.key === 'Enter' || e.key === ' ') { e.preventDefault(); if (selecting) onToggleSelect(note); else onOpen(note) } }}
      onContextMenu={(e) => { e.preventDefault(); onToggleSelect(note) }}
    >
      {!masked && !hidden && cover?.kind === 'gradient' && <div className="cover" data-testid="card-cover" style={{ backgroundImage: `linear-gradient(135deg, ${cover.colors[0]}, ${cover.colors[1]})` }} />}
      {!masked && !hidden && cover?.kind === 'image' && <CoverImage id={cover.attachmentId} />}
      {!masked && !hidden && !cover && visuals.length > 0 && (
        <div className="card-media">{visuals.slice(0, 3).map((a) => <Thumb key={a.id} id={a.id} alt={a.caption || 'Image'} />)}</div>
      )}
      {!masked && !hidden && !cover && visuals.length === 0 && videos.length > 0 && <VideoThumb att={videos[0]} />}
      <button type="button" className="icon-btn sm select-box" aria-label={selectLabel ?? (selected ? 'Deselect note' : 'Select note')} aria-pressed={selected}
        data-testid={selectTestId}
        onClick={(e) => { e.stopPropagation(); onToggleSelect(note) }}>
        <Icon name={selected ? 'checkbox' : 'checkbox_blank'} size={20} />
      </button>
      {(note.isPinned || pinnedHere) && <span className="card-pin" aria-label={pinnedHere ? 'Pinned in this tag' : 'Pinned'}><Icon name="pin" size={18} /></span>}
      {masked ? (
        <div className="locked">
          <Icon name={note.sensitiveKey ? 'key' : 'lock'} size={20} />
          <span>{note.sensitiveKey ? 'Sensitive note with its own password' : 'Locked note'}</span>
        </div>
      ) : hidden ? (
        <h3 className="card-title" data-testid="card-title-only">{note.title.trim() || 'Untitled note'}</h3>
      ) : (
        <>
          {note.title.trim() && <h3 className="card-title">{note.title}</h3>}
          {note.body.trim() && <div className="card-body"><Markdown plain text={note.body.length > 1200 ? note.body.slice(0, 1200) : note.body} /></div>}
          {note.noteType === 'CHECKLIST' && items.length > 0 && (
            <div>
              {shownItems.map((it) => (
                <div key={it.id} className={`card-check${it.isChecked ? ' done' : ''}`} style={{ paddingInlineStart: it.indentLevel * 16 }}>
                  <Icon name={it.isChecked ? 'checkbox' : 'checkbox_blank'} size={16} />
                  <span>{it.text}</span>
                </div>
              ))}
              {items.length > shownItems.length && <div className="more-items">+ {items.length - shownItems.length} more</div>}
            </div>
          )}
          {!note.title.trim() && !note.body.trim() && items.length === 0 && visuals.length === 0 && voices.length === 0 && videos.length === 0 && (
            <div className="card-body" style={{ fontStyle: 'italic' }}>Empty note</div>
          )}
        </>
      )}
      <div className="card-meta">
        {!masked && voices.map((v) => (
          <span key={v.id} className="badge"><Icon name="mic" /><span>{formatDuration(v.durationMs)}</span></span>
        ))}
        {!masked && videos.map((v) => (
          <span key={v.id} className="badge" data-testid="card-video-badge"><Icon name="videocam" /><span>{v.durationMs > 0 ? formatDuration(v.durationMs) : 'Video'}</span></span>
        ))}
        {note.reminderTimeMillis != null && (
          <span className="badge"><Icon name="alarm" /><span>{formatWhen(note.reminderTimeMillis)}</span></span>
        )}
        {hasLocation(note) && <span className="badge"><Icon name="place" /><span>{note.locationName || note.locationAddress || 'Location'}</span></span>}
        {rec && <span className="badge"><Icon name="refresh" /><span>{recurrenceShortLabel(rec)}</span></span>}
        {note.destructAt != null && !note.isTrashed && <span className="badge" data-testid="card-countdown"><Icon name="hourglass" /><span>{whenDone.countdownBadge(note.destructAt, Date.now())}</span></span>}
        {note.destructAt == null && note.doneAt == null && whenDone.summary(note) && <span className="badge"><Icon name="hourglass" /><span>{note.whenDone === whenDone.ARCHIVE ? 'Archives' : 'Self-destructs'}</span></span>}
        {note.isLocked && open && <span className="badge"><Icon name="lock" /><span>Vault</span></span>}
        {note.tagIds.map((id) => tagById.get(id)).filter(Boolean).map((t) => (
          <span key={t!.id} className="badge" style={{ background: tagColorCss(t!.colorHex) + '26' }}><span>{t!.name}</span></span>
        ))}
        {!masked && note.attachments.some((a) => a.type === 'LINK_PREVIEW') && <span className="badge"><Icon name="link" /><span>Link</span></span>}
        {!masked && note.attachments.some((a) => a.type === 'DOCUMENT') && <span className="badge"><Icon name="attach" /><span>{note.attachments.filter((a) => a.type === 'DOCUMENT').length} file{note.attachments.filter((a) => a.type === 'DOCUMENT').length === 1 ? '' : 's'}</span></span>}
        {note.conflict && <span className="badge" data-testid="card-conflict"><Icon name="warning" /><span>2 versions</span></span>}
        {syncState && syncState !== 'synced' && syncState !== 'off' && <SyncDot state={syncState} size={14} />}
      </div>
    </div>
  )
})
