// PDF and document attachments, text recognition in images and handwriting, and receipt
// recognition, for the note editor.
import { useState } from 'react'
import * as store from '../store'
import * as db from '../db'
import type { Attachment, Note } from '../model'
import { COVER_GRADIENTS, parseReceipt, receiptTitle, type Receipt } from '../domain/insights'
import { recognizeText } from '../docText'
import { Icon } from './Icon'
import { Dialog, useObjectUrl } from './common'

export function DocumentRow({ att, onRemove }: { att: Attachment; onRemove?: () => void }) {
  const url = useObjectUrl(att.id)
  const [show, setShow] = useState(false)
  const isPdf = att.mimeType === 'application/pdf' || /\.pdf$/i.test(att.caption)
  return (
    <div className="attachment-file" data-testid="document-attachment">
      <Icon name={isPdf ? 'pdf' : 'file'} />
      <span className="name" title={att.caption}>{att.caption || 'Document'}</span>
      {att.transcript && <button type="button" className="btn text sm" onClick={() => setShow(true)}>Text</button>}
      {url && <a className="btn text sm" href={url} target="_blank" rel="noopener noreferrer" download={isPdf ? undefined : att.caption}>{isPdf ? 'Open' : 'Download'}</a>}
      {onRemove && <button type="button" className="icon-btn sm" aria-label="Remove attachment" onClick={onRemove}><Icon name="close" size={18} /></button>}
      {show && (
        <Dialog title={att.caption || 'Document text'} onClose={() => setShow(false)} wide>
          {isPdf && url && <iframe title={att.caption} src={url} style={{ width: '100%', height: '50vh', border: '1px solid var(--outline)', borderRadius: 8 }} />}
          <pre className="doc-text" data-testid="document-text">{att.transcript}</pre>
        </Dialog>
      )}
    </div>
  )
}

/**
 * "Recognise text" for a note's images, scans and sketches: the text is kept with each
 * attachment, so search and Ask MyKeep find it. A receipt is offered as the note's title.
 */
export function RecognizeTextRow({ note, editable, onUpdate }: {
  note: Note
  editable: boolean
  onUpdate: (attachments: Attachment[], patch?: Partial<Note>) => Promise<void>
}) {
  const visuals = note.attachments.filter((a) => a.type === 'IMAGE' || a.type === 'DRAWING')
  const [busy, setBusy] = useState<number | null>(null)
  const [dismissed, setDismissed] = useState(false)
  const recognized = visuals.filter((a) => a.transcript.trim())
  const receipt: Receipt | null = recognized.length ? parseReceipt(recognized.map((a) => a.transcript).join('\n')) : null
  if (!visuals.length) return null
  const run = async () => {
    setBusy(0)
    const atts = [...note.attachments]
    let found = 0
    try {
      for (const [i, a] of atts.entries()) {
        if ((a.type !== 'IMAGE' && a.type !== 'DRAWING') || a.transcript.trim()) continue
        const blob = await db.getBlob(a.id)
        if (!blob) continue
        const text = await recognizeText(blob, (p) => setBusy(Math.round(p * 100)))
        if (text) { atts[i] = { ...a, transcript: text }; found++ }
      }
      await onUpdate(atts)
      store.toast(found ? `Recognised text in ${found} image${found === 1 ? '' : 's'}. Search now finds it.` : 'No text found in the images')
    } catch {
      store.toast("Couldn't recognise text. Check your connection: the first time downloads the reading model.")
    } finally {
      setBusy(null)
    }
  }
  return (
    <div className="chips" style={{ marginTop: 6 }} data-testid="recognize-row">
      {editable && visuals.some((a) => !a.transcript.trim()) && (
        <button type="button" className="chip" disabled={busy != null} data-testid="recognize-text" onClick={() => void run()}>
          <Icon name="text" size={18} />{busy == null ? 'Recognise text and handwriting' : `Reading… ${busy}%`}
        </button>
      )}
      {recognized.length > 0 && <span className="muted small" style={{ alignSelf: 'center' }}>Text recognised in {recognized.length} image{recognized.length === 1 ? '' : 's'}</span>}
      {editable && receipt && !dismissed && note.title.trim() !== receiptTitle(receipt) && (
        <span className="smart-date" data-testid="receipt-suggestion" style={{ flexBasis: '100%' }}>
          <Icon name="pdf" size={18} />
          <span style={{ flex: 1 }}>Looks like a receipt: {receiptTitle(receipt)}</span>
          <button type="button" className="btn text" onClick={async () => {
            const tag = store.getState().tags.find((t) => t.name.toLowerCase() === 'receipts' && !t.parentId) ?? await store.createTag('Receipts')
            await onUpdate(note.attachments, { title: receiptTitle(receipt), tagIds: [...new Set([...note.tagIds, tag.id])] })
            setDismissed(true)
          }}>Use as title, tag Receipts</button>
          <button type="button" className="icon-btn sm" aria-label="Dismiss" onClick={() => setDismissed(true)}><Icon name="close" size={16} /></button>
        </span>
      )}
    </div>
  )
}

/** Choose a note's cover: one of its pictures, a gradient, or none. */
export function CoverDialog({ note, onPick, onClose }: { note: Note; onPick: (coverKey: string | null) => void; onClose: () => void }) {
  const images = note.attachments.filter((a) => a.type === 'IMAGE' || a.type === 'DRAWING')
  return (
    <Dialog title="Note cover" onClose={onClose} testId="cover-dialog">
      <p className="muted small" style={{ marginTop: 0 }}>Shown at the top of the note's card.</p>
      <div className="cover-options">
        <button type="button" className={`cover-option${!note.coverKey ? ' sel' : ''}`} style={{ background: 'var(--surface-container)' }} onClick={() => onPick(null)}>No cover</button>
        {Object.entries(COVER_GRADIENTS).map(([name, [a, b]]) => (
          <button key={name} type="button" aria-label={`${name} gradient`} data-testid={`cover-${name}`} className={`cover-option${note.coverKey === `grad:${name}` ? ' sel' : ''}`}
            style={{ backgroundImage: `linear-gradient(135deg, ${a}, ${b})` }} onClick={() => onPick(`grad:${name}`)} />
        ))}
        {images.map((a) => <ImageCoverOption key={a.id} att={a} selected={note.coverKey === `img:${a.id}`} onPick={() => onPick(`img:${a.id}`)} />)}
      </div>
    </Dialog>
  )
}

function ImageCoverOption({ att, selected, onPick }: { att: Attachment; selected: boolean; onPick: () => void }) {
  const url = useObjectUrl(att.id)
  return <button type="button" aria-label={`Use ${att.caption || 'picture'} as cover`} className={`cover-option${selected ? ' sel' : ''}`} style={{ backgroundImage: url ? `url("${url}")` : undefined }} onClick={onPick} />
}
