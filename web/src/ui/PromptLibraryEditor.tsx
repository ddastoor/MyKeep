// Edit the AI prompt library: add, edit and delete your own presets and groups, hide built-in
// presets (and bring them back). Same screen on Android (PromptLibraryEditor.kt).
import { useCallback, useState } from 'react'
import * as store from '../store'
import * as lib from '../ai/promptLibrary'
import { Icon } from './Icon'
import { Dialog } from './common'

type Editing =
  | { kind: 'new'; groupId: string }
  | { kind: 'own'; id: string; groupId: string; text: string }
  | { kind: 'builtin'; groupId: string; text: string }

export function PromptLibraryEditor({ onClose }: { onClose: () => void }) {
  const data = lib.usePromptLibrary()
  const groups = lib.resolveLibrary(data)
  const hidden = lib.hiddenBuiltIns(data)
  const [editing, setEditing] = useState<Editing | null>(null)
  const [newGroup, setNewGroup] = useState<string | null>(null)
  const [renaming, setRenaming] = useState<{ id: string; name: string } | null>(null)
  const [confirmDelete, setConfirmDelete] = useState<string | null>(null)
  const [showHidden, setShowHidden] = useState(false)
  const close = useCallback(() => onClose(), [onClose])

  const deletePrompt = (id: string, groupId: string, text: string) => {
    lib.deletePrompt(id)
    store.toast('Preset deleted', { label: 'Undo', run: () => lib.addPrompt(groupId, text) })
  }
  const hide = (text: string) => {
    lib.hideBuiltIn(text)
    store.toast('Preset hidden', { label: 'Undo', run: () => lib.showBuiltIn(text) })
  }

  return (
    <Dialog title="Prompt library" onClose={close} wide testId="prompt-library-editor" footer={
      <button type="button" className="btn primary" onClick={close}>Done</button>
    }>
      <p className="muted small" style={{ marginTop: 0 }}>Add your own presets and groups, change or hide the built-in ones. Your library syncs with Google Drive, so the phone and the web show the same presets.</p>
      {groups.map((g) => (
        <section key={g.id} className="plib-group" data-testid="plib-group" data-group={g.name}>
          <div className="plib-group-head">
            {renaming?.id === g.id ? (
              <form className="row" style={{ gap: 6, flex: 1 }} onSubmit={(e) => { e.preventDefault(); if (renaming.name.trim()) { lib.renameGroup(g.id, renaming.name); setRenaming(null) } }}>
                <input className="input" autoFocus value={renaming.name} maxLength={lib.MAX_GROUP_NAME} aria-label="Group name" data-testid="plib-group-name"
                  onChange={(e) => setRenaming({ id: g.id, name: e.target.value })} onKeyDown={(e) => { if (e.key === 'Escape') { e.stopPropagation(); setRenaming(null) } }} />
                <button type="submit" className="btn primary" disabled={!renaming.name.trim()}>Save</button>
                <button type="button" className="btn text" onClick={() => setRenaming(null)}>Cancel</button>
              </form>
            ) : <>
              <h3><Icon name={g.icon} size={18} /> {g.name}</h3>
              {!g.builtIn && <>
                <button type="button" className="icon-btn sm" aria-label={`Rename ${g.name}`} title="Rename group" onClick={() => setRenaming({ id: g.id, name: g.name })}><Icon name="edit" size={18} /></button>
                <button type="button" className="icon-btn sm" aria-label={`Delete ${g.name}`} title="Delete group" data-testid="plib-delete-group" onClick={() => setConfirmDelete(g.id)}><Icon name="delete" size={18} /></button>
              </>}
            </>}
          </div>
          {confirmDelete === g.id && (
            <div className="plib-confirm" role="alert">
              <span>Delete “{g.name}”{g.prompts.length ? ` and its ${g.prompts.length} preset${g.prompts.length === 1 ? '' : 's'}` : ''}?</span>
              <button type="button" className="btn danger" data-testid="plib-delete-group-ok" onClick={() => { lib.deleteGroup(g.id); setConfirmDelete(null) }}>Delete</button>
              <button type="button" className="btn text" onClick={() => setConfirmDelete(null)}>Cancel</button>
            </div>
          )}
          <ul className="plib-list">
            {g.prompts.map((p) => {
              const isEditing = editing && editing.kind !== 'new' && (p.builtIn ? editing.kind === 'builtin' && editing.text === p.text : editing.kind === 'own' && editing.id === p.id)
              if (isEditing) return <li key={p.id ?? p.text}><PromptForm editing={editing} groups={groups} onDone={() => setEditing(null)} /></li>
              return (
                <li key={p.id ?? p.text} className="plib-item" data-testid="plib-item">
                  <span className="grow">{p.text}{!p.builtIn && g.builtIn && <span className="muted small"> · yours</span>}</span>
                  <button type="button" className="icon-btn sm" aria-label={`Edit “${p.text}”`} title="Edit" data-testid="plib-edit"
                    onClick={() => setEditing(p.builtIn ? { kind: 'builtin', groupId: g.id, text: p.text } : { kind: 'own', id: p.id!, groupId: g.id, text: p.text })}><Icon name="edit" size={18} /></button>
                  {p.builtIn
                    ? <button type="button" className="icon-btn sm" aria-label={`Hide “${p.text}”`} title="Hide this built-in preset" data-testid="plib-hide" onClick={() => hide(p.text)}><Icon name="eye_off" size={18} /></button>
                    : <button type="button" className="icon-btn sm" aria-label={`Delete “${p.text}”`} title="Delete" data-testid="plib-delete" onClick={() => deletePrompt(p.id!, g.id, p.text)}><Icon name="delete" size={18} /></button>}
                </li>
              )
            })}
            {!g.prompts.length && <li className="muted small plib-empty">No presets here yet.</li>}
            <li>
              {editing?.kind === 'new' && editing.groupId === g.id
                ? <PromptForm editing={editing} groups={groups} onDone={() => setEditing(null)} />
                : <button type="button" className="btn text" data-testid="plib-add" onClick={() => setEditing({ kind: 'new', groupId: g.id })}><Icon name="add" size={18} /> Add a preset</button>}
            </li>
          </ul>
        </section>
      ))}
      <div className="plib-group">
        {newGroup != null ? (
          <form className="row" style={{ gap: 6 }} onSubmit={(e) => { e.preventDefault(); if (newGroup.trim()) { const id = lib.addGroup(newGroup); setNewGroup(null); setEditing({ kind: 'new', groupId: id }) } }}>
            <input className="input" autoFocus value={newGroup} maxLength={lib.MAX_GROUP_NAME} placeholder="e.g. Work" aria-label="New group name" data-testid="plib-new-group-name"
              onChange={(e) => setNewGroup(e.target.value)} onKeyDown={(e) => { if (e.key === 'Escape') { e.stopPropagation(); setNewGroup(null) } }} />
            <button type="submit" className="btn primary" disabled={!newGroup.trim()} data-testid="plib-new-group-save">Add group</button>
            <button type="button" className="btn text" onClick={() => setNewGroup(null)}>Cancel</button>
          </form>
        ) : <button type="button" className="btn" data-testid="plib-new-group" onClick={() => setNewGroup('')}><Icon name="add" size={18} /> New group</button>}
      </div>
      {hidden.length > 0 && (
        <div className="plib-group">
          <div className="plib-group-head">
            <button type="button" className="btn text" aria-expanded={showHidden} data-testid="plib-show-hidden" onClick={() => setShowHidden(!showHidden)}>
              <Icon name="eye" size={18} /> Hidden presets ({hidden.length})
            </button>
            <button type="button" className="btn text" data-testid="plib-show-all" onClick={() => lib.showAllBuiltIns()}>Show all</button>
          </div>
          {showHidden && <ul className="plib-list">
            {hidden.map((h) => (
              <li key={h.text} className="plib-item">
                <span className="grow">{h.text} <span className="muted small">· {h.group}</span></span>
                <button type="button" className="btn text" onClick={() => lib.showBuiltIn(h.text)}>Show</button>
              </li>
            ))}
          </ul>}
        </div>
      )}
    </Dialog>
  )
}

function PromptForm({ editing, groups, onDone }: { editing: Editing; groups: lib.LibraryGroup[]; onDone: () => void }) {
  const [text, setText] = useState(editing.kind === 'new' ? '' : editing.text)
  const [groupId, setGroupId] = useState(editing.groupId)
  const ok = text.trim().length > 0 && !(editing.kind !== 'new' && text.trim() === editing.text && groupId === editing.groupId)
  const save = () => {
    if (!ok) return
    if (editing.kind === 'new') lib.addPrompt(groupId, text)
    else if (editing.kind === 'own') lib.editPrompt(editing.id, text, groupId)
    else lib.replaceBuiltIn(editing.text, groupId, text)
    onDone()
  }
  return (
    <form className="plib-form" onSubmit={(e) => { e.preventDefault(); save() }} data-testid="plib-form">
      <textarea className="input" autoFocus rows={2} value={text} maxLength={lib.MAX_PROMPT_LENGTH} placeholder="What should the AI do? e.g. List everything I need to buy this week"
        aria-label="Preset text" data-testid="plib-text" onChange={(e) => setText(e.target.value)}
        onKeyDown={(e) => {
          if (e.key === 'Escape') { e.stopPropagation(); onDone() }
          else if (e.key === 'Enter' && !e.shiftKey && !e.nativeEvent.isComposing) { e.preventDefault(); save() }
        }} />
      <div className="row" style={{ gap: 6, flexWrap: 'wrap' }}>
        <label className="row small" style={{ gap: 6 }}>Group
          <select className="input" value={groupId} onChange={(e) => setGroupId(e.target.value)} data-testid="plib-group-select" style={{ width: 'auto' }}>
            {groups.map((g) => <option key={g.id} value={g.id}>{g.name}</option>)}
          </select>
        </label>
        <span className="grow" />
        {editing.kind === 'builtin' && <span className="muted small">Saves your own copy and hides the original.</span>}
        <button type="button" className="btn text" onClick={onDone}>Cancel</button>
        <button type="submit" className="btn primary" disabled={!ok} data-testid="plib-save">Save</button>
      </div>
    </form>
  )
}
