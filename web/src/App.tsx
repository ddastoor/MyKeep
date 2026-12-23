import { keyOpensFilePicker } from './ui/common'
import { Suspense, useEffect, useRef, useState, type ChangeEvent } from 'react'
import { ErrorBoundary, lazyRetry } from './ui/ErrorBoundary'
import * as store from './store'
import * as drive from './sync/drive'
import { Icon } from './ui/Icon'
import { NotesView } from './ui/NotesView'
import { NoteEditor } from './ui/NoteEditor'
import { VaultScreen } from './ui/VaultScreens'
import { SharedListsScreen } from './ui/SharedLists'
import { OrganiseScreen } from './ui/power'
import { OpenTasksScreen } from './ui/productivity'
import { Toasts, VersionChip, closeNote, currentView, freshNotes, go, openNote, useMediaQuery, useMenu, useRoute } from './ui/common'
import { SignInScreen } from './ui/SignIn'
import { QuickSwitcher, ShortcutsDialog, useInstall } from './ui/timeSavers'
import { ReminderAlerts } from './ui/ReminderAlerts'
import { useAiState } from './ai/keyVault'
import { CameraDialog, DrawingDialog, ScanDialog, VoiceDialog, prepareImage } from './ui/media'
import { flattenTags } from './ui/pickers'
import { newChecklistItem, noteColor, uuid, type Attachment, type NoteType } from './model'
import { recognizeText } from './docText'
import * as db from './db'
import { ExpiryScreen, GooglePhotosDialog, PlaceDialog, QrReceiveScreen, WhatsAppImportDialog, appendImagesToNote, createPlaceNote, newNoteFromImages } from './ui/capture'
import { ExistingNotePickerDialog, QuickAppendChecklistDialog, QuickAppendTextDialog } from './ui/CaptureAppendDialogs'
import { appendTargetLabel } from './domain/captureAppend'
import { isPrivate, type Note } from './model'
import { parseMapsShare } from './domain/capture'
import { useSearchEverywhere } from './ui/SearchEverywhere'
import { commandsOnly, runCommand, type CommandHost } from './commands'
import { storePort } from './ai/storePort'
import * as insightPrefs from './insightsStore'
import { AppLockGate, ClipboardBanner, openFloatingNote } from './ui/privacy'
import { ActivityScreen, RecentScreen, ReplaceAcrossScreen } from './ui/editingTools'
import { agendaBody, agendaKey, agendaTitle, morningBriefing, refreshAgendaBody } from './domain/integrations'
import { journalPrompt, journalTitle } from './domain/insights'
import { NAV } from './nav'
import './ui/insights.css'

const DuplicatesScreen = lazyRetry(() => import('./ui/screens').then((m) => ({ default: m.DuplicatesScreen })))
const ImportScreen = lazyRetry(() => import('./ui/screens').then((m) => ({ default: m.ImportScreen })))
const MeetingNotesScreen = lazyRetry(() => import('./ui/screens').then((m) => ({ default: m.MeetingNotesScreen })))
const SettingsScreen = lazyRetry(() => import('./ui/screens').then((m) => ({ default: m.SettingsScreen })))
const SyncScreen = lazyRetry(() => import('./ui/screens').then((m) => ({ default: m.SyncScreen })))
const TagsScreen = lazyRetry(() => import('./ui/screens').then((m) => ({ default: m.TagsScreen })))
const TemplatesScreen = lazyRetry(() => import('./ui/screens').then((m) => ({ default: m.TemplatesScreen })))
const TimelineScreen = lazyRetry(() => import('./ui/screens').then((m) => ({ default: m.TimelineScreen })))
const AiScreen = lazyRetry(() => import('./ui/AiScreen').then((m) => ({ default: m.AiScreen })))
const AskScreen = lazyRetry(() => import('./ui/insights').then((m) => ({ default: m.AskScreen })))
const DashboardScreen = lazyRetry(() => import('./ui/insights').then((m) => ({ default: m.DashboardScreen })))
const GraphScreen = lazyRetry(() => import('./ui/insights').then((m) => ({ default: m.GraphScreen })))
const HabitsScreen = lazyRetry(() => import('./ui/insights').then((m) => ({ default: m.HabitsScreen })))
const MapScreen = lazyRetry(() => import('./ui/insights').then((m) => ({ default: m.MapScreen })))
const StatsScreen = lazyRetry(() => import('./ui/insights').then((m) => ({ default: m.StatsScreen })))
const SpendingScreen = lazyRetry(() => import('./ui/SpendingScreen').then((m) => ({ default: m.SpendingScreen })))
const WebImageDialog = lazyRetry(() => import('./ui/WebImageDialog').then((m) => ({ default: m.WebImageDialog })))

const openJournalLazy = () => import('./ui/insights').then((m) => m.openJournal())
const openRandomLazy = () => import('./ui/insights').then((m) => m.openRandom(store.displayNotes()))
const openAiWithLazy = (prompt: string) => void import('./ui/AiScreen').then((m) => m.openAiWith(prompt))


function useTheme(): boolean {
  const theme = store.useStore((s) => s.settings.theme)
  const sysDark = useMediaQuery('(prefers-color-scheme: dark)')
  const dark = theme === 'dark' || (theme === 'system' && sysDark)
  useEffect(() => {
    document.documentElement.dataset.theme = dark ? 'dark' : 'light'
    document.querySelector('meta[name="theme-color"]:not([media])')?.remove()
  }, [dark])
  return dark
}

function useNoteTypography() {
  const scale = store.useStore((s) => s.settings.noteFontScale)
  const weight = store.useStore((s) => s.settings.noteFontWeight)
  useEffect(() => {
    const s = store.clampNoteFontScale(scale)
    const w = store.clampNoteFontWeight(weight)
    const strong = Math.min(800, w + 200)
    const root = document.documentElement.style
    root.setProperty('--note-font-scale', String(s))
    root.setProperty('--note-font-weight', String(w))
    root.setProperty('--note-strong-weight', String(strong))
  }, [scale, weight])
}

export function App() {
  const ready = store.useStore((s) => s.ready)
  const needsSignIn = store.useStore((s) => !s.settings.signInPromptDone && !s.account.email) && !drive.hasValidToken()
  const route = useRoute()
  const dark = useTheme()
  useNoteTypography()
  const wide = useMediaQuery('(min-width: 840px)')
  const [drawer, setDrawer] = useState(false)
  const [query, setQuery] = useState('')
  const [searchFocus, setSearchFocus] = useState(false)
  const [capture, setCapture] = useState<null | 'drawing' | 'voice' | 'scan' | 'whatsapp' | 'place' | 'gphotos' | 'camera' | 'video' | 'webimages'>(null)
  const [appendTargetId, setAppendTargetId] = useState<string | null>(null)
  const [pickingTarget, setPickingTarget] = useState(false)
  const [quickAppend, setQuickAppend] = useState<null | 'text' | 'checklist'>(null)
  const [pendingExistingAction, setPendingExistingAction] = useState<null | { subtitle: string; run: (note: Note) => Promise<void> }>(null)
  const [overlay, setOverlay] = useState<null | 'switcher' | 'commands' | 'shortcuts'>(null)
  const allDisplayNotes = store.useNotes()
  const appendTargetNote = appendTargetId
    ? allDisplayNotes.find((n) => n.id === appendTargetId && !n.isTrashed && !isPrivate(n)) ?? null
    : null
  useEffect(() => {
    if (appendTargetId && !appendTargetNote) setAppendTargetId(null)
  }, [appendTargetId, appendTargetNote])
  const imageInput = useRef<HTMLInputElement>(null)
  const ocrInput = useRef<HTMLInputElement>(null)
  const install = useInstall()
  const layout = store.useStore((s) => s.settings.layout)
  const sync = store.useStore((s) => s.sync)
  const overview = {
    state: store.useStore((s) => drive.overviewOf(s).state),
    label: store.useStore((s) => drive.overviewOf(s).label),
  }
  const tags = store.useStore((s) => s.tags)
  const menu = useMenu()
  const view = route.path[0] ?? 'notes'
  const aiConfigured = useAiState().sealed != null

  // Everything the search bar and Ctrl+K can run (commands.ts, testdata/commands.json).
  const commandHost: CommandHost = {
    go,
    newNote: (type) => void newNote(type),
    capture: (kind) => setCapture(kind),
    pickImage: () => imageInput.current?.click(),
    photoText: () => ocrInput.current?.click(),
    daily: () => void openDaily(),
    journal: () => void openJournalLazy(),
    floating: () => void openFloatingNote(),
    agenda: () => void openAgenda(),
    briefing: () => readBriefing(),
    random: () => void openRandomLazy(),
    switcher: () => setOverlay('switcher'),
    commandPalette: () => setOverlay('commands'),
    shortcuts: () => setOverlay('shortcuts'),
    sendClipboard: () => void (async () => {
      try { const t = await navigator.clipboard.readText(); if (t.trim()) { await insightPrefs.sendClip(t); store.toast('Clipboard sent to your devices') } else store.toast('The clipboard is empty') } catch { store.toast("The browser didn't allow reading the clipboard") }
    })(),
    syncNow: () => (drive.hasValidToken() ? void drive.syncNow() : go('sync')),
    install: () => (install.canPrompt ? void install.install() : store.toast(install.installed ? 'MyKeep is already installed' : "This browser can't install MyKeep from here; use its menu")),
    openUrl: (url) => void window.open(url, '_blank', 'noopener'),
    setSetting: (name, value) => { void storePort.setSetting(name, value); store.toast('Setting changed') },
    askAi: (prompt) => openAiWithLazy(prompt),
  }
  const runCmd = (id: string) => {
    setSearchFocus(false)
    setQuery('')
    document.querySelector<HTMLInputElement>('#search')?.blur()
    runCommand(id, commandHost)
  }
  const everywhere = useSearchEverywhere({
    query, open: searchFocus, ai: aiConfigured, onRun: runCmd,
    onPick: (q) => { setQuery(q); insightPrefs.rememberSearch(q); if (!['notes', 'reminders', 'archive', 'trash', 'tag'].includes(view)) go('notes') },
    onClose: () => setSearchFocus(false),
  })

  useEffect(() => { setDrawer(false) }, [view, route.path[1]])
  // AI assistant capture requests (open_capture tool).
  useEffect(() => {
    const onCapture = (e: Event) => {
      const action = (e as CustomEvent<{ action?: string }>).detail?.action
      if (action === 'photo') setCapture('camera')
      else if (action === 'video') setCapture('video')
      else if (action === 'scan') setCapture('scan')
      else if (action === 'ocr') ocrInput.current?.click()
      else if (action === 'voice') setCapture('voice')
      else if (action === 'sketch') setCapture('drawing')
      else if (action === 'clipboard') void captureClipboardNote()
    }
    window.addEventListener('mykeep:capture', onCapture)
    return () => window.removeEventListener('mykeep:capture', onCapture)
  })
  useEffect(() => {
    const t = NAV.find((n) => n.id === view)?.label
    document.title = t && view !== 'notes' ? `${t} · MyKeep` : 'MyKeep'
  }, [view])

  // Shared text from the installed web app's share target and the web clipper
  // (?title=&text=&url=), and the installed app's shortcuts (?action=new|list|daily).
  useEffect(() => {
    if (!ready) return
    const p = new URLSearchParams(location.search)
    const action = p.get('action')
    const url = p.get('url')?.trim() || ''
    const text = p.get('text')?.trim() || ''
    if (action || p.get('title') || text || url || p.get('shared')) history.replaceState(null, '', location.pathname + location.hash)
    if (action === 'new') void newNote('TEXT')
    else if (action === 'list') void newNote('CHECKLIST')
    else if (action === 'daily') void openDaily()
    else if (action === 'briefing') readBriefing()
    else if (action === 'agenda') void openAgenda()
    else if (p.get('shared')) void receiveSharedFiles()
    else if (parseMapsShare(`${text}\n${url}`, p.get('title'))) {
      // A place shared from Google Maps: name, address and a Directions button.
      void createPlaceNote(parseMapsShare(`${text}\n${url}`, p.get('title'))!).then((n) => { openNote(n.id); store.toast('Place saved') })
    } else if (url && /^https?:/i.test(url)) {
      // A clipped or shared web page: selected text as the note, the page as its source.
      let host = url
      try { host = new URL(url).hostname.replace(/^www\./, '') } catch { /* keep the url */ }
      const body = text && text !== url ? (p.get('clip') ? text.split('\n').map((l) => `> ${l}`).join('\n') + `\n\n${url}` : `${text}\n${url}`) : url
      void newNote('TEXT', { title: p.get('title') ?? '', body, sourceUrl: url, sourceLabel: `Web: ${host}` }).then(() => {
        if (p.get('clip')) store.toast('Clipped to MyKeep')
      })
    } else if (p.get('title') || text) {
      void newNote('TEXT', { title: p.get('title') ?? '', body: text })
    }
  }, [ready]) // eslint-disable-line react-hooks/exhaustive-deps

  // Daily journal: create today's entry on open when the user turned that on.
  useEffect(() => {
    if (!ready) return
    void insightPrefs.loadPrefs().then(() => { if (insightPrefs.getPrefs().autoJournal) void insightPrefs.openOrCreateJournal() })
  }, [ready])

  // Keyboard shortcuts like Google Keep: c = new note, l = new list, t = today's note, / = search,
  // ? = list of shortcuts, Ctrl/Cmd+K = jump to a note, Ctrl/Cmd+J = AI assistant (both also from inside a note;
  // the AI screen shows "Add an AI key" when no key is set).
  useEffect(() => {
    const k = (e: KeyboardEvent) => {
      if ((e.ctrlKey || e.metaKey) && !e.altKey && !e.shiftKey && e.key.toLowerCase() === 'k') {
        if (document.querySelector('.dialog-wrap:not(:has([data-testid="quick-switcher"]))')) return
        e.preventDefault()
        setOverlay((o) => (o === 'switcher' ? null : 'switcher'))
        return
      }
      if ((e.ctrlKey || e.metaKey) && !e.altKey && e.shiftKey && (e.key.toLowerCase() === 'a' || e.key.toLowerCase() === 'p')) {
        // Find a command, like IntelliJ's Find Action (Ctrl+Shift+A) and VS Code's palette (Ctrl+Shift+P).
        if (document.querySelector('.dialog-wrap:not(:has([data-testid="quick-switcher"]))')) return
        e.preventDefault()
        setOverlay((o) => (o === 'commands' ? null : 'commands'))
        return
      }
      if ((e.ctrlKey || e.metaKey) && !e.altKey && !e.shiftKey && e.key.toLowerCase() === 'j') {
        e.preventDefault()
        // An open note saves and closes itself first (NoteEditor handles Ctrl+J).
        if (route.note || document.querySelector('[data-testid="note-editor"]')) return
        if (document.querySelector('.dialog-wrap:not(:has([data-testid="quick-switcher"], [data-testid="shortcuts-dialog"]))')) return
        setOverlay(null)
        if (view === 'ai') document.querySelector<HTMLTextAreaElement>('[data-testid="ai-input"]')?.focus()
        else go('ai')
        return
      }
      const t = e.target as HTMLElement
      if (t.tagName === 'INPUT' || t.tagName === 'TEXTAREA' || t.tagName === 'SELECT' || t.isContentEditable || e.ctrlKey || e.metaKey || e.altKey || document.querySelector('.dialog-wrap, .menu')) return
      if (e.key === '?') { e.preventDefault(); setOverlay('shortcuts'); return }
      if (route.note || document.querySelector('[data-testid="note-editor"]')) return
      if (e.key === 'c') { e.preventDefault(); void newNote('TEXT') }
      else if (e.key === 'l') { e.preventDefault(); void newNote('CHECKLIST') }
      else if (e.key === 't') { e.preventDefault(); void openDaily() }
      else if (e.key === '/') { e.preventDefault(); document.querySelector<HTMLInputElement>('#search')?.focus() }
    }
    window.addEventListener('keydown', k)
    return () => window.removeEventListener('keydown', k)
  })

  // Paste a screenshot or drop image files anywhere on the notes screen: a new note with them.
  useEffect(() => {
    const busy = (t: EventTarget | null) => {
      const el = t as HTMLElement | null
      return !!(el && (el.tagName === 'INPUT' || el.tagName === 'TEXTAREA' || el.isContentEditable)) || !!document.querySelector('[data-testid="note-editor"], .dialog-wrap')
    }
    const images = (files: FileList | undefined | null) => [...(files ?? [])].filter((f) => f.type.startsWith('image/'))
    const fromFiles = async (files: File[]) => { const n = await newNoteFromImages(files); if (n) { openNote(n.id); store.toast(files.length === 1 ? 'New note with your image' : `New note with ${files.length} images`) } }
    const onPaste = (e: ClipboardEvent) => { if (busy(e.target)) return; const f = images(e.clipboardData?.files); if (f.length) { e.preventDefault(); void fromFiles(f) } }
    const onOver = (e: DragEvent) => { if (!busy(e.target) && e.dataTransfer?.types.includes('Files')) e.preventDefault() }
    const onDrop = (e: DragEvent) => { if (busy(e.target)) return; const f = images(e.dataTransfer?.files); if (f.length) { e.preventDefault(); void fromFiles(f) } }
    window.addEventListener('paste', onPaste)
    window.addEventListener('dragover', onOver)
    window.addEventListener('drop', onDrop)
    return () => { window.removeEventListener('paste', onPaste); window.removeEventListener('dragover', onOver); window.removeEventListener('drop', onDrop) }
  }, [])

  // Auto-lock: the vault and open sensitive notes lock again after a few minutes idle (no typing,
  // clicks or scrolling) or with the tab hidden.
  useEffect(() => {
    let lastActive = Date.now()
    const active = () => { if (document.visibilityState === 'visible') lastActive = Date.now() }
    const anyOpen = () => { const s = store.getState(); return s.vaultUnlocked || Object.keys(s.noteKeys).length > 0 }
    const check = () => {
      const mins = store.getState().settings.vaultAutoLockMinutes
      if (mins > 0 && anyOpen() && Date.now() - lastActive > mins * 60_000) {
        store.lockVault()
        store.toast(`Locked after ${mins} minute${mins === 1 ? '' : 's'} idle`)
      }
    }
    const onVisible = () => { if (document.visibilityState === 'visible') check(); else lastActive = Math.min(lastActive, Date.now()) }
    const events = ['pointerdown', 'keydown', 'wheel', 'touchstart', 'scroll'] as const
    events.forEach((e) => window.addEventListener(e, active, { passive: true, capture: true }))
    document.addEventListener('visibilitychange', onVisible)
    const t = setInterval(check, 15_000)
    return () => { events.forEach((e) => window.removeEventListener(e, active, { capture: true })); document.removeEventListener('visibilitychange', onVisible); clearInterval(t) }
  }, [])

  if (!ready) return <div className="app-loading" role="status"><span className="brand-name">MyKeep</span><span><span className="ai-dots" aria-hidden="true" /> Opening your notes…</span></div>
  if (needsSignIn) return <SignInScreen />

  const tagId = view === 'tag' ? route.path[1] : undefined
  const tagName = tagId ? store.tagPath(tagId, tags) : ''
  const notesMode = view === 'reminders' ? 'reminders' : view === 'archive' ? 'archive' : view === 'trash' ? 'trash' : view === 'tag' ? 'tag' : 'notes'
  const isNotesView = ['notes', 'reminders', 'archive', 'trash', 'tag'].includes(view)

  const navItem = (item: (typeof NAV)[number], kind: 'rail' | 'drawer') => {
    // AI is optional: without a key the only trace of it is this "Add an AI key" entry.
    const n = item.id === 'ai' && !aiConfigured ? { ...item, label: 'Add an AI key', icon: 'key' } : item
    const active = view === n.id || (n.id === 'tags' && view === 'tag')
    return kind === 'rail' ? (
      <a key={n.id} href={`#/${n.id}`} className={`rail-item${active ? ' active' : ''}`} aria-current={active ? 'page' : undefined}>
        <span className="pill"><Icon name={n.icon} /></span><span className="lbl">{n.label}</span>
      </a>
    ) : (
      <a key={n.id} href={`#/${n.id}`} className={`drawer-item${active ? ' active' : ''}`} aria-current={active ? 'page' : undefined}>
        <Icon name={n.icon} /><span>{n.label}</span>
      </a>
    )
  }

  const syncIcon = sync.kind === 'setup' ? 'cloud_off' : drive.OVERVIEW_ICON[overview.state]

  return (
    <div className={`app${wide ? ' with-rail' : ''}`}>
      {wide && (
        <nav className="rail" aria-label="Main">
          {NAV.map((n) => navItem(n, 'rail'))}
        </nav>
      )}
      {!wide && drawer && (
        <>
          <div className="scrim" onClick={() => setDrawer(false)} />
          <nav className="drawer" aria-label="Main" data-testid="drawer">
            <div className="brand"><span className="brand-name">MyKeep</span><VersionChip /></div>
            {NAV.slice(0, 6).map((n) => navItem(n, 'drawer'))}
            {flattenTags(tags).filter((t) => t.depth === 0).slice(0, 12).map(({ tag }) => (
              <a key={tag.id} href={`#/tag/${tag.id}`} className={`drawer-item${tagId === tag.id ? ' active' : ''}`}><Icon name="label" /><span>{tag.name}</span></a>
            ))}
            <hr />
            <button type="button" className="drawer-item" data-testid="drawer-daily" onClick={() => { setDrawer(false); void openDaily() }}><Icon name="today" /><span>Today's note</span></button>
            <button type="button" className="drawer-item" data-testid="drawer-journal" onClick={() => { setDrawer(false); void openJournalLazy() }}><Icon name="journal" /><span>Today's journal</span></button>
            <button type="button" className="drawer-item" data-testid="drawer-random" onClick={() => { setDrawer(false); void openRandomLazy() }}><Icon name="shuffle" /><span>Random note</span></button>
            <button type="button" className="drawer-item" onClick={() => { setDrawer(false); void openFloatingNote() }}><Icon name="pip" /><span>Floating quick note</span></button>
            <button type="button" className="drawer-item" onClick={() => { setDrawer(false); setOverlay('switcher') }}><Icon name="jump" /><span>Jump to a note</span></button>
            <button type="button" className="drawer-item" data-testid="drawer-agenda" onClick={() => { setDrawer(false); void openAgenda() }}><Icon name="event" /><span>Today's agenda</span></button>
            <button type="button" className="drawer-item" data-testid="drawer-briefing" onClick={() => { setDrawer(false); readBriefing() }}><Icon name="sunny" /><span>Good morning briefing</span></button>
            {install.canPrompt && !install.installed && <button type="button" className="drawer-item" onClick={() => { setDrawer(false); void install.install() }}><Icon name="install" /><span>Install app</span></button>}
            <hr />
            {NAV.slice(6).map((n) => navItem(n, 'drawer'))}
            <hr />
            <a className="drawer-item" href="./privacy.html" target="_blank" rel="noopener" data-testid="drawer-privacy"><Icon name="lock" /><span>Privacy policy & terms</span></a>
          </nav>
        </>
      )}
      <div className="main">
        <header className="topbar">
          <button type="button" className="icon-btn menu-btn" aria-label="Open navigation menu" onClick={() => setDrawer(true)} data-testid="menu-button"><Icon name="menu" /></button>
          {wide && <div className="brand" style={{ marginRight: 8 }}><span className="brand-name">MyKeep</span><VersionChip /></div>}
          {!wide && !query && view === 'notes' ? null : null}
          <label className="search">
            <Icon name="search" />
            <input id="search" type="search" placeholder={tagName ? `Search in ${tagName}` : wide ? 'Search notes, screens, settings and actions' : 'Search notes and commands'} value={query} onClick={() => setSearchFocus(true)}
              onChange={(e) => {
                setQuery(e.target.value); setSearchFocus(true)
                // The live address, not [view]: a command may have just changed screens before this render.
                const now = currentView()
                if (!['notes', 'reminders', 'archive', 'trash', 'tag', 'vault'].includes(now) && !commandsOnly(e.target.value)) go('notes')
              }} aria-label="Search notes and commands"
              role="combobox" aria-expanded={searchFocus} aria-controls="search-everywhere" aria-activedescendant={everywhere.activeId} aria-autocomplete="list"
              onFocus={() => setSearchFocus(true)} onBlur={() => { setSearchFocus(false); if (query.trim() && !commandsOnly(query)) insightPrefs.rememberSearch(query) }}
              onKeyDown={(e) => {
                if (everywhere.onKeyDown(e)) return
                if (e.key === 'Enter') { if (!commandsOnly(query)) insightPrefs.rememberSearch(query); setSearchFocus(false) } else if (e.key === 'Escape') setSearchFocus(false)
              }} />
            {query && <button type="button" className="icon-btn sm" aria-label="Clear search" onClick={() => setQuery('')}><Icon name="close" size={18} /></button>}
            {everywhere.dropdown}
          </label>
          <div className="actions">
            {!wide && <VersionChip />}
            {wide && <button type="button" className="icon-btn" aria-label="Jump to a note" title="Jump to a note (Ctrl+K)" data-testid="open-switcher" onClick={() => setOverlay('switcher')}><Icon name="jump" /></button>}
            {wide && <button type="button" className="icon-btn" aria-label="Today's note" title="Today's daily note (t)" data-testid="open-daily" onClick={() => void openDaily()}><Icon name="today" /></button>}
            {wide && <button type="button" className="icon-btn" aria-label="Floating quick note" title="Floating quick note (stays on top)" data-testid="open-floating" onClick={() => void openFloatingNote()}><Icon name="pip" /></button>}
            {wide && <button type="button" className="icon-btn" aria-label="Keyboard shortcuts" title="Keyboard shortcuts (?)" data-testid="open-shortcuts" onClick={() => setOverlay('shortcuts')}><Icon name="keyboard" /></button>}
            <button type="button" className="icon-btn" aria-label={layout === 'grid' ? 'Switch to list view' : 'Switch to grid view'} title={layout === 'grid' ? 'List view' : 'Grid view'}
              onClick={() => store.updateSettings({ layout: layout === 'grid' ? 'list' : 'grid' })}><Icon name={layout === 'grid' ? 'list' : 'grid'} /></button>
            <button type="button" className={`icon-btn sync-state ${overview.state}${sync.kind === 'syncing' ? ' spin' : ''}${wide && (overview.state === 'signin' || overview.state === 'failed') ? ' with-label' : ''}`} aria-label={`Google Drive sync status: ${overview.label}`}
              title={sync.kind === 'error' ? `${overview.label}: ${sync.message}` : overview.label} data-testid="sync-button" data-state={overview.state}
              onClick={() => (drive.hasValidToken() || overview.state === 'signin'
                ? void drive.triggerManualSync({ onOpenSync: () => go('sync') })
                : go('sync'))}><Icon name={syncIcon} />{wide && (overview.state === 'signin' || overview.state === 'failed') && <span className="sync-label">{overview.state === 'signin' ? 'Sign in to sync' : 'Sync failed'}</span>}</button>
          </div>
        </header>
        <main className="content" id="main">
          {view === 'tag' && <h1 className="page-title">{tagName || 'Tag'}</h1>}
          {view === 'archive' && <h1 className="page-title">Archive</h1>}
          {view === 'trash' && <h1 className="page-title">Trash</h1>}
          {view === 'reminders' && <h1 className="page-title">Reminders &amp; locations</h1>}
          {isNotesView && <NotesView key={view + (tagId ?? '')} mode={notesMode} tagId={tagId} query={commandsOnly(query) ? '' : query} dark={dark} onQuery={setQuery}
            initialColor={route.params.has('color') ? (route.params.get('color') ? noteColor(route.params.get('color')).key : null) : undefined} />}
          <ErrorBoundary resetKey={`${view}:${route.path[1] ?? ''}`} onGoHome={() => go('notes')}>
          <Suspense fallback={<div className="muted small" style={{ padding: 24 }}>Loading…</div>}>
            {view === 'vault' && <VaultScreen query={query} dark={dark} />}
            {view === 'tags' && <TagsScreen />}
            {view === 'templates' && <TemplatesScreen dark={dark} />}
            {view === 'timeline' && <TimelineScreen dark={dark} />}
            {view === 'tasks' && <OpenTasksScreen />}
            {view === 'duplicates' && <DuplicatesScreen dark={dark} />}
            {view === 'meeting_notes' && <MeetingNotesScreen />}
            {view === 'ai' && <AiScreen />}
            {view === 'shared' && <SharedListsScreen />}
            {view === 'organise' && <OrganiseScreen dark={dark} />}
            {view === 'expiry' && <ExpiryScreen />}
            {view === 'qr' && <QrReceiveScreen />}
            {view === 'import' && <ImportScreen />}
            {view === 'sync' && <SyncScreen />}
            {view === 'settings' && <SettingsScreen />}
            {view === 'ask' && <AskScreen key={route.path.join('/') + location.hash.split('?')[1]} />}
            {view === 'dashboard' && <DashboardScreen />}
            {view === 'habits' && <HabitsScreen />}
            {view === 'graph' && <GraphScreen dark={dark} />}
            {view === 'map' && <MapScreen />}
            {view === 'stats' && <StatsScreen />}
            {view === 'spending' && <SpendingScreen />}
            {view === 'recent' && <RecentScreen dark={dark} />}
            {view === 'activity' && <ActivityScreen />}
            {view === 'replace' && <ReplaceAcrossScreen dark={dark} />}
          </Suspense>
          </ErrorBoundary>
          {!NAV.some((n) => n.id === view) && view !== 'tag' && view !== 'qr' && <div className="empty"><h2>Page not found</h2><a href="#/notes">Back to notes</a></div>}
        </main>
        {(view === 'notes' || view === 'tag' || view === 'reminders') && (
          <div className="capture-dock" data-testid="capture-dock">
            <div className="capture-target-bar" role="group" aria-label="Capture destination" data-testid="capture-target-bar">
              {appendTargetNote ? (
                <>
                  <span className="capture-target-pill active" data-testid="capture-target-pill">
                    <Icon name={appendTargetNote.noteType === 'CHECKLIST' ? 'checkbox' : 'text'} size={14} />
                    <span>Adding to: <strong>{appendTargetLabel(appendTargetNote)}</strong></span>
                  </span>
                  <button type="button" className="btn text sm" data-testid="capture-target-change" onClick={() => setPickingTarget(true)}>Change</button>
                  <button type="button" className="icon-btn sm" aria-label="Switch back to new note" title="Back to New note" data-testid="capture-target-clear" onClick={() => setAppendTargetId(null)}><Icon name="close" size={15} /></button>
                </>
              ) : (
                <>
                  <span className="capture-target-pill" data-testid="capture-target-new">New note</span>
                  <button type="button" className="btn text sm" data-testid="capture-pick-existing" onClick={() => setPickingTarget(true)}>
                    <Icon name="add" size={14} />Append to existing…
                  </button>
                </>
              )}
            </div>
            <div className="capture" role="group" aria-label="Take a note">
              <button
                type="button"
                className="take"
                data-testid="take-note"
                onClick={() => (appendTargetNote ? setQuickAppend('text') : void newNote('TEXT'))}
              >
                {appendTargetNote ? `Append to ${appendTargetLabel(appendTargetNote)}…` : 'Take a note…'}
              </button>
              <button
                type="button"
                className="icon-btn"
                aria-label={appendTargetNote ? 'Append checklist items' : 'New checklist'}
                title={appendTargetNote ? 'Add checklist items to note' : 'New checklist (l)'}
                data-testid="new-checklist"
                onClick={() => (appendTargetNote ? setQuickAppend('checklist') : void newNote('CHECKLIST'))}
              ><Icon name="checkbox" /></button>
              <button type="button" className="icon-btn" aria-label={appendTargetNote ? 'Append sketch' : 'New drawing note'} title={appendTargetNote ? 'Append sketch' : 'New sketch'} onClick={() => setCapture('drawing')}><Icon name="brush" /></button>
              <button type="button" className="icon-btn" aria-label={appendTargetNote ? 'Append voice note' : 'New voice note'} title={appendTargetNote ? 'Append voice note' : 'New voice note'} onClick={() => setCapture('voice')}><Icon name="mic" /></button>
              <button type="button" className="icon-btn capture-camera" aria-label={appendTargetNote ? 'Append camera photo or video' : 'New note with camera'} title={appendTargetNote ? 'Append photo or video' : 'New note with camera (photo or video)'} data-testid="new-camera-note" onClick={() => setCapture('camera')}><Icon name="camera" /></button>
              <button type="button" className="icon-btn capture-webimg" aria-label="Search web images" title="Search web images" data-testid="new-web-images" onClick={() => setCapture('webimages')}><Icon name="image_search" /></button>
              <label className="icon-btn" title={appendTargetNote ? 'Append image' : 'New note with image'} style={{ cursor: 'pointer' }} role="button" tabIndex={0} aria-label={appendTargetNote ? 'Append image' : 'New note with image'} onKeyDown={keyOpensFilePicker}>
                <Icon name="image" />
                <input type="file" accept="image/*" multiple hidden onChange={imagesPicked} />
              </label>
              <button type="button" className="fab" aria-label="Create new note" title="New note (c)" data-testid="fab" onClick={(e) => menu.open(e.currentTarget, [
                { label: appendTargetNote ? 'Append text' : 'Text note', icon: 'text', onClick: () => (appendTargetNote ? setQuickAppend('text') : void newNote('TEXT')) },
                { label: appendTargetNote ? 'Append checklist items' : 'Checklist', icon: 'checkbox', onClick: () => (appendTargetNote ? setQuickAppend('checklist') : void newNote('CHECKLIST')) },
                { label: 'Sketch', icon: 'brush', onClick: () => setCapture('drawing') },
                { label: 'Voice note', icon: 'mic', onClick: () => setCapture('voice') },
                { label: 'Photo or video', icon: 'camera', testId: 'fab-camera', onClick: () => setCapture('camera') },
                { label: 'Search web images', icon: 'image_search', testId: 'fab-web-images', onClick: () => setCapture('webimages') },
                { label: appendTargetNote ? "Append today's daily note" : "Today's daily note", icon: 'today', testId: 'fab-daily', onClick: () => void captureDaily() },
                { label: appendTargetNote ? "Append today's agenda" : "Today's agenda (Calendar)", icon: 'event', testId: 'fab-agenda', onClick: () => void captureAgenda() },
                { label: 'Scan a document', icon: 'scan', testId: 'fab-scan', onClick: () => setCapture('scan') },
                { label: 'From a template', icon: 'sparkle', onClick: () => go('templates') },
                { label: appendTargetNote ? "Append today's journal" : "Today's journal", icon: 'journal', testId: 'fab-journal', onClick: () => void captureJournal() },
                { label: 'New habit', icon: 'habit', onClick: () => go('habits') },
                { label: 'From Google Photos', icon: 'picture', divider: true, testId: 'fab-google-photos', onClick: () => setCapture('gphotos') },
                { label: 'Place from Google Maps', icon: 'place', testId: 'fab-place', onClick: () => setCapture('place') },
                { label: 'Import a WhatsApp chat', icon: 'upload', testId: 'fab-whatsapp', onClick: () => setCapture('whatsapp') },
              ])}><Icon name="add" size={28} /></button>
            </div>
          </div>
        )}
      </div>
      <Suspense fallback={null}>
        {route.note && <NoteEditor id={route.note} dark={dark} onClose={closeNote} />}
        {capture === 'drawing' && <DrawingDialog
          onClose={() => setCapture(null)}
          saveLabel={appendTargetNote ? `Add to ${appendTargetLabel(appendTargetNote)}` : 'Attach sketch'}
          onSave={async (png, strokes) => {
            const a: Attachment = { id: uuid(), type: 'DRAWING', caption: `Sketch (${strokes} strokes)`, mimeType: 'image/png', durationMs: 0, createdAt: Date.now(), transcript: '' }
            await db.putBlob(a.id, png)
            setCapture(null)
            if (appendTargetNote) await finishAppend(appendTargetNote.id, { attachments: [a], label: 'Appended sketch' }, 'Sketch added')
            else await newNote('TEXT', { attachments: [a] }, false)
          }}
          onSaveToExisting={appendTargetNote ? undefined : (png, strokes) => {
            setCapture(null)
            setPendingExistingAction({
              subtitle: 'Pick the note to append this sketch to.',
              run: async (target) => {
                const a: Attachment = { id: uuid(), type: 'DRAWING', caption: `Sketch (${strokes} strokes)`, mimeType: 'image/png', durationMs: 0, createdAt: Date.now(), transcript: '' }
                await db.putBlob(a.id, png)
                await finishAppend(target.id, { attachments: [a], label: 'Appended sketch' }, 'Sketch added')
              },
            })
          }}
        />}
        {capture === 'voice' && <VoiceDialog
          onClose={() => setCapture(null)}
          saveLabel={appendTargetNote ? `Add to ${appendTargetLabel(appendTargetNote)}` : 'Save voice note'}
          onSave={async (blob, ms, transcript) => {
            const a: Attachment = { id: uuid(), type: 'VOICE', caption: transcript.slice(0, 40) || 'Voice Recording', mimeType: blob.type || 'audio/webm', durationMs: ms, createdAt: Date.now(), transcript }
            await db.putBlob(a.id, blob)
            setCapture(null)
            if (appendTargetNote) await finishAppend(appendTargetNote.id, { attachments: [a], text: transcript, label: 'Appended voice note' }, 'Voice note added')
            else await newNote('TEXT', { body: transcript, attachments: [a] }, false)
          }}
          onSaveToExisting={appendTargetNote ? undefined : (blob, ms, transcript) => {
            setCapture(null)
            setPendingExistingAction({
              subtitle: 'Pick the note to append this voice recording to.',
              run: async (target) => {
                const a: Attachment = { id: uuid(), type: 'VOICE', caption: transcript.slice(0, 40) || 'Voice Recording', mimeType: blob.type || 'audio/webm', durationMs: ms, createdAt: Date.now(), transcript }
                await db.putBlob(a.id, blob)
                await finishAppend(target.id, { attachments: [a], text: transcript, label: 'Appended voice note' }, 'Voice note added')
              },
            })
          }}
        />}
        {(capture === 'camera' || capture === 'video') && <CameraDialog
          initialMode={capture === 'video' ? 'video' : 'photo'}
          onClose={() => setCapture(null)}
          onSave={async (shot) => {
            const isVideo = shot.kind === 'video'
            const a: Attachment = { id: uuid(), type: isVideo ? 'VIDEO' : 'IMAGE', caption: isVideo ? 'Video' : 'Photo', mimeType: shot.blob.type || (isVideo ? 'video/webm' : 'image/jpeg'), durationMs: isVideo ? shot.durationMs : 0, createdAt: Date.now(), transcript: '' }
            await db.putBlob(a.id, shot.blob)
            setCapture(null)
            if (appendTargetNote) await finishAppend(appendTargetNote.id, { attachments: [a], label: isVideo ? 'Appended video' : 'Appended photo' }, isVideo ? 'Video added' : 'Photo added')
            else await newNote('TEXT', { attachments: [a] }, false)
          }}
          onSaveToExisting={appendTargetNote ? undefined : (shot) => {
            const isVideo = shot.kind === 'video'
            setCapture(null)
            setPendingExistingAction({
              subtitle: isVideo ? 'Pick the note to append this video to.' : 'Pick the note to append this photo to.',
              run: async (target) => {
                const a: Attachment = { id: uuid(), type: isVideo ? 'VIDEO' : 'IMAGE', caption: isVideo ? 'Video' : 'Photo', mimeType: shot.blob.type || (isVideo ? 'video/webm' : 'image/jpeg'), durationMs: isVideo ? shot.durationMs : 0, createdAt: Date.now(), transcript: '' }
                await db.putBlob(a.id, shot.blob)
                await finishAppend(target.id, { attachments: [a], label: isVideo ? 'Appended video' : 'Appended photo' }, isVideo ? 'Video added' : 'Photo added')
              },
            })
          }}
        />}
        {capture === 'webimages' && <WebImageDialog
          onClose={() => setCapture(null)}
          targetLabel={appendTargetNote ? appendTargetLabel(appendTargetNote) : null}
          onAdd={async (images) => {
            const atts = await saveSelectedWebImageBlobs(images)
            setCapture(null)
            if (!atts.length) return
            const lbl = atts.length === 1 ? 'Added 1 web image' : `Added ${atts.length} web images`
            if (appendTargetNote) await finishAppend(appendTargetNote.id, { attachments: atts, label: lbl }, lbl)
            else {
              await newNote('TEXT', { attachments: atts }, false)
              store.toast(lbl)
            }
          }}
          onAddToExisting={appendTargetNote ? undefined : (images) => {
            setCapture(null)
            setPendingExistingAction({
              subtitle: `Pick the note to append ${images.length === 1 ? 'this image' : `these ${images.length} images`} to.`,
              run: async (target) => {
                const atts = await saveSelectedWebImageBlobs(images)
                if (!atts.length) return
                const lbl = atts.length === 1 ? 'Added 1 web image' : `Added ${atts.length} web images`
                await finishAppend(target.id, { attachments: atts, label: lbl }, lbl)
              },
            })
          }}
        />}
        {capture === 'scan' && <ScanDialog
          onClose={() => setCapture(null)}
          onSave={async (pages) => {
            const atts: Attachment[] = []
            for (const [i, b] of pages.entries()) {
              const a: Attachment = { id: uuid(), type: 'IMAGE', caption: `Scanned page ${i + 1}`, mimeType: b.type || 'image/jpeg', durationMs: 0, createdAt: Date.now() + i, transcript: '' }
              await db.putBlob(a.id, b)
              atts.push(a)
            }
            setCapture(null)
            const msg = pages.length === 1 ? 'Scanned 1 page' : `Scanned ${pages.length} pages`
            if (appendTargetNote) {
              await finishAppend(appendTargetNote.id, { attachments: atts, label: msg }, msg)
            } else {
              const stamp = new Date().toLocaleString(undefined, { month: 'short', day: 'numeric', hour: 'numeric', minute: '2-digit' })
              await newNote('TEXT', { title: `Scan · ${stamp}`, attachments: atts }, false)
              store.toast(msg)
            }
          }}
          onSaveToExisting={appendTargetNote ? undefined : (pages) => {
            setCapture(null)
            setPendingExistingAction({
              subtitle: `Pick the note to append ${pages.length === 1 ? 'this scanned page' : `these ${pages.length} scanned pages`} to.`,
              run: async (target) => {
                const atts: Attachment[] = []
                for (const [i, b] of pages.entries()) {
                  const a: Attachment = { id: uuid(), type: 'IMAGE', caption: `Scanned page ${i + 1}`, mimeType: b.type || 'image/jpeg', durationMs: 0, createdAt: Date.now() + i, transcript: '' }
                  await db.putBlob(a.id, b)
                  atts.push(a)
                }
                const msg = pages.length === 1 ? 'Scanned 1 page' : `Scanned ${pages.length} pages`
                await finishAppend(target.id, { attachments: atts, label: msg }, msg)
              },
            })
          }}
        />}
        {capture === 'whatsapp' && <WhatsAppImportDialog
          onClose={() => setCapture(null)}
          targetNoteId={appendTargetNote?.id ?? null}
          onSaveToExisting={appendTargetNote ? undefined : (payload) => {
            setCapture(null)
            setPendingExistingAction({
              subtitle: 'Pick the note to append this WhatsApp chat to.',
              run: async (target) => {
                await finishAppend(target.id, payload, 'WhatsApp chat appended')
              },
            })
          }}
        />}
        {capture === 'place' && <PlaceDialog
          onClose={() => setCapture(null)}
          targetNoteId={appendTargetNote?.id ?? null}
          onSaveToExisting={appendTargetNote ? undefined : (place) => {
            setCapture(null)
            setPendingExistingAction({
              subtitle: 'Pick the note to append this place to.',
              run: async (target) => {
                await finishAppend(
                  target.id,
                  { place: { name: place.name, address: [place.address, place.url].filter(Boolean).join('\n'), lat: place.lat, lng: place.lng }, label: 'Added place from Google Maps' },
                  'Place added',
                )
              },
            })
          }}
        />}
        {capture === 'gphotos' && <GooglePhotosDialog
          onClose={() => setCapture(null)}
          onFiles={async (files) => {
            if (appendTargetNote) {
              await appendImagesToNote(appendTargetNote.id, files, 'Added from Google Photos')
              openNote(appendTargetNote.id, { scrollToBottom: true })
            } else {
              const n = await newNoteFromImages(files)
              if (n) openNote(n.id)
            }
          }}
        />}
      </Suspense>
      {pickingTarget && (
        <ExistingNotePickerDialog
          title="Append captures to an existing note"
          subtitle="Stays selected on the capture bar until you tap × to switch back to New note."
          onClose={() => setPickingTarget(false)}
          onPick={(n) => {
            setAppendTargetId(n.id)
            setPickingTarget(false)
          }}
        />
      )}
      {pendingExistingAction && (
        <ExistingNotePickerDialog
          title="Add to existing note"
          subtitle={pendingExistingAction.subtitle}
          onClose={() => setPendingExistingAction(null)}
          onPick={(n) => {
            const action = pendingExistingAction
            setPendingExistingAction(null)
            void action.run(n)
          }}
        />
      )}
      {quickAppend === 'text' && appendTargetNote && (
        <QuickAppendTextDialog
          note={appendTargetNote}
          onClose={() => setQuickAppend(null)}
          onAppend={async (text) => {
            setQuickAppend(null)
            await finishAppend(appendTargetNote.id, { text, label: 'Appended text' }, 'Added to note')
          }}
        />
      )}
      {quickAppend === 'checklist' && appendTargetNote && (
        <QuickAppendChecklistDialog
          note={appendTargetNote}
          onClose={() => setQuickAppend(null)}
          onAppend={async (items) => {
            setQuickAppend(null)
            await finishAppend(appendTargetNote.id, { checklistItems: items, label: 'Added checklist items' }, 'Checklist items added')
          }}
        />
      )}
      {(overlay === 'switcher' || overlay === 'commands') && <QuickSwitcher initial={overlay === 'commands' ? '>' : ''} ai={aiConfigured} onRun={(id) => runCommand(id, commandHost)} onClose={() => setOverlay(null)} onCreate={(title) => void newNote('TEXT', { title })} />}
      {overlay === 'shortcuts' && <ShortcutsDialog onClose={() => setOverlay(null)} />}
      <ReminderAlerts />
      <ClipboardBanner />
      <AppLockGate />
      <input ref={imageInput} type="file" accept="image/*" multiple hidden data-testid="command-image-input" onChange={imagesPicked} />
      <input ref={ocrInput} type="file" accept="image/*" hidden data-testid="command-ocr-input" onChange={ocrImagePicked} />
      <Toasts />
      {menu.node}
    </div>
  )

  /** Saves selected downloaded web images into IndexedDB and returns their Attachment metadata. */
  async function saveSelectedWebImageBlobs(images: { blob: Blob; mimeType: string; caption: string }[]): Promise<Attachment[]> {
    const atts: Attachment[] = []
    for (const [i, img] of images.entries()) {
      const prepared = await prepareImage(new File([img.blob], `web-${i}.jpg`, { type: img.mimeType || 'image/jpeg' }))
      const a: Attachment = { id: uuid(), type: 'IMAGE', caption: img.caption || 'Web image', mimeType: prepared.type || img.mimeType || 'image/jpeg', durationMs: 0, createdAt: Date.now() + i, transcript: '' }
      await db.putBlob(a.id, prepared)
      atts.push(a)
    }
    return atts
  }

  /** Appends to [noteId], toasts cleanly, and immediately opens the note (top for image-only appends, bottom for text/list/voice). */
  async function finishAppend(
    noteId: string,
    payload: Parameters<typeof store.appendToNote>[1],
    toastMsg: string,
  ) {
    const updated = await store.appendToNote(noteId, payload)
    if (!updated) {
      store.toast("Couldn't append to that note")
      return
    }
    store.toast(toastMsg)
    const onlyVisualImages =
      !!payload.attachments?.length
      && payload.attachments.every((a) => a.type === 'IMAGE' || a.type === 'DRAWING')
      && !payload.text?.trim()
      && !payload.checklistItems?.length
      && !payload.place
    openNote(updated.id, { scrollToBottom: !onlyVisualImages })
  }

  /** New note (or append to pinned note) with the images picked in a file chooser. */
  async function imagesPicked(e: ChangeEvent<HTMLInputElement>) {
    const files = [...(e.target.files ?? [])]
    e.target.value = ''
    if (!files.length) return
    const atts: Attachment[] = []
    for (const [i, f] of files.entries()) {
      const b = await prepareImage(f)
      const a: Attachment = { id: uuid(), type: 'IMAGE', caption: f.name, mimeType: b.type, durationMs: 0, createdAt: Date.now() + i, transcript: '' }
      await db.putBlob(a.id, b)
      atts.push(a)
    }
    if (appendTargetNote) {
      await finishAppend(appendTargetNote.id, { attachments: atts, label: atts.length === 1 ? 'Added 1 image' : `Added ${atts.length} images` }, atts.length === 1 ? 'Image added' : `${atts.length} images added`)
    } else {
      void newNote('TEXT', { attachments: atts })
    }
  }

  /** Text from photo (OCR): attaches the image and reads its text into a new note (or pinned existing note). */
  async function ocrImagePicked(e: ChangeEvent<HTMLInputElement>) {
    const f = e.target.files?.[0]
    e.target.value = ''
    if (!f) return
    store.toast('Reading text from photo…')
    const b = await prepareImage(f)
    const a: Attachment = { id: uuid(), type: 'IMAGE', caption: f.name, mimeType: b.type, durationMs: 0, createdAt: Date.now(), transcript: '' }
    await db.putBlob(a.id, b)
    let text = ''
    try { text = await recognizeText(b) } catch { /* attach photo even if OCR fails */ }
    if (appendTargetNote) {
      await finishAppend(
        appendTargetNote.id,
        { attachments: [a], text, label: 'Added text from photo' },
        text ? 'Text from photo appended' : 'Photo appended (no readable text found)',
      )
      return
    }
    await newNote('TEXT', { title: text ? 'Text from photo' : f.name, body: text, attachments: [a] }, false)
    store.toast(text ? 'Text copied from photo' : 'Photo saved (no readable text found)')
  }

  /** Saves clipboard text into a new note. */
  async function captureClipboardNote() {
    try {
      const t = (await navigator.clipboard.readText()).trim()
      if (!t) { store.toast('The clipboard is empty'); return }
      await newNote('TEXT', { body: t, sourceLabel: 'Clipboard' }, false)
      store.toast('Saved clipboard text to a new note')
    } catch {
      store.toast("The browser didn't allow reading the clipboard")
    }
  }

  /** "Good morning": reads today's reminders and daily checklist aloud. */
  function readBriefing() {
    const text = morningBriefing(store.displayNotes())
    store.toast(text.length > 140 ? text.slice(0, 137) + '…' : text)
    if (!('speechSynthesis' in window)) return
    speechSynthesis.cancel()
    const u = new SpeechSynthesisUtterance(text)
    u.lang = navigator.language || 'en-US'
    speechSynthesis.speak(u)
  }

  /** Today's agenda note: one heading per Calendar event, with room for notes under each. */
  async function openAgenda() {
    try {
      const { todaysEvents } = await import('./sync/googleExtras')
      const events = await todaysEvents()
      const key = agendaKey()
      const existing = store.displayNotes().find((n) => !n.isTrashed && n.sourceFingerprint === key)
      if (existing) {
        const r = refreshAgendaBody(existing.body, events)
        if (r.added) await store.saveNote({ ...existing, body: r.body }, { recordVersion: true, label: 'Added new calendar events' })
        openNote(existing.id)
        store.toast(r.added ? `Added ${r.added} new event${r.added === 1 ? '' : 's'}` : "Today's agenda is up to date")
        return
      }
      const n = await store.createNote({ title: agendaTitle(), body: agendaBody(events), sourceFingerprint: key, sourceLabel: 'Google Calendar', sourceUrl: 'https://calendar.google.com/calendar/r/day' }, 'Agenda from Calendar')
      openNote(n.id)
      store.toast(events.length ? `${events.length} event${events.length === 1 ? '' : 's'} today` : 'No events today')
    } catch (e) {
      store.toast(e instanceof Error ? e.message : "Couldn't read Google Calendar")
    }
  }

  /** Files shared to the installed web app (images, audio, text files) become a new note. */
  async function receiveSharedFiles() {
    try {
      const cache = await caches.open('mykeep-share')
      const metaRes = await cache.match('shared/meta')
      if (!metaRes) return
      const meta = await metaRes.json() as { title?: string; text?: string; url?: string; files: { key: string; name: string; type: string }[] }
      const atts: Attachment[] = []
      const texts: string[] = []
      for (const f of meta.files) {
        const r = await cache.match(f.key)
        if (!r) continue
        const blob = await r.blob()
        if (f.type.startsWith('image/')) {
          const b = await prepareImage(new File([blob], f.name, { type: f.type }))
          const a: Attachment = { id: uuid(), type: 'IMAGE', caption: f.name, mimeType: b.type, durationMs: 0, createdAt: Date.now() + atts.length, transcript: '' }
          await db.putBlob(a.id, b); atts.push(a)
        } else if (f.type.startsWith('audio/')) {
          const a: Attachment = { id: uuid(), type: 'VOICE', caption: f.name, mimeType: f.type, durationMs: 0, createdAt: Date.now() + atts.length, transcript: '' }
          await db.putBlob(a.id, blob); atts.push(a)
        } else if (f.type.startsWith('text/') || /\.(txt|md|csv)$/i.test(f.name)) {
          texts.push((await blob.text()).slice(0, 200_000))
        }
      }
      for (const k of await cache.keys()) await cache.delete(k)
      const body = [meta.text?.trim(), meta.url?.trim() && meta.url !== meta.text ? meta.url.trim() : '', ...texts].filter(Boolean).join('\n\n')
      await newNote('TEXT', { title: meta.title?.trim() || (meta.files.length === 1 ? meta.files[0].name : ''), body, attachments: atts })
      store.toast(meta.files.length ? `Saved ${meta.files.length} shared file${meta.files.length === 1 ? '' : 's'}` : 'Saved to MyKeep')
    } catch (e) {
      store.toast(e instanceof Error ? e.message : "Couldn't read what was shared")
    }
  }

  async function openDaily() {
    const r = await store.openOrCreateDailyNote()
    if (r.created) freshNotes.add(r.note.id)
    openNote(r.note.id)
    if (r.carried) store.toast(`Carried over ${r.carried} unticked item${r.carried === 1 ? '' : 's'} from your last daily note`)
  }

  /** Bottom capture bar: appends today's daily section when a target note is pinned, else opens standalone daily note. */
  async function captureDaily() {
    if (!appendTargetNote) { await openDaily(); return }
    const updated = await store.appendDailyToNote(appendTargetNote.id)
    if (!updated) { store.toast("Couldn't append to that note"); return }
    store.toast(`Added today's daily note to ${appendTargetLabel(appendTargetNote)}`)
    openNote(updated.id, { scrollToBottom: true })
  }

  /** Bottom capture bar: appends today's calendar agenda when a target note is pinned, else opens standalone agenda. */
  async function captureAgenda() {
    if (!appendTargetNote) { await openAgenda(); return }
    try {
      const { todaysEvents } = await import('./sync/googleExtras')
      const events = await todaysEvents()
      const updated = await store.appendSectionToNote(
        appendTargetNote.id,
        agendaTitle(),
        agendaBody(events),
        "Appended today's agenda",
      )
      if (!updated) { store.toast("Couldn't append to that note"); return }
      store.toast(`Added today's agenda to ${appendTargetLabel(appendTargetNote)}`)
      openNote(updated.id, { scrollToBottom: true })
    } catch (e) {
      store.toast(e instanceof Error ? e.message : "Couldn't read Google Calendar")
    }
  }

  /** Bottom capture bar: appends today's journal prompt when a target note is pinned, else opens standalone journal. */
  async function captureJournal() {
    if (!appendTargetNote) { await openJournalLazy(); return }
    const now = Date.now()
    const updated = await store.appendSectionToNote(
      appendTargetNote.id,
      journalTitle(now),
      journalPrompt(now),
      "Appended today's journal",
    )
    if (!updated) { store.toast("Couldn't append to that note"); return }
    store.toast(`Added today's journal to ${appendTargetLabel(appendTargetNote)}`)
    openNote(updated.id, { scrollToBottom: true })
  }

  async function newNote(type: NoteType, partial: Parameters<typeof store.createNote>[0] = {}, fresh = true) {
    const tagIds = view === 'tag' && tagId ? [tagId] : []
    const n = await store.createNote({
      noteType: type, tagIds, ...partial,
      checklist: type === 'CHECKLIST' ? [newChecklistItem('', { sortOrder: 0 })] : partial.checklist ?? [],
    })
    if (fresh) freshNotes.add(n.id)
    openNote(n.id)
  }
}
