// Live shared lists, like Android's SharedListsScreen and ShareLiveListDialog.
import { useState } from 'react'
import * as store from '../store'
import * as lists from '../sync/sharedLists'
import { driveLinkFor } from '../domain/sharedList'
import { Icon } from './Icon'
import { Dialog, formatWhen, openNote } from './common'

export function statusText(link: lists.SharedLink | undefined, error: string | undefined): string {
  if (!link) return ''
  if (error) return `Not synced: ${error}`
  return link.lastSyncedAt > 0 ? `Synced ${formatWhen(link.lastSyncedAt)}` : 'Waiting to sync'
}

const errorText = (e: unknown, fallback: string) => (e instanceof Error ? e.message : fallback)

export function SharedListsScreen() {
  const s = lists.useSharedLists()
  const notes = store.useStore((x) => x.stored)
  const [link, setLink] = useState('')
  const [busy, setBusy] = useState(false)
  const all = Object.values(s.links)
  return (
    <div>
      <div className="row" style={{ justifyContent: 'space-between' }}>
        <h1 className="page-title">Shared lists</h1>
        {all.length > 0 && <button type="button" className="icon-btn" aria-label="Sync all shared lists" title="Sync all" onClick={async () => {
          for (const l of all) { try { await lists.syncNowFromClick(l.noteId) } catch { /* shown on the list */ } }
        }}><Icon name="sync" /></button>}
      </div>
      <p className="page-sub">A shared list lives in Google Drive. Everyone you invite can tick items off and add new ones from their own phone or computer, and changes show up within a couple of minutes.</p>
      <div className="panel">
        <strong>Join a shared list</strong>
        <p className="muted small" style={{ margin: '4px 0 8px' }}>Paste the Google Drive link from the invite email.</p>
        <div className="row" style={{ gap: 8 }}>
          <input className="input" style={{ flex: 1, minWidth: 0 }} placeholder="https://drive.google.com/file/d/…" aria-label="Google Drive link" data-testid="join-shared-list-input" value={link} onChange={(e) => setLink(e.target.value)} />
          <button type="button" className="btn primary" data-testid="join-shared-list-button" disabled={!link.trim() || busy} onClick={async () => {
            setBusy(true)
            try { const id = await lists.join(link); setLink(''); store.toast('Joined the shared list'); openNote(id) }
            catch (e) { store.toast(errorText(e, "Couldn't open that shared list.")) }
            finally { setBusy(false) }
          }}>Join list</button>
        </div>
      </div>
      {all.length === 0 && <div className="panel"><p className="muted" style={{ margin: 0 }}>No shared lists yet. To share one, open a checklist, press ⋮ and choose Share list live.</p></div>}
      {all.map((l) => {
        const n = notes.find((x) => x.id === l.noteId)
        return (
          <div key={l.noteId} className="panel row" data-testid="shared-list" style={{ justifyContent: 'space-between', gap: 12, cursor: 'pointer' }} onClick={() => openNote(l.noteId)}>
            <div style={{ minWidth: 0 }}>
              <strong>{n?.title.trim() || 'Untitled list'}</strong>
              <div className="muted small">{l.isOwner ? 'You share this' : 'Shared with you'}{l.sharedWith ? ` · ${l.sharedWith}` : ''}</div>
              <div className={`small ${s.errors[l.noteId] ? 'error-text' : 'muted'}`} data-testid="shared-list-status">{statusText(l, s.errors[l.noteId])}</div>
            </div>
            <Icon name="chevron_right" />
          </div>
        )
      })}
    </div>
  )
}

export function ShareLiveListDialog({ noteId, onClose }: { noteId: string; onClose: () => void }) {
  const s = lists.useSharedLists()
  const link = s.links[noteId]
  const [emails, setEmails] = useState('')
  const [busy, setBusy] = useState(false)
  const share = async () => {
    setBusy(true)
    try {
      const who = emails.split(/[,;\s]+/).filter((e) => e.includes('@'))
      const r = await lists.startSharing(noteId, who)
      setEmails('')
      const ok = who.filter((e) => !r.failed.includes(e))
      if (r.failed.length) store.toast(`Couldn't invite ${r.failed.join(', ')}. The list is shared with everyone else.`)
      else store.toast(ok.length ? `Shared live with ${ok.join(', ')}` : 'Live list is on. Invite people to edit it.')
    } catch (e) { store.toast(errorText(e, "Couldn't share the list.")) }
    finally { setBusy(false) }
  }
  return (
    <Dialog title={link ? 'Live shared list' : 'Share list live'} onClose={onClose} testId="share-live-dialog" footer={<>
      <button type="button" className="btn text" onClick={onClose}>Close</button>
      <button type="button" className="btn primary" data-testid="share-live-confirm" disabled={busy || (!!link && !emails.trim())} onClick={() => void share()}>{link ? 'Invite' : 'Share'}</button>
    </>}>
      {!link && <p className="muted" style={{ marginTop: 0 }}>MyKeep saves this list to your Google Drive and invites people to edit it. Ticks and new items sync both ways, on your phone too.</p>}
      {link && <>
        {link.sharedWith && <p style={{ marginTop: 0 }}>Shared with {link.sharedWith}</p>}
        <p className={`small ${s.errors[noteId] ? 'error-text' : 'muted'}`} data-testid="share-live-status">{statusText(link, s.errors[noteId])}</p>
      </>}
      <label className="field"><span>{link ? 'Invite more people' : 'Invite by email (optional)'}</span>
        <input className="input" placeholder="name@gmail.com, …" data-testid="share-live-emails" value={emails} onChange={(e) => setEmails(e.target.value)} />
      </label>
      {link && (
        <div className="row" style={{ gap: 8, flexWrap: 'wrap' }}>
          <button type="button" className="btn" onClick={() => { void navigator.clipboard.writeText(driveLinkFor(link.fileId)).then(() => store.toast('Link copied')) }}><Icon name="copy" size={18} /><span>Copy link</span></button>
          <button type="button" className="btn" data-testid="share-live-sync" onClick={async () => {
            try { await lists.syncNowFromClick(noteId); store.toast('List is up to date') } catch (e) { store.toast(errorText(e, 'Sync failed')) }
          }}><Icon name="sync" size={18} /><span>Sync now</span></button>
          <button type="button" className="btn text danger" data-testid="share-live-stop" onClick={() => { lists.stopSharing(noteId); store.toast('Stopped syncing the list on your devices. The note stays here.'); onClose() }}>Stop syncing</button>
        </div>
      )}
    </Dialog>
  )
}
