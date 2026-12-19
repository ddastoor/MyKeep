import { useEffect, useMemo, useRef, useState } from 'react'
import { createPortal } from 'react-dom'
import { Icon } from './Icon'
import { Dialog, formatDuration } from './common'
import type { Attachment } from '../model'
import * as store from '../store'

// ---------------- Drawing ----------------
interface Stroke { color: string; width: number; points: [number, number][]; erase: boolean }
const PENS = ['#1F1D1A', '#C2593F', '#3E6B5C', '#4A6FA5', '#B5852A', '#7B5EA7']
const W = 1200, H = 900

export function DrawingDialog({ onClose, onSave }: { onClose: () => void; onSave: (png: Blob, strokes: number) => Promise<void> | void }) {
  const canvas = useRef<HTMLCanvasElement>(null)
  const [strokes, setStrokes] = useState<Stroke[]>([])
  const [redo, setRedo] = useState<Stroke[]>([])
  const [color, setColor] = useState(PENS[0])
  const [width, setWidth] = useState(6)
  const [erase, setErase] = useState(false)
  const current = useRef<Stroke | null>(null)
  const [saving, setSaving] = useState(false)

  const paint = (list: Stroke[]) => {
    const ctx = canvas.current?.getContext('2d')
    if (!ctx) return
    ctx.fillStyle = '#FFFFFF'
    ctx.fillRect(0, 0, W, H)
    ctx.lineCap = 'round'
    ctx.lineJoin = 'round'
    for (const s of list) {
      ctx.strokeStyle = s.erase ? '#FFFFFF' : s.color
      ctx.lineWidth = s.width
      ctx.beginPath()
      s.points.forEach(([x, y], i) => (i ? ctx.lineTo(x, y) : ctx.moveTo(x, y)))
      if (s.points.length === 1) ctx.lineTo(s.points[0][0] + 0.1, s.points[0][1])
      ctx.stroke()
    }
  }
  useEffect(() => paint(strokes), [strokes])

  const pos = (e: React.PointerEvent): [number, number] => {
    const r = canvas.current!.getBoundingClientRect()
    return [((e.clientX - r.left) / r.width) * W, ((e.clientY - r.top) / r.height) * H]
  }
  return (
    <Dialog title="Sketch" onClose={onClose} wide testId="drawing-dialog" footer={<>
      <button type="button" className="btn text" onClick={onClose}>Cancel</button>
      <button type="button" className="btn primary" disabled={!strokes.length || saving} data-testid="drawing-save" onClick={() => {
        setSaving(true)
        canvas.current!.toBlob(async (b) => { if (b) await onSave(b, strokes.length); setSaving(false) }, 'image/png')
      }}>Attach sketch</button>
    </>}>
      <div className="row" style={{ marginBottom: 10 }}>
        {PENS.map((p) => (
          <button key={p} type="button" className={`swatch${!erase && color === p ? ' selected' : ''}`} style={{ background: p, width: 32, height: 32 }}
            aria-label={`Pen color ${p}`} onClick={() => { setColor(p); setErase(false) }} />
        ))}
        <button type="button" className={`icon-btn${erase ? ' active' : ''}`} aria-label="Eraser" title="Eraser" aria-pressed={erase} onClick={() => setErase(!erase)}><Icon name="delete" /></button>
        <label className="row small muted" style={{ gap: 6 }}>Size
          <input type="range" min={2} max={30} value={width} onChange={(e) => setWidth(Number(e.target.value))} aria-label="Pen size" />
        </label>
        <span style={{ flex: 1 }} />
        <button type="button" className="icon-btn" aria-label="Undo stroke" disabled={!strokes.length} onClick={() => { setRedo([strokes[strokes.length - 1], ...redo]); setStrokes(strokes.slice(0, -1)) }}><Icon name="undo" /></button>
        <button type="button" className="icon-btn" aria-label="Redo stroke" disabled={!redo.length} onClick={() => { setStrokes([...strokes, redo[0]]); setRedo(redo.slice(1)) }}><Icon name="redo" /></button>
        <button type="button" className="icon-btn" aria-label="Clear canvas" disabled={!strokes.length} onClick={() => { setRedo([]); setStrokes([]) }}><Icon name="delete_forever" /></button>
      </div>
      <div className="draw-canvas-wrap">
        <canvas ref={canvas} width={W} height={H} data-testid="drawing-canvas"
          onPointerDown={(e) => {
            e.currentTarget.setPointerCapture(e.pointerId)
            current.current = { color, width: erase ? width * 3 : width, erase, points: [pos(e)] }
            setRedo([])
            setStrokes((s) => [...s, current.current!])
          }}
          onPointerMove={(e) => {
            if (!current.current) return
            current.current.points.push(pos(e))
            setStrokes((s) => [...s.slice(0, -1), { ...current.current! }])
          }}
          onPointerUp={() => { current.current = null }}
          onPointerCancel={() => { current.current = null }}
        />
      </div>
    </Dialog>
  )
}

// ---------------- Voice ----------------
type SpeechRec = { continuous: boolean; interimResults: boolean; lang: string; start(): void; stop(): void; onresult: ((e: { resultIndex: number; results: ArrayLike<ArrayLike<{ transcript: string }> & { isFinal: boolean }> }) => void) | null; onerror: (() => void) | null }

function pickMime(): string {
  const prefs = ['audio/mp4', 'audio/webm;codecs=opus', 'audio/webm', 'audio/ogg;codecs=opus']
  return prefs.find((m) => typeof MediaRecorder !== 'undefined' && MediaRecorder.isTypeSupported(m)) ?? ''
}

export function VoiceDialog({ onClose, onSave }: { onClose: () => void; onSave: (blob: Blob, durationMs: number, transcript: string) => Promise<void> | void }) {
  const [phase, setPhase] = useState<'idle' | 'recording' | 'done' | 'error'>('idle')
  const [error, setError] = useState('')
  const [elapsed, setElapsed] = useState(0)
  const [transcript, setTranscript] = useState('')
  const [interim, setInterim] = useState('')
  const [blob, setBlob] = useState<Blob | null>(null)
  const [url, setUrl] = useState<string | null>(null)
  const rec = useRef<MediaRecorder | null>(null)
  const speech = useRef<SpeechRec | null>(null)
  const started = useRef(0)
  const stream = useRef<MediaStream | null>(null)
  const timer = useRef<number | undefined>(undefined)

  useEffect(() => () => {
    clearInterval(timer.current)
    stream.current?.getTracks().forEach((t) => t.stop())
    try { speech.current?.stop() } catch { /* already stopped */ }
  }, [])
  useEffect(() => () => { if (url) URL.revokeObjectURL(url) }, [url])

  const start = async () => {
    setError('')
    try {
      const s = await navigator.mediaDevices.getUserMedia({ audio: true })
      stream.current = s
      const mime = pickMime()
      const r = new MediaRecorder(s, mime ? { mimeType: mime } : undefined)
      const chunks: Blob[] = []
      r.ondataavailable = (e) => { if (e.data.size) chunks.push(e.data) }
      r.onstop = () => {
        const b = new Blob(chunks, { type: (r.mimeType || mime || 'audio/webm').split(';')[0] })
        setBlob(b)
        setUrl(URL.createObjectURL(b))
        setPhase('done')
        s.getTracks().forEach((t) => t.stop())
      }
      r.start(250)
      rec.current = r
      started.current = Date.now()
      setElapsed(0)
      timer.current = window.setInterval(() => setElapsed(Date.now() - started.current), 200)
      setPhase('recording')
      const SR = (window as unknown as { SpeechRecognition?: new () => SpeechRec; webkitSpeechRecognition?: new () => SpeechRec })
      const Ctor = SR.SpeechRecognition ?? SR.webkitSpeechRecognition
      if (Ctor) {
        const sp = new Ctor()
        sp.continuous = true
        sp.interimResults = true
        sp.lang = navigator.language || 'en-US'
        sp.onresult = (e) => {
          let fin = ''
          let tmp = ''
          for (let i = e.resultIndex; i < e.results.length; i++) {
            const res = e.results[i]
            if (res.isFinal) fin += res[0].transcript
            else tmp += res[0].transcript
          }
          if (fin) setTranscript((t) => (t + ' ' + fin).trim())
          setInterim(tmp)
        }
        sp.onerror = () => undefined
        try { sp.start(); speech.current = sp } catch { /* speech optional */ }
      }
    } catch (e) {
      setPhase('error')
      setError(e instanceof DOMException && e.name === 'NotAllowedError' ? 'Microphone permission was denied. Allow it in the address bar and try again.' : "Couldn't start recording on this device.")
    }
  }
  const stop = () => {
    clearInterval(timer.current)
    setElapsed(Date.now() - started.current)
    rec.current?.stop()
    try { speech.current?.stop() } catch { /* ignore */ }
    setInterim('')
  }
  return (
    <Dialog title="Voice note" onClose={onClose} testId="voice-dialog" footer={<>
      <button type="button" className="btn text" onClick={onClose}>Cancel</button>
      <button type="button" className="btn primary" disabled={phase !== 'done' || !blob} data-testid="voice-save" onClick={() => blob && onSave(blob, elapsed, transcript.trim())}>Save voice note</button>
    </>}>
      <div style={{ display: 'grid', placeItems: 'center', gap: 12, padding: '12px 0' }}>
        <div style={{ fontFamily: 'var(--mono)', fontSize: 32 }} aria-live="polite">{formatDuration(elapsed)}</div>
        {phase === 'recording' ? (
          <button type="button" className="fab" style={{ background: 'var(--error)' }} aria-label="Stop recording" data-testid="voice-stop" onClick={stop}><Icon name="stop" size={28} /></button>
        ) : (
          <button type="button" className="fab" aria-label={phase === 'done' ? 'Record again' : 'Start recording'} data-testid="voice-start" onClick={start}><Icon name="mic" size={28} /></button>
        )}
        <span className="muted small">{phase === 'recording' ? 'Recording… tap stop when you are done.' : phase === 'done' ? 'Listen back, then save.' : 'Tap the microphone to start.'}</span>
      </div>
      {url && <audio controls src={url} style={{ width: '100%' }} />}
      {(transcript || interim) && (
        <label className="field"><span>Transcript (added to the note text, and used by search)</span>
          <textarea className="input" value={transcript + (interim ? ' ' + interim : '')} onChange={(e) => setTranscript(e.target.value)} />
        </label>
      )}
      {error && <p className="error-text">{error}</p>}
    </Dialog>
  )
}

// ---------------- Image viewer ----------------
export function ImageViewer({ images, index, onClose, onDelete }: { images: Attachment[]; index: number; onClose: () => void; onDelete?: (a: Attachment) => void }) {
  const [i, setI] = useState(index)
  const [url, setUrl] = useState<string | null>(null)
  const [zoom, setZoom] = useState(false)
  const a = images[i]
  useEffect(() => { let live = true; store.attachmentUrl(a.id).then((u) => live && setUrl(u)); return () => { live = false } }, [a.id])
  useEffect(() => {
    const k = (e: KeyboardEvent) => {
      if (e.key === 'Escape') { e.stopPropagation(); onClose() }
      if (e.key === 'ArrowRight') setI((x) => Math.min(images.length - 1, x + 1))
      if (e.key === 'ArrowLeft') setI((x) => Math.max(0, x - 1))
    }
    window.addEventListener('keydown', k, true)
    return () => window.removeEventListener('keydown', k, true)
  }, [images.length, onClose])
  return createPortal(
    <div className="viewer" role="dialog" aria-label="Image viewer" data-testid="image-viewer">
      <div className="bar">
        <button type="button" className="icon-btn" aria-label="Close" onClick={onClose}><Icon name="back" /></button>
        <span className="grow">{a.caption || (a.type === 'DRAWING' ? 'Sketch' : 'Image')} · {i + 1} / {images.length}</span>
        {url && <a className="icon-btn" href={url} download={a.caption || `mykeep-${a.id.slice(0, 8)}`} aria-label="Download"><Icon name="download" /></a>}
        {onDelete && <button type="button" className="icon-btn" aria-label="Remove image" onClick={() => { onDelete(a); onClose() }}><Icon name="delete" /></button>}
      </div>
      <div className="stage" onClick={() => setZoom(!zoom)}>
        {url && <img src={url} alt={a.caption || 'Image'} style={zoom ? { maxWidth: 'none', maxHeight: 'none' } : undefined} />}
      </div>
      {images.length > 1 && (
        <div className="bar" style={{ justifyContent: 'center' }}>
          <button type="button" className="icon-btn" aria-label="Previous image" disabled={i === 0} onClick={() => setI(i - 1)}><Icon name="back" /></button>
          <button type="button" className="icon-btn" aria-label="Next image" disabled={i === images.length - 1} onClick={() => setI(i + 1)} style={{ transform: 'scaleX(-1)' }}><Icon name="back" /></button>
        </div>
      )}
    </div>,
    document.body,
  )
}

/** Downscales very large photos so they sync quickly, like the phone app's attachment copies. */
export async function prepareImage(file: Blob): Promise<Blob> {
  if (!file.type.startsWith('image/') || file.type === 'image/gif' || file.size < 1_500_000) return file
  try {
    const bmp = await createImageBitmap(file)
    const max = 2560
    const scale = Math.min(1, max / Math.max(bmp.width, bmp.height))
    if (scale === 1 && file.size < 4_000_000) return file
    const c = document.createElement('canvas')
    c.width = Math.round(bmp.width * scale)
    c.height = Math.round(bmp.height * scale)
    c.getContext('2d')!.drawImage(bmp, 0, 0, c.width, c.height)
    return await new Promise<Blob>((res) => c.toBlob((b) => res(b ?? file), 'image/jpeg', 0.88))
  } catch {
    return file
  }
}

/**
 * Phones open their own camera through a file input; computers use the webcam here instead.
 * True when this device should use the in-app webcam dialog.
 */
export function useWebcamForPhotos(): boolean {
  return typeof navigator !== 'undefined' && !!navigator.mediaDevices?.getUserMedia &&
    !(typeof matchMedia === 'function' && matchMedia('(pointer: coarse)').matches)
}

/** Takes a photo with the computer's webcam. */
/** Starts the webcam (or the chosen camera) while mounted, and lists the cameras. */
function useWebcam(deviceId: string, paused = false) {
  const video = useRef<HTMLVideoElement>(null)
  const [stream, setStream] = useState<MediaStream | null>(null)
  const [error, setError] = useState<string | null>(null)
  const [cameras, setCameras] = useState<MediaDeviceInfo[]>([])
  useEffect(() => {
    let live: MediaStream | null = null
    let cancelled = false
    setError(null)
    navigator.mediaDevices.getUserMedia({ video: deviceId ? { deviceId: { exact: deviceId } } : { width: { ideal: 1920 }, height: { ideal: 1080 } }, audio: false })
      .then(async (s) => {
        if (cancelled) { s.getTracks().forEach((t) => t.stop()); return }
        live = s
        setStream(s)
        const all = await navigator.mediaDevices.enumerateDevices()
        if (!cancelled) setCameras(all.filter((d) => d.kind === 'videoinput'))
      })
      .catch((e: unknown) => {
        const name = e instanceof DOMException ? e.name : ''
        setError(name === 'NotAllowedError' ? 'Camera access is blocked. Allow the camera for this site in your browser, then try again.'
          : name === 'NotFoundError' ? 'No webcam found on this computer.' : 'The webcam could not be started.')
      })
    return () => { cancelled = true; live?.getTracks().forEach((t) => t.stop()) }
  }, [deviceId])
  useEffect(() => { if (video.current && stream) { video.current.srcObject = stream; void video.current.play().catch(() => undefined) } }, [stream, paused])
  /** The current frame, drawn on a canvas. */
  const frame = (): HTMLCanvasElement | null => {
    const v = video.current
    if (!v || !v.videoWidth) return null
    const canvas = document.createElement('canvas')
    canvas.width = v.videoWidth
    canvas.height = v.videoHeight
    canvas.getContext('2d')!.drawImage(v, 0, 0)
    return canvas
  }
  return { video, stream, error, cameras, frame }
}

function CameraPicker({ cameras, deviceId, stream, onPick }: { cameras: MediaDeviceInfo[]; deviceId: string; stream: MediaStream | null; onPick: (id: string) => void }) {
  if (cameras.length < 2) return null
  return (
    <label className="field"><span>Camera</span>
      <select className="input" value={deviceId || stream?.getVideoTracks()[0]?.getSettings().deviceId || ''} onChange={(e) => onPick(e.target.value)}>
        {cameras.map((c, i) => <option key={c.deviceId} value={c.deviceId}>{c.label || `Camera ${i + 1}`}</option>)}
      </select>
    </label>
  )
}

export function WebcamDialog({ onClose, onSave }: { onClose: () => void; onSave: (photo: Blob) => Promise<void> | void }) {
  const [deviceId, setDeviceId] = useState<string>('')
  const [shot, setShot] = useState<Blob | null>(null)
  const { video, stream, error, cameras, frame } = useWebcam(deviceId, !!shot)
  const shotUrl = useMemo(() => (shot ? URL.createObjectURL(shot) : null), [shot])
  useEffect(() => () => { if (shotUrl) URL.revokeObjectURL(shotUrl) }, [shotUrl])

  const capture = () => {
    frame()?.toBlob((b) => { if (b) setShot(b) }, 'image/jpeg', 0.9)
  }

  return (
    <Dialog title="Take a photo" onClose={onClose} wide testId="webcam-dialog" footer={shot ? <>
      <button type="button" className="btn text" onClick={() => setShot(null)}>Retake</button>
      <button type="button" className="btn primary" data-testid="webcam-save" onClick={() => void onSave(shot)}>Attach photo</button>
    </> : <>
      <button type="button" className="btn text" onClick={onClose}>Cancel</button>
      <button type="button" className="btn primary" data-testid="webcam-capture" disabled={!stream} onClick={capture}><Icon name="camera" size={18} /><span>Capture</span></button>
    </>}>
      {error ? <p className="error-text" role="alert">{error}</p> : (
        <div className="webcam-stage">
          {shot ? <img src={shotUrl ?? undefined} alt="Captured photo" data-testid="webcam-preview" />
            : <video ref={video} playsInline muted data-testid="webcam-video" />}
        </div>
      )}
      {!shot && <CameraPicker cameras={cameras} deviceId={deviceId} stream={stream} onPick={setDeviceId} />}
    </Dialog>
  )
}

// ---------------- Document scan ----------------
export const MAX_SCAN_PAGES = 20

/** Makes a photo of a page read like a scan: grey, with the paper stretched to white and the ink to black. */
export function cleanUpScan(canvas: HTMLCanvasElement): HTMLCanvasElement {
  const ctx = canvas.getContext('2d')!
  const img = ctx.getImageData(0, 0, canvas.width, canvas.height)
  const d = img.data
  const hist = new Uint32Array(256)
  for (let i = 0; i < d.length; i += 4) hist[Math.round(0.299 * d[i] + 0.587 * d[i + 1] + 0.114 * d[i + 2])]++
  const total = d.length / 4
  let lo = 0, hi = 255, acc = 0
  for (let v = 0; v < 256; v++) { acc += hist[v]; if (acc >= total * 0.02) { lo = v; break } }
  acc = 0
  for (let v = 255; v >= 0; v--) { acc += hist[v]; if (acc >= total * 0.10) { hi = v; break } }
  const range = Math.max(1, hi - lo)
  for (let i = 0; i < d.length; i += 4) {
    const y = 0.299 * d[i] + 0.587 * d[i + 1] + 0.114 * d[i + 2]
    const v = Math.max(0, Math.min(255, ((y - lo) / range) * 255))
    d[i] = d[i + 1] = d[i + 2] = v
  }
  ctx.putImageData(img, 0, 0)
  return canvas
}

const toJpeg = (c: HTMLCanvasElement) => new Promise<Blob | null>((r) => c.toBlob(r, 'image/jpeg', 0.9))

/**
 * Scans pages with the webcam, like Android's document scanner on the phone camera: capture as
 * many pages as needed (up to 20), cleaned up to look like a scan, or pick page images from files.
 */
export function ScanDialog({ onClose, onSave }: { onClose: () => void; onSave: (pages: Blob[]) => Promise<void> | void }) {
  const [deviceId, setDeviceId] = useState<string>('')
  const [pages, setPages] = useState<Blob[]>([])
  const [cleanUp, setCleanUp] = useState(true)
  const { video, stream, error, cameras, frame } = useWebcam(deviceId)
  const urls = useMemo(() => pages.map((p) => URL.createObjectURL(p)), [pages])
  useEffect(() => () => urls.forEach((u) => URL.revokeObjectURL(u)), [urls])
  const full = pages.length >= MAX_SCAN_PAGES
  const capture = async () => {
    const c = frame()
    if (!c || full) return
    const b = await toJpeg(cleanUp ? cleanUpScan(c) : c)
    if (b) setPages((p) => [...p, b])
  }
  const pickFiles = async (files: FileList | null) => {
    const list = [...(files ?? [])].filter((f) => f.type.startsWith('image/')).slice(0, MAX_SCAN_PAGES - pages.length)
    const out: Blob[] = []
    for (const f of list) out.push(await prepareImage(f))
    setPages((p) => [...p, ...out])
  }
  return (
    <Dialog title="Scan a document" onClose={onClose} wide testId="scan-dialog" footer={<>
      <label className="btn text" style={{ cursor: 'pointer' }}>From files<input type="file" accept="image/*" multiple hidden data-testid="scan-files" onChange={(e) => { void pickFiles(e.target.files); e.target.value = '' }} /></label>
      <span style={{ flex: 1 }} />
      <button type="button" className="btn" data-testid="scan-capture" disabled={!stream || full} onClick={() => void capture()}><Icon name="camera" size={18} /><span>{pages.length ? 'Next page' : 'Capture page'}</span></button>
      <button type="button" className="btn primary" data-testid="scan-save" disabled={!pages.length} onClick={() => void onSave(pages)}>Save {pages.length || ''} {pages.length === 1 ? 'page' : 'pages'}</button>
    </>}>
      {error ? <p className="error-text" role="alert">{error}</p> : (
        <div className="webcam-stage scan-stage"><video ref={video} playsInline muted data-testid="scan-video" style={cleanUp ? { filter: 'grayscale(1) contrast(1.4) brightness(1.1)' } : undefined} /></div>
      )}
      <p className="muted small" style={{ margin: '8px 0' }}>Hold the page flat and fill the frame with it. {full ? `That's the most pages (${MAX_SCAN_PAGES}) for one scan.` : ''}</p>
      <label className="row small" style={{ gap: 8 }}><input type="checkbox" checked={cleanUp} onChange={(e) => setCleanUp(e.target.checked)} data-testid="scan-cleanup" />Clean up like a scan (black and white, brighter paper)</label>
      {pages.length > 0 && (
        <div className="scan-pages" data-testid="scan-pages">
          {urls.map((u, i) => (
            <figure key={u} className="scan-page">
              <img src={u} alt={`Page ${i + 1}`} />
              <figcaption>{i + 1}</figcaption>
              <button type="button" className="icon-btn sm" aria-label={`Remove page ${i + 1}`} onClick={() => setPages((p) => p.filter((_, j) => j !== i))}><Icon name="close" size={16} /></button>
            </figure>
          ))}
        </div>
      )}
      <CameraPicker cameras={cameras} deviceId={deviceId} stream={stream} onPick={setDeviceId} />
    </Dialog>
  )
}
