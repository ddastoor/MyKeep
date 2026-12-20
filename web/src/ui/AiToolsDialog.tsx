// The assistant's AI tools: one-tap jobs across all notes (weekly digest, plan my day, memory lane,
// goals, tidy-up, auto-titles, auto-colour, smart search, expenses, grocery list, trip plan,
// contacts). The answer is shown first; a note is saved only on Save, and each suggestion only
// when approved (Undo puts approved ones back). Same dialog on Android (AiToolsSheet.kt).
import { useMemo, useRef, useState } from 'react'
import * as store from '../store'
import * as vault from '../ai/keyVault'
import { storePort } from '../ai/storePort'
import { emptyEffects, parseLocalTime, undoEffects } from '../ai/tools'
import {
  WORKFLOW_GROUPS, WORKFLOWS, NothingToDo, applySuggestion, candidates, describeSuggestion, digestDue, preselected, runWorkflow, workflowById,
  type Suggestion, type WorkflowId, type WorkflowResult,
} from '../ai/workflows'
import { newChecklistItem, sortedChecklist, type Note } from '../model'
import { Icon } from './Icon'
import { Markdown } from './Markdown'
import { Dialog, openNote } from './common'
import { AiUnlock } from './AiScreen'

const tagPathSlash = (id: string) => store.tagPath(id).replace(/ › /g, '/')
const allTagNames = () => [...new Set(store.getState().tags.map((t) => tagPathSlash(t.id)))].sort()
const titleOf = (id: string) => { const n = store.getState().stored.find((x) => x.id === id); return n?.title.trim() || n?.body.trim().split('\n')[0].slice(0, 40) || 'Untitled' }

/** Saves a tool's answer as a note; the contacts note goes straight into the vault. */
async function saveResult(id: WorkflowId, r: WorkflowResult, locked: boolean): Promise<Note> {
  const n = await store.createNote({
    title: r.title ?? workflowById(id).label,
    body: r.text ?? '',
    noteType: r.items ? 'CHECKLIST' : 'TEXT',
    checklist: (r.items ?? []).map((t, i) => newChecklistItem(t, { sortOrder: i })),
  }, `AI: ${workflowById(id).label}`)
  if (locked) await store.setNoteLocked(n.id, true)
  return n
}

export function AiToolsDialog({ onClose }: { onClose: () => void }) {
  const ai = vault.useAiState()
  const notes = store.useStore((s) => s.stored)
  const vaultUnlocked = store.useStore((s) => s.vaultUnlocked)
  const [tool, setTool] = useState<WorkflowId | null>(null)
  const [input, setInput] = useState('')
  const [picked, setPicked] = useState<string[]>([])
  const [filter, setFilter] = useState('')
  const [result, setResult] = useState<WorkflowResult | null>(null)
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(false)
  const [decided, setDecided] = useState<Record<number, 'done' | 'skipped' | string>>({})
  const fx = useRef(emptyEffects())
  const [undone, setUndone] = useState(false)
  const controller = useRef<AbortController | null>(null)
  const w = tool ? workflowById(tool) : null

  const pickList = useMemo(() => (w?.pick ? candidates(w.id, notes) : []), [w, notes])
  const shown = pickList.filter((n) => !filter.trim() || `${n.title}\n${n.body}`.toLowerCase().includes(filter.trim().toLowerCase())).slice(0, 60)

  const choose = (id: WorkflowId) => {
    const next = workflowById(id)
    setTool(id); setResult(null); setError(''); setDecided({}); setUndone(false); fx.current = emptyEffects()
    if (next.pick) { setPicked(candidates(id, store.getState().stored).filter((n) => preselected(id, n)).slice(0, 6).map((n) => n.id)); return }
    if (next.input) return
    void run(id, '', [])
  }
  const run = async (id: WorkflowId, text: string, ids: string[]) => {
    const cfg = vault.config()
    if (!cfg) return
    setBusy(true); setError(''); setResult(null)
    controller.current = new AbortController()
    try {
      setResult(await runWorkflow(cfg, workflowById(id), store.getState().stored, tagPathSlash, allTagNames(), { input: text, picked: ids, signal: controller.current.signal }))
    } catch (e) {
      const err = e as Error
      if (err.name !== 'AbortError') setError(err instanceof NothingToDo ? err.message : err.message || 'Something went wrong.')
    } finally {
      setBusy(false)
      controller.current = null
    }
  }
  const back = () => { controller.current?.abort(); setTool(null); setResult(null); setError(''); setInput(''); setFilter('') }

  const save = async (locked: boolean) => {
    if (!result || !tool) return
    const n = await saveResult(tool, result, locked)
    store.toast(locked ? 'Saved in the vault' : 'Saved as a new note', { label: 'Open', run: () => openNote(n.id) })
    onClose()
  }
  const approve = async (i: number, s: Suggestion) => {
    const err = await applySuggestion(s, storePort, fx.current)
    setDecided((d) => ({ ...d, [i]: err ?? 'done' }))
  }
  const approveAll = async () => {
    for (const [i, s] of (result?.suggestions ?? []).entries()) if (!decided[i]) await approve(i, s)
  }

  const footer = result && tool ? <>
    <button type="button" className="btn text" onClick={back}>Back</button>
    {w?.output === 'note' && (result.text || result.items) && (tool === 'contacts'
      ? <>
        <button type="button" className="btn" onClick={() => void save(false)} data-testid="ai-tool-save-plain">Save unlocked</button>
        <button type="button" className="btn primary" disabled={!vaultUnlocked} title={vaultUnlocked ? '' : 'Unlock the vault first'} onClick={() => void save(true)} data-testid="ai-tool-save">Save as locked note</button>
      </>
      : <button type="button" className="btn primary" onClick={() => void save(false)} data-testid="ai-tool-save">Save as note</button>)}
    {w?.output === 'suggestions' && result.suggestions && <button type="button" className="btn primary" disabled={result.suggestions.every((_, i) => decided[i])} onClick={() => void approveAll()} data-testid="ai-tool-approve-all">Approve all</button>}
  </> : undefined

  return (
    <Dialog title={<span className="ai-title"><Icon name="sparkle" /> {w ? w.label : 'AI tools'}</span>} wide testId="ai-tools-dialog" footer={footer}
      onClose={() => { controller.current?.abort(); onClose() }}>
      {!ai.unlocked ? <AiUnlock compact /> : !w ? <>
        <p className="muted" style={{ marginTop: 0 }}>Jobs that look across all your notes. Locked notes are never sent. Nothing changes until you save or approve.</p>
        {WORKFLOW_GROUPS.map((g) => (
          <section key={g} aria-label={g}>
            <h3 className="section-label" style={{ margin: '10px 0 6px' }}>{g}</h3>
            <div className="ai-presets">
              {WORKFLOWS.filter((x) => x.group === g).map((x) => (
                <button key={x.id} type="button" className="ai-preset" onClick={() => choose(x.id)} data-testid={`ai-tool-${x.id}`}>
                  <b><Icon name={x.icon} size={16} /> {x.label}</b><span>{x.hint}</span>
                </button>
              ))}
            </div>
          </section>
        ))}
        <label className="row" style={{ gap: 8, alignItems: 'center', marginTop: 14 }}>
          <input type="checkbox" checked={ai.prefs.weeklyDigest} onChange={(e) => vault.updatePrefs({ weeklyDigest: e.target.checked })} data-testid="ai-weekly-digest" />
          Make a weekly digest note by itself every Sunday (when the AI key is unlocked)
        </label>
      </> : <div data-testid="ai-tool-body">
        {!result && w.input && (
          <form className="row" style={{ gap: 8, flexWrap: 'wrap' }} onSubmit={(e) => { e.preventDefault(); if (input.trim()) void run(w.id, input, []) }}>
            <input className="input" autoFocus style={{ flex: '1 1 260px' }} placeholder={w.hint.replace(/"/g, '')} aria-label={w.input} value={input} onChange={(e) => setInput(e.target.value)} data-testid="ai-tool-input" />
            <button type="submit" className="btn primary" disabled={!input.trim() || busy} data-testid="ai-tool-run">Search</button>
          </form>
        )}
        {!result && w.pick && !busy && <>
          <p style={{ marginTop: 0 }}>{w.id === 'grocery' ? 'Pick the recipes to cook.' : 'Pick the notes about this trip.'} {picked.length} picked.</p>
          <input className="input" placeholder="Filter notes" value={filter} onChange={(e) => setFilter(e.target.value)} aria-label="Filter notes" />
          <div className="ai-pick-list" data-testid="ai-tool-picks">
            {shown.map((n) => (
              <label key={n.id} className="row" style={{ gap: 8, alignItems: 'center', padding: '4px 0' }}>
                <input type="checkbox" checked={picked.includes(n.id)} onChange={(e) => setPicked((p) => e.target.checked ? [...p, n.id] : p.filter((x) => x !== n.id))} />
                <span><b>{n.title.trim() || 'Untitled'}</b> <span className="muted">{n.body.replace(/\s+/g, ' ').slice(0, 70)}</span></span>
              </label>
            ))}
            {!shown.length && <p className="muted">No notes match.</p>}
          </div>
          <div className="row" style={{ justifyContent: 'flex-end', marginTop: 8 }}>
            <button type="button" className="btn primary" disabled={!picked.length} onClick={() => void run(w.id, '', picked)} data-testid="ai-tool-run">{w.id === 'grocery' ? 'Make the list' : 'Plan the trip'}</button>
          </div>
        </>}
        {busy && <p role="status" data-testid="ai-tool-busy"><span className="ai-dots" aria-hidden="true" /> Reading your notes… <button type="button" className="btn text" onClick={() => controller.current?.abort()}>Stop</button></p>}
        {error && <p className={error.includes('Try again') || error.includes('key') ? 'error-text' : 'notice'} role="alert" data-testid="ai-tool-error">{error}</p>}
        {result && <div data-testid="ai-tool-result">
          {result.message && <p className="notice">{result.message}</p>}
          {w.output === 'note' && <>
            {result.title && <p style={{ marginTop: 0 }}><b>{result.title}</b></p>}
            {(result.text || result.items) && <div className="ai-result">
              {result.text && <Markdown text={result.text} />}
              {result.items && <ul style={{ margin: 0, paddingLeft: 20 }}>{result.items.map((t, i) => <li key={i}>{t}</li>)}</ul>}
            </div>}
            {result.reminders && <ReminderRows reminders={result.reminders} />}
            {w.id === 'contacts' && !vaultUnlocked && <p className="muted small">Unlock the vault (Vault screen) to save this as a locked note.</p>}
          </>}
          {w.output === 'suggestions' && (result.suggestions ? <ul className="ai-suggestions" data-testid="ai-tool-suggestions">
            {result.suggestions.map((s, i) => (
              <li key={i} className="row" style={{ gap: 8, alignItems: 'center', padding: '6px 0', borderBottom: '1px solid var(--outline-subtle)' }}>
                <span style={{ flex: 1 }}>{describeSuggestion(s, titleOf)}{s.reason && <span className="muted"> · {s.reason}</span>}</span>
                {decided[i] === 'done' ? <span className="muted"><Icon name="check" size={16} /> Done</span>
                  : decided[i] === 'skipped' ? <span className="muted">Skipped</span>
                  : decided[i] ? <span className="error-text">{decided[i]}</span>
                  : <>
                    <button type="button" className="btn text" onClick={() => setDecided((d) => ({ ...d, [i]: 'skipped' }))}>Skip</button>
                    <button type="button" className="btn tonal" onClick={() => void approve(i, s)} data-testid="ai-tool-approve">Approve</button>
                  </>}
              </li>
            ))}
          </ul> : !result.message && <p className="notice">Nothing to suggest. Everything looks tidy.</p>)}
          {w.output === 'suggestions' && (fx.current.before.length > 0) && (undone ? <p className="muted">Undone</p>
            : <button type="button" className="btn text" onClick={async () => { await undoEffects(fx.current, storePort); setUndone(true); store.toast('AI changes undone') }} data-testid="ai-tool-undo"><Icon name="undo" size={18} />Undo approved changes</button>)}
          {w.output === 'results' && <>
            <p className="muted" style={{ marginTop: 0 }}>{describeFilters(result)}</p>
            {result.noteIds?.length ? <div className="ai-sources">{result.noteIds.map((id) => <ResultCard key={id} id={id} />)}</div> : <p className="notice">No notes match.</p>}
          </>}
        </div>}
      </div>}
    </Dialog>
  )
}

function describeFilters(r: WorkflowResult): string {
  const f = r.filters
  if (!f) return ''
  const parts = [f.words.length ? `Words: ${f.words.join(', ')}` : '', f.from || f.to ? `Dates: ${f.from ?? '…'} to ${f.to ?? '…'}` : '', f.tag ? `Tag: ${f.tag}` : '', f.type ? `Only ${f.type}s` : '', f.where !== 'notes' ? `In: ${f.where}` : '']
  return `${r.noteIds?.length ?? 0} found. ${parts.filter(Boolean).join(' · ')}`
}

function ResultCard({ id }: { id: string }) {
  const n = store.useStore((s) => s.stored.find((x) => x.id === id))
  if (!n) return null
  const preview = n.noteType === 'CHECKLIST' ? sortedChecklist(n).slice(0, 3).map((c) => `${c.isChecked ? '☑' : '☐'} ${c.text}`).join('  ') : n.body.replace(/\s+/g, ' ').slice(0, 90)
  return (
    <button type="button" className="ai-source" onClick={() => openNote(id)} data-testid="ai-tool-hit">
      <b>{n.title.trim() || 'Untitled'}</b>
      <span className="muted">{n.isArchived ? 'Archived · ' : ''}{new Date(n.updatedAt).toLocaleDateString()} · {preview}</span>
    </button>
  )
}

function ReminderRows({ reminders }: { reminders: { what: string; at: string }[] }) {
  return <div>
    <h3 className="section-label">Dates found</h3>
    {reminders.map((r, i) => {
      const ms = parseLocalTime(r.at)
      return <p key={i} style={{ margin: '4px 0' }}><b>{r.what || 'Reminder'}</b> · {ms ? new Date(ms).toLocaleString([], { dateStyle: 'medium', timeStyle: 'short' }) : r.at}</p>
    })}
    <p className="muted small">Save the note, then use ✨ › Find dates & reminders in it to set reminders or add them to Google Calendar.</p>
  </div>
}

// ---------------- The weekly digest, every Sunday ----------------
let digestRunning = false
/** Makes this week's digest note when it's due, the key is unlocked and the user turned it on. */
export async function maybeWeeklyDigest(now = Date.now()) {
  const prefs = vault.getSnapshot().prefs
  const cfg = vault.config()
  if (digestRunning || !cfg || !digestDue(prefs.weeklyDigest, prefs.lastDigestAt, now)) return
  digestRunning = true
  try {
    const r = await runWorkflow(cfg, workflowById('digest'), store.getState().stored, tagPathSlash, allTagNames(), { now })
    vault.updatePrefs({ lastDigestAt: now })
    const n = await saveResult('digest', r, false)
    store.toast('Your weekly digest is ready', { label: 'Open', run: () => openNote(n.id) })
  } catch (e) {
    // Nothing written this week still counts as done; a failed call tries again next time.
    if (e instanceof NothingToDo) vault.updatePrefs({ lastDigestAt: now })
  } finally {
    digestRunning = false
  }
}
vault.subscribe(() => { if (vault.isUnlocked()) void maybeWeeklyDigest() })
