import { useEffect, useState } from 'react'
import * as store from './store'
import * as drive from './sync/drive'
import { Icon } from './ui/Icon'
import { NotesView } from './ui/NotesView'
import { NoteEditor, freshNotes } from './ui/NoteEditor'
import { VaultScreen } from './ui/VaultScreens'
import { DuplicatesScreen, ImportScreen, SettingsScreen, SyncScreen, TagsScreen, TemplatesScreen, TimelineScreen } from './ui/screens'
import { Toasts, VersionChip, closeNote, go, openNote, useMediaQuery, useMenu, useRoute } from './ui/common'
import { SignInScreen } from './ui/SignIn'
import { GeminiScreen } from './ui/GeminiScreen'
import { DrawingDialog, ScanDialog, VoiceDialog, prepareImage } from './ui/media'
import { flattenTags } from './ui/pickers'
import { newChecklistItem, uuid, type Attachment, type NoteType } from './model'
import * as db from './db'

const NAV = [
  { id: 'notes', label: 'Notes', icon: 'bulb' },
  { id: 'reminders', label: 'Alerts', icon: 'alarm' },
  { id: 'tags', label: 'Tags', icon: 'tags' },
  { id: 'archive', label: 'Archive', icon: 'archive' },
  { id: 'trash', label: 'Trash', icon: 'delete' },
  { id: 'import', label: 'Import', icon: 'upload' },
  { id: 'sync', label: 'Sync', icon: 'sync' },
  { id: 'templates', label: 'Templates', icon: 'sparkle' },
  { id: 'vault', label: 'Vault', icon: 'lock' },
  { id: 'timeline', label: 'Timeline', icon: 'timeline' },
  { id: 'duplicates', label: 'Duplicates', icon: 'duplicates' },
  { id: 'gemini', label: 'Ask Gemini', icon: 'sparkle' },
  { id: 'settings', label: 'Settings', icon: 'settings' },
] as const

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

export function App() {
  const ready = store.useStore((s) => s.ready)
  const needsSignIn = store.useStore((s) => !s.settings.signInPromptDone && !s.account.email) && !drive.hasValidToken()
  const route = useRoute()
  const dark = useTheme()
  const wide = useMediaQuery('(min-width: 840px)')
  const [drawer, setDrawer] = useState(false)
  const [query, setQuery] = useState('')
  const [capture, setCapture] = useState<null | 'drawing' | 'voice' | 'scan'>(null)
  const layout = store.useStore((s) => s.settings.layout)
  const sync = store.useStore((s) => s.sync)
  const tags = store.useStore((s) => s.tags)
  const menu = useMenu()
  const view = route.path[0] ?? 'notes'

  useEffect(() => { setDrawer(false) }, [view, route.path[1]])
  useEffect(() => {
    const t = NAV.find((n) => n.id === view)?.label
    document.title = t && view !== 'notes' ? `${t} · MyKeep` : 'MyKeep'
  }, [view])

  // Shared text from the installed web app's share target (?title=&text=&url=).
  useEffect(() => {
    if (!ready) return
    const p = new URLSearchParams(location.search)
    const text = [p.get('text'), p.get('url')].filter(Boolean).join('\n')
    if (p.get('title') || text) {
      history.replaceState(null, '', location.pathname + location.hash)
      void newNote('TEXT', { title: p.get('title') ?? '', body: text })
    }
  }, [ready])

  // Keyboard shortcuts like Google Keep: c = new note, l = new list, / = search.
  useEffect(() => {
    const k = (e: KeyboardEvent) => {
      const t = e.target as HTMLElement
      if (route.note || document.querySelector('[data-testid="note-editor"]') || t.tagName === 'INPUT' || t.tagName === 'TEXTAREA' || t.tagName === 'SELECT' || e.ctrlKey || e.metaKey || e.altKey || document.querySelector('.dialog-wrap, .menu')) return
      if (e.key === 'c') { e.preventDefault(); void newNote('TEXT') }
      else if (e.key === 'l') { e.preventDefault(); void newNote('CHECKLIST') }
      else if (e.key === '/') { e.preventDefault(); document.querySelector<HTMLInputElement>('#search')?.focus() }
    }
    window.addEventListener('keydown', k)
    return () => window.removeEventListener('keydown', k)
  })

  // Lock the vault after the tab has been hidden for a while.
  useEffect(() => {
    let hiddenAt = 0
    const on = () => {
      const mins = store.getState().settings.vaultAutoLockMinutes
      if (document.visibilityState === 'hidden') hiddenAt = Date.now()
      else if (mins > 0 && hiddenAt && Date.now() - hiddenAt > mins * 60_000 && store.getState().vaultUnlocked) store.lockVault()
    }
    document.addEventListener('visibilitychange', on)
    return () => document.removeEventListener('visibilitychange', on)
  }, [])

  if (!ready) return <div className="empty" style={{ minHeight: '100vh' }}><p>Opening your notes…</p></div>
  if (needsSignIn) return <SignInScreen />

  const tagId = view === 'tag' ? route.path[1] : undefined
  const tagName = tagId ? store.tagPath(tagId, tags) : ''
  const notesMode = view === 'reminders' ? 'reminders' : view === 'archive' ? 'archive' : view === 'trash' ? 'trash' : view === 'tag' ? 'tag' : 'notes'
  const isNotesView = ['notes', 'reminders', 'archive', 'trash', 'tag'].includes(view)

  const navItem = (n: (typeof NAV)[number], kind: 'rail' | 'drawer') => {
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

  const syncIcon = sync.kind === 'synced' ? 'cloud_done' : sync.kind === 'syncing' ? 'sync' : sync.kind === 'error' || sync.kind === 'setup' ? 'cloud_off' : 'cloud'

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
            {NAV.slice(0, 5).map((n) => navItem(n, 'drawer'))}
            {flattenTags(tags).filter((t) => t.depth === 0).slice(0, 12).map(({ tag }) => (
              <a key={tag.id} href={`#/tag/${tag.id}`} className={`drawer-item${tagId === tag.id ? ' active' : ''}`}><Icon name="label" /><span>{tag.name}</span></a>
            ))}
            <hr />
            {NAV.slice(5).map((n) => navItem(n, 'drawer'))}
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
            <input id="search" type="search" placeholder={tagName ? `Search in ${tagName}` : 'Search your notes'} value={query} onChange={(e) => { setQuery(e.target.value); if (!isNotesView && view !== 'vault') go('notes') }} aria-label="Search your notes" />
            {query && <button type="button" className="icon-btn sm" aria-label="Clear search" onClick={() => setQuery('')}><Icon name="close" size={18} /></button>}
          </label>
          <div className="actions">
            {!wide && <VersionChip />}
            <button type="button" className="icon-btn" aria-label={layout === 'grid' ? 'Switch to list view' : 'Switch to grid view'} title={layout === 'grid' ? 'List view' : 'Grid view'}
              onClick={() => store.updateSettings({ layout: layout === 'grid' ? 'list' : 'grid' })}><Icon name={layout === 'grid' ? 'list' : 'grid'} /></button>
            <button type="button" className={`icon-btn${sync.kind === 'syncing' ? ' spin' : ''}`} aria-label="Google Drive sync status" title={sync.kind === 'error' ? sync.message : sync.kind === 'synced' ? 'Synced' : 'Sync'} data-testid="sync-button"
              onClick={() => (drive.hasValidToken() ? void drive.syncNow() : go('sync'))}><Icon name={syncIcon} /></button>
          </div>
        </header>
        <main className="content" id="main">
          {view === 'tag' && <h1 className="page-title">{tagName || 'Tag'}</h1>}
          {view === 'archive' && <h1 className="page-title">Archive</h1>}
          {view === 'trash' && <h1 className="page-title">Trash</h1>}
          {view === 'reminders' && <h1 className="page-title">Reminders &amp; locations</h1>}
          {isNotesView && <NotesView key={view + (tagId ?? '')} mode={notesMode} tagId={tagId} query={query} dark={dark} />}
          {view === 'vault' && <VaultScreen query={query} dark={dark} />}
          {view === 'tags' && <TagsScreen />}
          {view === 'templates' && <TemplatesScreen dark={dark} />}
          {view === 'timeline' && <TimelineScreen dark={dark} />}
          {view === 'duplicates' && <DuplicatesScreen dark={dark} />}
          {view === 'gemini' && <GeminiScreen />}
          {view === 'import' && <ImportScreen />}
          {view === 'sync' && <SyncScreen />}
          {view === 'settings' && <SettingsScreen />}
          {!NAV.some((n) => n.id === view) && view !== 'tag' && <div className="empty"><h2>Page not found</h2><a href="#/notes">Back to notes</a></div>}
        </main>
        {(view === 'notes' || view === 'tag' || view === 'reminders') && (
          <div className="capture" role="group" aria-label="Take a note">
            <button type="button" className="take" data-testid="take-note" onClick={() => void newNote('TEXT')}>Take a note…</button>
            <button type="button" className="icon-btn" aria-label="New checklist" title="New checklist (l)" data-testid="new-checklist" onClick={() => void newNote('CHECKLIST')}><Icon name="checkbox" /></button>
            <button type="button" className="icon-btn" aria-label="New drawing note" title="New sketch" onClick={() => setCapture('drawing')}><Icon name="brush" /></button>
            <button type="button" className="icon-btn" aria-label="New voice note" title="New voice note" onClick={() => setCapture('voice')}><Icon name="mic" /></button>
            <label className="icon-btn" aria-label="New note with image" title="New note with image" style={{ cursor: 'pointer' }}>
              <Icon name="image" />
              <input type="file" accept="image/*" multiple hidden onChange={async (e) => {
                const files = [...(e.target.files ?? [])]
                e.target.value = ''
                if (!files.length) return
                const atts: Attachment[] = []
                for (const f of files) {
                  const b = await prepareImage(f)
                  const a: Attachment = { id: uuid(), type: 'IMAGE', caption: f.name, mimeType: b.type, durationMs: 0, createdAt: Date.now(), transcript: '' }
                  await db.putBlob(a.id, b)
                  atts.push(a)
                }
                void newNote('TEXT', { attachments: atts })
              }} />
            </label>
            <button type="button" className="fab" aria-label="Create new note" title="New note (c)" data-testid="fab" onClick={(e) => menu.open(e.currentTarget, [
              { label: 'Text note', icon: 'text', onClick: () => void newNote('TEXT') },
              { label: 'Checklist', icon: 'checkbox', onClick: () => void newNote('CHECKLIST') },
              { label: 'Sketch', icon: 'brush', onClick: () => setCapture('drawing') },
              { label: 'Voice note', icon: 'mic', onClick: () => setCapture('voice') },
              { label: 'Scan a document', icon: 'scan', testId: 'fab-scan', onClick: () => setCapture('scan') },
              { label: 'From a template', icon: 'sparkle', onClick: () => go('templates') },
            ])}><Icon name="add" size={28} /></button>
          </div>
        )}
      </div>
      {route.note && <NoteEditor id={route.note} dark={dark} onClose={closeNote} />}
      {capture === 'drawing' && <DrawingDialog onClose={() => setCapture(null)} onSave={async (png, strokes) => {
        const a: Attachment = { id: uuid(), type: 'DRAWING', caption: `Sketch (${strokes} strokes)`, mimeType: 'image/png', durationMs: 0, createdAt: Date.now(), transcript: '' }
        await db.putBlob(a.id, png)
        setCapture(null)
        await newNote('TEXT', { attachments: [a] }, false)
      }} />}
      {capture === 'voice' && <VoiceDialog onClose={() => setCapture(null)} onSave={async (blob, ms, transcript) => {
        const a: Attachment = { id: uuid(), type: 'VOICE', caption: transcript.slice(0, 40) || 'Voice Recording', mimeType: blob.type, durationMs: ms, createdAt: Date.now(), transcript }
        await db.putBlob(a.id, blob)
        setCapture(null)
        await newNote('TEXT', { body: transcript, attachments: [a] }, false)
      }} />}
      {capture === 'scan' && <ScanDialog onClose={() => setCapture(null)} onSave={async (pages) => {
        const atts: Attachment[] = []
        for (const [i, b] of pages.entries()) {
          const a: Attachment = { id: uuid(), type: 'IMAGE', caption: `Scanned page ${i + 1}`, mimeType: b.type || 'image/jpeg', durationMs: 0, createdAt: Date.now() + i, transcript: '' }
          await db.putBlob(a.id, b)
          atts.push(a)
        }
        setCapture(null)
        const stamp = new Date().toLocaleString(undefined, { month: 'short', day: 'numeric', hour: 'numeric', minute: '2-digit' })
        await newNote('TEXT', { title: `Scan · ${stamp}`, attachments: atts }, false)
        store.toast(pages.length === 1 ? 'Scanned 1 page' : `Scanned ${pages.length} pages`)
      }} />}
      <Toasts />
      {menu.node}
    </div>
  )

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
