import { useEffect, useState } from 'react'
import * as store from '../store'
import { sortedChecklist, type Note, type NoteVersion } from '../model'
import { diffLines } from '../domain/notes'
import { Dialog } from './common'

function versionText(title: string, body: string, checklistJson: string): string {
  let items: { text: string; isChecked: boolean; indentLevel?: number }[] = []
  try { items = JSON.parse(checklistJson) } catch { /* none */ }
  return [title, body, ...items.map((i) => `${'  '.repeat(i.indentLevel ?? 0)}[${i.isChecked ? 'x' : ' '}] ${i.text}`)].filter((s) => s !== '').join('\n')
}

export function HistoryDialog({ note, onClose, onRestored }: { note: Note; onClose: () => void; onRestored: () => void }) {
  const [versions, setVersions] = useState<NoteVersion[] | null>(null)
  const [sel, setSel] = useState<NoteVersion | null>(null)
  useEffect(() => { store.versionsFor(note.id).then((v) => { setVersions(v); setSel(v[0] ?? null) }) }, [note.id])
  const current = versionText(note.title, note.body, JSON.stringify(sortedChecklist(note)))
  const diff = sel ? diffLines(current, versionText(sel.titleSnapshot, sel.bodySnapshot, sel.checklistJsonSnapshot)) : []
  const added = diff.filter((d) => d.kind === 'ADDED').length
  const removed = diff.filter((d) => d.kind === 'REMOVED').length
  return (
    <Dialog title={`Version history (${versions?.length ?? 0})`} onClose={onClose} wide testId="history-dialog" footer={<>
      <button type="button" className="btn text" onClick={onClose}>Close</button>
      <button type="button" className="btn primary" disabled={!sel || (added === 0 && removed === 0)} onClick={async () => { if (sel) { await store.restoreVersion(note.id, sel); onRestored() } }}>Restore this version</button>
    </>}>
      {versions == null ? <p className="muted">Loading…</p> : versions.length === 0 ? <p className="muted">No saved versions yet. A version is saved each time you leave EDIT mode after a change.</p> : (
        <div className="panels" style={{ gridTemplateColumns: 'repeat(auto-fit, minmax(min(100%, 260px), 1fr))' }}>
          <div>
            {versions.map((v) => (
              <button key={v.id} type="button" className={`version-item${sel?.id === v.id ? ' on' : ''}`} style={{ width: '100%', background: 'none', textAlign: 'start', color: 'inherit' }} onClick={() => setSel(v)}>
                <div className="grow">
                  <div style={{ fontWeight: 600 }}>{new Date(v.savedAt).toLocaleString()}</div>
                  <div className="muted small">{v.changeLabel}</div>
                </div>
              </button>
            ))}
          </div>
          <div style={{ minWidth: 0 }}>
            {sel && (
              <>
                <p className="small muted" style={{ marginTop: 0 }}>Restoring would add {added} line{added === 1 ? '' : 's'} and remove {removed}.</p>
                <div className="diff">{diff.map((d, i) => <div key={i} className={d.kind}>{d.kind === 'ADDED' ? '+ ' : d.kind === 'REMOVED' ? '− ' : '  '}{d.text || ' '}</div>)}</div>
              </>
            )}
          </div>
        </div>
      )}
    </Dialog>
  )
}
