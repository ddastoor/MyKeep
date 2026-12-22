// WYSIWYG Rich-Text Markdown Editor for Web, mirrored 1:1 with Android's RichMarkdownEditor.kt.
// Every edit automatically serializes to clean canonical Markdown in Note.body.
import {
  forwardRef, useCallback, useEffect, useImperativeHandle, useLayoutEffect, useMemo, useRef, useState,
  type ClipboardEvent, type KeyboardEvent as ReactKeyboardEvent,
} from 'react'
import * as store from '../store'
import { type Note } from '../model'
import { activeLinkQuery, linkedTitleKeys, linkSuggestions, normalizeTitle, noteAlreadyLinks } from '../domain/notes'
import { applySlash, formatDay, matchSlash, slashQuery, type SlashCommand } from '../domain/capture'
import { blankTable } from '../domain/editing'
import {
  applyLink, applyPlainTextDiff, blockPlainText, clearFormatting, detectBlockShortcut, displayNumberAt,
  domInlineToSpans, fromMarkdown, htmlToBlocks, insertNoteLink, isHeading, isListLike, isSafeLinkUrl,
  isTask, linkUrlAt, makeBlock, marksAt, MAX_INDENT, mergeBlocks, normalizeSpans, parseInlineSpans,
  sliceSpans, spansToHtml, splitBlock, toggleBlockType, toggleMark, toMarkdown,
  type BlockType, type InlineMark, type RichBlock,
} from '../domain/richMarkdown'
import { Dialog } from './common'
import { Icon } from './Icon'
import { Inline } from './Markdown'
import { SlashSnippetDialog } from './knowledgeTools'

export interface RichToolbarState {
  activeType: BlockType
  activeMarks: InlineMark[]
  activeLinkUrl: string | null
  selectedText: string
}

export interface RichEditorHandle {
  toggleMark: (mark: InlineMark) => void
  toggleBlock: (type: BlockType) => void
  indent: (delta: number) => void
  insertCodeBlock: () => void
  insertDivider: () => void
  insertOrUpdateTable: (rows: string[][], blockId?: string | null) => void
  applyLink: (url: string | null, label?: string) => void
  insertNoteLink: (title: string) => void
  clearFormatting: () => void
  focus: () => void
  getSelectionInfo: () => { start: number; end: number; text: string } | null
}

// ------------------------------------------------------------------ DOM plain-text selection helpers

function extractEditableText(el: HTMLElement): string {
  const parts: string[] = []
  const walk = (node: Node) => {
    if (node.nodeType === Node.TEXT_NODE) {
      parts.push((node.textContent ?? '').replace(/\u00a0/g, ' ').replace(/\u200b/g, ''))
      return
    }
    if (node.nodeType !== Node.ELEMENT_NODE) return
    const tag = (node as HTMLElement).tagName.toLowerCase()
    if (tag === 'br') {
      parts.push('\n')
      return
    }
    const isBlock = tag === 'div' || tag === 'p' || tag === 'li'
    if (isBlock && parts.length > 0 && !parts[parts.length - 1].endsWith('\n')) {
      parts.push('\n')
    }
    const beforeLen = parts.length
    for (const child of Array.from(node.childNodes)) walk(child)
    if (isBlock && parts.length === beforeLen) parts.push('\n')
  }
  for (const child of Array.from(el.childNodes)) walk(child)
  const out = parts.join('')
  if (out === '\n' && el.childNodes.length === 1 && el.firstChild?.nodeName === 'BR') return ''
  return out
}

function getBlockSelection(el: HTMLElement): { start: number; end: number } | null {
  const sel = window.getSelection()
  if (!sel || sel.rangeCount === 0) return null
  const range = sel.getRangeAt(0)
  if (!el.contains(range.startContainer) || !el.contains(range.endContainer)) return null
  const rStart = document.createRange()
  rStart.selectNodeContents(el)
  rStart.setEnd(range.startContainer, range.startOffset)
  const rEnd = document.createRange()
  rEnd.selectNodeContents(el)
  rEnd.setEnd(range.endContainer, range.endOffset)
  const start = rStart.toString().length
  const end = rEnd.toString().length
  return { start: Math.min(start, end), end: Math.max(start, end) }
}

function setBlockSelection(el: HTMLElement, start: number, end = start) {
  const sel = window.getSelection()
  if (!sel) return
  const walker = document.createTreeWalker(el, NodeFilter.SHOW_TEXT)
  let node: Node | null = walker.nextNode()
  let pos = 0
  let startNode: Node = el
  let startOff = 0
  let endNode: Node = el
  let endOff = el.childNodes.length
  let foundStart = false
  let foundEnd = false

  while (node) {
    const len = node.textContent?.length ?? 0
    if (!foundStart && start <= pos + len) {
      startNode = node
      startOff = Math.max(0, start - pos)
      foundStart = true
    }
    if (!foundEnd && end <= pos + len) {
      endNode = node
      endOff = Math.max(0, end - pos)
      foundEnd = true
      break
    }
    pos += len
    node = walker.nextNode()
  }
  if (!foundStart) {
    startNode = el
    startOff = el.childNodes.length
  }
  if (!foundEnd) {
    endNode = el
    endOff = el.childNodes.length
  }
  const range = document.createRange()
  try {
    range.setStart(startNode, startOff)
    range.setEnd(endNode, endOff)
    sel.removeAllRanges()
    sel.addRange(range)
  } catch { /* element may not be mounted yet */ }
}

// ------------------------------------------------------------------ Editable Inline Block

function RichEditableLine({
  block,
  placeholder,
  isPrimary,
  spellCheck,
  autoCapitalize,
  blockIndex,
  onRegisterEl,
  onFocus,
  onInput,
  onSelectChange,
  onKeyDown,
  onPaste,
}: {
  block: RichBlock
  placeholder: string
  isPrimary: boolean
  spellCheck: boolean
  autoCapitalize: string
  blockIndex: number
  onRegisterEl: (id: string, el: HTMLElement | null) => void
  onFocus: () => void
  onInput: (el: HTMLElement) => void
  onSelectChange: (el: HTMLElement) => void
  onKeyDown: (e: ReactKeyboardEvent<HTMLElement>, el: HTMLElement) => void
  onPaste: (e: ClipboardEvent<HTMLElement>, el: HTMLElement) => void
}) {
  const ref = useRef<HTMLDivElement>(null)
  const html = useMemo(() => spansToHtml(block.spans), [block.spans])

  useLayoutEffect(() => {
    const el = ref.current
    if (!el) return
    onRegisterEl(block.id, el)
    if (el.dataset.lastHtml !== html) {
      const prevSel = document.activeElement === el ? getBlockSelection(el) : null
      el.innerHTML = html
      el.dataset.lastHtml = html
      if (prevSel) setBlockSelection(el, prevSel.start, prevSel.end)
    }
    return () => onRegisterEl(block.id, null)
  }, [block.id, html, onRegisterEl])

  const cls = [
    'rich-line',
    isHeading(block.type) ? `rich-h rich-h${block.type.slice(1)}` : '',
    block.type === 'QUOTE' ? 'rich-quote-text' : '',
    block.type === 'TASK_DONE' ? 'rich-task-done' : '',
  ].filter(Boolean).join(' ')

  return (
    <div
      ref={ref}
      contentEditable
      suppressContentEditableWarning
      role="textbox"
      aria-multiline="true"
      aria-label={isPrimary ? 'Note text' : `Paragraph ${blockIndex + 1}`}
      spellCheck={spellCheck}
      autoCapitalize={autoCapitalize}
      data-placeholder={placeholder}
      data-testid={isPrimary ? 'editor-body' : `rich-input-${blockIndex}`}
      className={cls}
      onFocus={onFocus}
      onInput={(e) => onInput(e.currentTarget)}
      onKeyUp={(e) => onSelectChange(e.currentTarget)}
      onMouseUp={(e) => onSelectChange(e.currentTarget)}
      onKeyDown={(e) => onKeyDown(e, e.currentTarget)}
      onPaste={(e) => onPaste(e, e.currentTarget)}
    />
  )
}

// ------------------------------------------------------------------ RichMarkdownEditor

export const RichMarkdownEditor = forwardRef<RichEditorHandle, {
  value: string
  onChange: (markdown: string, group?: boolean) => void
  draft: Note
  allNotes: Note[]
  spellCheck: boolean
  autoCapitalize: boolean
  onEditTable: (blockId: string, rows: string[][]) => void
  onToolbarState: (state: RichToolbarState) => void
}>(function RichMarkdownEditor(
  { value, onChange, draft, allNotes, spellCheck, autoCapitalize, onEditTable, onToolbarState },
  ref,
) {
  const [blocks, setBlocks] = useState<RichBlock[]>(() => fromMarkdown(value))
  const [focusedId, setFocusedId] = useState<string>(() => blocks[0]?.id ?? '')
  const [pendingMarks, setPendingMarks] = useState<InlineMark[] | null>(null)
  const [slashIndex, setSlashIndex] = useState(0)
  const [slashDismissedAt, setSlashDismissedAt] = useState(-1)
  const [showTemplates, setShowTemplates] = useState(false)
  const [showSnippets, setShowSnippets] = useState(false)
  const [cursorInfo, setCursorInfo] = useState<{ blockId: string; start: number; end: number }>({ blockId: '', start: 0, end: 0 })

  const blocksRef = useRef(blocks)
  blocksRef.current = blocks
  const focusedIdRef = useRef(focusedId)
  focusedIdRef.current = focusedId
  const pendingMarksRef = useRef(pendingMarks)
  pendingMarksRef.current = pendingMarks
  const emittedQueueRef = useRef<string[]>([value])
  const elMapRef = useRef<Map<string, HTMLElement>>(new Map())
  const pendingFocusRef = useRef<{ id: string; start: number; end?: number } | null>(null)

  const templates = store.useStore((s) => s.templates)

  // Re-parse only when truly external edits mutate value (undo/redo, AI, Quick Math, Focus log, Text Cleanup).
  // Keeping a short queue of emitted values prevents fast concurrent keystrokes from mistaking our own
  // slightly-earlier emitted Markdown for an external edit and unmounting the focused block.
  useEffect(() => {
    const hit = emittedQueueRef.current.lastIndexOf(value)
    if (hit >= 0) {
      emittedQueueRef.current = emittedQueueRef.current.slice(hit)
      return
    }
    emittedQueueRef.current = [value]
    const parsed = fromMarkdown(value)
    setBlocks(parsed)
    if (!parsed.some((b) => b.id === focusedIdRef.current)) {
      setFocusedId(parsed[0]?.id ?? '')
    }
    setPendingMarks(null)
  }, [value])

  const registerEl = useCallback((id: string, el: HTMLElement | null) => {
    if (el) elMapRef.current.set(id, el)
    else elMapRef.current.delete(id)
  }, [])

  // Honor pending focus/selection restoration after React renders block changes.
  useLayoutEffect(() => {
    const req = pendingFocusRef.current
    if (!req) return
    const el = elMapRef.current.get(req.id)
    if (!el) return
    pendingFocusRef.current = null
    el.focus()
    if (el instanceof HTMLTextAreaElement) {
      el.setSelectionRange(req.start, req.end ?? req.start)
    } else {
      setBlockSelection(el, req.start, req.end ?? req.start)
    }
    setCursorInfo({ blockId: req.id, start: req.start, end: req.end ?? req.start })
  }, [blocks, focusedId])

  const commitBlocks = useCallback((next: RichBlock[], focus?: { id: string; start: number; end?: number }, group = true) => {
    const safe = next.length ? next : [makeBlock({ type: 'PARAGRAPH' })]
    blocksRef.current = safe
    setBlocks(safe)
    if (focus) {
      focusedIdRef.current = focus.id
      setFocusedId(focus.id)
      pendingFocusRef.current = focus
      setCursorInfo({ blockId: focus.id, start: focus.start, end: focus.end ?? focus.start })
    } else if (!safe.some((b) => b.id === focusedIdRef.current)) {
      focusedIdRef.current = safe[0].id
      setFocusedId(safe[0].id)
    }
    const md = toMarkdown(safe)
    emittedQueueRef.current.push(md)
    if (emittedQueueRef.current.length > 32) emittedQueueRef.current.shift()
    onChange(md, group)
  }, [onChange])

  const activeBlockIndex = useCallback(() => {
    const idx = blocksRef.current.findIndex((b) => b.id === focusedIdRef.current)
    return idx >= 0 ? idx : 0
  }, [])

  const readActiveSelection = useCallback(() => {
    const idx = activeBlockIndex()
    const block = blocksRef.current[idx]
    if (!block) return { idx: 0, block: makeBlock(), start: 0, end: 0, el: null as HTMLElement | null }
    const el = elMapRef.current.get(block.id) ?? null
    const plainLen = blockPlainText(block).length
    let sel = el && !(el instanceof HTMLTextAreaElement) ? getBlockSelection(el) : null
    if (!sel && el instanceof HTMLTextAreaElement) {
      sel = { start: el.selectionStart, end: el.selectionEnd }
    }
    if (!sel) {
      sel = cursorInfo.blockId === block.id
        ? { start: Math.min(cursorInfo.start, plainLen), end: Math.min(cursorInfo.end, plainLen) }
        : { start: plainLen, end: plainLen }
    }
    return { idx, block, start: Math.min(sel.start, plainLen), end: Math.min(sel.end, plainLen), el }
  }, [activeBlockIndex, cursorInfo])

  // Notify parent toolbar of active block type & inline marks.
  useEffect(() => {
    const idx = blocks.findIndex((b) => b.id === focusedId)
    const b = blocks[idx >= 0 ? idx : 0] ?? makeBlock()
    const isCodeOrSpecial = b.type === 'CODE' || b.type === 'DIVIDER' || b.type === 'TABLE'
    const start = cursorInfo.blockId === b.id ? cursorInfo.start : blockPlainText(b).length
    const end = cursorInfo.blockId === b.id ? cursorInfo.end : start
    const activeMarks = isCodeOrSpecial ? [] : (pendingMarks ?? marksAt(b.spans, start, end))
    const activeLinkUrl = isCodeOrSpecial ? null : linkUrlAt(b.spans, start, end)
    const plain = blockPlainText(b)
    const selectedText = end > start ? plain.slice(start, end) : ''
    onToolbarState({ activeType: b.type, activeMarks, activeLinkUrl, selectedText })
  }, [blocks, focusedId, cursorInfo, pendingMarks, onToolbarState])

  // Track browser selection changes cleanly inside rich blocks.
  useEffect(() => {
    const onSelChange = () => {
      const b = blocksRef.current[activeBlockIndex()]
      if (!b) return
      const el = elMapRef.current.get(b.id)
      if (!el || el instanceof HTMLTextAreaElement || document.activeElement !== el) return
      const sel = getBlockSelection(el)
      if (sel) {
        setCursorInfo((prev) => (prev.blockId === b.id && prev.start === sel.start && prev.end === sel.end ? prev : { blockId: b.id, start: sel.start, end: sel.end }))
      }
    }
    document.addEventListener('selectionchange', onSelChange)
    return () => document.removeEventListener('selectionchange', onSelChange)
  }, [activeBlockIndex])

  // Actions exposed to RichFormattingBar & NoteEditor
  const handleToggleMark = useCallback((mark: InlineMark) => {
    const { idx, block, start, end } = readActiveSelection()
    if (block.type === 'CODE' || block.type === 'DIVIDER' || block.type === 'TABLE') return
    if (start === end) {
      const cur = pendingMarksRef.current ?? marksAt(block.spans, start, end)
      const nextPending = cur.includes(mark) ? cur.filter((m) => m !== mark) : [...cur, mark]
      setPendingMarks(nextPending)
      return
    }
    setPendingMarks(null)
    const nextSpans = toggleMark(block.spans, start, end, mark)
    const next = blocksRef.current.map((b, i) => (i === idx ? { ...b, spans: nextSpans } : b))
    commitBlocks(next, { id: block.id, start, end }, false)
  }, [commitBlocks, readActiveSelection])

  const handleToggleBlock = useCallback((target: BlockType) => {
    const { idx, block, start, end } = readActiveSelection()
    if (target === 'DIVIDER') {
      const divider = makeBlock({ type: 'DIVIDER' })
      const para = makeBlock({ type: 'PARAGRAPH' })
      const next = [...blocksRef.current]
      next.splice(idx + 1, 0, divider, para)
      commitBlocks(next, { id: para.id, start: 0 }, false)
      return
    }
    if (target === 'CODE') {
      const next = [...blocksRef.current]
      if (block.type === 'CODE') {
        const plain = blockPlainText(block)
        const para = { ...block, type: 'PARAGRAPH' as BlockType, language: '', spans: plain ? [{ text: plain, marks: [] }] : [] }
        next[idx] = para
        commitBlocks(next, { id: para.id, start: plain.length }, false)
      } else if (block.type === 'PARAGRAPH') {
        const plain = blockPlainText(block)
        const codeBlock = { ...block, type: 'CODE' as BlockType, language: '', spans: plain ? [{ text: plain, marks: [] }] : [] }
        next[idx] = codeBlock
        commitBlocks(next, { id: codeBlock.id, start: plain.length }, false)
      } else {
        const codeBlock = makeBlock({ type: 'CODE' })
        next.splice(idx + 1, 0, codeBlock)
        commitBlocks(next, { id: codeBlock.id, start: 0 }, false)
      }
      return
    }
    if (block.type === 'DIVIDER' || block.type === 'TABLE' || block.type === 'CODE') {
      const created = makeBlock({ type: target })
      const next = [...blocksRef.current]
      next.splice(idx + 1, 0, created)
      commitBlocks(next, { id: created.id, start: 0 }, false)
      return
    }
    const updated = toggleBlockType(block, target)
    const next = blocksRef.current.map((b, i) => (i === idx ? updated : b))
    commitBlocks(next, { id: updated.id, start, end }, false)
  }, [commitBlocks, readActiveSelection])

  const handleIndent = useCallback((delta: number) => {
    const { idx, block, start, end } = readActiveSelection()
    if (block.type === 'CODE' || block.type === 'DIVIDER' || block.type === 'TABLE') return
    const nextType: BlockType = isListLike(block.type) ? block.type : delta > 0 ? 'BULLET' : block.type
    const nextIndent = Math.max(0, Math.min(MAX_INDENT, block.indent + delta))
    const next = blocksRef.current.map((b, i) => (i === idx ? { ...b, type: nextType, indent: nextIndent } : b))
    commitBlocks(next, { id: block.id, start, end }, false)
  }, [commitBlocks, readActiveSelection])

  const handleInsertTable = useCallback((rows: string[][], blockId?: string | null) => {
    const next = [...blocksRef.current]
    if (blockId) {
      const pos = next.findIndex((b) => b.id === blockId)
      if (pos >= 0) {
        next[pos] = { ...next[pos], rows }
        commitBlocks(next, undefined, false)
        return
      }
    }
    const idx = activeBlockIndex()
    const tableBlock = makeBlock({ type: 'TABLE', rows })
    const para = makeBlock({ type: 'PARAGRAPH' })
    next.splice(idx + 1, 0, tableBlock, para)
    commitBlocks(next, { id: para.id, start: 0 }, false)
  }, [activeBlockIndex, commitBlocks])

  const handleApplyLink = useCallback((url: string | null, label?: string) => {
    const { idx, block, start, end } = readActiveSelection()
    if (block.type === 'CODE' || block.type === 'DIVIDER' || block.type === 'TABLE') return
    const res = applyLink(block.spans, start, end, url, label)
    const next = blocksRef.current.map((b, i) => (i === idx ? { ...b, spans: res.spans } : b))
    commitBlocks(next, { id: block.id, start: res.caret }, false)
  }, [commitBlocks, readActiveSelection])

  const handleInsertNoteLink = useCallback((title: string) => {
    const { idx, block, start, end } = readActiveSelection()
    if (block.type === 'CODE' || block.type === 'DIVIDER' || block.type === 'TABLE') return
    const res = insertNoteLink(block.spans, start, end, title)
    const next = blocksRef.current.map((b, i) => (i === idx ? { ...b, spans: res.spans } : b))
    commitBlocks(next, { id: block.id, start: res.caret }, false)
  }, [commitBlocks, readActiveSelection])

  const handleClearFormatting = useCallback(() => {
    const { idx, block, start, end } = readActiveSelection()
    setPendingMarks(null)
    if (block.type === 'CODE' || block.type === 'DIVIDER' || block.type === 'TABLE') return
    const nextSpans = clearFormatting(block.spans, start, end)
    const updated: RichBlock = start === end
      ? { ...block, type: 'PARAGRAPH', indent: 0, spans: nextSpans }
      : { ...block, spans: nextSpans }
    const next = blocksRef.current.map((b, i) => (i === idx ? updated : b))
    commitBlocks(next, { id: updated.id, start, end }, false)
  }, [commitBlocks, readActiveSelection])

  const insertMarkdownAtCursor = useCallback((mdBlock: string) => {
    const { idx, block, start, end } = readActiveSelection()
    const parsed = fromMarkdown(mdBlock)
    const next = [...blocksRef.current]
    if (block.type === 'PARAGRAPH' && !blockPlainText(block)) {
      next.splice(idx, 1, ...parsed)
      const last = parsed[parsed.length - 1]
      commitBlocks(next, { id: last.id, start: blockPlainText(last).length }, false)
    } else if (parsed.length === 1 && parsed[0].type === 'PARAGRAPH' && block.type !== 'CODE' && block.type !== 'DIVIDER' && block.type !== 'TABLE') {
      const before = sliceSpans(block.spans, 0, start)
      const after = sliceSpans(block.spans, end, blockPlainText(block).length)
      const merged = normalizeSpans([...before, ...parsed[0].spans, ...after])
      next[idx] = { ...block, spans: merged }
      commitBlocks(next, { id: block.id, start: start + blockPlainText(parsed[0]).length }, false)
    } else {
      next.splice(idx + 1, 0, ...parsed)
      const last = parsed[parsed.length - 1]
      commitBlocks(next, { id: last.id, start: blockPlainText(last).length }, false)
    }
  }, [commitBlocks, readActiveSelection])

  useImperativeHandle(ref, () => ({
    toggleMark: handleToggleMark,
    toggleBlock: handleToggleBlock,
    indent: handleIndent,
    insertCodeBlock: () => handleToggleBlock('CODE'),
    insertDivider: () => handleToggleBlock('DIVIDER'),
    insertOrUpdateTable: handleInsertTable,
    applyLink: handleApplyLink,
    insertNoteLink: handleInsertNoteLink,
    clearFormatting: handleClearFormatting,
    focus: () => {
      const b = blocksRef.current[activeBlockIndex()]
      if (b) elMapRef.current.get(b.id)?.focus()
    },
    getSelectionInfo: () => {
      const { block, start, end } = readActiveSelection()
      if (end <= start) return null
      const text = blockPlainText(block).slice(start, end)
      const pos = value.indexOf(text)
      return pos >= 0 ? { start: pos, end: pos + text.length, text } : null
    },
  }), [handleApplyLink, handleClearFormatting, handleIndent, handleInsertNoteLink, handleInsertTable, handleToggleBlock, handleToggleMark, activeBlockIndex, readActiveSelection, value])

  // Active block queries for `[[` links and `/` slash commands
  const activeIdx = blocks.findIndex((b) => b.id === focusedId)
  const activeBlock = blocks[activeIdx >= 0 ? activeIdx : 0]
  const activePlain = activeBlock ? blockPlainText(activeBlock) : ''
  const activeCaret = activeBlock && cursorInfo.blockId === activeBlock.id && cursorInfo.start === cursorInfo.end ? cursorInfo.start : null

  const lq = useMemo(() => (activeBlock && activeBlock.type !== 'CODE' && activeCaret != null ? activeLinkQuery(activePlain, activeCaret) : null), [activeBlock, activePlain, activeCaret])
  const linkedKeys = useMemo(() => linkedTitleKeys(draft), [draft])
  const excludedKeys = useMemo(() => {
    const out = new Set(linkedKeys)
    const self = normalizeTitle(draft.title)
    if (self) out.add(self)
    return out
  }, [linkedKeys, draft.title])
  const linkSugs = useMemo(() => (lq ? linkSuggestions(lq.query, allNotes, draft.id, 6, excludedKeys) : []), [lq, allNotes, draft.id, excludedKeys])
  const typedNorm = lq ? normalizeTitle(lq.query) : ''
  const typedIsSelf = Boolean(typedNorm && normalizeTitle(draft.title) === typedNorm)
  const typedAlreadyLinked = Boolean(typedNorm && linkedKeys.has(typedNorm))

  const sq = useMemo(() => (activeBlock && activeBlock.type !== 'CODE' && activeCaret != null ? slashQuery(activePlain, activeCaret) : null), [activeBlock, activePlain, activeCaret])
  const slashList = useMemo(() => (sq && sq.start !== slashDismissedAt ? matchSlash(sq.query).slice(0, 8) : []), [sq, slashDismissedAt])
  useEffect(() => { setSlashIndex(0) }, [sq?.query])

  const completeLink = (title: string) => {
    if (!activeBlock || !lq || activeCaret == null) return
    if (noteAlreadyLinks(draft, title)) return
    const idx = blocksRef.current.findIndex((b) => b.id === activeBlock.id)
    if (idx < 0) return
    const before = sliceSpans(activeBlock.spans, 0, lq.start)
    const after = sliceSpans(activeBlock.spans, activeCaret, activePlain.length)
    const clean = title.trim()
    const merged = normalizeSpans([...before, { text: clean, marks: [], linkUrl: null, noteLink: clean }, ...after])
    const next = blocksRef.current.map((b, i) => (i === idx ? { ...b, spans: merged } : b))
    commitBlocks(next, { id: activeBlock.id, start: lq.start + clean.length }, false)
  }

  const runSlash = (cmd: SlashCommand) => {
    if (!activeBlock || !sq || activeCaret == null) return
    const idx = blocksRef.current.findIndex((b) => b.id === activeBlock.id)
    if (idx < 0) return
    const before = sliceSpans(activeBlock.spans, 0, sq.start)
    const after = sliceSpans(activeBlock.spans, activeCaret, activePlain.length)
    const stripped = normalizeSpans([...before, ...after])
    const next = blocksRef.current.map((b, i) => (i === idx ? { ...b, spans: stripped } : b))

    const beforePlain = before.map((s) => s.text).join('')
    if (cmd.id === 'heading' || cmd.id === 'checklist' || cmd.id === 'quote') {
      const targetType: BlockType = cmd.id === 'heading' ? 'H2' : cmd.id === 'checklist' ? 'TASK_OPEN' : 'QUOTE'
      if (beforePlain.trim().length > 0) {
        next[idx] = { ...next[idx], spans: normalizeSpans(before) }
        const created = makeBlock({ type: targetType, spans: normalizeSpans(after) })
        next.splice(idx + 1, 0, created)
        commitBlocks(next, { id: created.id, start: 0 }, false)
      } else {
        next[idx] = { ...next[idx], type: targetType, indent: 0 }
        commitBlocks(next, { id: activeBlock.id, start: sq.start }, false)
      }
    } else if (cmd.id === 'divider') {
      commitBlocks(next, undefined, false)
      handleToggleBlock('DIVIDER')
    } else if (cmd.id === 'code') {
      commitBlocks(next, undefined, false)
      handleToggleBlock('CODE')
    } else if (cmd.id === 'table') {
      commitBlocks(next, undefined, false)
      handleInsertTable(blankTable(2, 3))
    } else if (cmd.id === 'template') {
      commitBlocks(next, { id: activeBlock.id, start: sq.start }, false)
      setShowTemplates(true)
    } else if (cmd.id === 'snippet') {
      commitBlocks(next, { id: activeBlock.id, start: sq.start }, false)
      setShowSnippets(true)
    } else {
      const r = applySlash(cmd.id, activePlain, sq.start, activeCaret)
      const inserted = r.text.slice(sq.start, r.cursor)
      const merged = normalizeSpans([...before, { text: inserted, marks: [], linkUrl: null, noteLink: null }, ...after])
      next[idx] = { ...next[idx], spans: merged }
      commitBlocks(next, { id: activeBlock.id, start: sq.start + inserted.length }, false)
    }
  }

  // Handle typing / input inside a contentEditable block
  const handleLineInput = (idx: number, block: RichBlock, el: HTMLElement) => {
    const current = blocksRef.current[idx] ?? block
    const rawText = extractEditableText(el)
    const sel = getBlockSelection(el)
    const caret = sel?.end ?? rawText.length

    // Multi-line programmatic input (e.g., Playwright .fill("line1\nline2") or Markdown paste).
    if (rawText.includes('\n')) {
      const parsed = fromMarkdown(rawText)
      const next = [...blocksRef.current]
      next.splice(idx, 1, ...parsed)
      const last = parsed[parsed.length - 1]
      setPendingMarks(null)
      commitBlocks(next, { id: last.id, start: blockPlainText(last).length }, true)
      return
    }

    // Live Markdown shortcut at the start of a paragraph (e.g., "## ", "- ", "1. ", "[] ", "> ", "---").
    if (current.type === 'PARAGRAPH') {
      const shortcut = detectBlockShortcut(rawText)
      if (shortcut) {
        const next = [...blocksRef.current]
        if (shortcut.type === 'DIVIDER') {
          const para = makeBlock({ type: 'PARAGRAPH' })
          next[idx] = { ...current, type: 'DIVIDER', spans: [] }
          next.splice(idx + 1, 0, para)
          setPendingMarks(null)
          commitBlocks(next, { id: para.id, start: 0 }, false)
        } else {
          const restSpans = parseInlineSpans(shortcut.rest)
          const restHtml = spansToHtml(restSpans)
          const restLen = restSpans.map((s) => s.text).join('').length
          // Update DOM synchronously so rapid follow-up keystrokes never see the shortcut prefix.
          el.innerHTML = restHtml
          el.dataset.lastHtml = restHtml
          setBlockSelection(el, restLen, restLen)
          const updated: RichBlock = { ...current, type: shortcut.type, spans: restSpans }
          next[idx] = updated
          setPendingMarks(null)
          pendingFocusRef.current = null
          setCursorInfo({ blockId: updated.id, start: restLen, end: restLen })
          commitBlocks(next, undefined, false)
        }
        return
      }
    }

    let nextSpans = domInlineToSpans(el)
    if (pendingMarksRef.current !== null) {
      nextSpans = applyPlainTextDiff(current.spans, blockPlainText(current), rawText, pendingMarksRef.current)
      setPendingMarks(null)
      const next = blocksRef.current.map((b, i) => (i === idx ? { ...b, spans: nextSpans } : b))
      commitBlocks(next, { id: current.id, start: caret }, true)
      return
    }

    el.dataset.lastHtml = spansToHtml(nextSpans)
    setCursorInfo({ blockId: current.id, start: sel?.start ?? caret, end: caret })
    const next = blocksRef.current.map((b, i) => (i === idx ? { ...b, spans: nextSpans } : b))
    commitBlocks(next, undefined, true)
  }

  const handleLineKeyDown = (idx: number, block: RichBlock, e: ReactKeyboardEvent<HTMLElement>, el: HTMLElement) => {
    const current = blocksRef.current[idx] ?? block
    // 1. Slash menu navigation
    if (slashList.length && sq) {
      if (e.key === 'ArrowDown') { e.preventDefault(); setSlashIndex((i) => (i + 1) % slashList.length); return }
      if (e.key === 'ArrowUp') { e.preventDefault(); setSlashIndex((i) => (i - 1 + slashList.length) % slashList.length); return }
      if (e.key === 'Enter' || e.key === 'Tab') { e.preventDefault(); runSlash(slashList[Math.min(slashIndex, slashList.length - 1)]); return }
      if (e.key === 'Escape') { e.preventDefault(); e.stopPropagation(); setSlashDismissedAt(sq.start); return }
    }
    // 2. Link autocomplete navigation
    if (linkSugs.length && lq && (e.key === 'Tab' || e.key === 'Enter')) {
      e.preventDefault()
      completeLink(linkSugs[0].title)
      return
    }
    // 3. Rich text keyboard shortcuts
    const mod = e.ctrlKey || e.metaKey
    if (mod && !e.altKey) {
      const k = e.key.toLowerCase()
      if (k === 'b' && !e.shiftKey) { e.preventDefault(); handleToggleMark('BOLD'); return }
      if (k === 'i' && !e.shiftKey) { e.preventDefault(); handleToggleMark('ITALIC'); return }
      if (k === 'u' && !e.shiftKey) { e.preventDefault(); handleToggleMark('UNDERLINE'); return }
      if (k === 'e' && !e.shiftKey) { e.preventDefault(); handleToggleMark('CODE'); return }
      if (k === 'x' && e.shiftKey) { e.preventDefault(); handleToggleMark('STRIKE'); return }
      if (k === 'h' && e.shiftKey) { e.preventDefault(); handleToggleMark('HIGHLIGHT'); return }
    }
    // 4. Tab / Shift+Tab indents lists
    if (e.key === 'Tab' && isListLike(current.type)) {
      e.preventDefault()
      handleIndent(e.shiftKey ? -1 : 1)
      return
    }
    // 5. Enter splits block cleanly (or exits empty list/quote/heading)
    if (e.key === 'Enter' && !e.shiftKey) {
      e.preventDefault()
      const sel = getBlockSelection(el)
      const at = sel?.start ?? blockPlainText(current).length
      // Sync any uncommitted inline edits before splitting
      const currentBlock: RichBlock = { ...current, spans: domInlineToSpans(el) }
      const split = splitBlock(currentBlock, at)
      const next = [...blocksRef.current]
      next.splice(idx, 1, ...split)
      const target = split[split.length - 1]
      setPendingMarks(null)
      commitBlocks(next, { id: target.id, start: 0 }, false)
      return
    }
    // 6. Backspace at offset 0 outdents, converts to paragraph, or merges with previous block
    if (e.key === 'Backspace') {
      const sel = getBlockSelection(el)
      if (sel && sel.start === 0 && sel.end === 0) {
        if (current.indent > 0) {
          e.preventDefault()
          handleIndent(-1)
          return
        }
        if (current.type !== 'PARAGRAPH') {
          e.preventDefault()
          const next = blocksRef.current.map((b, i) => (i === idx ? { ...b, type: 'PARAGRAPH' as BlockType, indent: 0 } : b))
          commitBlocks(next, { id: current.id, start: 0 }, false)
          return
        }
        if (idx > 0) {
          e.preventDefault()
          const prev = blocksRef.current[idx - 1]
          const next = [...blocksRef.current]
          if (prev.type !== 'CODE' && prev.type !== 'DIVIDER' && prev.type !== 'TABLE') {
            const currentBlock: RichBlock = { ...current, spans: domInlineToSpans(el) }
            const { block: merged, caret } = mergeBlocks(prev, currentBlock)
            next.splice(idx - 1, 2, merged)
            commitBlocks(next, { id: merged.id, start: caret }, false)
          } else {
            next.splice(idx - 1, 1)
            commitBlocks(next, { id: current.id, start: 0 }, false)
          }
          return
        }
      }
    }
    // 7. ArrowUp / ArrowDown across blocks
    if (e.key === 'ArrowUp' && idx > 0) {
      const sel = getBlockSelection(el)
      if (sel && sel.start === 0 && sel.end === 0) {
        e.preventDefault()
        for (let p = idx - 1; p >= 0; p--) {
          const prev = blocksRef.current[p]
          if (prev.type !== 'DIVIDER' && prev.type !== 'TABLE') {
            focusedIdRef.current = prev.id
            setFocusedId(prev.id)
            const prevEl = elMapRef.current.get(prev.id)
            if (prevEl) {
              prevEl.focus()
              const len = blockPlainText(prev).length
              if (prevEl instanceof HTMLTextAreaElement) prevEl.setSelectionRange(len, len)
              else setBlockSelection(prevEl, len)
            }
            break
          }
        }
      }
    } else if (e.key === 'ArrowDown' && idx < blocksRef.current.length - 1) {
      const sel = getBlockSelection(el)
      const len = blockPlainText(current).length
      if (sel && sel.start === len && sel.end === len) {
        e.preventDefault()
        for (let n = idx + 1; n < blocksRef.current.length; n++) {
          const nxt = blocksRef.current[n]
          if (nxt.type !== 'DIVIDER' && nxt.type !== 'TABLE') {
            focusedIdRef.current = nxt.id
            setFocusedId(nxt.id)
            const nextEl = elMapRef.current.get(nxt.id)
            if (nextEl) {
              nextEl.focus()
              if (nextEl instanceof HTMLTextAreaElement) nextEl.setSelectionRange(0, 0)
              else setBlockSelection(nextEl, 0)
            }
            break
          }
        }
      }
    }
  }

  // Rich HTML + Markdown paste handler
  const handleLinePaste = (idx: number, block: RichBlock, e: ClipboardEvent<HTMLElement>, el: HTMLElement) => {
    const current = blocksRef.current[idx] ?? block
    const html = e.clipboardData.getData('text/html')
    const plain = e.clipboardData.getData('text/plain')
    if (!html && !plain) return
    e.preventDefault()
    const sel = getBlockSelection(el)
    const start = sel?.start ?? blockPlainText(current).length
    const end = sel?.end ?? start

    let pastedBlocks: RichBlock[] = []
    if (html && /<(h[1-6]|strong|b|em|i|u|del|s|mark|code|pre|a|ul|ol|blockquote|table|hr)\b/i.test(html)) {
      pastedBlocks = htmlToBlocks(html)
    }
    if (!pastedBlocks.length && plain) {
      pastedBlocks = fromMarkdown(plain)
    }
    if (!pastedBlocks.length) return

    const next = [...blocksRef.current]
    if (pastedBlocks.length === 1 && pastedBlocks[0].type === 'PARAGRAPH') {
      const before = sliceSpans(current.spans, 0, start)
      const after = sliceSpans(current.spans, end, blockPlainText(current).length)
      const merged = normalizeSpans([...before, ...pastedBlocks[0].spans, ...after])
      next[idx] = { ...current, spans: merged }
      commitBlocks(next, { id: current.id, start: start + blockPlainText(pastedBlocks[0]).length }, false)
    } else if (current.type === 'PARAGRAPH' && !blockPlainText(current)) {
      next.splice(idx, 1, ...pastedBlocks)
      const last = pastedBlocks[pastedBlocks.length - 1]
      commitBlocks(next, { id: last.id, start: blockPlainText(last).length }, false)
    } else {
      const before = sliceSpans(current.spans, 0, start)
      const after = sliceSpans(current.spans, end, blockPlainText(current).length)
      const first = pastedBlocks[0]
      const tail = pastedBlocks[pastedBlocks.length - 1]
      const spliced: RichBlock[] = []
      if (before.length && first.type === 'PARAGRAPH') {
        spliced.push({ ...current, spans: normalizeSpans([...before, ...first.spans]) })
        spliced.push(...pastedBlocks.slice(1))
      } else {
        if (before.length) spliced.push({ ...current, spans: before })
        spliced.push(...pastedBlocks)
      }
      if (after.length) {
        if (tail.type === 'PARAGRAPH') {
          spliced[spliced.length - 1] = { ...spliced[spliced.length - 1], spans: normalizeSpans([...spliced[spliced.length - 1].spans, ...after]) }
        } else {
          spliced.push(makeBlock({ type: 'PARAGRAPH', spans: after }))
        }
      }
      next.splice(idx, 1, ...spliced)
      const last = spliced[spliced.length - 1]
      commitBlocks(next, { id: last.id, start: blockPlainText(last).length }, false)
    }
  }

  const removeBlock = (blockId: string) => {
    const idx = blocksRef.current.findIndex((b) => b.id === blockId)
    if (idx < 0) return
    const next = blocksRef.current.filter((b) => b.id !== blockId)
    if (!next.length) {
      const fresh = makeBlock({ type: 'PARAGRAPH' })
      commitBlocks([fresh], { id: fresh.id, start: 0 }, false)
    } else {
      const target = next[Math.max(0, idx - 1)]
      commitBlocks(next, { id: target.id, start: blockPlainText(target).length }, false)
    }
  }

  return (
    <div className="rich-editor" data-testid="rich-editor">
      {blocks.map((block, idx) => {
        const isPrimary = block.id === focusedId || (!blocks.some((b) => b.id === focusedId) && idx === 0)
        if (block.type === 'DIVIDER') {
          return (
            <div key={block.id} className="rich-divider-row" data-testid={`rich-block-${idx}`}>
              <hr />
              <button type="button" className="icon-btn sm" aria-label="Remove divider" onClick={() => removeBlock(block.id)}>
                <Icon name="close" size={16} />
              </button>
            </div>
          )
        }
        if (block.type === 'TABLE') {
          return (
            <div key={block.id} className="rich-table-card" data-testid={`rich-block-${idx}`}>
              <div className="rich-table-head">
                <span className="small muted">Table</span>
                <div className="row" style={{ gap: 4 }}>
                  <button type="button" className="btn text sm" data-testid={`rich-edit-table-${idx}`} onClick={() => onEditTable(block.id, block.rows)}>
                    <Icon name="edit" size={15} /><span>Edit table</span>
                  </button>
                  <button type="button" className="icon-btn sm" aria-label="Remove table" onClick={() => removeBlock(block.id)}>
                    <Icon name="close" size={16} />
                  </button>
                </div>
              </div>
              <div className="md-table-wrap" data-testid="md-table">
                <table className="md-table">
                  <thead><tr>{(block.rows[0] ?? []).map((c, j) => <th key={j}><Inline text={c} plain /></th>)}</tr></thead>
                  <tbody>{block.rows.slice(1).map((r, ri) => <tr key={ri}>{r.map((c, j) => <td key={j}><Inline text={c} plain /></td>)}</tr>)}</tbody>
                </table>
              </div>
            </div>
          )
        }
        if (block.type === 'CODE') {
          const code = blockPlainText(block)
          return (
            <div key={block.id} className="rich-code-card" data-testid={`rich-block-${idx}`}>
              <div className="rich-code-head">
                <input
                  className="rich-code-lang"
                  value={block.language}
                  placeholder="language (optional)"
                  aria-label="Code language"
                  onChange={(e) => {
                    const lang = e.target.value.replace(/\n/g, '').slice(0, 24)
                    commitBlocks(blocksRef.current.map((b, i) => (i === idx ? { ...b, language: lang } : b)), undefined, true)
                  }}
                />
                <button type="button" className="icon-btn sm" aria-label="Remove code block" onClick={() => removeBlock(block.id)}>
                  <Icon name="close" size={16} />
                </button>
              </div>
              <textarea
                ref={(el) => registerEl(block.id, el)}
                className="rich-code-textarea"
                rows={Math.max(2, code.split('\n').length)}
                value={code}
                placeholder="Write or paste code…"
                aria-label="Code block"
                data-testid={isPrimary ? 'editor-body' : `rich-input-${idx}`}
                onFocus={() => setFocusedId(block.id)}
                onChange={(e) => {
                  const v = e.target.value
                  commitBlocks(blocksRef.current.map((b, i) => (i === idx ? { ...b, spans: v ? [{ text: v, marks: [] }] : [] } : b)), undefined, true)
                }}
              />
            </div>
          )
        }

        const placeholder = idx === 0 && blocks.length === 1 && !blockPlainText(block)
          ? 'Start writing…  ·  [[ to link a note, / for tools'
          : isHeading(block.type)
            ? `Heading ${block.type.slice(1)}`
            : block.type === 'QUOTE'
              ? 'Quote'
              : isTask(block.type)
                ? 'Task'
                : isListLike(block.type)
                  ? 'List item'
                  : ''

        const rowClass = block.type === 'QUOTE'
          ? 'rich-quote'
          : (block.type === 'BULLET' || block.type === 'NUMBERED')
            ? 'rich-list-row'
            : isTask(block.type)
              ? 'rich-list-row rich-task-row'
              : 'rich-para-row'
        const rowStyle = (block.type === 'BULLET' || block.type === 'NUMBERED' || isTask(block.type))
          ? { paddingInlineStart: `${block.indent * 22}px` }
          : undefined

        // Unified wrapper + keyed RichEditableLine keeps the DOM contentEditable mounted across
        // live block conversions (e.g. typing "- " or "## "), preventing focus/keystroke drops.
        return (
          <div key={block.id} className={rowClass} style={rowStyle} data-testid={`rich-block-${idx}`}>
            {block.type === 'BULLET' && <span key="marker" className="rich-marker" aria-hidden="true">•</span>}
            {block.type === 'NUMBERED' && <span key="marker" className="rich-marker" aria-hidden="true">{displayNumberAt(blocks, idx)}.</span>}
            {isTask(block.type) && (
              <input
                key="check"
                type="checkbox"
                checked={block.type === 'TASK_DONE'}
                aria-label={block.type === 'TASK_DONE' ? 'Mark task open' : 'Mark task done'}
                data-testid={`rich-task-check-${idx}`}
                onChange={(e) => {
                  const nextType: BlockType = e.target.checked ? 'TASK_DONE' : 'TASK_OPEN'
                  commitBlocks(blocksRef.current.map((b, i) => (i === idx ? { ...b, type: nextType } : b)), undefined, false)
                }}
              />
            )}
            <RichEditableLine
              key="edit"
              block={block}
              placeholder={placeholder}
              isPrimary={isPrimary}
              spellCheck={spellCheck}
              autoCapitalize={autoCapitalize ? 'sentences' : 'off'}
              blockIndex={idx}
              onRegisterEl={registerEl}
              onFocus={() => { setFocusedId(block.id); setPendingMarks(null) }}
              onInput={(el) => handleLineInput(idx, block, el)}
              onSelectChange={(el) => {
                const sel = getBlockSelection(el)
                if (sel) setCursorInfo({ blockId: block.id, start: sel.start, end: sel.end })
              }}
              onKeyDown={(e, el) => handleLineKeyDown(idx, block, e, el)}
              onPaste={(e, el) => handleLinePaste(idx, block, e, el)}
            />
          </div>
        )
      })}

      {/* Clicking blank space below focuses or appends a trailing paragraph */}
      <div
        className="rich-tail-pad"
        onClick={() => {
          const last = blocksRef.current[blocksRef.current.length - 1]
          if (last && last.type === 'PARAGRAPH') {
            setFocusedId(last.id)
            const el = elMapRef.current.get(last.id)
            if (el) { el.focus(); setBlockSelection(el, blockPlainText(last).length) }
          } else {
            const para = makeBlock({ type: 'PARAGRAPH' })
            commitBlocks([...blocksRef.current, para], { id: para.id, start: 0 }, false)
          }
        }}
      />

      {slashList.length > 0 && (
        <div className="suggest slash-menu" role="listbox" aria-label="Insert" data-testid="slash-menu">
          {slashList.map((c, i) => (
            <button key={c.id} type="button" role="option" aria-selected={i === slashIndex} className={i === slashIndex ? 'on' : ''} onMouseDown={(e) => { e.preventDefault(); runSlash(c) }}>
              <span>{c.label}</span>
              <span className="muted small" style={{ marginLeft: 'auto', paddingLeft: 12 }}>{c.id === 'date' ? formatDay(Date.now()) : c.hint}</span>
            </button>
          ))}
        </div>
      )}

      {!slashList.length && lq && (linkSugs.length > 0 || typedAlreadyLinked || typedIsSelf) && (
        <div className="suggest" role="listbox" aria-label="Link to a note" data-testid="link-suggestions">
          {typedIsSelf && <div className="muted small" style={{ padding: '6px 12px' }} data-testid="link-already-linked">This is the current note</div>}
          {!typedIsSelf && typedAlreadyLinked && <div className="muted small" style={{ padding: '6px 12px' }} data-testid="link-already-linked">Already linked</div>}
          {linkSugs.map((n, i) => (
            <button key={n.id} type="button" className={i === 0 ? 'on' : ''} onMouseDown={(e) => { e.preventDefault(); completeLink(n.title) }}>
              {n.title}
            </button>
          ))}
        </div>
      )}

      {showTemplates && (
        <Dialog title="Insert a template" onClose={() => setShowTemplates(false)} testId="slash-templates">
          <ul className="plain-list">
            {templates.map((t) => (
              <li key={t.id}>
                <button type="button" className="btn text" style={{ width: '100%', justifyContent: 'flex-start' }} onClick={() => {
                  const items = (() => { try { return (JSON.parse(t.defaultChecklistJson || '[]') as { text?: string }[]).map((x) => `- [ ] ${x.text ?? ''}`) } catch { return [] } })()
                  const block = [t.defaultBody.trim(), ...items].filter(Boolean).join('\n')
                  insertMarkdownAtCursor(block)
                  setShowTemplates(false)
                }}>{t.name}</button>
              </li>
            ))}
          </ul>
        </Dialog>
      )}

      {showSnippets && (
        <SlashSnippetDialog
          onPick={(snippet) => {
            insertMarkdownAtCursor(snippet.body)
            setShowSnippets(false)
          }}
          onClose={() => setShowSnippets(false)}
        />
      )}
    </div>
  )
})

// ------------------------------------------------------------------ Insert / Edit Link Dialog

export function RichLinkDialog({
  initialLabel,
  initialUrl,
  onApply,
  onClose,
}: {
  initialLabel: string
  initialUrl: string | null
  onApply: (url: string | null, label?: string) => void
  onClose: () => void
}) {
  const [label, setLabel] = useState(initialLabel)
  const [url, setUrl] = useState(initialUrl ?? '')
  const normalizedUrl = useMemo(() => {
    const t = url.trim()
    if (!t) return ''
    if (/^(https?:\/\/|mailto:)/i.test(t)) return t
    if (t.includes('@') && !/\s/.test(t)) return `mailto:${t}`
    return `https://${t}`
  }, [url])
  const valid = isSafeLinkUrl(normalizedUrl)

  return (
    <Dialog
      title={initialUrl ? 'Edit link' : 'Insert link'}
      onClose={onClose}
      testId="rich-link-dialog"
      footer={
        <>
          {initialUrl && <button type="button" className="btn text" data-testid="rich-link-remove" onClick={() => onApply(null)}>Remove</button>}
          <button type="button" className="btn text" onClick={onClose}>Cancel</button>
          <button type="button" className="btn primary" disabled={!valid} data-testid="rich-link-save" onClick={() => onApply(normalizedUrl, label.trim() || undefined)}>Apply</button>
        </>
      }
    >
      <label className="field"><span>Display text</span><input className="input" autoFocus value={label} onChange={(e) => setLabel(e.target.value)} placeholder="Link label" data-testid="rich-link-label" /></label>
      <label className="field"><span>URL</span><input className="input" value={url} onChange={(e) => setUrl(e.target.value)} placeholder="https://example.com" data-testid="rich-link-url" /></label>
    </Dialog>
  )
}

export function RichNoteLinkDialog({
  allNotes,
  draft,
  onPick,
  onClose,
}: {
  allNotes: Note[]
  draft: Note
  onPick: (title: string) => void
  onClose: () => void
}) {
  const [query, setQuery] = useState('')
  const excluded = useMemo(() => {
    const s = new Set(linkedTitleKeys(draft))
    const self = normalizeTitle(draft.title)
    if (self) s.add(self)
    return s
  }, [draft])
  const matches = useMemo(() => linkSuggestions(query, allNotes, draft.id, 8, excluded), [query, allNotes, draft.id, excluded])

  return (
    <Dialog title="Link to a note" onClose={onClose} testId="rich-note-link-dialog" footer={<button type="button" className="btn text" onClick={onClose}>Close</button>}>
      <input className="input" autoFocus placeholder="Search notes…" aria-label="Search notes" value={query} onChange={(e) => setQuery(e.target.value)} style={{ width: '100%', marginBottom: 10 }} />
      {matches.length === 0 ? <p className="muted small">No unlinked notes match.</p> : (
        <ul className="plain-list">
          {matches.slice(0, 8).map((n) => (
            <li key={n.id}>
              <button type="button" className="btn text" style={{ width: '100%', justifyContent: 'flex-start' }} onClick={() => onPick(n.title)}>
                <Icon name="link" size={16} /><span>{n.title}</span>
              </button>
            </li>
          ))}
        </ul>
      )}
    </Dialog>
  )
}
