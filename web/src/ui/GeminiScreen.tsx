// Ask Gemini, like Android's Gemini bridge: MyKeep writes a prompt with the chosen notes, the user
// pastes it into their own Gemini (no API key, nothing sent by MyKeep), then pastes Gemini's answer
// back here to review and apply each change, with Undo.
import { useMemo, useState } from 'react'
import * as store from '../store'
import { isPrivate, sortedChecklist, type Note } from '../model'
import * as gemini from '../domain/gemini'
import { Icon } from './Icon'
import { ConfirmDialog, go } from './common'

export const GEMINI_URL = 'https://gemini.google.com/app'

let pendingIds: string[] | null = null
/** Opens Ask Gemini for just these notes (from a bulk selection). */
export function askGeminiAbout(ids: string[]) {
  pendingIds = ids
  go('gemini')
}

function itemsText(items: { text: string; done: boolean }[]) {
  return items.map((i) => `${i.done ? '☑' : '☐'} ${i.text}`).join('\n')
}
function noteText(n: Note) {
  return n.noteType === 'CHECKLIST' ? itemsText(sortedChecklist(n).map((c) => ({ text: c.text, done: c.isChecked }))) : n.body
}

export function GeminiScreen() {
  const s = store.useStore((x) => x)
  const [ids, setIds] = useState<string[] | null>(() => { const p = pendingIds; pendingIds = null; return p })
  const [task, setTask] = useState<gemini.GeminiTask>('SUMMARIZE')
  const [input, setInput] = useState('')
  const [includePrivate, setIncludePrivate] = useState(false)
  const [confirmPrivate, setConfirmPrivate] = useState(false)
  const [parts, setParts] = useState<gemini.GeminiPart[]>([])
  const [sent, setSent] = useState<Set<number>>(new Set())
  const [reply, setReply] = useState('')
  const [error, setError] = useState('')
  const [plan, setPlan] = useState<gemini.GeminiPlan | null>(null)
  const [chosen, setChosen] = useState<Set<string>>(new Set())

  const selection = useMemo(() => {
    const notes = s.stored.filter((n) => !n.isTrashed && (ids ? ids.includes(n.id) : !n.isArchived))
      .sort((a, b) => Number(b.isPinned) - Number(a.isPinned) || b.updatedAt - a.updatedAt)
    const priv = notes.filter((n) => isPrivate(n))
    return {
      shareable: notes.filter((n) => !isPrivate(n)),
      readablePrivate: priv.filter((n) => store.isOpen(n, s)).map((n) => store.display(n, s)),
      lockedPrivate: priv.filter((n) => !store.isOpen(n, s)).length,
    }
  }, [s, ids])
  const toSend = [...selection.shareable, ...(includePrivate ? selection.readablePrivate : [])]
  const info = gemini.taskInfo(task)
  const reset = () => { setParts([]); setSent(new Set()) }

  const build = () => {
    const tagNames = task === 'ORGANIZE' ? [...new Set(s.tags.map((t) => store.tagPath(t.id)))].sort() : []
    const p = gemini.buildPrompt(toSend, s.tags, task, input, tagNames)
    setParts(p)
    return p
  }
  const copy = async (part: gemini.GeminiPart, open: boolean) => {
    try { await navigator.clipboard.writeText(part.text) } catch { store.toast("Couldn't copy. Allow clipboard access and try again."); return }
    setSent((x) => new Set(x).add(part.number))
    if (open) window.open(GEMINI_URL, '_blank', 'noopener')
    store.toast(part.total > 1 ? `Part ${part.number} copied. Paste it in Gemini.` : 'Copied. Paste it in Gemini, then copy its whole answer.')
  }
  const send = async (open: boolean) => {
    const p = build()
    if (p.length === 1) await copy(p[0], open)
    else if (open) window.open(GEMINI_URL, '_blank', 'noopener')
  }
  const review = (text = reply) => {
    const r = gemini.parseReply(text)
    if (!r.ok) { setError(r.reason); return }
    const all = store.displayNotes(s)
    const pl = gemini.resolvePlan(r.reply, all, s.tags)
    if (!pl.changes.length) { setError(pl.skipped.length ? `Nothing to apply. ${pl.skipped.join('. ')}.` : 'Gemini suggested no changes.'); return }
    setError('')
    setPlan(pl)
    setChosen(new Set(pl.changes.map((c) => c.key)))
  }
  const pasteFromClipboard = async () => {
    try { const t = await navigator.clipboard.readText(); setReply(t); review(t) } catch { setError("Couldn't read the clipboard. Paste Gemini's answer in the box instead.") }
  }
  const apply = async () => {
    if (!plan) return
    const picked = plan.changes.filter((c) => chosen.has(c.key))
    const { undo, applied, duplicates } = await store.applyGeminiPlan(picked, info.label)
    const dup = duplicates ? ` (${duplicates} identical ${duplicates === 1 ? 'note' : 'notes'} not saved)` : ''
    store.toast(`Applied ${applied} ${applied === 1 ? 'change' : 'changes'} from Gemini${dup}`, { label: 'Undo', run: () => void store.undoGeminiPlan(undo).then(() => store.toast('Gemini changes undone')) })
    setPlan(null); setReply(''); reset()
    go('notes')
  }

  if (plan) {
    const count = plan.changes.filter((c) => chosen.has(c.key)).length
    const toggle = (key: string) => setChosen((x) => { const n = new Set(x); if (n.has(key)) n.delete(key); else n.add(key); return n })
    return (
      <div data-testid="gemini-review">
        <h1 className="page-title">Review changes</h1>
        <p className="page-sub">{plan.summary ? `Gemini: ${plan.summary}` : 'Choose the changes to keep.'}</p>
        {plan.skipped.length > 0 && <div className="panel"><p className="muted small" style={{ margin: 0 }}>Left out: {plan.skipped.join('; ')}</p></div>}
        {plan.changes.map((c) => (
          <label key={c.key} className="panel gemini-change" data-testid="gemini-change">
            <div className="row" style={{ gap: 10, alignItems: 'flex-start' }}>
              <input type="checkbox" checked={chosen.has(c.key)} onChange={() => toggle(c.key)} aria-label={`Apply this change`} style={{ marginTop: 4 }} />
              <div style={{ minWidth: 0, flex: 1 }}>
                {c.kind === 'edit' && (<>
                  <strong>Change “{gemini.titleOf(c.target)}”</strong>
                  {c.newTitle != null && <Diff label="Title" before={c.target.title} after={c.newTitle} />}
                  {c.newBody != null && <Diff label="Text" before={c.target.body} after={c.newBody} />}
                  {c.newItems != null && <Diff label="List" before={noteText(c.target)} after={itemsText(c.newItems)} />}
                  {c.addTags.length > 0 && <div className="muted small">Add tags: {c.addTags.join(', ')}</div>}
                </>)}
                {c.kind === 'create' && (<>
                  <strong>New note “{c.note.title.trim() || 'Untitled'}”</strong>
                  <pre className="gemini-after">{c.note.items.length ? itemsText(c.note.items) : c.note.body}</pre>
                  {c.note.tags.length > 0 && <div className="muted small">Tags: {c.note.tags.join(', ')}</div>}
                </>)}
                {c.kind === 'archive' && <strong>Archive “{gemini.titleOf(c.target)}”</strong>}
              </div>
            </div>
          </label>
        ))}
        <div className="row" style={{ justifyContent: 'flex-end', gap: 8, marginTop: 12 }}>
          <button type="button" className="btn text" data-testid="gemini-discard" onClick={() => setPlan(null)}>Discard</button>
          <button type="button" className="btn primary" data-testid="gemini-apply" disabled={count === 0} onClick={() => void apply()}>Apply {count}</button>
        </div>
      </div>
    )
  }

  return (
    <div data-testid="gemini-screen">
      <h1 className="page-title">Ask Gemini</h1>
      <p className="page-sub">MyKeep writes the message for you. Paste it in Gemini, then paste Gemini's answer back here to review every change before it's applied. No key needed; MyKeep itself sends nothing.</p>

      <div className="panel">
        <div className="row" style={{ justifyContent: 'space-between' }}>
          <strong data-testid="gemini-note-count">{toSend.length} {toSend.length === 1 ? 'note' : 'notes'}{ids ? ' selected' : ''}</strong>
          {ids && <button type="button" className="btn text" onClick={() => { setIds(null); reset() }}>Use all notes</button>}
        </div>
        <p className="muted small" style={{ margin: '4px 0 0' }}>{ids ? 'The notes you selected.' : 'Every note that isn\'t archived or in Trash.'}</p>
        {selection.readablePrivate.length > 0 && (
          <label className="row small" style={{ gap: 8, marginTop: 8 }}>
            <input type="checkbox" data-testid="gemini-include-private" checked={includePrivate} onChange={(e) => { if (e.target.checked) setConfirmPrivate(true); else setIncludePrivate(false); reset() }} />
            Include {selection.readablePrivate.length} private {selection.readablePrivate.length === 1 ? 'note' : 'notes'}
          </label>
        )}
        {selection.lockedPrivate > 0 && <p className="muted small" style={{ margin: '6px 0 0' }}>{selection.lockedPrivate} locked {selection.lockedPrivate === 1 ? 'note is' : 'notes are'} left out. Unlock {selection.lockedPrivate === 1 ? 'it' : 'them'} to include {selection.lockedPrivate === 1 ? 'it' : 'them'}.</p>}
      </div>

      <div className="panel">
        <strong>What should Gemini do?</strong>
        <div className="gemini-tasks" role="radiogroup" aria-label="Task">
          {gemini.TASKS.map((t) => (
            <label key={t.id} className={`gemini-task${task === t.id ? ' selected' : ''}`} data-testid={`gemini-task-${t.id.toLowerCase()}`}>
              <input type="radio" name="gemini-task" checked={task === t.id} onChange={() => { setTask(t.id); reset() }} />
              <span><strong>{t.label}</strong><span className="muted small">{t.description}</span></span>
            </label>
          ))}
        </div>
        {info.needsInput && <input className="input" style={{ marginTop: 10 }} data-testid="gemini-input" placeholder={info.inputHint} aria-label={info.inputHint} value={input} onChange={(e) => { setInput(e.target.value); reset() }} />}
      </div>

      <div className="row" style={{ gap: 8, flexWrap: 'wrap' }}>
        <button type="button" className="btn primary" data-testid="gemini-send" disabled={!toSend.length || !gemini.isReady(task, input)} onClick={() => void send(true)}><Icon name="sparkle" size={18} /><span>Copy and open Gemini</span></button>
        <button type="button" className="btn" data-testid="gemini-copy" disabled={!toSend.length || !gemini.isReady(task, input)} onClick={() => void send(false)}><Icon name="copy" size={18} /><span>Copy only</span></button>
      </div>
      <p className="muted small">Images aren't sent, only their captions and voice-note transcripts.</p>

      {parts.length > 1 && (
        <div className="panel" data-testid="gemini-parts">
          <strong>Send it in {parts.length} parts</strong>
          <p className="muted small" style={{ margin: '4px 0 8px' }}>That's too much for one message. Paste each part in the same Gemini chat, in order.</p>
          <div className="chips">
            {parts.map((p) => (
              <button key={p.number} type="button" className={`chip${sent.has(p.number) ? ' selected' : ''}`} data-testid="gemini-part" onClick={() => void copy(p, false)}>
                {sent.has(p.number) && <Icon name="check" size={16} />}Copy part {p.number}
              </button>
            ))}
          </div>
        </div>
      )}

      <div className="panel">
        <strong>Paste Gemini's answer</strong>
        <div className="row" style={{ gap: 8, margin: '8px 0' }}>
          <button type="button" className="btn" data-testid="gemini-paste-clipboard" onClick={() => void pasteFromClipboard()}><Icon name="paste" size={18} /><span>Paste from clipboard</span></button>
        </div>
        <textarea className="input" rows={5} placeholder="Or paste it here" aria-label="Gemini's answer" data-testid="gemini-reply" value={reply} onChange={(e) => { setReply(e.target.value); setError('') }} />
        {error && <p className="error-text" role="alert" data-testid="gemini-error">{error}</p>}
        <div className="row" style={{ justifyContent: 'flex-end', marginTop: 8 }}>
          <button type="button" className="btn primary" data-testid="gemini-review-button" disabled={!reply.trim()} onClick={() => review()}>Review changes</button>
        </div>
      </div>

      {confirmPrivate && (
        <ConfirmDialog title={`Send ${selection.readablePrivate.length} private ${selection.readablePrivate.length === 1 ? 'note' : 'notes'} to Gemini?`}
          message="Their text leaves MyKeep's encryption once it's pasted into Gemini, and Google may keep it in your Gemini activity."
          confirmLabel="Send them" onConfirm={() => { setIncludePrivate(true); setConfirmPrivate(false) }} onClose={() => setConfirmPrivate(false)} />
      )}
    </div>
  )
}

function Diff({ label, before, after }: { label: string; before: string; after: string }) {
  return (
    <div className="gemini-diff">
      <div className="muted small">{label}</div>
      {before.trim() && <pre className="gemini-before" aria-label={`${label} before`}>{before}</pre>}
      <pre className="gemini-after" aria-label={`${label} after`}>{after}</pre>
    </div>
  )
}
