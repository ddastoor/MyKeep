import * as sensitive from '../domain/sensitive'
import { ReadAloudBar, readAloudSupported, useReadAloud } from './timeSavers'
import { parsePastedChecklist } from '../domain/timeSavers'
import { shareNoteAs } from '../noteImage'
import { Suspense, useCallback, useEffect, useLayoutEffect, useMemo, useRef, useState } from 'react'
import { lazyRetry } from './ErrorBoundary'
import * as store from '../store'
import * as db from '../db'
import { isPrivate, newChecklistItem, noteColor, sortedChecklist, tagColorCss, uuid, type Attachment, type ChecklistItem, type Note } from '../model'
import { activeLinkQuery, appendLinkIfMissing, backlinks, linkedTitleKeys, linkSuggestions, normalizeTitle, noteAlreadyLinks, noteAsPlainText, outgoingLinks, parseRecurrence, recurrenceShortLabel, resolveLink, textStats } from '../domain/notes'
import { parseSmartDate } from '../domain/smartDate'
import { noteToMarkdown } from '../domain/takeout'
import { HighlightText, Markdown, type FindHighlightSpec } from './Markdown'
import { downloadSelectedWebImages, type WebImageResult } from '../domain/webImages'
import { Icon } from './Icon'
import { Dialog, copyText, formatDuration, formatWhen, freshNotes, openNote, pendingScrollBottom, useAutoGrow, useMediaQuery, useMenu, useObjectUrl } from './common'
import { FocusTimerBar, QuickMathBar, ReferencePane, ReferencePickerDialog, TextCleanupDialog, copyFormattedNote } from './productivity'
import { appendFocusLog, applyMathResult, detectInText } from '../domain/productivity'
import { ColorPicker, LocationDialog, RecurrenceDialog, ReminderDialog, TagPicker, WhenDoneDialog } from './pickers'
import * as whenDone from '../domain/whenDone'
import { gmailComposeUrl } from '../domain/noteHtml'
import { ShareLiveListDialog } from './SharedLists'
import { useSharedLists } from '../sync/sharedLists'
import { downloadHtml, sendToGoogleDocs } from '../sync/googleDocs'
import { CameraDialog, DrawingDialog, ImageViewer, ScanDialog, VideoPlayer, VoiceDialog, prepareImage, canUseCamera } from './media'
import { HistoryDialog } from './HistoryDialog'
import { ChecklistTotals, NoteToolsDialog } from './power'
import { MAX_INDENT, toggleItem as toggleWithChildren } from '../domain/powerLists'
import { PasswordDialog, PinDialog } from './VaultScreens'
import { isAbsolutelyEmpty } from '../domain/capture'
import { CaptureDialogs, GooglePhotosDialog, TapToActRow, captureMenuItems, useSlashCommands, type CapturePanel, askForNotifications } from './capture'
import { QuickPeekDialog } from './knowledgeTools'
import { RichLinkDialog, RichMarkdownEditor, RichNoteLinkDialog, type RichEditorHandle, type RichToolbarState } from './RichMarkdownEditor'
import { DOCUMENT_ACCEPT, extractText } from '../docText'
import { CoverDialog, DocumentRow, QrPhotoSection, RecognizeTextRow } from './attachmentsExtra'
import { describeQrPayload, hasMatchingCleanQr, isCleanQrCaption, renderCleanSquareQrPng } from '../domain/qrPhoto'

import { ConflictDialog, FindReplaceBar, OutlineDialog, SyncDot, TableDialog, useNoteSyncState } from './editingTools'
import { autoCapitalize, blankTable, findMatches, findTables, insertCodeBlock, insertTable, isPinnedInTag, outline, renderedMarkdownTexts, replaceInNote, replaceOneAt, replaceTable, type FindOptions, type OutlineEntry } from '../domain/editing'
import { useAiState } from '../ai/keyVault'

const NoteInsights = lazyRetry(() => import('./insights').then((m) => ({ default: m.NoteInsights })))
const AiNoteDialog = lazyRetry(() => import('./AiNoteDialog').then((m) => ({ default: m.AiNoteDialog })))
const WebImageDialog = lazyRetry(() => import('./WebImageDialog').then((m) => ({ default: m.WebImageDialog })))

type Snapshot = Pick<Note, 'title' | 'body' | 'checklist'>
type Panel = null | 'outline' | 'conflict' | 'sharelive' | 'scan' | 'whendone' | 'webcam' | 'webimages' | 'color' | 'tags' | 'reminder' | 'location' | 'history' | 'drawing' | 'voice' | 'recurrence' | 'sensitive' | 'unsensitive' | 'delete' | 'cover' | 'cleanup' | 'reference'

export { freshNotes }


export function NoteEditor({ id, dark, onClose }: { id: string; dark: boolean; onClose: () => void }) {
  const stored = store.useStore((s) => s.stored.find((n) => n.id === id))
  const open = store.useStore((s) => (stored ? store.isOpen(stored, s) : false))
  if (!stored) {
    return (
      <div className="editor-wrap" onMouseDown={(e) => { if (e.target === e.currentTarget) onClose() }}>
        <div className="editor" style={{ ['--note-bg' as string]: 'var(--surface)', ['--note-border' as string]: 'var(--outline)' }}>
          <div className="editor-top"><div className="editor-top-inner"><button type="button" className="icon-btn" aria-label="Back to notes" onClick={onClose}><Icon name="back" /></button></div></div>
          <div className="empty"><h2>This note doesn't exist any more</h2><p>It may have been deleted on another device.</p></div>
        </div>
      </div>
    )
  }
  if (!open) return <LockedGate note={stored} onClose={onClose} />
  return <Editor key={id} id={id} dark={dark} onClose={onClose} />
}

function LockedGate({ note, onClose }: { note: Note; onClose: () => void }) {
  const unlocked = store.useStore((s) => s.vaultUnlocked)
  if (note.sensitiveKey) {
    return <PasswordDialog title="Sensitive note" message="Enter this note's own password to open it." onClose={onClose}
      onSubmit={async (pw) => (await store.openSensitiveNote(note.id, pw)) ? null : 'Wrong password'} />
  }
  if (!unlocked) {
    return <PinDialog mode="unlock" onClose={onClose} onSubmit={async (pin) => (await store.unlockVault(pin)) ? null : 'Wrong PIN'} />
  }
  return (
    <Dialog title="Can't open this note" onClose={onClose}>
      <p>This note was locked with a different vault key, so it can't be read on this device. Open it on the device where it was locked.</p>
    </Dialog>
  )
}

type SavedBaseline = {
  title: string
  body: string
  noteType: Note['noteType']
  checklist: { text: string; isChecked: boolean; indentLevel: number }[]
}
const baselineOf = (n: Note): SavedBaseline => ({
  title: n.title,
  body: n.body,
  noteType: n.noteType,
  checklist: sortedChecklist(n).map((c) => ({ text: c.text, isChecked: c.isChecked, indentLevel: c.indentLevel })),
})
const sameBaseline = (a: SavedBaseline, b: SavedBaseline): boolean =>
  a.title === b.title &&
  a.body === b.body &&
  a.noteType === b.noteType &&
  a.checklist.length === b.checklist.length &&
  a.checklist.every((c, i) => {
    const o = b.checklist[i]
    return o && c.text === o.text && c.isChecked === o.isChecked && c.indentLevel === o.indentLevel
  })

function Editor({ id, dark, onClose }: { id: string; dark: boolean; onClose: () => void }) {
  const initial = store.noteById(id)!
  const [draft, setDraft] = useState<Note>(initial)
  const [mode, setMode] = useState<'read' | 'edit'>(freshNotes.has(id) ? 'edit' : 'read')
  // Fields the store manages (when done, countdown) come from the live note, not the draft.
  const live = store.useStore((s) => s.stored.find((n) => n.id === id))
  const doneSummary = live && live.doneAt == null ? whenDone.summary(live) : null
  const modeRef = useRef(mode)
  /** Opens a panel that changes the note, which READ mode doesn't allow. */
  const editPanel = (p: Panel) => { if (modeRef.current === 'edit') setPanel(p); else store.toast(READ_ONLY_MESSAGE) }
  modeRef.current = mode
  const editable = mode === 'edit' && !draft.isTrashed
  const [focus, setFocus] = useState(false)
  const [showTimer, setShowTimer] = useState(false)
  const [refNoteId, setRefNoteId] = useState<string | null>(null)
  const [refMobileOpen, setRefMobileOpen] = useState(false)
  const [peekNote, setPeekNote] = useState<Note | null>(null)
  const [rawMarkdown, setRawMarkdown] = useState(false)
  const [richLinkOpen, setRichLinkOpen] = useState(false)
  const [richNoteLinkOpen, setRichNoteLinkOpen] = useState(false)
  const [richTableBlockId, setRichTableBlockId] = useState<string | null>(null)
  const [richBar, setRichBar] = useState<RichToolbarState>({ activeType: 'PARAGRAPH', activeMarks: [], activeLinkUrl: null, selectedText: '' })
  const richRef = useRef<RichEditorHandle>(null)
  const [dismissedMath, setDismissedMath] = useState<Set<string>>(() => new Set())
  const splitWide = useMediaQuery('(min-width: 1024px)')
  const refNote = refNoteId ? store.displayNotes().find((n) => n.id === refNoteId && !n.isTrashed && !isPrivate(n)) ?? null : null
  const mathHits = useMemo(() => (mode === 'edit' && draft.body.trim() ? detectInText(draft.body) : []), [mode, draft.body])
  const mathMatch = useMemo(() => {
    for (let i = mathHits.length - 1; i >= 0; i--) {
      if (!dismissedMath.has(mathHits[i].expression)) return mathHits[i]
    }
    return null
  }, [mathHits, dismissedMath])
  const [panel, setPanel] = useState<Panel>(null)
  const sharedLink = useSharedLists().links[id]
  const [viewer, setViewer] = useState<number | null>(null)
  const [past, setPast] = useState<Snapshot[]>([])
  const [future, setFuture] = useState<Snapshot[]>([])
  const [showChecked, setShowChecked] = useState(true)
  const [dragOver, setDragOver] = useState(false)
  const [dismissedPhrase, setDismissedPhrase] = useState('')
  const dirty = useRef(false)
  const savedBaselineRef = useRef<SavedBaseline>(baselineOf(initial))
  const [pendingExit, setPendingExit] = useState<null | (() => void)>(null)
  const lastPush = useRef(0)
  const savedAt = useRef(initial.updatedAt)
  const draftRef = useRef(draft)
  draftRef.current = draft
  const menu = useMenu()
  const speech = useReadAloud()
  const allNotes = store.useNotes()
  const tags = store.useStore((s) => s.tags)
  const vaultUnlocked = store.useStore((s) => s.vaultUnlocked)
  const remote = store.useStore((s) => s.stored.find((n) => n.id === id))
  const fileInput = useRef<HTMLInputElement>(null)
  const cameraInput = useRef<HTMLInputElement>(null)
  // The in-app camera (photo or video) wherever the browser has one; otherwise the camera app.
  const useWebcam = canUseCamera()
  const bodyRef = useRef<HTMLTextAreaElement>(null)
  const titleRef = useRef<HTMLTextAreaElement>(null)
  const [cursor, setCursor] = useState(0)
  const [capPanel, setCapPanel] = useState<CapturePanel>(null)
  const [googlePhotos, setGooglePhotos] = useState(false)
  const [tools, setTools] = useState(false)
  const slash = useSlashCommands({
    value: draft.body, cursor, enabled: mode === 'edit',
    textarea: () => bodyRef.current,
    onChange: (text, pos) => { edit({ body: text }, false); setCursor(pos) },
  })
  const [findOpen, setFindOpen] = useState(false)
  const [findState, setFindState] = useState<{ query: string; opts: FindOptions; index: number }>({ query: '', opts: {}, index: 0 })
  useEffect(() => { if (!findOpen) setFindState({ query: '', opts: {}, index: 0 }) }, [findOpen])
  const aiReady = useAiState().sealed != null
  const [sensitiveHidden, setSensitiveHidden] = useState(() => sensitive.alertDismissed(id))
  const sensitiveKinds = useMemo(
    () => (aiReady && !sensitiveHidden && !draft.isTrashed && !isPrivate(draft)
      ? sensitive.detectSensitive([draft.title, draft.body, ...draft.checklist.map((c) => c.text)].join('\n')) : []),
    [aiReady, sensitiveHidden, draft.isTrashed, draft.isLocked, draft.sensitiveKey, draft.title, draft.body, draft.checklist])
  const [aiOpen, setAiOpen] = useState<null | { selection: { start: number; end: number; text: string } | null }>(null)
  const [deepInsightsReq, setDeepInsightsReq] = useState(0)
  const [pendingDeepRun, setPendingDeepRun] = useState(false)
  const [manualQrScanReq, setManualQrScanReq] = useState(0)
  const [tableEdit, setTableEdit] = useState<null | { index: number | null; rows: string[][] }>(null)
  const settings = store.useStore((s) => s.settings)
  const syncState = useNoteSyncState(live)
  useAutoGrow(titleRef, draft.title + mode)
  useAutoGrow(bodyRef, draft.body + mode + focus)

  useEffect(() => { store.markOpened(id) }, [id])
  // A new note starts with the cursor in its text (or its first list item).
  useEffect(() => {
    if (!freshNotes.has(id)) return
    if (initial.noteType === 'CHECKLIST') document.querySelector<HTMLTextAreaElement>('.cl-item textarea')?.focus()
    else if (!rawMarkdown) richRef.current?.focus()
    else bodyRef.current?.focus()
  }, [id]) // eslint-disable-line react-hooks/exhaustive-deps

  // When opened immediately after appending from the bottom capture bar, scroll smoothly to the newly added content.
  useEffect(() => {
    if (!pendingScrollBottom.delete(id)) return
    const scroll = () => {
      const sc = document.querySelector<HTMLElement>('[data-testid="note-editor"] .editor-scroll')
      if (sc) sc.scrollTop = sc.scrollHeight
    }
    requestAnimationFrame(() => { scroll(); setTimeout(scroll, 120) })
  }, [id, draft.updatedAt])

  const syncFromStore = useCallback((n: Note) => {
    setDraft(n)
    savedAt.current = n.updatedAt
    savedBaselineRef.current = baselineOf(n)
    dirty.current = false
  }, [])

  // Changes that arrive from sync while the note is open and unchanged here.
  useEffect(() => {
    if (!remote || dirty.current || remote.updatedAt <= savedAt.current) return
    const fresh = store.noteById(id)
    if (fresh) syncFromStore(fresh)
  }, [remote, id, syncFromStore])

  const hasUnsavedChanges = useCallback((d: Note = draftRef.current): boolean => {
    if (modeRef.current !== 'edit') return false
    return !sameBaseline(baselineOf(d), savedBaselineRef.current)
  }, [])

  const save = useCallback(async (opts: { recordVersion?: boolean; label?: string } = {}) => {
    const d = draftRef.current
    const changed = dirty.current || !sameBaseline(baselineOf(d), savedBaselineRef.current)
    if (!changed && !opts.recordVersion) return
    dirty.current = false
    const saved = await store.saveNote(d, opts)
    savedAt.current = saved.updatedAt
    savedBaselineRef.current = baselineOf(saved)
  }, [])

  const edit = (patch: Partial<Note>, group = true) => {
    const now = Date.now()
    if (!group || now - lastPush.current > 800) {
      setPast((p) => [...p.slice(-99), { title: draftRef.current.title, body: draftRef.current.body, checklist: draftRef.current.checklist }])
      setFuture([])
    }
    lastPush.current = now
    dirty.current = true
    setDraft((d) => ({ ...d, ...patch }))
  }

  /** Applies a change and saves it at once (flags, attachments, tags…). */
  const commit = async (patch: Partial<Note>, opts: { recordVersion?: boolean; label?: string } = {}) => {
    const next = { ...draftRef.current, ...patch }
    draftRef.current = next
    setDraft(next)
    dirty.current = false
    const saved = await store.saveNote(next, opts)
    savedAt.current = saved.updatedAt
    savedBaselineRef.current = baselineOf(saved)
    setDraft((d) => ({ ...d, updatedAt: saved.updatedAt }))
  }

  const isEmpty = (n: Note) => !n.title.trim() && !n.body.trim() && n.checklist.every((c) => !c.text.trim()) && n.attachments.length === 0
  /** A note just created here that turns out identical to an existing one is not kept. */
  const rejectedAsDuplicate = useCallback(async (): Promise<boolean> => {
    if (!freshNotes.has(id)) return false
    freshNotes.delete(id)
    const existing = await store.rejectIfExactDuplicate(id)
    if (!existing) return false
    const name = existing.title.trim() || existing.body.split('\n')[0].slice(0, 40).trim() || 'an existing note'
    store.toast(`Not saved: identical to “${name}”`, { label: 'Open', run: () => openNote(existing.id) })
    return true
  }, [id])

  const finishSaveAndClose = useCallback(async (then?: () => void) => {
    const d = draftRef.current
    const latest = store.noteById(id) ?? d
    if (!isPrivate(d) && isAbsolutelyEmpty({ ...latest, title: d.title, body: d.body, checklist: d.checklist, attachments: d.attachments })) {
      freshNotes.delete(id)
      await store.deleteForever([id])
      store.toast('Empty note discarded')
    } else {
      await save({ recordVersion: true, label: 'Edited in EDIT mode' })
      await rejectedAsDuplicate()
    }
    if (d.sensitiveKey) store.closeSensitiveNote(id)
    if (then) then()
    else onClose()
  }, [id, onClose, save, rejectedAsDuplicate])

  const finishDiscardAndClose = useCallback(async (then?: () => void) => {
    const d = draftRef.current
    const persisted = store.noteById(id)
    dirty.current = false
    if (persisted && !isPrivate(persisted) && isAbsolutelyEmpty(persisted)) {
      freshNotes.delete(id)
      await store.deleteForever([id])
    } else {
      freshNotes.delete(id)
    }
    if (d.sensitiveKey) store.closeSensitiveNote(id)
    if (then) then()
    else onClose()
  }, [id, onClose])

  /** Exits cleanly if nothing is unsaved (or empty); otherwise prompts Save / Discard / Keep editing. */
  const requestExit = useCallback((then?: () => void) => {
    const d = draftRef.current
    const persisted = store.noteById(id) ?? d
    const draftEmpty = !isPrivate(d) && isAbsolutelyEmpty({ ...persisted, title: d.title, body: d.body, checklist: d.checklist, attachments: d.attachments })
    const persistedEmpty = !isPrivate(persisted) && isAbsolutelyEmpty(persisted)
    if (draftEmpty && persistedEmpty) {
      void finishDiscardAndClose(then).then(() => store.toast('Empty note discarded'))
      return
    }
    if (hasUnsavedChanges(d)) {
      setPendingExit(() => then ?? onClose)
      return
    }
    void finishDiscardAndClose(then)
  }, [id, hasUnsavedChanges, finishDiscardAndClose, onClose])

  const toRead = async () => {
    await save({ recordVersion: true, label: 'Edited in EDIT mode' })
    if (!isEmpty(draftRef.current) && await rejectedAsDuplicate()) { onClose(); return }
    setMode('read')
  }

  const undo = () => {
    const prev = past[past.length - 1]
    if (!prev) return
    setFuture((f) => [{ title: draft.title, body: draft.body, checklist: draft.checklist }, ...f])
    setPast((p) => p.slice(0, -1))
    dirty.current = true
    setDraft((d) => ({ ...d, ...prev }))
  }
  const redo = () => {
    const next = future[0]
    if (!next) return
    setPast((p) => [...p, { title: draft.title, body: draft.body, checklist: draft.checklist }])
    setFuture((f) => f.slice(1))
    dirty.current = true
    setDraft((d) => ({ ...d, ...next }))
  }

  // Keyboard: Esc exits (prompting if unsaved in EDIT); Ctrl+S saves; Ctrl+Enter saves & toggles READ; i/e enter EDIT.
  useEffect(() => {
    const k = (e: KeyboardEvent) => {
      if (panel || viewer != null || pendingExit != null || document.querySelector('.menu, .dialog-wrap, .web-img-lightbox')) return
      const target = e.target as HTMLElement
      // Ctrl/Cmd+J: exit the note (prompting if unsaved), then open the AI assistant (or "Add an AI key").
      if ((e.ctrlKey || e.metaKey) && !e.altKey && !e.shiftKey && e.key.toLowerCase() === 'j') {
        e.preventDefault()
        requestExit(() => {
          history.replaceState(null, '', '#/ai')
          window.dispatchEvent(new HashChangeEvent('hashchange'))
        })
        return
      }
      const typing = target.tagName === 'TEXTAREA' || target.tagName === 'INPUT' || target.isContentEditable
      if (e.key === 'Escape') { e.preventDefault(); requestExit() }
      else if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === 'z') { e.preventDefault(); if (e.shiftKey) redo(); else undo() }
      else if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === 'y') { e.preventDefault(); redo() }
      else if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === 's') { e.preventDefault(); void save({ recordVersion: true }).then(() => store.toast('Saved')) }
      else if ((e.ctrlKey || e.metaKey) && !e.shiftKey && (e.key.toLowerCase() === 'f' || e.key.toLowerCase() === 'h')) { e.preventDefault(); setFindOpen(true) }
      else if ((e.ctrlKey || e.metaKey) && e.key === 'Enter') { e.preventDefault(); if (mode === 'edit') void toRead(); else if (!draft.isTrashed) setMode('edit') }
      else if ((e.ctrlKey || e.metaKey) && e.shiftKey && e.code === 'Digit8' && target.dataset.itemId) { e.preventDefault(); toggleItem(target.dataset.itemId) }
      else if (!typing && mode === 'read' && !e.ctrlKey && !e.metaKey && !e.altKey) {
        if (e.key === 'i' || e.key === 'e') { e.preventDefault(); setMode('edit') }
        else if (e.key === 'p' && !draft.isTrashed && !draft.isLocked) { e.preventDefault(); void commit({ isPinned: !draft.isPinned, isArchived: false }) }
        else if (e.key === 'a' && !draft.isTrashed) { e.preventDefault(); void (async () => { await save(); await store.archiveNotes([id], !draft.isArchived); onClose() })() }
        else if (e.key === '#' && !draft.isTrashed) { e.preventDefault(); void (async () => { await save(); await store.trashNotes([id]); onClose() })() }
        else if (e.key === 's') { e.preventDefault(); if (speech.state === 'idle') speech.start(draftRef.current); else speech.stop() }
      }
    }
    window.addEventListener('keydown', k)
    return () => window.removeEventListener('keydown', k)
  })

  // Warn before closing or reloading the browser tab if EDIT mode has unsaved changes.
  useEffect(() => {
    const onBeforeUnload = (e: BeforeUnloadEvent) => {
      if (hasUnsavedChanges()) {
        e.preventDefault()
        e.returnValue = ''
      }
    }
    window.addEventListener('beforeunload', onBeforeUnload)
    return () => window.removeEventListener('beforeunload', onBeforeUnload)
  }, [hasUnsavedChanges])

  // ---------- attachments ----------
  const addFiles = async (files: FileList | File[]) => {
    // READ mode is fully read-only: attach only in EDIT.
    if (modeRef.current !== 'edit') { store.toast(READ_ONLY_MESSAGE); return }
    const list = [...files]
    let added = 0
    const atts: Attachment[] = []
    for (const f of list) {
      const isImg = f.type.startsWith('image/')
      const isAudio = f.type.startsWith('audio/')
      if (!isImg && !isAudio) {
        // PDFs and documents: keep the file and its text, so search and Ask MyKeep can read it.
        let text = ''
        try { text = await extractText(f, f.name) } catch { /* keep the file without text */ }
        const doc: Attachment = { id: uuid(), type: 'DOCUMENT', caption: f.name || 'Document', mimeType: f.type || 'application/octet-stream', durationMs: f.size, createdAt: Date.now(), transcript: text }
        await db.putBlob(doc.id, f)
        atts.push(doc)
        added++
        continue
      }
      const blob = isImg ? await prepareImage(f) : f
      const att: Attachment = {
        id: uuid(), type: isImg ? 'IMAGE' : 'VOICE', caption: f.name || (isImg ? 'Image' : 'Audio'), mimeType: blob.type || f.type,
        durationMs: isAudio ? await audioDuration(f) : 0, createdAt: Date.now(), transcript: '',
      }
      await db.putBlob(att.id, blob)
      atts.push(att)
      added++
    }
    if (added) {
      await commit({ attachments: [...draftRef.current.attachments, ...atts] })
      store.toast(added === 1 ? 'Attachment added' : `${added} attachments added`)
    }
  }
  const addVideo = async (blob: Blob, durationMs: number) => {
    if (modeRef.current !== 'edit') { store.toast(READ_ONLY_MESSAGE); return }
    const att: Attachment = { id: uuid(), type: 'VIDEO', caption: 'Video', mimeType: blob.type || 'video/webm', durationMs, createdAt: Date.now(), transcript: '' }
    await db.putBlob(att.id, blob)
    await commit({ attachments: [...draftRef.current.attachments, att] })
    store.toast('Video attached')
  }
  const removeAtt = async (a: Attachment) => {
    const blob = await db.getBlob(a.id)
    await commit({ attachments: draftRef.current.attachments.filter((x) => x.id !== a.id) })
    await db.deleteBlob(a.id)
    store.forgetAttachmentUrl(a.id)
    store.toast(a.type === 'VOICE' ? 'Voice note removed' : 'Attachment removed', {
      label: 'Undo',
      run: async () => { if (blob) await db.putBlob(a.id, blob); await commit({ attachments: [...draftRef.current.attachments, a] }) },
    })
  }
  const insertCleanQr = async (payload: string) => {
    const clean = payload.trim()
    if (!clean) return
    if (hasMatchingCleanQr(draftRef.current.attachments, clean)) {
      store.toast('Clean square QR is already in this note')
      return
    }
    const summary = describeQrPayload(clean)
    const { blob } = await renderCleanSquareQrPng(clean, 1024)
    const att: Attachment = {
      id: uuid(),
      type: 'IMAGE',
      caption: summary.caption,
      mimeType: 'image/png',
      durationMs: 0,
      createdAt: Date.now(),
      transcript: clean,
    }
    await db.putBlob(att.id, blob)
    await commit(
      { attachments: [...draftRef.current.attachments, att] },
      { recordVersion: true, label: 'Inserted clean QR code' },
    )
    store.toast('Clean square QR added to note')
  }

  // ---------- checklist ----------
  const items = sortedChecklist(draft)
  const setItems = (list: ChecklistItem[], group = true) => edit({ checklist: list.map((c, i) => ({ ...c, sortOrder: i })) }, group)
  const toggleItem = (itemId: string) => {
    // Sub-checklists: ticking a parent ticks its children; the last child ticks its parent.
    let list = toggleWithChildren(items, itemId)
    if (store.getState().settings.moveCheckedToBottom && !list.some((c) => c.indentLevel > 0)) list = [...list.filter((c) => !c.isChecked), ...list.filter((c) => c.isChecked)]
    setItems(list, false)
  }
  const toggleChecklistMode = () => {
    if (draft.noteType === 'TEXT') {
      const lines = draft.body.split('\n').filter((l) => l.trim())
      const list = lines.map((l, i) => {
        const m = /^(\s*)[-*+]\s+\[([ xX])]\s?(.*)$/.exec(l) ?? /^(\s*)(?:[-*+]\s+)?()(.*)$/.exec(l)!
        return newChecklistItem(m[3], { isChecked: m[2] === 'x' || m[2] === 'X', indentLevel: Math.min(2, Math.floor(m[1].length / 2)), sortOrder: i })
      })
      edit({ noteType: 'CHECKLIST', body: '', checklist: list.length ? list : [newChecklistItem('', { sortOrder: 0 })] }, false)
    } else {
      const body = [draft.body.trim(), ...items.map((c) => `${'  '.repeat(c.indentLevel)}- [${c.isChecked ? 'x' : ' '}] ${c.text}`)].filter(Boolean).join('\n')
      edit({ noteType: 'TEXT', body, checklist: [] }, false)
    }
  }

  // ---------- body helpers ----------
  const wrapSelection = (before: string, after = before, linePrefix = false) => {
    const el = bodyRef.current
    if (!el) return
    const { selectionStart: a, selectionEnd: b, value } = el
    let next: string, ca: number, cb: number
    if (linePrefix) {
      const ls = value.lastIndexOf('\n', a - 1) + 1
      const le = value.indexOf('\n', b)
      const end = le < 0 ? value.length : le
      const block = value.slice(ls, end).split('\n').map((l) => (l.startsWith(before) ? l.slice(before.length) : before + l)).join('\n')
      next = value.slice(0, ls) + block + value.slice(end)
      ca = ls
      cb = ls + block.length
    } else {
      const sel = value.slice(a, b) || 'text'
      next = value.slice(0, a) + before + sel + after + value.slice(b)
      ca = a + before.length
      cb = ca + sel.length
    }
    edit({ body: next }, false)
    requestAnimationFrame(() => { el.focus(); el.setSelectionRange(ca, cb) })
  }

  // ---------- find and replace ----------
  /** The fields searched, in order: title, text, then each list item. */
  const fields = (): { kind: 'title' | 'body' | 'item'; id?: string; text: string }[] => [
    { kind: 'title', text: draftRef.current.title }, { kind: 'body', text: draftRef.current.body },
    ...sortedChecklist(draftRef.current).map((c) => ({ kind: 'item' as const, id: c.id, text: c.text })),
  ]
  const locate = (find: string, opts: FindOptions, index: number) => {
    let i = index
    for (const f of fields()) {
      const ms = findMatches(f.text, find, opts)
      if (i < ms.length) return { field: f, match: ms[i] }
      i -= ms.length
    }
    return null
  }
  const focusMatch = (find: string, opts: FindOptions, index: number) => {
    if (!find) return
    if (modeRef.current !== 'edit') {
      // READ mode: `<mark data-find-active="true">` is rendered inline; scroll straight to it.
      requestAnimationFrame(() => {
        const activeMark = document.querySelector<HTMLElement>('[data-find-active="true"]')
        if (activeMark) {
          activeMark.scrollIntoView({ block: 'center', behavior: 'smooth' })
        }
      })
      return
    }
    const hit = locate(find, opts, index)
    if (!hit) return
    if (hit.field.kind === 'body' && !rawMarkdown) {
      // Rich text editor highlights and scrolls the active match via CSS Custom Highlight API.
      return
    }
    const el = hit.field.kind === 'title' ? titleRef.current : hit.field.kind === 'body' ? bodyRef.current : document.querySelector<HTMLTextAreaElement>(`textarea[data-item-id="${hit.field.id}"]`)
    if (!el) return
    el.focus()
    el.setSelectionRange(hit.match.start, hit.match.end)
    // The textarea grows with its text, so scroll the editor to the matched line.
    const scroller = document.querySelector('.editor-scroll')
    if (scroller) {
      const line = el.value.slice(0, hit.match.start).split('\n').length - 1
      const lineHeight = parseFloat(getComputedStyle(el).lineHeight) || 24
      const top = el.getBoundingClientRect().top - scroller.getBoundingClientRect().top + line * lineHeight
      if (top < 40 || top > scroller.clientHeight - 60) scroller.scrollBy({ top: top - scroller.clientHeight / 3 })
    }
    // Keep typing in the find box.
    requestAnimationFrame(() => document.querySelector<HTMLInputElement>('[data-testid="find-input"]')?.focus())
  }
  const replaceAll = (find: string, replacement: string, opts: FindOptions) => {
    const r = replaceInNote(draftRef.current, find, replacement, opts)
    if (!r.count) return
    edit({ title: r.note.title, body: r.note.body, checklist: r.note.checklist }, false)
    store.toast(`Replaced ${r.count} match${r.count === 1 ? '' : 'es'}`)
  }
  const replaceOne = (find: string, replacement: string, opts: FindOptions, index: number) => {
    const hit = locate(find, opts, index)
    if (!hit) return
    const next = replaceOneAt(hit.field.text, hit.match.start, find, replacement, opts)
    if (hit.field.kind === 'title') edit({ title: next }, false)
    else if (hit.field.kind === 'body') edit({ body: next }, false)
    else edit({ checklist: draftRef.current.checklist.map((c) => (c.id === hit.field.id ? { ...c, text: next } : c)) }, false)
  }

  // ---------- tables, code blocks, outline ----------
  const tables = useMemo(() => findTables(draft.body), [draft.body])
  const lineAtCursor = draft.body.slice(0, cursor).split('\n').length - 1
  const tableAtCursor = mode === 'edit' ? tables.findIndex((t) => lineAtCursor >= t.startLine && lineAtCursor <= t.endLine) : -1
  const headings = useMemo(() => outline(draft.body), [draft.body])
  const saveTable = (rows: string[][]) => {
    const t = tableEdit
    if (!t) return
    if (modeRef.current === 'edit' && !rawMarkdown && (richTableBlockId != null || t.index == null)) {
      richRef.current?.insertOrUpdateTable(rows, richTableBlockId)
      setRichTableBlockId(null)
      setTableEdit(null)
      return
    }
    if (t.index == null) {
      const at = bodyRef.current?.selectionEnd ?? draftRef.current.body.length
      const r = insertTable(draftRef.current.body, at, rows)
      edit({ body: r.body }, false)
    } else {
      const block = findTables(draftRef.current.body)[t.index]
      if (block) {
        const body = replaceTable(draftRef.current.body, block, rows)
        if (modeRef.current === 'edit') edit({ body }, false)
        else void commit({ body }, { recordVersion: true, label: 'Edited a table' })
      }
    }
    setRichTableBlockId(null)
    setTableEdit(null)
  }
  const deleteTable = () => {
    const t = tableEdit
    if (t?.index == null) return
    const block = findTables(draftRef.current.body)[t.index]
    if (block) {
      const body = replaceTable(draftRef.current.body, block, [])
      if (modeRef.current === 'edit') edit({ body }, false)
      else void commit({ body }, { recordVersion: true, label: 'Deleted a table' })
    }
    setTableEdit(null)
  }
  const jumpTo = (h: OutlineEntry) => {
    if (modeRef.current === 'edit' && bodyRef.current) {
      const el = bodyRef.current
      el.focus()
      el.setSelectionRange(h.offset, h.offset)
      const lineHeight = parseFloat(getComputedStyle(el).lineHeight) || 24
      const top = el.getBoundingClientRect().top - (document.querySelector('.editor-scroll')?.getBoundingClientRect().top ?? 0)
      document.querySelector('.editor-scroll')?.scrollBy({ top: top + h.line * lineHeight - 60, behavior: 'smooth' })
    } else {
      document.querySelector(`[data-testid="read-body"] [data-line="${h.line}"]`)?.scrollIntoView({ block: 'start', behavior: 'smooth' })
    }
  }
  /** Capitalises new sentences when that setting is on. */
  const typed = (prev: string, next: string) => (settings.autoCapitalize ? autoCapitalize(prev, next) : next)

  const linkQuery = mode === 'edit' ? activeLinkQuery(draft.body, cursor) : null
  const linkedTitles = useMemo(() => linkedTitleKeys(draft), [draft.body, draft.checklist])
  const excludedTitles = useMemo(() => {
    const selfKey = normalizeTitle(draft.title)
    if (!selfKey) return linkedTitles
    const s = new Set(linkedTitles)
    s.add(selfKey)
    return s
  }, [linkedTitles, draft.title])
  const suggestions = linkQuery ? linkSuggestions(linkQuery.query, allNotes, id, 6, excludedTitles) : []
  const typedAlreadyLinked = !!linkQuery?.query.trim() && linkedTitles.has(normalizeTitle(linkQuery.query))
  const typedIsSelf = !!linkQuery?.query.trim() && !!draft.title.trim() && normalizeTitle(linkQuery.query) === normalizeTitle(draft.title)
  const smart = mode === 'edit' && draft.reminderTimeMillis == null ? firstSmartDate(`${draft.title}\n${draft.body}`) : null
  const openLink = (title: string) => {
    const goTarget = () => {
      const target = resolveLink(title, allNotes)
      if (target) openNote(target.id)
      else {
        void (async () => {
          const n = await store.createNote({ title })
          freshNotes.add(n.id)
          openNote(n.id)
        })()
      }
    }
    requestExit(goTarget)
  }
  const out = useMemo(() => outgoingLinks(draft, allNotes), [draft, allNotes])
  const back = useMemo(() => backlinks(draft, allNotes), [draft, allNotes])

  const c = noteColor(draft.colorKey)
  const visuals = draft.attachments.filter((a) => a.type === 'IMAGE' || a.type === 'DRAWING')
  const voices = draft.attachments.filter((a) => a.type === 'VOICE')
  const links = draft.attachments.filter((a) => a.type === 'LINK_PREVIEW')
  const rec = parseRecurrence(draft.recurrenceRule)
  const unchecked = items.filter((i) => !i.isChecked)
  const checked = items.filter((i) => i.isChecked)
  const stats = textStats(`${draft.title} ${draft.body} ${items.map((i) => i.text).join(' ')}`)
  const tagById = new Map(tags.map((t) => [t.id, t]))

  const moreItems = () => [
    ...(draft.isTrashed ? [
      { label: 'Restore', icon: 'restore', onClick: async () => { await save(); await store.setFlags([id], { isTrashed: false }); syncFlags() } },
      { label: 'Delete forever', icon: 'delete_forever', danger: true, onClick: () => setPanel('delete') },
    ] : [
      { label: draft.isArchived ? 'Unarchive' : 'Archive', icon: draft.isArchived ? 'unarchive' : 'archive', onClick: async () => { await save(); await store.archiveNotes([id], !draft.isArchived); onClose() } },
      { label: 'Move to Trash', icon: 'delete', testId: 'menu-trash', onClick: async () => { await save(); await store.trashNotes([id]); freshNotes.delete(id); onClose() } },
    ]),
    { label: 'Find and replace', icon: 'find_replace', testId: 'menu-find', onClick: () => setFindOpen(true) },
    ...(!draft.isTrashed && draft.body.trim() ? [{ label: 'Text cleanup…', icon: 'find_replace', testId: 'menu-text-cleanup', onClick: () => setPanel('cleanup') }] : []),
    ...(headings.length ? [{ label: 'Outline', icon: 'toc', testId: 'menu-outline', onClick: () => setPanel('outline') }] : []),
    ...(draft.isTrashed ? [] : draft.tagIds.filter((t) => tagById.has(t)).slice(0, 6).map((t) => ({
      label: isPinnedInTag(live ?? draft, t) ? `Unpin from “${tagById.get(t)!.name}”` : `Pin in “${tagById.get(t)!.name}”`, icon: 'pin_outline', testId: 'menu-pin-in-tag',
      onClick: async () => { await save(); await store.togglePinnedInTag(id, t) },
    }))),
    { label: 'Make a copy', icon: 'copy', divider: true, onClick: async () => { await save(); const cpy = await store.duplicateNote(id); if (cpy) openNote(cpy.id) } },
    { label: 'Copy note text', icon: 'text', onClick: () => copyText(noteAsPlainText(draft), 'Note text copied') },
    { label: 'Copy formatted', icon: 'copy', testId: 'menu-copy-formatted', onClick: () => void copyFormattedNote(draft) },
    ...captureMenuItems(draft, setCapPanel, () => save()),
    ...(draft.noteType === 'CHECKLIST' && !draft.isTrashed && !isPrivate(draft) ? [{
      label: sharedLink ? 'Live shared list…' : 'Share list live…', icon: 'group', testId: 'menu-share-live', onClick: async () => { await save(); setPanel('sharelive') },
    }] : []),
    { label: 'List & reminder tools…', icon: 'cart', testId: 'menu-power-tools', onClick: () => setTools(true) },
    { label: 'Send via Gmail', icon: 'mail', testId: 'menu-send-gmail', onClick: () => { window.open(gmailComposeUrl(draft.title.trim() || 'Shared from MyKeep', noteAsPlainText(draft)), '_blank', 'noopener') } },
    { label: 'Send to Google Docs', icon: 'doc', testId: 'menu-google-docs', onClick: async () => {
      await save()
      try {
        const r = await sendToGoogleDocs(draft)
        store.toast(r.updated ? 'Google Doc updated' : 'Google Doc created', { label: 'Open', run: () => { window.open(r.url, '_blank', 'noopener') } })
      } catch (e) { store.toast(e instanceof Error ? e.message : "Couldn't send to Google Docs") }
    } },
    { label: 'Export to Google Sheets', icon: 'sheet', testId: 'menu-sheets', onClick: async () => {
      await save()
      try {
        const { exportToSheets } = await import('../sync/googleExtras')
        const url = await exportToSheets(draftRef.current)
        store.toast('Google Sheet created', { label: 'Open', run: () => { window.open(url, '_blank', 'noopener') } })
      } catch (e) { store.toast(e instanceof Error ? e.message : "Couldn't make the Google Sheet") }
    } },
    { label: 'Download as CSV (spreadsheet)', icon: 'download', testId: 'menu-csv', onClick: () => void import('../sync/googleExtras').then((m) => m.downloadCsv(draftRef.current)) },
    { label: 'Download as Markdown', icon: 'download', onClick: () => downloadMarkdown(draft) },
    { label: 'Download as HTML', icon: 'download', testId: 'menu-download-html', onClick: () => downloadHtml(draft) },
    { label: 'Share as image', icon: 'picture', testId: 'menu-share-image', onClick: () => void shareNoteAs(draftRef.current, 'image') },
    { label: 'Share as PDF', icon: 'pdf', testId: 'menu-share-pdf', onClick: () => void shareNoteAs(draftRef.current, 'pdf') },
    { label: 'Print or save as PDF', icon: 'download', onClick: () => window.print() },
    ...(readAloudSupported() ? [{ label: speech.state === 'idle' ? 'Read aloud' : 'Stop reading aloud', icon: 'volume', testId: 'menu-read-aloud', onClick: () => (speech.state === 'idle' ? speech.start(draftRef.current) : speech.stop()) }] : []),
    ...(typeof navigator.share === 'function' ? [{ label: 'Share…', icon: 'share', onClick: () => navigator.share({ title: draft.title || 'Note', text: noteAsPlainText(draft) }).catch(() => undefined) }] : []),
    ...(!draft.isTrashed ? [{ label: 'Cover…', icon: 'cover', testId: 'menu-cover', onClick: () => setPanel('cover') }] : []),
    { label: 'Version history', icon: 'history', divider: true, onClick: () => setPanel('history') },
    { label: rec ? `Repeat: ${recurrenceShortLabel(rec)}` : 'Repeat (reset ticks)', icon: 'refresh', onClick: () => setPanel('recurrence') },
    ...(draft.isTrashed ? [] : [{
      label: live?.whenDone ? `When done: ${whenDone.CHOICES.find((c) => c.value === whenDone.choiceOf(live.whenDone))!.label}` : 'When done…',
      icon: 'hourglass', testId: 'menu-when-done', onClick: () => setPanel('whendone'),
    }]),
    ...(live?.whenDone && live.doneAt == null && !draft.isTrashed ? [{
      label: 'Mark done', icon: 'done_circle', testId: 'menu-mark-done',
      onClick: async () => { await save({ recordVersion: true }); await store.markDone(id) },
    }] : []),
    { label: focus ? 'Leave focus mode' : 'Focus mode', icon: 'fullscreen', onClick: () => setFocus(!focus) },
    { label: showTimer ? 'Hide focus timer' : 'Focus timer', icon: 'alarm', testId: 'menu-focus-timer', onClick: () => setShowTimer((v) => !v) },
    { label: refNote ? 'Close reference note' : 'Open reference note…', icon: 'journal', testId: 'menu-reference-note', onClick: () => { if (refNote) { setRefNoteId(null); setRefMobileOpen(false) } else setPanel('reference') } },
    ...(draft.sensitiveKey
      ? [{ label: 'Remove sensitive password', icon: 'key', divider: true, onClick: () => setPanel('unsensitive') }]
      : [{ label: 'Make sensitive (own password)', icon: 'key', divider: true, onClick: () => setPanel('sensitive') }]),
    ...(draft.sensitiveKey ? [] : [{
      label: draft.isLocked ? 'Remove from vault' : 'Move to vault', icon: draft.isLocked ? 'lock_open' : 'lock',
      onClick: async () => {
        if (!vaultUnlocked) { store.toast('Open the Vault screen and unlock it first'); return }
        await commit({ isLocked: !draft.isLocked, isPinned: draft.isLocked ? draft.isPinned : false })
        store.toast(draft.isLocked ? 'Removed from the vault' : 'Moved to the vault')
      },
    }]),
  ]
  const syncFlags = () => { const n = store.noteById(id); if (n) { setDraft((d) => ({ ...d, isTrashed: n.isTrashed, isArchived: n.isArchived, isPinned: n.isPinned, updatedAt: n.updatedAt })); savedAt.current = n.updatedAt } }

  return (
    <div className="editor-wrap" onMouseDown={(e) => { if (e.target === e.currentTarget) requestExit() }}>
      <div className={`editor-stage${refNote && splitWide ? ' with-ref' : ''}`}>
      <div
        className={`editor${focus ? ' focus' : ''}`}
        role="dialog" aria-modal="true" aria-label={draft.title || 'Note'} data-testid="note-editor" data-mode={mode}
        style={{ ['--note-bg' as string]: dark ? c.darkBg : c.lightBg, ['--note-border' as string]: dark ? c.darkBorder : c.lightBorder }}
        onPaste={(e) => { const files = [...e.clipboardData.files]; if (files.some((f) => f.type.startsWith('image/'))) { e.preventDefault(); void addFiles(files) } }}
        onDragOver={(e) => { if (e.dataTransfer.types.includes('Files')) { e.preventDefault(); setDragOver(true) } }}
        onDragLeave={(e) => { if (e.currentTarget === e.target) setDragOver(false) }}
        onDrop={(e) => { if (e.dataTransfer.files.length) { e.preventDefault(); setDragOver(false); void addFiles(e.dataTransfer.files) } }}
      >
        <div className="editor-top"><div className="editor-top-inner">
          <button type="button" className="icon-btn" aria-label="Back to notes" title="Back (Esc)" data-testid="editor-back" onClick={() => requestExit()}><Icon name="back" /></button>
          <div className="mode-toggle" role="group" aria-label="Mode">
            <button type="button" className={mode === 'read' ? 'on' : ''} aria-pressed={mode === 'read'} aria-label="Read-only mode" data-testid="mode-read" onClick={() => void toRead()}>
              <Icon name="eye" size={18} /><span>READ</span>
            </button>
            <button type="button" className={mode === 'edit' ? 'on' : ''} aria-pressed={mode === 'edit'} aria-label="Edit mode" data-testid="mode-edit" onClick={() => setMode('edit')}>
              <Icon name="edit" size={18} /><span>EDIT</span>
            </button>
          </div>
          <span className="grow" />
          {mode === 'edit' && (
            <>
              <button type="button" className="icon-btn" aria-label="Undo" title="Undo (Ctrl+Z)" disabled={!past.length} onClick={undo}><Icon name="undo" /></button>
              <button type="button" className="icon-btn" aria-label="Redo" title="Redo (Ctrl+Shift+Z)" disabled={!future.length} onClick={redo}><Icon name="redo" /></button>
            </>
          )}
          {!draft.isTrashed && !draft.isLocked && (
            <button type="button" className={`icon-btn${draft.isPinned ? ' active' : ''}`} aria-label={draft.isPinned ? 'Unpin note' : 'Pin note'} aria-pressed={draft.isPinned} title={draft.isPinned ? 'Unpin' : 'Pin'}
              onClick={() => void commit({ isPinned: !draft.isPinned, isArchived: false })}><Icon name={draft.isPinned ? 'pin' : 'pin_outline'} /></button>
          )}
          {headings.length > 1 && <button type="button" className="icon-btn hide-narrow" aria-label="Outline" title="Outline (jump to a heading)" data-testid="editor-outline" onClick={() => setPanel('outline')}><Icon name="toc" /></button>}
          {aiReady && !draft.isTrashed && !isPrivate(draft) && (
            <button type="button" className="icon-btn" aria-label="AI actions for this note" title="AI: summarise, translate, checklist…" data-testid="editor-ai"
              onMouseDown={(e) => e.preventDefault()}
              onClick={async () => {
                const b = bodyRef.current
                const sel = mode === 'edit'
                  ? (!rawMarkdown
                    ? richRef.current?.getSelectionInfo() ?? null
                    : (b && document.activeElement === b && b.selectionEnd > b.selectionStart
                      ? { start: b.selectionStart, end: b.selectionEnd, text: b.value.slice(b.selectionStart, b.selectionEnd) } : null))
                  : null
                await save()
                setAiOpen({ selection: sel })
              }}><Icon name="sparkle" /></button>
          )}
          <button type="button" className={`icon-btn${findOpen ? ' active' : ''}`} aria-label="Find in note" aria-pressed={findOpen} title="Find in note (Ctrl+F)" data-testid="editor-find" onClick={() => setFindOpen((f) => !f)}><Icon name="search" /></button>
          <button type="button" className="icon-btn" aria-label="More note actions" data-testid="editor-more" onClick={(e) => menu.open(e.currentTarget, moreItems())}><Icon name="more" /></button>
        </div></div>
        {mode === 'edit' && (
          <div className="insert-banner">
            {hasUnsavedChanges(draft) ? 'INSERT · unsaved changes · tap READ or Ctrl+S to save' : 'INSERT · tap READ or Ctrl+S to save'}
          </div>
        )}
        {(() => {
          const titleFindCount = findOpen && findState.query ? findMatches(draft.title, findState.query, findState.opts).length : 0
          const useRendered = draft.noteType !== 'CHECKLIST' && (mode === 'read' || !rawMarkdown)
          const bodyFindCount = !findOpen || !findState.query
            ? 0
            : draft.noteType === 'CHECKLIST'
              ? [...unchecked, ...(showChecked ? checked : [])].reduce((s, c) => s + findMatches(c.text, findState.query, findState.opts).length, 0)
              : useRendered
                ? renderedMarkdownTexts(draft.body).reduce((s, t) => s + findMatches(t, findState.query, findState.opts).length, 0)
                : findMatches(draft.body, findState.query, findState.opts).length
          const exactFindCount = titleFindCount + bodyFindCount
          return findOpen ? (
            <FindReplaceBar
              text={[draft.title, draft.body, ...items.map((i) => i.text)].join('\n')}
              matchCount={exactFindCount}
              editable={editable}
              onReplaceAll={replaceAll}
              onReplaceOne={replaceOne}
              onFocusMatch={focusMatch}
              onStateChange={(st) => {
                setFindState(st)
                if (st.query && modeRef.current !== 'edit') {
                  requestAnimationFrame(() => document.querySelector<HTMLElement>('[data-find-active="true"]')?.scrollIntoView({ block: 'center', behavior: 'smooth' }))
                }
              }}
              onClose={() => setFindOpen(false)}
            />
          ) : null
        })()}
        {speech.state !== 'idle' && <div style={{ padding: '0 16px' }}><ReadAloudBar speech={speech} note={draft} /></div>}

        <div className="editor-scroll">
          {(() => {
            const activeFind: FindHighlightSpec | null = findOpen && findState.query
              ? { query: findState.query, opts: findState.opts, activeIndex: findState.index }
              : null
            return mode === 'edit' ? (
              <textarea ref={titleRef} className="editor-title" placeholder="Title" value={draft.title} rows={1} aria-label="Title" data-testid="editor-title"
                spellCheck={settings.spellCheck} autoCapitalize={settings.autoCapitalize ? 'sentences' : 'off'}
                onChange={(e) => edit({ title: typed(draft.title, e.target.value) })}
                onKeyDown={(e) => { if (e.key === 'Enter') { e.preventDefault(); if (draft.noteType === 'CHECKLIST') document.querySelector<HTMLTextAreaElement>('.cl-item textarea')?.focus(); else if (!rawMarkdown) richRef.current?.focus(); else bodyRef.current?.focus() } }} />
            ) : draft.title.trim() ? <h1 className="read-title" data-testid="read-title"><HighlightText text={draft.title} find={activeFind} startIndex={0} /></h1> : null
          })()}

          {live?.conflict && (
            <div className="conflict-banner" role="status" data-testid="conflict-banner">
              <Icon name="warning" size={18} />
              <span style={{ flex: 1, minWidth: 0 }}>Changed here and on another device before they synced.</span>
              <button type="button" className="btn text" data-testid="conflict-compare" onClick={async () => { await save(); setPanel('conflict') }}>Compare</button>
            </div>
          )}

          {sensitiveKinds.length > 0 && (
            <div className="destruct-banner" role="status" data-testid="sensitive-alert">
              <Icon name="shield" size={18} />
              <span>This note seems to hold {sensitive.sensitiveLabel(sensitiveKinds)}. Lock it so only you can open it?</span>
              <button type="button" className="btn text" data-testid="sensitive-lock" onClick={async () => {
                if (vaultUnlocked) { await commit({ isLocked: true, isPinned: false }); store.toast('Moved to the vault') } else setPanel('sensitive')
              }}>Lock</button>
              <button type="button" className="btn text" data-testid="sensitive-dismiss" onClick={() => { sensitive.dismissAlert(id); setSensitiveHidden(true) }}>Not now</button>
            </div>
          )}
          {live?.destructAt != null && !live.isTrashed && (
            <div className="destruct-banner" role="status" data-testid="self-destruct-banner">
              <Icon name="hourglass" size={18} />
              <span>{whenDone.countdownLabel(live.destructAt, Date.now())}</span>
              <button type="button" className="btn text" data-testid="self-destruct-keep" onClick={() => void store.keepNote(id)}>Keep</button>
            </div>
          )}

          {(draft.reminderTimeMillis != null || draft.locationName || draft.locationAddress || draft.locationLat != null || rec || draft.tagIds.length > 0 || draft.isLocked || draft.sensitiveKey || doneSummary) && (
            <div className="note-meta">
              {draft.reminderTimeMillis != null && <button type="button" className="badge" onClick={() => editPanel('reminder')}><Icon name="alarm" /><span>{formatWhen(draft.reminderTimeMillis)}</span></button>}
              {(draft.locationName || draft.locationAddress || draft.locationLat != null) && <button type="button" className="badge" onClick={() => editPanel('location')}><Icon name="place" /><span>{draft.locationName || draft.locationAddress || `${draft.locationLat}, ${draft.locationLng}`}</span></button>}
              {rec && <button type="button" className="badge" onClick={() => editPanel('recurrence')}><Icon name="refresh" /><span>{recurrenceShortLabel(rec)}</span></button>}
              {doneSummary && <button type="button" className="badge" data-testid="when-done-badge" onClick={() => editPanel('whendone')}><Icon name="hourglass" /><span>{doneSummary}</span></button>}
              {draft.isLocked && <span className="badge"><Icon name="lock" /><span>In the vault</span></span>}
              {draft.sensitiveKey && <span className="badge"><Icon name="key" /><span>Sensitive</span></span>}
              {draft.tagIds.map((t) => tagById.get(t)).filter(Boolean).map((t) => (
                <button key={t!.id} type="button" className="badge" style={{ background: tagColorCss(t!.colorHex) + '26' }} onClick={() => setPanel('tags')}><span>{store.tagPath(t!.id, tags)}</span></button>
              ))}
            </div>
          )}

          {visuals.length > 0 && (
            <div className="attachments">
              {visuals.map((a, i) => <ImageTile key={a.id} att={a} onOpen={() => setViewer(i)} onRemove={mode === 'edit' ? () => void removeAtt(a) : undefined} />)}
            </div>
          )}
          {!draft.isTrashed && visuals.length > 0 && (
            <QrPhotoSection note={draft} manualScanRequest={manualQrScanReq} onInsertQr={insertCleanQr} />
          )}

          {showTimer && (
            <FocusTimerBar
              onClose={() => setShowTimer(false)}
              onLogSession={(mins) => {
                const nextBody = appendFocusLog(draftRef.current.body, mins)
                if (modeRef.current === 'edit') edit({ body: nextBody })
                else void commit({ body: nextBody }, { recordVersion: true, label: `Logged ${mins} min focus session` })
                store.toast(`Logged ${mins} min focus session`)
              }}
            />
          )}

          {refNote && !splitWide && (
            <div className="ref-mobile-bar" data-testid="reference-mobile-bar">
              <button type="button" className="btn text sm" data-testid="reference-mobile-toggle" onClick={() => setRefMobileOpen((v) => !v)}>
                {refMobileOpen ? 'Hide reference' : `Reference: ${refNote.title.trim() || 'Untitled'}`}
              </button>
              <button type="button" className="icon-btn sm" aria-label="Close reference note" onClick={() => { setRefNoteId(null); setRefMobileOpen(false) }}>
                <Icon name="close" size={16} />
              </button>
            </div>
          )}
          {refNote && !splitWide && refMobileOpen && (
            <div className="ref-mobile-inline">
              <ReferencePane note={refNote} onOpenFull={() => { setRefNoteId(null); setRefMobileOpen(false); openNote(refNote.id) }} onClose={() => { setRefNoteId(null); setRefMobileOpen(false) }} />
            </div>
          )}

          {mathMatch && (
            <QuickMathBar
              result={mathMatch}
              onInsert={() => edit({ body: applyMathResult(draft.body, mathMatch) })}
              onDismiss={() => setDismissedMath((prev) => new Set(prev).add(mathMatch.expression))}
            />
          )}

          {smart && smart.phrase !== dismissedPhrase && (
            <div className="smart-date" data-testid="smart-date">
              <Icon name="alarm" size={18} />
              <span style={{ flex: 1, minWidth: 0 }}>Remind you “{smart.phrase}”, {formatWhen(smart.triggerAtMillis)}?</span>
              <button type="button" className="btn text" onClick={() => void commit({ reminderTimeMillis: smart.triggerAtMillis })}>Set reminder</button>
              <button type="button" className="icon-btn sm" aria-label="Dismiss suggestion" onClick={() => setDismissedPhrase(smart.phrase)}><Icon name="close" size={18} /></button>
            </div>
          )}

          {draft.noteType === 'TEXT' || draft.body.trim() ? (
            mode === 'edit' ? (
              !rawMarkdown ? (
                <RichMarkdownEditor
                  ref={richRef}
                  value={draft.body}
                  onChange={(md, group = true) => edit({ body: md }, group)}
                  draft={draft}
                  allNotes={allNotes}
                  spellCheck={settings.spellCheck}
                  autoCapitalize={settings.autoCapitalize}
                  onEditTable={(blockId, rows) => { setRichTableBlockId(blockId); setTableEdit({ index: -1, rows }) }}
                  onToolbarState={setRichBar}
                  findHighlight={findOpen && findState.query ? {
                    query: findState.query,
                    opts: findState.opts,
                    activeIndex: findState.index,
                    startIndex: findMatches(draft.title, findState.query, findState.opts).length,
                  } : null}
                />
              ) : (
              <div style={{ position: 'relative' }}>
                <textarea ref={bodyRef} className="editor-body" placeholder="Note  ·  Markdown supported, [[ to link a note" value={draft.body} aria-label="Note text" data-testid="editor-body"
                  spellCheck={settings.spellCheck} autoCapitalize={settings.autoCapitalize ? 'sentences' : 'off'}
                  onChange={(e) => {
                    const next = typed(draft.body, e.target.value)
                    const pos = e.target.selectionStart
                    edit({ body: next }); setCursor(pos)
                    if (next !== e.target.value) requestAnimationFrame(() => bodyRef.current?.setSelectionRange(pos, pos))
                  }}
                  onSelect={(e) => setCursor(e.currentTarget.selectionStart)}
                  onKeyDown={(e) => {
                    if (slash.onKeyDown(e)) return
                    if (suggestions.length && linkQuery && (e.key === 'Tab' || e.key === 'Enter')) {
                      e.preventDefault()
                      const title = suggestions[0].title.trim()
                      const tail = draft.body.slice(cursor).startsWith(']]') ? draft.body.slice(cursor + 2) : draft.body.slice(cursor)
                      const ins = `[[${title}]]`
                      edit({ body: draft.body.slice(0, linkQuery.start) + ins + tail }, false)
                      const pos = linkQuery.start + ins.length
                      requestAnimationFrame(() => { bodyRef.current?.setSelectionRange(pos, pos); setCursor(pos) })
                    }
                  }} />
                {slash.node}
                {!slash.open && linkQuery && (suggestions.length > 0 || typedAlreadyLinked || typedIsSelf) && (
                  <div className="suggest" role="listbox" aria-label="Link to a note">
                    {typedIsSelf && <div className="muted small" style={{ padding: '6px 12px' }} data-testid="link-already-linked">This is the current note</div>}
                    {!typedIsSelf && typedAlreadyLinked && <div className="muted small" style={{ padding: '6px 12px' }} data-testid="link-already-linked">Already linked</div>}
                    {suggestions.map((n, i) => (
                      <button key={n.id} type="button" className={i === 0 ? 'on' : ''} onMouseDown={(e) => {
                        e.preventDefault()
                        const tail = draft.body.slice(cursor).startsWith(']]') ? draft.body.slice(cursor + 2) : draft.body.slice(cursor)
                        const ins = `[[${n.title.trim()}]]`
                        edit({ body: draft.body.slice(0, linkQuery.start) + ins + tail }, false)
                      }}>{n.title}</button>
                    ))}
                  </div>
                )}
              </div>
              )
            ) : draft.body.trim() ? (
              <div data-testid="read-body">
                <Markdown
                  text={draft.body}
                  onOpenLink={openLink}
                  onCopy={(code) => copyText(code, 'Copied')}
                  onEditTable={draft.isTrashed ? undefined : (index) => { const t = tables[index]; if (t) setTableEdit({ index, rows: t.rows }) }}
                  find={findOpen && findState.query ? { query: findState.query, opts: findState.opts, activeIndex: findState.index } : null}
                  findStartIndex={findOpen && findState.query ? findMatches(draft.title, findState.query, findState.opts).length : 0}
                />
              </div>
            ) : (
              !draft.title.trim() && items.length === 0 && draft.attachments.length === 0 && <p className="muted">Empty note. Press EDIT to write.</p>
            )
          ) : null}

          {draft.noteType === 'CHECKLIST' && (() => {
            const activeFind: FindHighlightSpec | null = findOpen && findState.query
              ? { query: findState.query, opts: findState.opts, activeIndex: findState.index }
              : null
            const titleHits = activeFind ? findMatches(draft.title, activeFind.query, activeFind.opts).length : 0
            const uncheckedHits = activeFind ? unchecked.reduce((s, c) => s + findMatches(c.text, activeFind.query, activeFind.opts).length, 0) : 0
            return (
              <div className="checklist" data-testid="checklist">
                <ChecklistRows list={unchecked} all={items} editing={mode === 'edit'} readOnly={!editable} onChange={setItems} onToggle={toggleItem} find={activeFind} findStartIndex={titleHits} />
                {mode === 'edit' && (
                  <button type="button" className="cl-add" data-testid="checklist-add" onClick={() => {
                    const it = newChecklistItem('')
                    focusItem(it.id)
                    setItems([...unchecked, it, ...checked], false)
                  }}><Icon name="add" size={20} /> Add checklist item…</button>
                )}
                {checked.length > 0 && (
                  <>
                    <button type="button" className="cl-divider" style={{ border: 'none', background: 'none' }} onClick={() => setShowChecked(!showChecked)} aria-expanded={showChecked}>
                      <span>{showChecked ? '▾' : '▸'}</span> {checked.length} checked item{checked.length === 1 ? '' : 's'}
                    </button>
                    {showChecked && <ChecklistRows list={checked} all={items} editing={mode === 'edit'} readOnly={!editable} onChange={setItems} onToggle={toggleItem} find={activeFind} findStartIndex={titleHits + uncheckedHits} />}
                  </>
                )}
                <ChecklistTotals items={items} />
                {items.length > 0 && editable && (
                  <div className="chips" style={{ paddingTop: 10 }}>
                    <button type="button" className="chip" onClick={() => { const list = items.map((i) => ({ ...i, isChecked: false })); void commit({ checklist: list }) }}>Uncheck all</button>
                    <button type="button" className="chip" onClick={() => void commit({ checklist: [...unchecked, ...checked].map((c2, i) => ({ ...c2, sortOrder: i })) })}>Ticked to bottom</button>
                    {checked.length > 0 && <button type="button" className="chip" onClick={() => void commit({ checklist: unchecked.map((c2, i) => ({ ...c2, sortOrder: i })) }, { recordVersion: true, label: 'Cleared checked items' })}>Clear checked</button>}
                    <button type="button" className="chip" onClick={async () => { await save(); await store.sortChecklistByAisle(id); const n = store.noteById(id); if (n) syncFromStore(n) }}>Sort by aisle</button>
                  </div>
                )}
              </div>
            )
          })()}

          {mode === 'read' && !draft.isTrashed && <TapToActRow note={draft} />}
          <RecognizeTextRow
            note={draft}
            editable={editable}
            onScanQr={!draft.isTrashed ? () => setManualQrScanReq((n) => n + 1) : undefined}
            onUpdate={(attachments, patch) => commit({ attachments, ...patch }, { recordVersion: true, label: patch?.title ? 'Receipt recognised' : 'Recognised text' })}
          />
          {draft.attachments.filter((a) => a.type === 'DOCUMENT').map((a) => <DocumentRow key={a.id} att={a} onRemove={editable ? () => void removeAtt(a) : undefined} />)}
          {draft.attachments.filter((a) => a.type === 'VIDEO').map((a) => <VideoPlayer key={a.id} att={a} onRemove={editable ? () => void removeAtt(a) : undefined} />)}
          {voices.map((a) => <VoiceRow key={a.id} att={a} onRemove={editable ? () => void removeAtt(a) : undefined} />)}
          {links.map((a) => (
            <div key={a.id} className="att-row">
              <Icon name="link" />
              <div className="grow">
                <a className="title" href={a.url} target="_blank" rel="noopener noreferrer" style={{ display: 'block' }}>{a.caption || a.url}</a>
                <div className="muted small" style={{ overflow: 'hidden', textOverflow: 'ellipsis', whiteSpace: 'nowrap' }}>{a.url}</div>
              </div>
              {mode === 'edit' && <button type="button" className="icon-btn sm" aria-label="Remove attachment" onClick={() => void removeAtt(a)}><Icon name="close" size={18} /></button>}
            </div>
          ))}
          {draft.sourceUrl && (
            <p className="small muted">From <a href={draft.sourceUrl} target="_blank" rel="noopener noreferrer">{draft.sourceLabel || draft.sourceUrl}</a></p>
          )}

          {(out.length > 0 || back.length > 0) && (
            <div className="links-box" data-testid="note-connections">
              {out.length > 0 && <div className="links-row"><strong>Links</strong>: {out.map((l, i) => (
                <span key={l.target} className="link-item">{i > 0 && ', '}<button type="button" className="md-note-link" onClick={() => openLink(l.target)}>{l.target}</button>{l.note && (
                  <button
                    type="button"
                    className="peek-btn"
                    aria-label={`Quick peek ${l.note.title || l.target}`}
                    title={`Quick peek ${l.note.title || l.target}`}
                    data-testid={`peek-outgoing-${l.target}`}
                    onClick={() => setPeekNote(l.note!)}
                  ><Icon name="eye" size={15} /></button>
                )}{!l.note && <span className="muted small"> (new)</span>}</span>
              ))}</div>}
              {back.length > 0 && <div className="links-row" style={{ marginTop: 6 }}><strong>Linked from</strong>: {back.map((n, i) => (
                <span key={n.id} className="link-item">{i > 0 && ', '}<button type="button" className="md-note-link" onClick={() => requestExit(() => openNote(n.id))}>{n.title || 'Untitled'}</button>
                  <button
                    type="button"
                    className="peek-btn"
                    aria-label={`Quick peek ${n.title || 'Untitled'}`}
                    title={`Quick peek ${n.title || 'Untitled'}`}
                    data-testid={`peek-backlink-${n.title || n.id}`}
                    onClick={() => setPeekNote(n)}
                  ><Icon name="eye" size={15} /></button>
                </span>
              ))}</div>}
            </div>
          )}
          {!focus && !draft.isTrashed && <Suspense fallback={null}><NoteInsights note={draft} openRequest={deepInsightsReq} autoRun={pendingDeepRun} onAutoRunConsumed={() => setPendingDeepRun(false)} onInsertQr={insertCleanQr} onSetupAiKey={() => requestExit(() => { history.replaceState(null, '', '#/ai'); window.dispatchEvent(new HashChangeEvent('hashchange')) })} onInsertLink={!draft.isTrashed ? (t) => {
            const cur = draftRef.current
            if (noteAlreadyLinks(cur, t)) { store.toast('Already linked'); return }
            if (cur.noteType === 'CHECKLIST') {
              const curItems = sortedChecklist(cur)
              void commit({ checklist: [...curItems, newChecklistItem(`[[${t.trim()}]]`, { sortOrder: curItems.length })] }, { recordVersion: true, label: 'Linked a related note' })
            } else {
              const nextBody = appendLinkIfMissing(cur, t, 'Related: ')
              if (nextBody != null) void commit({ body: nextBody }, { recordVersion: true, label: 'Linked a related note' })
            }
          } : undefined}
            onPatch={draft.isTrashed ? undefined : async (patch, label) => { await save(); await commit(patch, { recordVersion: true, label }) }}
            onAddImages={draft.isTrashed ? undefined : async (picked: WebImageResult[]) => {
              await save()
              const report = await downloadSelectedWebImages(picked)
              const atts: Attachment[] = []
              for (const [i, img] of report.downloaded.entries()) {
                const prepared = await prepareImage(new File([img.blob], `deep-web-${i}.jpg`, { type: img.mimeType || 'image/jpeg' }))
                const att: Attachment = { id: uuid(), type: 'IMAGE', caption: img.caption || 'Web image', mimeType: prepared.type || img.mimeType || 'image/jpeg', durationMs: 0, createdAt: Date.now() + i, transcript: '' }
                await db.putBlob(att.id, prepared)
                atts.push(att)
              }
              if (atts.length) {
                await commit({ attachments: [...draftRef.current.attachments, ...atts] }, { recordVersion: true, label: atts.length === 1 ? 'Added 1 web image from Deeper insights' : `Added ${atts.length} web images from Deeper insights` })
                store.toast(atts.length === 1 ? 'Image added to note' : `${atts.length} images added to note`)
              } else if (report.corsBlocked.length) {
                store.toast('That website blocked direct browser download. Copy the image and paste it into the note instead.')
              } else {
                store.toast("Couldn't download the selected image")
              }
              return { added: atts.length, corsBlocked: report.corsBlocked.length }
            }} /></Suspense>}
          <p className="note-stats" data-testid="note-stats">{stats.words} word{stats.words === 1 ? '' : 's'} · {stats.characters} character{stats.characters === 1 ? '' : 's'} · {stats.readingMinutes < 1 ? 'under a minute' : `${stats.readingMinutes} min`} to read</p>
        </div>

        {mode === 'edit' && draft.noteType === 'TEXT' && (
          <div className="format-bar" role="toolbar" aria-label="Formatting" data-testid="rich-format-bar">
            {!rawMarkdown ? (
              <>
                <button type="button" className={`chip${richBar.activeMarks.includes('BOLD') ? ' selected' : ''}`} aria-pressed={richBar.activeMarks.includes('BOLD')} title="Bold (Ctrl+B)" data-testid="format-bold" onMouseDown={(e) => e.preventDefault()} onClick={() => richRef.current?.toggleMark('BOLD')}><strong>B</strong></button>
                <button type="button" className={`chip${richBar.activeMarks.includes('ITALIC') ? ' selected' : ''}`} aria-pressed={richBar.activeMarks.includes('ITALIC')} title="Italic (Ctrl+I)" data-testid="format-italic" onMouseDown={(e) => e.preventDefault()} onClick={() => richRef.current?.toggleMark('ITALIC')}><em>I</em></button>
                <button type="button" className={`chip${richBar.activeMarks.includes('UNDERLINE') ? ' selected' : ''}`} aria-pressed={richBar.activeMarks.includes('UNDERLINE')} title="Underline (Ctrl+U)" data-testid="format-underline" onMouseDown={(e) => e.preventDefault()} onClick={() => richRef.current?.toggleMark('UNDERLINE')}><u>U</u></button>
                <button type="button" className={`chip${richBar.activeMarks.includes('STRIKE') ? ' selected' : ''}`} aria-pressed={richBar.activeMarks.includes('STRIKE')} title="Strikethrough (Ctrl+Shift+X)" data-testid="format-strike" onMouseDown={(e) => e.preventDefault()} onClick={() => richRef.current?.toggleMark('STRIKE')}><del>S</del></button>
                <button type="button" className={`chip${richBar.activeMarks.includes('HIGHLIGHT') ? ' selected' : ''}`} aria-pressed={richBar.activeMarks.includes('HIGHLIGHT')} title="Highlight (Ctrl+Shift+H)" data-testid="format-highlight" onMouseDown={(e) => e.preventDefault()} onClick={() => richRef.current?.toggleMark('HIGHLIGHT')}>Highlight</button>
                <button type="button" className={`chip${richBar.activeMarks.includes('CODE') ? ' selected' : ''}`} aria-pressed={richBar.activeMarks.includes('CODE')} title="Inline code (Ctrl+E)" data-testid="format-inline-code" onMouseDown={(e) => e.preventDefault()} onClick={() => richRef.current?.toggleMark('CODE')}>Code</button>
                <button type="button" className={`chip${richBar.activeLinkUrl ? ' selected' : ''}`} aria-pressed={Boolean(richBar.activeLinkUrl)} title="Insert or edit link" data-testid="format-link" onMouseDown={(e) => e.preventDefault()} onClick={() => setRichLinkOpen(true)}>Link</button>
                <button type="button" className={`chip${richBar.activeType === 'H1' ? ' selected' : ''}`} aria-pressed={richBar.activeType === 'H1'} data-testid="format-h1" onMouseDown={(e) => e.preventDefault()} onClick={() => richRef.current?.toggleBlock('H1')}>H1</button>
                <button type="button" className={`chip${richBar.activeType === 'H2' ? ' selected' : ''}`} aria-pressed={richBar.activeType === 'H2'} data-testid="format-h2" onMouseDown={(e) => e.preventDefault()} onClick={() => richRef.current?.toggleBlock('H2')}>H2</button>
                <button type="button" className={`chip${richBar.activeType === 'H3' ? ' selected' : ''}`} aria-pressed={richBar.activeType === 'H3'} data-testid="format-h3" onMouseDown={(e) => e.preventDefault()} onClick={() => richRef.current?.toggleBlock('H3')}>H3</button>
                <button type="button" className={`chip${richBar.activeType === 'H4' ? ' selected' : ''}`} aria-pressed={richBar.activeType === 'H4'} data-testid="format-h4" onMouseDown={(e) => e.preventDefault()} onClick={() => richRef.current?.toggleBlock('H4')}>H4</button>
                <button type="button" className={`chip${richBar.activeType === 'BULLET' ? ' selected' : ''}`} aria-pressed={richBar.activeType === 'BULLET'} data-testid="format-bullet" onMouseDown={(e) => e.preventDefault()} onClick={() => richRef.current?.toggleBlock('BULLET')}>Bullet</button>
                <button type="button" className={`chip${richBar.activeType === 'NUMBERED' ? ' selected' : ''}`} aria-pressed={richBar.activeType === 'NUMBERED'} data-testid="format-numbered" onMouseDown={(e) => e.preventDefault()} onClick={() => richRef.current?.toggleBlock('NUMBERED')}>1. List</button>
                <button type="button" className={`chip${richBar.activeType === 'TASK_OPEN' || richBar.activeType === 'TASK_DONE' ? ' selected' : ''}`} aria-pressed={richBar.activeType === 'TASK_OPEN' || richBar.activeType === 'TASK_DONE'} data-testid="format-task" onMouseDown={(e) => e.preventDefault()} onClick={() => richRef.current?.toggleBlock('TASK_OPEN')}>Task</button>
                <button type="button" className={`chip${richBar.activeType === 'QUOTE' ? ' selected' : ''}`} aria-pressed={richBar.activeType === 'QUOTE'} data-testid="format-quote" onMouseDown={(e) => e.preventDefault()} onClick={() => richRef.current?.toggleBlock('QUOTE')}>Quote</button>
                <button type="button" className={`chip${richBar.activeType === 'CODE' ? ' selected' : ''}`} data-testid="format-code-block" onMouseDown={(e) => e.preventDefault()} onClick={() => richRef.current?.insertCodeBlock()}><Icon name="code" size={16} />Code block</button>
                <button type="button" className="chip" data-testid="format-table" onMouseDown={(e) => e.preventDefault()} onClick={() => { setRichTableBlockId(null); setTableEdit({ index: null, rows: blankTable(2, 3) }) }}><Icon name="table" size={16} />Table</button>
                <button type="button" className="chip" data-testid="format-divider" onMouseDown={(e) => e.preventDefault()} onClick={() => richRef.current?.insertDivider()}>Divider</button>
                <button type="button" className="chip" data-testid="format-indent" onMouseDown={(e) => e.preventDefault()} onClick={() => richRef.current?.indent(1)}>Indent</button>
                <button type="button" className="chip" data-testid="format-outdent" onMouseDown={(e) => e.preventDefault()} onClick={() => richRef.current?.indent(-1)}>Outdent</button>
                <button type="button" className="chip" data-testid="format-note-link" onMouseDown={(e) => e.preventDefault()} onClick={() => {
                  const sel = richBar.selectedText.trim()
                  if (sel) {
                    if (normalizeTitle(sel) === normalizeTitle(draftRef.current.title)) { store.toast('Cannot link a note to itself'); return }
                    if (noteAlreadyLinks(draftRef.current, sel)) { store.toast('Already linked'); return }
                  }
                  setRichNoteLinkOpen(true)
                }}>Note link</button>
                <button type="button" className="chip" data-testid="format-clear" onMouseDown={(e) => e.preventDefault()} onClick={() => richRef.current?.clearFormatting()}>Clear</button>
                <button type="button" className="chip" data-testid="toggle-raw-markdown" onMouseDown={(e) => e.preventDefault()} onClick={() => setRawMarkdown(true)}>Markdown</button>
              </>
            ) : (
              <>
                <button type="button" className="chip selected" data-testid="toggle-raw-markdown" onClick={() => setRawMarkdown(false)}>Rich text</button>
                <button type="button" className="chip" onClick={() => wrapSelection('## ', '', true)}>H2</button>
                <button type="button" className="chip" onClick={() => wrapSelection('**')}><strong>Bold</strong></button>
                <button type="button" className="chip" onClick={() => wrapSelection('*')}><em>Italic</em></button>
                <button type="button" className="chip" onClick={() => wrapSelection('<u>', '</u>')}><u>Underline</u></button>
                <button type="button" className="chip" onClick={() => wrapSelection('~~')}><del>Strike</del></button>
                <button type="button" className="chip" onClick={() => wrapSelection('==')}>Highlight</button>
                <button type="button" className="chip" onClick={() => wrapSelection('> ', '', true)}>Quote</button>
                <button type="button" className="chip" onClick={() => wrapSelection('`')}>Code</button>
                <button type="button" className="chip" data-testid="format-code-block" onClick={() => {
                  const el = bodyRef.current
                  if (!el) return
                  const r = insertCodeBlock(el.value, el.selectionStart, el.selectionEnd)
                  edit({ body: r.body }, false)
                  requestAnimationFrame(() => { el.focus(); el.setSelectionRange(r.selStart, r.selEnd) })
                }}><Icon name="code" size={16} />Code block</button>
                <button type="button" className="chip" data-testid="format-table" onClick={() => setTableEdit(tableAtCursor >= 0 ? { index: tableAtCursor, rows: tables[tableAtCursor].rows } : { index: null, rows: blankTable(2, 3) })}>
                  <Icon name="table" size={16} />{tableAtCursor >= 0 ? 'Edit table' : 'Table'}
                </button>
                <button type="button" className="chip" onClick={() => wrapSelection('- ', '', true)}>Bullet</button>
                <button type="button" className="chip" onClick={() => wrapSelection('- [ ] ', '', true)}>Task</button>
                <button type="button" className="chip" onClick={() => {
                  const el = bodyRef.current
                  const selected = el ? el.value.slice(el.selectionStart, el.selectionEnd).trim() : ''
                  if (selected && noteAlreadyLinks(draftRef.current, selected)) {
                    store.toast('Already linked')
                    return
                  }
                  wrapSelection('[[', ']]')
                }}>Note link</button>
              </>
            )}
          </div>
        )}

        {!draft.isTrashed && (
          <div className="editor-tools" role="toolbar" aria-label="Note tools">
            {editable && <>
            <button type="button" className="icon-btn" aria-label="Time reminder" title="Reminder" onClick={() => setPanel('reminder')}><Icon name="alarm" /></button>
            <button type="button" className="icon-btn" aria-label="Location reminder" title="Location" onClick={() => setPanel('location')}><Icon name="place" /></button>
            <button type="button" className="icon-btn" aria-label="Tags" title="Tags" data-testid="tool-tags" onClick={() => setPanel('tags')}><Icon name="label" /></button>
            <button type="button" className="icon-btn" aria-label="Note color" title="Color" data-testid="tool-color" onClick={() => setPanel('color')}><Icon name="palette" /></button>
            <button type="button" className={`icon-btn${draft.noteType === 'CHECKLIST' ? ' active' : ''}`} aria-label="Toggle checklist mode" aria-pressed={draft.noteType === 'CHECKLIST'} title="Checklist" data-testid="tool-checklist" onClick={toggleChecklistMode}><Icon name="checkbox" /></button>
            <button type="button" className="icon-btn" aria-label="Add image" title="Add image" data-testid="tool-image" onClick={() => fileInput.current?.click()}><Icon name="add_image" /></button>
            <button type="button" className="icon-btn" aria-label="Search web images" title="Search web images" data-testid="tool-web-images" onClick={() => setPanel('webimages')}><Icon name="image_search" /></button>
            <button type="button" className="icon-btn" aria-label="Attach a PDF or document" title="Attach a PDF or document" data-testid="tool-attach" onClick={() => fileInput.current?.click()}><Icon name="attach" /></button>
            <button type="button" className="icon-btn" aria-label="Add from Google Photos" title="Google Photos" data-testid="tool-google-photos" onClick={() => setGooglePhotos(true)}><Icon name="picture" /></button>
            <button type="button" className="icon-btn" aria-label="Take a photo or video" title="Camera (photo or video)" data-testid="tool-camera" onClick={() => { if (useWebcam) setPanel('webcam'); else cameraInput.current?.click() }}><Icon name="camera" /></button>
            <button type="button" className="icon-btn" aria-label="Scan a document" title="Scan" data-testid="tool-scan" onClick={() => setPanel('scan')}><Icon name="scan" /></button>
            <button type="button" className="icon-btn" aria-label="Add sketch drawing" title="Sketch" data-testid="tool-drawing" onClick={() => setPanel('drawing')}><Icon name="brush" /></button>
            <button type="button" className="icon-btn" aria-label="Add voice note" title="Voice note" data-testid="tool-voice" onClick={() => setPanel('voice')}><Icon name="mic" /></button>
            </>}
            <button type="button" className="icon-btn" aria-label="Version history" title="History" onClick={() => setPanel('history')}><Icon name="history" /></button>
            <span className="meta" data-testid="edited-by">Edited {formatWhen(live?.updatedAt ?? draft.updatedAt)}{live?.lastEditedBy ? ` on ${live.lastEditedBy}` : ''}</span>
            <SyncDot state={syncState} size={18} />
          </div>
        )}
        <input ref={fileInput} type="file" accept={`image/*,audio/*,${DOCUMENT_ACCEPT}`} multiple hidden data-testid="file-input" onChange={(e) => { if (e.target.files) void addFiles(e.target.files); e.target.value = '' }} />
        <input ref={cameraInput} type="file" accept="image/*" capture="environment" hidden onChange={(e) => { if (e.target.files) void addFiles(e.target.files); e.target.value = '' }} />
        {dragOver && <div className="drop-overlay">Drop images or audio to attach</div>}
      </div>
      {refNote && splitWide && (
        <ReferencePane
          note={refNote}
          onOpenFull={() => { const target = refNote.id; setRefNoteId(null); openNote(target) }}
          onClose={() => setRefNoteId(null)}
        />
      )}
      </div>

      {panel === 'cleanup' && (
        <TextCleanupDialog
          initialText={draft.body}
          onApply={(nextBody, label) => {
            if (modeRef.current === 'edit') edit({ body: nextBody })
            else void commit({ body: nextBody }, { recordVersion: true, label })
            store.toast(`Applied ${label}`)
          }}
          onClose={() => setPanel(null)}
        />
      )}
      {panel === 'reference' && (
        <ReferencePickerDialog
          currentId={id}
          onSelect={(rid) => { setRefNoteId(rid); setRefMobileOpen(true); setPanel(null) }}
          onClose={() => setPanel(null)}
        />
      )}

      {panel === 'color' && <Dialog title="Note paper tint" onClose={() => setPanel(null)}><ColorPicker value={noteColor(draft.colorKey).key} dark={dark} onPick={(k) => { void commit({ colorKey: k }); setPanel(null) }} /></Dialog>}
      {panel === 'tags' && <Dialog title="Hierarchical tags" onClose={async () => { setPanel(null); const n = store.noteById(id); if (n) setDraft((d) => ({ ...d, tagIds: n.tagIds, updatedAt: n.updatedAt })) }}>
        <TagPickerForDraft id={id} save={save} />
      </Dialog>}
      {panel === 'cover' && <CoverDialog note={draft} onClose={() => setPanel(null)} onPick={(k) => { void commit({ coverKey: k }); setPanel(null) }} />}
      {panel === 'reminder' && <ReminderDialog note={draft} onClose={() => setPanel(null)} onSave={(ms) => { void commit({ reminderTimeMillis: ms }); if (ms != null) askForNotifications(); setPanel(null) }} />}
      {panel === 'location' && <LocationDialog note={draft} onClose={() => setPanel(null)} onSave={(p) => {
        void commit(p ?? { locationName: null, locationAddress: null, locationLat: null, locationLng: null, isGeofenceActive: false })
        setPanel(null)
      }} />}
      {panel === 'recurrence' && <RecurrenceDialog note={draft} onClose={async () => { setPanel(null); const n = store.noteById(id); if (n) syncFromStore(n) }} />}
      {tools && <NoteToolsDialog note={draft} onClose={() => setTools(false)} beforeAction={() => save()} />}
      {aiOpen && <Suspense fallback={null}><AiNoteDialog note={draft} selection={aiOpen.selection} onClose={() => setAiOpen(null)}
        onDeepInsights={() => { setAiOpen(null); setFocus(false); setPendingDeepRun(true); setDeepInsightsReq((n) => n + 1) }}
        onApply={async ({ patch, label }) => {
          await save()
          await store.snapshotVersion(draftRef.current, 'Before AI')
          await commit(patch, { recordVersion: true, label })
        }} /></Suspense>}
      {panel === 'history' && <HistoryDialog note={draft} onClose={() => setPanel(null)} onRestored={() => { const n = store.noteById(id); if (n) syncFromStore(n); setPanel(null) }} />}
      {panel === 'whendone' && live && <WhenDoneDialog note={live} onClose={() => setPanel(null)} />}
      {panel === 'webcam' && <CameraDialog onClose={() => setPanel(null)} onSave={async (shot) => {
        if (shot.kind === 'photo') await addFiles([new File([shot.blob], `photo-${Date.now()}.jpg`, { type: 'image/jpeg' })])
        else await addVideo(shot.blob, shot.durationMs)
        setPanel(null)
      }} />}
      {panel === 'webimages' && <Suspense fallback={null}><WebImageDialog onClose={() => setPanel(null)} onAdd={async (images) => {
        const atts: Attachment[] = []
        for (const [i, img] of images.entries()) {
          const prepared = await prepareImage(new File([img.blob], `web-${i}.jpg`, { type: img.mimeType || 'image/jpeg' }))
          const att: Attachment = { id: uuid(), type: 'IMAGE', caption: img.caption || 'Web image', mimeType: prepared.type || img.mimeType || 'image/jpeg', durationMs: 0, createdAt: Date.now() + i, transcript: '' }
          await db.putBlob(att.id, prepared)
          atts.push(att)
        }
        if (atts.length) {
          await commit({ attachments: [...draftRef.current.attachments, ...atts] }, { recordVersion: true, label: atts.length === 1 ? 'Added 1 web image' : `Added ${atts.length} web images` })
          store.toast(atts.length === 1 ? 'Added 1 web image' : `Added ${atts.length} web images`)
        }
        setPanel(null)
      }} /></Suspense>}
      {panel === 'sharelive' && <ShareLiveListDialog noteId={id} onClose={() => setPanel(null)} />}
      {panel === 'scan' && <ScanDialog onClose={() => setPanel(null)} onSave={async (pages) => {
        if (modeRef.current !== 'edit') { store.toast(READ_ONLY_MESSAGE); return }
        const atts: Attachment[] = []
        for (const [i, b] of pages.entries()) {
          const att: Attachment = { id: uuid(), type: 'IMAGE', caption: `Scanned page ${i + 1}`, mimeType: b.type || 'image/jpeg', durationMs: 0, createdAt: Date.now() + i, transcript: '' }
          await db.putBlob(att.id, b)
          atts.push(att)
        }
        await commit({ attachments: [...draftRef.current.attachments, ...atts] })
        store.toast(pages.length === 1 ? 'Added 1 scanned page' : `Added ${pages.length} scanned pages`)
        setPanel(null)
      }} />}
      {panel === 'drawing' && <DrawingDialog onClose={() => setPanel(null)} onSave={async (png, strokes) => {
        const att: Attachment = { id: uuid(), type: 'DRAWING', caption: `Sketch (${strokes} strokes)`, mimeType: 'image/png', durationMs: 0, createdAt: Date.now(), transcript: '' }
        await db.putBlob(att.id, png)
        await commit({ attachments: [...draftRef.current.attachments, att] })
        store.toast('Sketch attached to note')
        setPanel(null)
      }} />}
      {panel === 'voice' && <VoiceDialog onClose={() => setPanel(null)} onSave={async (blob, ms, transcript) => {
        const att: Attachment = { id: uuid(), type: 'VOICE', caption: transcript.slice(0, 40) || 'Voice Recording', mimeType: blob.type || 'audio/webm', durationMs: ms, createdAt: Date.now(), transcript }
        await db.putBlob(att.id, blob)
        const d = draftRef.current
        const patch: Partial<Note> = { attachments: [...d.attachments, att] }
        if (transcript) patch.body = d.body.trim() ? `${d.body}\n\n${transcript}` : transcript
        await commit(patch, transcript ? { recordVersion: true, label: 'Added voice transcript' } : {})
        store.toast('Voice note saved')
        setPanel(null)
      }} />}
      {panel === 'sensitive' && <PasswordDialog title="Make sensitive" confirm message="This note will only open with its own password, on every device. If you forget it, the note can't be recovered." onClose={() => setPanel(null)}
        onSubmit={async (pw) => { if (pw.length < 4) return 'Use at least 4 characters'; await save(); await store.makeSensitive(id, pw); const n = store.noteById(id); if (n) syncFromStore(n); setPanel(null); return null }} />}
      {panel === 'unsensitive' && <PasswordDialog title="Remove sensitive password" message="Enter the note's password to turn it back into an ordinary note." onClose={() => setPanel(null)}
        onSubmit={async (pw) => { await save(); const ok = await store.removeSensitive(id, pw); if (!ok) return 'Wrong password'; onClose(); return null }} />}
      {panel === 'delete' && (
        <Dialog title="Delete forever?" onClose={() => setPanel(null)} footer={<>
          <button type="button" className="btn text" onClick={() => setPanel(null)}>Cancel</button>
          <button type="button" className="btn primary" onClick={async () => { await store.deleteForever([id]); onClose() }}>Delete forever</button>
        </>}><p>This note and its attachments will be deleted on every device.</p></Dialog>
      )}
      {panel === 'outline' && <OutlineDialog entries={headings} onJump={jumpTo} onClose={() => setPanel(null)} />}
      {panel === 'conflict' && live && <ConflictDialog note={store.noteById(id) ?? draft} onClose={() => setPanel(null)} onResolved={(copyId) => {
        const n = store.noteById(id)
        if (n) syncFromStore(n)
        setPanel(null)
        if (copyId) store.toast('The other version is saved as a separate note', { label: 'Open', run: () => openNote(copyId) })
      }} />}
      {tableEdit && <TableDialog initial={tableEdit.rows} onClose={() => { setRichTableBlockId(null); setTableEdit(null) }} onSave={saveTable} onDelete={tableEdit.index != null && tableEdit.index >= 0 ? deleteTable : undefined} />}
      {richLinkOpen && (
        <RichLinkDialog
          initialLabel={richBar.selectedText}
          initialUrl={richBar.activeLinkUrl}
          onApply={(url, label) => { setRichLinkOpen(false); richRef.current?.applyLink(url, label) }}
          onClose={() => setRichLinkOpen(false)}
        />
      )}
      {richNoteLinkOpen && (
        <RichNoteLinkDialog
          allNotes={allNotes}
          draft={draft}
          onPick={(title) => {
            setRichNoteLinkOpen(false)
            if (noteAlreadyLinks(draftRef.current, title)) store.toast('Already linked')
            else richRef.current?.insertNoteLink(title)
          }}
          onClose={() => setRichNoteLinkOpen(false)}
        />
      )}
      {viewer != null && <ImageViewer images={visuals} index={viewer} onClose={() => setViewer(null)} onDelete={draft.isTrashed ? undefined : (a) => void removeAtt(a)} />}
      {capPanel && <CaptureDialogs panel={capPanel} note={draft} onClose={() => setCapPanel(null)} onChanged={() => { const n = store.noteById(id); if (n) syncFromStore(n) }} />}
      {googlePhotos && <GooglePhotosDialog onClose={() => setGooglePhotos(false)} onFiles={(files) => addFiles(files)} />}
      {peekNote && (
        <QuickPeekDialog
          note={allNotes.find((n) => n.id === peekNote.id) ?? peekNote}
          tags={tags}
          onOpenNote={(targetId) => { setPeekNote(null); requestExit(() => openNote(targetId)) }}
          onOpenSideBySide={(targetId) => { setPeekNote(null); setRefNoteId(targetId); setRefMobileOpen(true) }}
          onClose={() => setPeekNote(null)}
        />
      )}
      {pendingExit && (
        <Dialog
          title="Unsaved changes"
          testId="unsaved-changes-dialog"
          onClose={() => setPendingExit(null)}
          footer={
            <>
              <button type="button" className="btn text" data-testid="unsaved-cancel" onClick={() => setPendingExit(null)}>Keep editing</button>
              <button type="button" className="btn danger" data-testid="unsaved-discard" onClick={() => { const next = pendingExit; setPendingExit(null); void finishDiscardAndClose(next) }}>Discard</button>
              <button type="button" className="btn primary" data-testid="unsaved-save" onClick={() => { const next = pendingExit; setPendingExit(null); void finishSaveAndClose(next) }}>Save</button>
            </>
          }
        >
          <p>Save your changes to this note before leaving, or discard them?</p>
        </Dialog>
      )}
      {menu.node}
    </div>
  )
}

function TagPickerForDraft({ id, save }: { id: string; save: () => Promise<void> }) {
  useEffect(() => { void save() }, [save])
  return <TagPicker noteIds={[id]} />
}

function ImageTile({ att, onOpen, onRemove }: { att: Attachment; onOpen: () => void; onRemove?: () => void }) {
  const url = useObjectUrl(att.id)
  const isCleanQr = isCleanQrCaption(att.caption)
  return (
    <div className={`att-img${isCleanQr ? ' qr-square' : ''}`} data-testid={isCleanQr ? 'clean-qr-image' : 'attachment-image'}>
      <button type="button" onClick={onOpen} aria-label={`Open ${att.caption || 'image'}`} style={{ border: 'none', padding: 0, width: '100%', height: '100%', background: 'none' }}>
        {url ? <img src={url} alt={att.caption || 'Image'} /> : <span className="muted small" style={{ display: 'grid', placeItems: 'center', height: '100%' }}>Syncing…</span>}
      </button>
      {onRemove && <button type="button" className="icon-btn sm" aria-label="Remove attachment" onClick={onRemove}><Icon name="close" size={18} /></button>}
    </div>
  )
}

function VoiceRow({ att, onRemove }: { att: Attachment; onRemove?: () => void }) {
  const url = useObjectUrl(att.id, att.mimeType || 'audio/mp4')
  const [playErr, setPlayErr] = useState(false)
  useEffect(() => { setPlayErr(false) }, [url])
  return (
    <div className="att-row" data-testid="attachment-voice">
      <Icon name="mic" />
      <div className="grow">
        <div className="title">{att.caption || 'Voice note'} · {formatDuration(att.durationMs)}</div>
        {url ? (
          playErr
            ? <div className="muted small" data-testid="voice-play-error">Couldn't play this audio clip in this browser.</div>
            : <audio controls preload="metadata" src={url} onError={() => setPlayErr(true)} />
        ) : (
          <div className="muted small">Audio not downloaded yet. It arrives with the next sync.</div>
        )}
        {att.transcript && <div className="transcript">{att.transcript}</div>}
      </div>
      {onRemove && <button type="button" className="icon-btn sm" aria-label="Delete voice note" onClick={onRemove}><Icon name="delete" size={18} /></button>}
    </div>
  )
}

function ChecklistRows({ list, all, editing, readOnly, onChange, onToggle, find, findStartIndex = 0 }: {
  list: ChecklistItem[]
  all: ChecklistItem[]
  editing: boolean
  readOnly: boolean
  onChange: (l: ChecklistItem[], group?: boolean) => void
  onToggle: (id: string) => void
  find?: FindHighlightSpec | null
  findStartIndex?: number
}) {
  const [dragId, setDragId] = useState<string | null>(null)
  const [overId, setOverId] = useState<string | null>(null)
  const replace = (id: string, patch: Partial<ChecklistItem>, group = true) => onChange(all.map((c) => (c.id === id ? { ...c, ...patch } : c)), group)
  const move = (id: string, delta: number) => {
    const i = all.findIndex((c) => c.id === id)
    const j = i + delta
    if (j < 0 || j >= all.length) return
    const l = [...all]
    ;[l[i], l[j]] = [l[j], l[i]]
    focusItem(id, 9999)
    onChange(l, false)
  }
  let findCursor = findStartIndex
  return (
    <>
      {list.map((it) => {
        const itemStart = findCursor
        const itemHits = find?.query ? findMatches(it.text, find.query, find.opts).length : 0
        findCursor += itemHits
        const isFindActive = !!(find?.query && find.activeIndex >= itemStart && find.activeIndex < itemStart + itemHits)
        return (
        <div key={it.id} className={`cl-item${editing ? ' editing' : ''}${it.isChecked ? ' done' : ''}${isFindActive ? ' find-active-row' : ''}${dragId === it.id ? ' dragging' : ''}${overId === it.id && dragId !== it.id ? ' drop-before' : ''}`}
          style={{ paddingInlineStart: it.indentLevel * 28 }} data-testid="checklist-item"
          onDragOver={(e) => { if (dragId) { e.preventDefault(); setOverId(it.id) } }}
          onDrop={(e) => {
            e.preventDefault()
            if (!dragId || dragId === it.id) return
            const l = all.filter((c) => c.id !== dragId)
            l.splice(l.findIndex((c) => c.id === it.id), 0, all.find((c) => c.id === dragId)!)
            onChange(l, false)
            setDragId(null); setOverId(null)
          }}>
          {editing && (
            <span className="icon-btn sm handle" draggable aria-hidden="true" title="Drag to reorder (or Alt+↑/↓)"
              onDragStart={(e) => { setDragId(it.id); e.dataTransfer.effectAllowed = 'move'; e.dataTransfer.setData('text/plain', it.text) }}
              onDragEnd={() => { setDragId(null); setOverId(null) }}><Icon name="drag" size={18} /></span>
          )}
          <input type="checkbox" checked={it.isChecked} disabled={readOnly} aria-label={`Done: ${it.text || 'item'}`} onChange={() => onToggle(it.id)} />
          {editing ? (
            <AutoTextarea id={it.id} value={it.text}
              onChange={(v) => replace(it.id, { text: v })}
              onPaste={(e) => {
                // Several pasted lines (a list from WhatsApp, email, a web page) become one item each.
                const parsed = parsePastedChecklist(e.clipboardData.getData('text/plain'))
                if (!parsed?.length) return
                e.preventDefault()
                e.stopPropagation()
                const el = e.currentTarget
                const before = it.text.slice(0, el.selectionStart)
                const after = it.text.slice(el.selectionEnd)
                const [first, ...rest] = parsed
                const head = { ...it, text: before + first.text, isChecked: before.trim() ? it.isChecked : first.checked, indentLevel: before.trim() ? it.indentLevel : Math.min(2, it.indentLevel + first.indent) }
                const added = rest.map((p) => newChecklistItem(p.text, { isChecked: p.checked, indentLevel: Math.min(2, it.indentLevel + p.indent) }))
                const last = added.length ? added[added.length - 1] : head
                last.text += after
                const l = all.map((c) => (c.id === it.id ? head : c))
                l.splice(l.findIndex((c) => c.id === it.id) + 1, 0, ...added)
                focusItem(last.id, last.text.length - after.length)
                onChange(l, false)
                store.toast(`Pasted ${parsed.length} list items`)
              }}
              onKeyDown={(e) => {
                const el = e.currentTarget
                if (e.key === 'Enter' && !e.shiftKey) {
                  e.preventDefault()
                  const at = el.selectionStart
                  const n = newChecklistItem(it.text.slice(at), { indentLevel: it.indentLevel })
                  const l = all.map((c) => (c.id === it.id ? { ...c, text: it.text.slice(0, at) } : c))
                  l.splice(l.findIndex((c) => c.id === it.id) + 1, 0, n)
                  focusItem(n.id, 0)
                  onChange(l, false)
                } else if (e.key === 'Backspace' && el.selectionStart === 0 && el.selectionEnd === 0) {
                  if (it.indentLevel > 0) { e.preventDefault(); replace(it.id, { indentLevel: it.indentLevel - 1 }, false); return }
                  e.preventDefault()
                  const idx = all.findIndex((c) => c.id === it.id)
                  const prev = all[idx - 1]
                  if (!prev) { if (!it.text) onChange(all.filter((c) => c.id !== it.id), false); return }
                  const pos = prev.text.length
                  focusItem(prev.id, pos)
                  onChange(all.filter((c) => c.id !== it.id).map((c) => (c.id === prev.id ? { ...c, text: c.text + it.text } : c)), false)
                } else if (e.key === 'Tab') {
                  e.preventDefault()
                  replace(it.id, { indentLevel: Math.max(0, Math.min(MAX_INDENT, it.indentLevel + (e.shiftKey ? -1 : 1))) }, false)
                } else if (e.altKey && (e.key === 'ArrowUp' || e.key === 'ArrowDown')) {
                  e.preventDefault()
                  move(it.id, e.key === 'ArrowUp' ? -1 : 1)
                }
              }} />
          ) : (
            <span className="cl-text" onClick={() => !readOnly && onToggle(it.id)}><HighlightText text={it.text} find={find} startIndex={itemStart} /></span>
          )}
          {editing && (
            <span className="cl-item-actions">
              <button type="button" className="icon-btn sm" aria-label="Toggle sub-item indent" title="Indent (Tab)"
                onClick={() => replace(it.id, { indentLevel: it.indentLevel >= MAX_INDENT ? 0 : it.indentLevel + 1 }, false)}><Icon name={it.indentLevel >= MAX_INDENT ? 'outdent' : 'indent'} size={18} /></button>
              <button type="button" className="icon-btn sm" aria-label="Remove checklist item" onClick={() => onChange(all.filter((c) => c.id !== it.id), false)}><Icon name="close" size={18} /></button>
            </span>
          )}
        </div>
        )
      })}
    </>
  )
}

/** The checklist item that should get the cursor after the next render (before the next keystroke). */
let pendingFocus: { id: string; pos: number } | null = null
function focusItem(id: string, pos = 0) {
  pendingFocus = { id, pos }
}

function AutoTextarea({ id, value, onChange, onKeyDown, onPaste }: { id: string; value: string; onChange: (v: string) => void; onKeyDown: (e: React.KeyboardEvent<HTMLTextAreaElement>) => void; onPaste?: (e: React.ClipboardEvent<HTMLTextAreaElement>) => void }) {
  const ref = useRef<HTMLTextAreaElement>(null)
  useAutoGrow(ref, value)
  useLayoutEffect(() => {
    if (pendingFocus?.id === id && ref.current) {
      const p = Math.min(pendingFocus.pos, ref.current.value.length)
      pendingFocus = null
      ref.current.focus()
      ref.current.setSelectionRange(p, p)
    }
  })
  return <textarea ref={ref} rows={1} value={value} data-item-id={id} spellCheck={store.getState().settings.spellCheck} autoCapitalize={store.getState().settings.autoCapitalize ? 'sentences' : 'off'} aria-label="Checklist item" placeholder="List item" onChange={(e) => onChange(e.target.value)} onKeyDown={onKeyDown} onPaste={onPaste} />
}

/** The first date phrase on any one line (phrases never span lines). */
function firstSmartDate(text: string) {
  for (const line of text.split('\n')) {
    const m = parseSmartDate(line)
    if (m) return m
  }
  return null
}

function audioDuration(f: Blob): Promise<number> {
  return new Promise((res) => {
    const a = new Audio()
    const url = URL.createObjectURL(f)
    a.preload = 'metadata'
    a.onloadedmetadata = () => { res(isFinite(a.duration) ? Math.round(a.duration * 1000) : 0); URL.revokeObjectURL(url) }
    a.onerror = () => { res(0); URL.revokeObjectURL(url) }
    a.src = url
  })
}

function downloadMarkdown(n: Note) {
  const md = noteToMarkdown(n, store.getState().tags, new Map())
  const url = URL.createObjectURL(new Blob([md], { type: 'text/markdown' }))
  const a = document.createElement('a')
  a.href = url
  a.download = `${(n.title || 'note').replace(/[\\/:*?"<>|]+/g, ' ').trim().slice(0, 60) || 'note'}.md`
  a.click()
  setTimeout(() => URL.revokeObjectURL(url), 5000)
}


/** Shown when something in READ mode would change the note. */
const READ_ONLY_MESSAGE = 'Read-only. Press EDIT to change this note'
