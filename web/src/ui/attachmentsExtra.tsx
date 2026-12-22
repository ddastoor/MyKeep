// PDF and document attachments, text recognition in images and handwriting, receipt
// recognition, and QR code photo reconstruction, for the note editor.
import { useEffect, useMemo, useState } from 'react'
import * as store from '../store'
import * as db from '../db'
import type { Attachment, Note } from '../model'
import { COVER_GRADIENTS, parseReceipt, receiptTitle, type Receipt } from '../domain/insights'
import { buildCleanQrSvg, decodeQrFromBlob, describeQrPayload, hasMatchingCleanQr, isCleanQrCaption } from '../domain/qrPhoto'
import { recognizeText } from '../docText'
import { Icon } from './Icon'
import { Dialog, copyText, useObjectUrl } from './common'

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
export function RecognizeTextRow({ note, editable, onUpdate, onScanQr }: {
  note: Note
  editable: boolean
  onUpdate: (attachments: Attachment[], patch?: Partial<Note>) => Promise<void>
  onScanQr?: () => void
}) {
  const visuals = note.attachments.filter((a) => a.type === 'IMAGE' || a.type === 'DRAWING')
  const rawPhotos = note.attachments.filter((a) => a.type === 'IMAGE' && !isCleanQrCaption(a.caption))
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
      {onScanQr && rawPhotos.length > 0 && (
        <button type="button" className="chip" data-testid="scan-qr-photos" onClick={onScanQr}>
          <Icon name="qr" size={18} />Scan for QR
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

// ------------------------------------------------------------------ QR Code Reconstruction

const qrScanCache = new Map<string, string>()

async function scanNotePhotosForQr(attachments: Attachment[], force = false): Promise<string[]> {
  const found = new Set<string>()
  for (const a of attachments) {
    if (a.type !== 'IMAGE' || isCleanQrCaption(a.caption)) continue
    let val = force ? undefined : qrScanCache.get(a.id)
    if (val === undefined) {
      const blob = await db.getBlob(a.id)
      val = blob ? (await decodeQrFromBlob(blob)) ?? '' : ''
      qrScanCache.set(a.id, val)
    }
    if (val) found.add(val)
  }
  return [...found]
}

/**
 * Automatically detects QR codes inside a note's photos and offers a crisp square reconstructed QR
 * preview with one-tap "Insert clean QR". Also used inside NoteInsights.
 */
export function QrPhotoSection({ note, onInsertQr, manualScanRequest = 0, inInsights = false }: {
  note: Note
  onInsertQr?: (payload: string) => Promise<void>
  manualScanRequest?: number
  inInsights?: boolean
}) {
  const rawPhotoKey = note.attachments
    .filter((a) => a.type === 'IMAGE' && !isCleanQrCaption(a.caption))
    .map((a) => a.id)
    .join(',')
  const [payloads, setPayloads] = useState<string[]>([])
  const [scanning, setScanning] = useState(false)
  const [inserting, setInserting] = useState<string | null>(null)
  const [dismissed, setDismissed] = useState<Set<string>>(() => new Set())

  useEffect(() => {
    if (!rawPhotoKey) { setPayloads([]); return }
    let cancelled = false
    setScanning(true)
    void scanNotePhotosForQr(note.attachments, false).then((hits) => {
      if (!cancelled) { setPayloads(hits); setScanning(false) }
    })
    return () => { cancelled = true }
  }, [rawPhotoKey]) // eslint-disable-line react-hooks/exhaustive-deps

  useEffect(() => {
    if (!manualScanRequest || !rawPhotoKey) return
    let cancelled = false
    setDismissed(new Set())
    setScanning(true)
    void scanNotePhotosForQr(note.attachments, true).then((hits) => {
      if (cancelled) return
      setPayloads(hits)
      setScanning(false)
      if (!hits.length) store.toast('No QR code found in these photos')
    })
    return () => { cancelled = true }
  }, [manualScanRequest]) // eslint-disable-line react-hooks/exhaustive-deps

  const visible = useMemo(() => {
    if (inInsights) return payloads
    return payloads.filter((p) => !dismissed.has(p) && !hasMatchingCleanQr(note.attachments, p))
  }, [payloads, dismissed, note.attachments, inInsights])

  if (!rawPhotoKey) return null

  const runRescan = () => {
    setScanning(true)
    void scanNotePhotosForQr(note.attachments, true).then((hits) => {
      setPayloads(hits)
      setScanning(false)
      if (!hits.length) store.toast('No QR code found in these photos')
    })
  }

  if (inInsights) {
    return (
      <div className="insights-sec" data-testid="insights-qr-section">
        <div className="row" style={{ justifyContent: 'space-between', alignItems: 'center', marginBottom: 4 }}>
          <strong>QR codes in photos</strong>
          <button type="button" className="btn text sm" disabled={scanning} data-testid="insights-rescan-qr" onClick={runRescan}>
            {scanning ? 'Scanning…' : 'Rescan'}
          </button>
        </div>
        {!scanning && visible.length === 0 && <p className="muted small">No QR code detected in the attached photos.</p>}
        {visible.map((payload) => (
          <QrDetectedCard
            key={payload}
            payload={payload}
            alreadyAdded={hasMatchingCleanQr(note.attachments, payload)}
            inserting={inserting === payload}
            testId="insights-qr-card"
            insertTestId="insights-insert-qr"
            onInsert={onInsertQr ? async () => { setInserting(payload); try { await onInsertQr(payload) } finally { setInserting(null) } } : undefined}
          />
        ))}
      </div>
    )
  }

  if (!visible.length) return null

  return (
    <div className="qr-detected-stack">
      {visible.map((payload, idx) => (
        <QrDetectedCard
          key={payload}
          payload={payload}
          alreadyAdded={false}
          inserting={inserting === payload}
          testId={idx === 0 ? 'qr-detected-card' : `qr-detected-card-${idx}`}
          insertTestId={idx === 0 ? 'insert-clean-qr' : `insert-clean-qr-${idx}`}
          onInsert={onInsertQr ? async () => { setInserting(payload); try { await onInsertQr(payload) } finally { setInserting(null) } } : undefined}
          onDismiss={() => setDismissed((prev) => new Set(prev).add(payload))}
        />
      ))}
    </div>
  )
}

function QrDetectedCard({ payload, alreadyAdded, inserting, testId, insertTestId, onInsert, onDismiss }: {
  payload: string
  alreadyAdded: boolean
  inserting: boolean
  testId: string
  insertTestId: string
  onInsert?: () => Promise<void>
  onDismiss?: () => void
}) {
  const summary = useMemo(() => describeQrPayload(payload), [payload])
  const svg = useMemo(() => buildCleanQrSvg(payload), [payload])
  return (
    <div className="qr-detected-card" data-testid={testId}>
      <div className="qr-detected-top">
        <div className="qr-preview-box">
          <svg width={80} height={80} viewBox={`0 0 ${svg.box} ${svg.box}`} role="img" aria-label="Reconstructed square QR code preview" shapeRendering="crispEdges">
            <rect width={svg.box} height={svg.box} fill="#ffffff" />
            <path d={svg.d} fill="#000000" />
          </svg>
        </div>
        <div className="qr-detected-info">
          <div className="row" style={{ justifyContent: 'space-between', alignItems: 'center', gap: 4 }}>
            <span className="qr-detected-eyebrow">QR code detected</span>
            {onDismiss && (
              <button type="button" className="icon-btn sm" aria-label="Dismiss QR suggestion" onClick={onDismiss}>
                <Icon name="close" size={16} />
              </button>
            )}
          </div>
          <strong className="qr-detected-title">{summary.title}</strong>
          {summary.subtitle && <span className="muted small qr-detected-sub">{summary.subtitle}</span>}
        </div>
      </div>
      <div className="qr-detected-actions">
        {alreadyAdded ? (
          <span className="small" style={{ color: 'var(--secondary)', display: 'inline-flex', alignItems: 'center', gap: 4 }}>
            <Icon name="check" size={16} /> Clean QR added
          </span>
        ) : onInsert ? (
          <button type="button" className="btn primary sm" disabled={inserting} data-testid={insertTestId} onClick={() => void onInsert()}>
            <Icon name="qr" size={16} /><span>{inserting ? 'Creating…' : 'Insert clean QR'}</span>
          </button>
        ) : null}
        <button type="button" className="btn tonal sm" data-testid="copy-qr-payload" onClick={() => void copyText(payload, 'QR text copied')}>
          <Icon name="copy" size={16} /><span>Copy</span>
        </button>
      </div>
    </div>
  )
}
