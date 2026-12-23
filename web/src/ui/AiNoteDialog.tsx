// ✨ in a note: one-tap AI actions (write, organise, create, share and photo presets, grouped) or
// your own prompt, on the whole note or the selected text. The
// answer is shown first; nothing changes until you pick Replace, Insert below or New note.
// Same dialog on Android (AiNoteSheet.kt).
import { useMemo, useRef, useState } from 'react'
import * as store from '../store'
import * as db from '../db'
import * as vault from '../ai/keyVault'
import { LANGUAGE_CHOICES, PRESET_GROUPS, PRESETS, RESTRUCTURE_STYLE_LABELS, SCALE_CHOICES, TEMPLATE_CHOICES, TONE_CHOICES, auditRestructurePreservation, googleCalendarUrl, mailtoUrl, noteForPrompt, parseChecklistLine, presetById, runPreset, runRestructureFix, type PresetId, type PresetResult } from '../ai/presets'
import { whatsAppSendUrl } from '../domain/capture'
import { localIso, parseLocalTime } from '../ai/tools'
import { newChecklistItem, sortedChecklist, type Note } from '../model'
import { Icon } from './Icon'
import { Markdown } from './Markdown'
import { Dialog } from './common'
import { AiUnlock, askAiAbout, blobToAiImage } from './AiScreen'

const INPUT_CHOICES = { language: LANGUAGE_CHOICES, tone: TONE_CHOICES, template: TEMPLATE_CHOICES, scale: SCALE_CHOICES, restructure: RESTRUCTURE_STYLE_LABELS } as const
const INPUT_PLACEHOLDER = { language: 'Language, e.g. Hindi', tone: 'Tone, e.g. Professional', template: 'Template, e.g. Meeting notes', scale: 'e.g. for 6 people, or in grams', restructure: 'Optional focus, e.g. Group by city' } as const

/** Everyday helpers that read a whole note's dates; they make no sense on a selected part. */
const DATE_HELPERS: PresetId[] = ['bills', 'expiry', 'medicine', 'circular', 'maintenance']

export interface AiApply {
  /** Changes to the note, applied and saved as one version. */
  patch: Partial<Note>
  label: string
}

export function AiNoteDialog({ note, selection, onApply, onDeepInsights, onClose }: {
  note: Note
  /** The selected part of the text, when the user selected some before tapping ✨. */
  selection: { start: number; end: number; text: string } | null
  onApply: (a: AiApply) => Promise<void>
  /** Opens and runs Deeper insights for this whole note. */
  onDeepInsights?: () => void
  onClose: () => void
}) {
  const ai = vault.useAiState()
  const [preset, setPreset] = useState<PresetId | null>(null)
  const [input, setInput] = useState('')
  const [result, setResult] = useState<PresetResult | null>(null)
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(false)
  const [useTitle, setUseTitle] = useState(true)
  const [compareMode, setCompareMode] = useState(false)
  const [lastRestructureStyle, setLastRestructureStyle] = useState(RESTRUCTURE_STYLE_LABELS[0])
  const controller = useRef<AbortController | null>(null)
  const images = note.attachments.filter((a) => a.type === 'IMAGE' || a.type === 'DRAWING')
  const tagNames = useMemo(() => [...new Set(store.getState().tags.map((t) => store.tagPath(t.id).replace(/ › /g, '/')))].sort(), [])
  const presets = PRESETS.filter((p) => (p.usesImages ? images.length > 0 && !selection : true) && !(selection && (p.id === 'title_tags' || p.id === 'dates' || p.id === 'trip' || p.id === 'minutes' || DATE_HELPERS.includes(p.id))))
  const chosen = preset ? presetById(preset) : null

  const run = (id: PresetId) => runWith(id, input)
  const runWith = async (id: PresetId, inputVal: string) => {
    const p = presetById(id)
    setPreset(id)
    setResult(null)
    setError('')
    setCompareMode(false)
    if (p.needsInput && !inputVal.trim()) return
    const cfg = vault.config()
    if (!cfg) return
    if (id === 'restructure') setLastRestructureStyle(inputVal)
    setBusy(true)
    controller.current = new AbortController()
    try {
      const imgs = p.usesImages || (p.photosToo && !selection) ? await Promise.all(images.slice(0, 6).map(async (a) => { const b = await db.getBlob(a.id); return b ? blobToAiImage(b) : null })) : []
      const r = await runPreset(cfg, p, inputVal, noteForPrompt(note, note.tagIds.map((t) => store.tagPath(t)), selection?.text), tagNames, imgs.filter((x) => x != null), controller.current.signal)
      setResult(r)
      setUseTitle(['title_tags', 'images', 'photo_note', 'handwriting', 'template', 'recipe'].includes(id) || (id === 'translate' && !selection))
    } catch (e) {
      if ((e as Error).name !== 'AbortError') setError((e as Error).message)
    } finally {
      setBusy(false)
      controller.current = null
    }
  }

  const runRestoreMissing = async (draft: PresetResult, missing: string[]) => {
    const cfg = vault.config()
    if (!cfg || busy) return
    setBusy(true)
    setError('')
    controller.current = new AbortController()
    try {
      const fixed = await runRestructureFix(
        cfg,
        noteForPrompt(note, note.tagIds.map((t) => store.tagPath(t)), selection?.text),
        draft,
        missing,
        lastRestructureStyle,
        tagNames,
        controller.current.signal,
      )
      setResult(fixed)
    } catch (e) {
      if ((e as Error).name !== 'AbortError') setError((e as Error).message)
    } finally {
      setBusy(false)
      controller.current = null
    }
  }

  const label = `AI: ${chosen?.label ?? 'edit'}`
  const asText = (r: PresetResult) => r.text ?? (r.items ? r.items.map((i) => `- ${i}`).join('\n') : '')

  const apply = async (how: 'replace' | 'insert' | 'new') => {
    if (!result) return
    const r = result
    if (how === 'new') {
      const n = await store.createNote({
        title: r.title ?? (note.title ? `${note.title} (${chosen?.label.toLowerCase()})` : ''),
        body: r.items ? '' : asText(r),
        noteType: r.items ? 'CHECKLIST' : 'TEXT',
        checklist: (r.items ?? []).map((raw, i) => {
          const { text, isChecked } = parseChecklistLine(raw)
          return newChecklistItem(text, { isChecked, sortOrder: i })
        }),
        tagIds: note.tagIds,
      }, label)
      store.toast('Saved as a new note', { label: 'Open', run: () => { location.hash = `#/notes?note=${encodeURIComponent(n.id)}` } })
      onClose()
      return
    }
    const patch: Partial<Note> = {}
    if (r.title && useTitle) patch.title = r.title
    if (selection) {
      const text = asText(r)
      patch.body = how === 'replace'
        ? note.body.slice(0, selection.start) + text + note.body.slice(selection.end)
        : note.body.slice(0, selection.end) + '\n\n' + text + note.body.slice(selection.end)
    } else if (r.items) {
      const keep = how === 'insert' ? sortedChecklist(note) : []
      patch.noteType = 'CHECKLIST'
      patch.checklist = [
        ...keep,
        ...r.items.map((raw, i) => {
          const { text, isChecked } = parseChecklistLine(raw)
          return newChecklistItem(text, { isChecked, sortOrder: keep.length + i })
        }),
      ]
      // A text note turned into a list keeps its text above the list on Insert, and drops it on Replace.
      if (how === 'replace' && note.noteType !== 'CHECKLIST') patch.body = ''
    } else if (r.text) {
      patch.body = how === 'replace' ? r.text : `${note.body.replace(/\s+$/, '')}${note.body.trim() ? '\n\n' : ''}${r.text}`
    }
    if (r.tags) {
      const ids = [...note.tagIds]
      for (const t of r.tags) { const tag = await store.ensureTagPath(t); if (tag && !ids.includes(tag.id)) ids.push(tag.id) }
      patch.tagIds = ids
    }
    await onApply({ patch, label })
    store.toast('Done. Undo it from History if you change your mind.')
    onClose()
  }

  const setReminder = async (at: string) => {
    const ms = parseLocalTime(at)
    if (ms == null) return
    await onApply({ patch: { reminderTimeMillis: ms }, label: 'Reminder set by AI' })
    store.toast(`Reminder set for ${new Date(ms).toLocaleString()}`)
  }

  /** Bills, medicines, services: each date becomes its own note with a reminder, so several can ring. */
  const futureReminders = (result?.reminders ?? []).map((r) => ({ what: r.what, ms: parseLocalTime(r.at) })).filter((r): r is { what: string; ms: number } => r.ms != null && r.ms > Date.now())
  const reminderNotes = async () => {
    for (const r of futureReminders) {
      await store.createNote({ title: r.what || 'Reminder', body: note.title.trim() ? `From “${note.title.trim()}”` : '', reminderTimeMillis: r.ms, tagIds: note.tagIds }, 'Created by AI')
    }
    store.toast(futureReminders.length === 1 ? 'Added 1 reminder note' : `Added ${futureReminders.length} reminder notes`)
  }

  const audit = useMemo(() => {
    if (!result || preset !== 'restructure') return null
    return auditRestructurePreservation(
      selection?.text ?? note.body,
      selection ? [] : sortedChecklist(note).map((c) => ({ text: c.text, isChecked: c.isChecked })),
      result,
    )
  }, [result, preset, selection, note])

  const originalPreview = useMemo(() => {
    if (selection) return selection.text
    const parts: string[] = []
    if (note.body.trim()) parts.push(note.body)
    for (const c of sortedChecklist(note)) parts.push(`${c.isChecked ? '☑' : '☐'} ${c.text}`)
    return parts.join('\n') || '(empty)'
  }, [selection, note])

  const hasEdit = !!result && !!(result.text || result.items || result.title || result.tags)
  const footer = result && hasEdit ? <>
    <button type="button" className="btn text" onClick={() => { setResult(null); setPreset(null) }}>Discard</button>
    <button type="button" className="btn" onClick={() => void apply('new')} data-testid="ai-apply-new">New note</button>
    {(result.text || result.items) && <button type="button" className="btn" onClick={() => void apply('insert')} data-testid="ai-apply-insert">Insert below</button>}
    <button type="button" className="btn primary" onClick={() => void apply('replace')} data-testid="ai-apply-replace">{result.text || result.items ? 'Replace' : 'Apply'}</button>
  </> : undefined

  return (
    <Dialog title={<span className="ai-title"><Icon name="sparkle" /> AI{selection ? ' · selected text' : ''}</span>} onClose={() => { controller.current?.abort(); onClose() }} wide testId="ai-note-dialog" footer={footer}>
      {!ai.unlocked ? <AiUnlock compact /> : !result && preset === 'restructure' ? (
        <div className="ai-restructure-panel" data-testid="ai-restructure-panel">
          <div className="row" style={{ justifyContent: 'space-between', alignItems: 'center', gap: 8 }}>
            <strong className="row" style={{ gap: 8, alignItems: 'center' }}><Icon name="toc" size={18} />Restructure note (lossless)</strong>
            <button type="button" className="btn text sm" data-testid="ai-restructure-back" onClick={() => { controller.current?.abort(); setPreset(null); setInput(''); setError('') }}>Back</button>
          </div>
          <p className="muted small" style={{ margin: '4px 0 10px' }}>Reorganises cleanly into headings, bullets or tables while preserving every link, number, date, code and checked item.</p>
          <button
            type="button"
            className="btn primary"
            style={{ width: '100%', justifyContent: 'center', marginBottom: 10 }}
            disabled={busy}
            data-testid="ai-restructure-auto"
            onClick={() => { setInput(RESTRUCTURE_STYLE_LABELS[0]); void runWith('restructure', RESTRUCTURE_STYLE_LABELS[0]) }}
          >
            Restructure automatically (best fit)
          </button>
          <span className="muted small" style={{ display: 'block', marginBottom: 6 }}>Or pick a structure style:</span>
          <div className="chips" style={{ flexWrap: 'wrap', marginBottom: 10 }}>
            {RESTRUCTURE_STYLE_LABELS.slice(1).map((styleLabel, idx) => (
              <button
                key={styleLabel}
                type="button"
                className={`chip${input === styleLabel ? ' selected' : ''}`}
                disabled={busy}
                data-testid={`ai-restructure-style-${idx + 1}`}
                onClick={() => { setInput(styleLabel); void runWith('restructure', styleLabel) }}
              >
                {styleLabel}
              </button>
            ))}
          </div>
          <form className="row" style={{ gap: 8, flexWrap: 'wrap' }} onSubmit={(e) => { e.preventDefault(); void runWith('restructure', input.trim() || RESTRUCTURE_STYLE_LABELS[0]) }}>
            <input
              className="input"
              style={{ flex: '1 1 200px', minWidth: 0 }}
              placeholder={INPUT_PLACEHOLDER.restructure}
              aria-label="Optional restructuring focus"
              value={input}
              disabled={busy}
              data-testid="ai-preset-input"
              onChange={(e) => setInput(e.target.value)}
            />
            <button type="submit" className="btn tonal" disabled={!input.trim() || busy} data-testid="ai-preset-run">Restructure</button>
          </form>
          {busy && <p role="status" data-testid="ai-note-busy" style={{ marginTop: 10 }}><span className="ai-dots" aria-hidden="true" /> Restructuring without losing details… <button type="button" className="btn text" onClick={() => controller.current?.abort()}>Stop</button></p>}
          {error && <p className="error-text" role="alert" data-testid="ai-note-error">{error}</p>}
        </div>
      ) : !result ? <>
        {!selection && onDeepInsights && !note.isLocked && !note.sensitiveKey && !note.isTrashed && (
          <button type="button" className="ai-deep-banner" disabled={busy} data-testid="ai-dialog-deep-insights" onClick={onDeepInsights}>
            <Icon name="sparkle" size={18} />
            <span className="ai-deep-banner-text">
              <b>Deeper insights</b>
              <span>Research this note on the web: facts, links, next steps and related notes</span>
            </span>
          </button>
        )}
        <button
          type="button"
          className="ai-deep-banner ai-restructure-banner"
          disabled={busy}
          data-testid="ai-dialog-restructure"
          onClick={() => { setPreset('restructure'); setInput(''); setError('') }}
        >
          <Icon name="toc" size={18} />
          <span className="ai-deep-banner-text">
            <b>Restructure note</b>
            <span>Reorganise cleanly into sections or tables without losing any details</span>
          </span>
        </button>
        {PRESET_GROUPS.map((g) => {
          const list = presets.filter((p) => p.group === g)
          if (!list.length) return null
          return (
            <section key={g} aria-label={g}>
              <h3 className="section-label" style={{ margin: '10px 0 6px' }}>{g}</h3>
              <div className="ai-presets">
                {list.map((p) => (
                  <button key={p.id} type="button" className={`ai-preset${preset === p.id ? ' selected' : ''}`} disabled={busy} onClick={() => void run(p.id)} data-testid={`ai-preset-${p.id}`}>
                    <b>{p.label}</b><span>{p.hint}</span>
                  </button>
                ))}
              </div>
            </section>
          )
        })}
        {chosen?.needsInput && (
          <form className="row" style={{ gap: 8, marginTop: 12, flexWrap: 'wrap' }} onSubmit={(e) => { e.preventDefault(); void run(chosen.id) }}>
            {chosen.needsInput === 'prompt'
              ? <textarea className="input" autoFocus rows={2} style={{ flex: '1 1 260px' }} placeholder={chosen.id === 'ask_photo' ? 'e.g. When does the warranty end?' : 'e.g. Turn this into an email to my landlord'} value={input} onChange={(e) => setInput(e.target.value)} data-testid="ai-preset-input" />
              : <input className="input" autoFocus style={{ flex: '1 1 200px' }} list={`ai-choices-${chosen.needsInput}`} placeholder={INPUT_PLACEHOLDER[chosen.needsInput]} value={input} onChange={(e) => setInput(e.target.value)} data-testid="ai-preset-input" />}
            {chosen.needsInput !== 'prompt' && <datalist id={`ai-choices-${chosen.needsInput}`}>{INPUT_CHOICES[chosen.needsInput].map((l) => <option key={l} value={l} />)}</datalist>}
            <button type="submit" className="btn primary" disabled={!input.trim() || busy} data-testid="ai-preset-run">Go</button>
            {chosen.needsInput === 'prompt' && <button type="button" className="btn text" disabled={!input.trim()} onClick={() => { vault.savePrompt(input); store.toast('Prompt saved') }}>Save prompt</button>}
          </form>
        )}
        {chosen?.needsInput && chosen.needsInput !== 'prompt' && (
          <div className="chips" style={{ flexWrap: 'wrap', marginTop: 8 }}>{INPUT_CHOICES[chosen.needsInput].map((c) => <button key={c} type="button" className={`chip${input === c ? ' selected' : ''}`} disabled={busy} onClick={() => { setInput(c); void runWith(chosen.id, c) }}>{c}</button>)}</div>
        )}
        {chosen?.id === 'custom' && ai.prefs.savedPrompts.length > 0 && (
          <div className="chips" style={{ flexWrap: 'wrap' }}>{ai.prefs.savedPrompts.map((p) => <button key={p} type="button" className="chip" onClick={() => setInput(p)}>{p}</button>)}</div>
        )}
        {busy && <p role="status" data-testid="ai-note-busy"><span className="ai-dots" aria-hidden="true" /> Working… <button type="button" className="btn text" onClick={() => controller.current?.abort()}>Stop</button></p>}
        {error && <p className="error-text" role="alert" data-testid="ai-note-error">{error}</p>}
        <p className="muted" style={{ fontSize: 13, marginBottom: 0 }}>
          Want more? <button type="button" className="btn text" style={{ padding: '2px 4px' }} onClick={() => { onClose(); askAiAbout(note.id, note.title.trim() || 'this note') }}>Ask the assistant about this note</button>
        </p>
      </> : (
        <div data-testid="ai-note-result">
          {audit && (
            <>
              {audit.passed ? (
                <div className="ai-audit-badge ok" data-testid="ai-restructure-audit-ok">
                  <Icon name="done_circle" size={18} />
                  <span>Verified: all links, numbers, dates &amp; details preserved</span>
                </div>
              ) : (
                <div className="ai-audit-badge warn" data-testid="ai-restructure-audit-warn">
                  <div className="row" style={{ gap: 6, alignItems: 'center' }}>
                    <Icon name="warning" size={18} />
                    <strong>Some details may have been dropped ({audit.missingItems.length})</strong>
                  </div>
                  <ul className="ai-audit-list">
                    {audit.missingItems.slice(0, 8).map((m) => <li key={m}>{m}</li>)}
                    {audit.missingItems.length > 8 && <li>…and {audit.missingItems.length - 8} more</li>}
                  </ul>
                  <button
                    type="button"
                    className="btn tonal sm"
                    disabled={busy}
                    data-testid="ai-restructure-fix"
                    onClick={() => void runRestoreMissing(result, audit.missingItems)}
                  >
                    {busy ? 'Restoring…' : 'Restore missing details'}
                  </button>
                </div>
              )}
              <div className="chips" style={{ margin: '8px 0' }}>
                <button type="button" className={`chip${!compareMode ? ' selected' : ''}`} data-testid="ai-restructure-preview-tab" onClick={() => setCompareMode(false)}>Preview</button>
                <button type="button" className={`chip${compareMode ? ' selected' : ''}`} data-testid="ai-restructure-compare-tab" onClick={() => setCompareMode(true)}>Compare before / after</button>
              </div>
            </>
          )}
          {error && <p className="error-text" role="alert" data-testid="ai-note-error">{error}</p>}
          {result.message && <p className="notice">{result.message}</p>}
          {result.title && <label className="row" style={{ gap: 8, alignItems: 'center' }}><input type="checkbox" checked={useTitle} onChange={(e) => setUseTitle(e.target.checked)} /> Title: <b>{result.title}</b></label>}
          {(result.text || result.items) && (compareMode && preset === 'restructure' ? (
            <div className="ai-compare-grid" data-testid="ai-restructure-compare-view">
              <div className="ai-compare-col">
                <span className="muted small">Before (current)</span>
                <pre className="ai-compare-orig">{originalPreview}</pre>
              </div>
              <div className="ai-compare-col">
                <span className="small" style={{ color: 'var(--primary)', fontWeight: 600 }}>After (restructured)</span>
                <div className="ai-result">
                  {result.text && <Markdown text={result.text} />}
                  {result.items && <ul style={{ margin: 0, paddingLeft: 20 }}>{result.items.map((raw, n) => {
                    const { text, isChecked } = parseChecklistLine(raw)
                    return <li key={n}>{isChecked ? '☑ ' : '☐ '}{text}</li>
                  })}</ul>}
                </div>
              </div>
            </div>
          ) : (
            <div className="ai-result">
              {result.text && <Markdown text={result.text} />}
              {result.items && <ul style={{ margin: 0, paddingLeft: 20 }}>{result.items.map((raw, n) => {
                const { text, isChecked } = parseChecklistLine(raw)
                return <li key={n}>{isChecked ? '☑ ' : '☐ '}{text}</li>
              })}</ul>}
            </div>
          ))}
          {(preset === 'email' || preset === 'message') && result.text && (
            <div className="row" style={{ gap: 8, flexWrap: 'wrap', margin: '8px 0' }} data-testid="ai-share-row">
              {preset === 'email'
                ? <a className="btn tonal" href={mailtoUrl(result.title ?? note.title, result.text)} data-testid="ai-open-email"><Icon name="mail" size={18} />Open in email</a>
                : <a className="btn tonal" href={whatsAppSendUrl(result.text)} target="_blank" rel="noopener noreferrer" data-testid="ai-open-whatsapp"><Icon name="share" size={18} />Send on WhatsApp</a>}
              <button type="button" className="btn text" onClick={() => { void navigator.clipboard?.writeText(preset === 'email' && result.title ? `${result.title}\n\n${result.text}` : result.text!).then(() => store.toast('Copied')) }}><Icon name="copy" size={18} />Copy</button>
            </div>
          )}
          {result.tags && <p>Tags: {result.tags.map((t) => <span key={t} className="chip" style={{ marginRight: 6 }}>{t}</span>)}</p>}
          {result.reminders && <div>
            <h3 className="section-label">Dates found</h3>
            {result.reminders.map((r, i) => {
              const ms = parseLocalTime(r.at)
              return (
                <div key={i} className="row" style={{ gap: 8, alignItems: 'center', margin: '6px 0' }}>
                  <span style={{ flex: 1 }}><b>{r.what || 'Reminder'}</b> · {ms ? new Date(ms).toLocaleString([], { dateStyle: 'medium', timeStyle: 'short' }) : r.at}</span>
                  {ms && ms > Date.now() && <button type="button" className="btn tonal" onClick={() => void setReminder(localIso(ms))} data-testid="ai-set-reminder"><Icon name="alarm" size={18} />Set reminder</button>}
                  {ms && <a className="btn text" href={googleCalendarUrl(r.what, ms, note.title)} target="_blank" rel="noopener noreferrer" title="Opens Google Calendar to confirm the event" data-testid="ai-add-calendar"><Icon name="event" size={18} />Calendar</a>}
                </div>
              )
            })}
            {futureReminders.length > 1 && <div className="row" style={{ justifyContent: 'flex-end' }}>
              <button type="button" className="btn tonal" onClick={() => void reminderNotes()} data-testid="ai-reminder-notes"><Icon name="alarm" size={18} />Add each as a reminder note</button>
            </div>}
          </div>}
          {!hasEdit && <div className="row" style={{ justifyContent: 'flex-end' }}><button type="button" className="btn" onClick={() => { setResult(null); setPreset(null) }}>Back</button></div>}
        </div>
      )}
    </Dialog>
  )
}
