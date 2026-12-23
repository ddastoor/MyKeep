// Unified WYSIWYG Rich-Text Markdown Editor for Web, mirrored 1:1 with Android's RichMarkdownEditor.kt.
// Uses a SINGLE contentEditable document surface so native drag-selection, Select All (Ctrl/Cmd+A),
// cross-block Delete/Backspace/Cut/Paste, and multi-block formatting work seamlessly across all blocks,
// while automatically serializing to clean canonical Markdown in Note.body.
import {
  forwardRef, useCallback, useEffect, useImperativeHandle, useLayoutEffect, useMemo, useRef, useState,
  type ClipboardEvent, type FormEvent, type KeyboardEvent as ReactKeyboardEvent, type MouseEvent as ReactMouseEvent,
} from 'react'
import * as store from '../store'
import { type Note } from '../model'
import { activeLinkQuery, linkedTitleKeys, linkSuggestions, normalizeTitle, noteAlreadyLinks } from '../domain/notes'
import { applySlash, formatDay, matchSlash, slashQuery, type SlashCommand } from '../domain/capture'
import { blankTable, findMatches, type FindOptions } from '../domain/editing'
import {
  applyLink, applyPlainTextDiff, blockPlainText, blocksToEditorHtml, clearFormattingAcrossSelection,
  deleteAcrossSelection, detectBlockShortcut, domEditorToBlocks, extractSelectedPlainText, fromMarkdown,
  htmlToBlocks, indentAcrossSelection, insertNoteLink, isCollapsedRange, isListLike, isSafeLinkUrl,
  linkUrlAt, makeBlock, marksAcrossSelection, mergeBlocks, normalizeDocRange, normalizeSpans,
  parseInlineSpans, sliceSpans, splitBlock, toggleBlockTypeAcrossSelection, toggleMarkAcrossSelection,
  toMarkdown, type BlockType, type InlineMark, type RichBlock, type RichDocRange,
} from '../domain/richMarkdown'
import { Dialog } from './common'
import { Icon } from './Icon'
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

// ------------------------------------------------------------------ Unified DOM selection helpers

function getBlockElements(docEl: HTMLElement): HTMLElement[] {
  return Array.from(docEl.children).filter((c): c is HTMLElement => c instanceof HTMLElement && c.hasAttribute('data-block-type'))
}

function getBlockEditableRoot(blockEl: HTMLElement): HTMLElement | null {
  const t = blockEl.getAttribute('data-block-type')
  if (t === 'DIVIDER' || t === 'TABLE') return null
  if (t === 'TASK_OPEN' || t === 'TASK_DONE') {
    return (blockEl.querySelector(':scope > .rich-line') as HTMLElement | null) ?? blockEl
  }
  if (t === 'CODE') {
    return (blockEl.querySelector(':scope > .rich-code-pre') as HTMLElement | null) ?? blockEl
  }
  return blockEl
}

function measureOffsetInRoot(editRoot: HTMLElement, container: Node, offset: number, isCode: boolean): number {
  if (!editRoot.contains(container)) return 0
  let total = 0
  let done = false

  const walk = (node: Node) => {
    if (done) return
    if (node === container) {
      if (node.nodeType === Node.TEXT_NODE) {
        const raw = (node.textContent ?? '').slice(0, offset).replace(/\u00a0/g, ' ').replace(/\u200b/g, '')
        total += raw.length
        done = true
        return
      }
      const children = Array.from(node.childNodes)
      for (let i = 0; i < Math.min(offset, children.length); i++) {
        walk(children[i])
        if (done) return
      }
      done = true
      return
    }
    if (node.nodeType === Node.TEXT_NODE) {
      total += (node.textContent ?? '').replace(/\u00a0/g, ' ').replace(/\u200b/g, '').length
      return
    }
    if (node.nodeType === Node.ELEMENT_NODE) {
      const el = node as HTMLElement
      const tag = el.tagName.toLowerCase()
      if (tag === 'br') {
        if (isCode && !(el.parentNode === editRoot && editRoot.childNodes.length === 1)) total += 1
        return
      }
      for (const child of Array.from(node.childNodes)) {
        walk(child)
        if (done) return
      }
    }
  }

  walk(editRoot)
  return total
}

function getDocSelection(docEl: HTMLElement, blocks: RichBlock[]): RichDocRange | null {
  const sel = window.getSelection()
  if (!sel || sel.rangeCount === 0 || !blocks.length) return null
  const range = sel.getRangeAt(0)
  if (!docEl.contains(range.startContainer) || !docEl.contains(range.endContainer)) return null

  const blockEls = getBlockElements(docEl)
  if (!blockEls.length) {
    // Unstructured DOM (e.g. immediately after Playwright .fill())
    const len = blockPlainText(blocks[blocks.length - 1]).length
    return { startBlock: blocks.length - 1, startOffset: len, endBlock: blocks.length - 1, endOffset: len }
  }

  const resolvePoint = (container: Node, offset: number, isEnd: boolean): { block: number; offset: number } => {
    if (container === docEl) {
      if (offset <= 0) return { block: 0, offset: 0 }
      if (offset >= docEl.childNodes.length) {
        const lastIdx = Math.min(blocks.length - 1, blockEls.length - 1)
        return { block: lastIdx, offset: blockPlainText(blocks[lastIdx]).length }
      }
      const targetNode = docEl.childNodes[offset]
      const bi = blockEls.indexOf(targetNode as HTMLElement)
      if (bi >= 0 && bi < blocks.length) return { block: bi, offset: 0 }
      const lastIdx = Math.min(blocks.length - 1, Math.max(0, offset - 1))
      return { block: lastIdx, offset: blockPlainText(blocks[lastIdx]).length }
    }

    let cur: Node | null = container
    while (cur && cur.parentNode !== docEl) cur = cur.parentNode
    const bi = cur ? blockEls.indexOf(cur as HTMLElement) : -1
    if (bi < 0 || bi >= blocks.length) {
      return isEnd
        ? { block: blocks.length - 1, offset: blockPlainText(blocks[blocks.length - 1]).length }
        : { block: 0, offset: 0 }
    }

    const bEl = blockEls[bi]
    const b = blocks[bi]
    const plainLen = blockPlainText(b).length
    const editRoot = getBlockEditableRoot(bEl)
    if (!editRoot) {
      return { block: bi, offset: isEnd ? plainLen : 0 }
    }
    if (editRoot.contains(container)) {
      const m = measureOffsetInRoot(editRoot, container, offset, b.type === 'CODE')
      return { block: bi, offset: Math.max(0, Math.min(m, plainLen)) }
    }
    // Container is inside blockEl outside editRoot (e.g. task box or code head)
    const cmp = editRoot.compareDocumentPosition(container)
    if (cmp & Node.DOCUMENT_POSITION_PRECEDING) return { block: bi, offset: 0 }
    return { block: bi, offset: plainLen }
  }

  const s = resolvePoint(range.startContainer, range.startOffset, false)
  const e = resolvePoint(range.endContainer, range.endOffset, true)
  return normalizeDocRange(blocks, { startBlock: s.block, startOffset: s.offset, endBlock: e.block, endOffset: e.offset })
}

function locateOffsetInRoot(editRoot: HTMLElement, target: number, isCode: boolean): { node: Node; offset: number } {
  let pos = 0
  let result: { node: Node; offset: number } | null = null
  let lastText: { node: Text; len: number } | null = null

  const walk = (node: Node) => {
    if (result) return
    if (node.nodeType === Node.TEXT_NODE) {
      const len = (node.textContent ?? '').length
      lastText = { node: node as Text, len }
      if (target <= pos + len) {
        result = { node, offset: Math.max(0, target - pos) }
        return
      }
      pos += len
      return
    }
    if (node.nodeType === Node.ELEMENT_NODE) {
      const tag = (node as HTMLElement).tagName.toLowerCase()
      if (tag === 'br') {
        if (isCode) {
          if (target <= pos) {
            const idx = Array.from(node.parentNode?.childNodes ?? []).indexOf(node as ChildNode)
            result = { node: node.parentNode ?? editRoot, offset: Math.max(0, idx) }
            return
          }
          pos += 1
        }
        return
      }
      for (const child of Array.from(node.childNodes)) {
        walk(child)
        if (result) return
      }
    }
  }

  walk(editRoot)
  if (result) return result
  if (lastText) return { node: (lastText as { node: Text; len: number }).node, offset: (lastText as { node: Text; len: number }).len }
  return { node: editRoot, offset: 0 }
}

function setDocSelection(docEl: HTMLElement, blocks: RichBlock[], raw: RichDocRange) {
  const sel = window.getSelection()
  if (!sel || !blocks.length) return
  const r = normalizeDocRange(blocks, raw)
  const blockEls = getBlockElements(docEl)
  if (!blockEls.length) return

  const sEl = blockEls[Math.min(r.startBlock, blockEls.length - 1)]
  const eEl = blockEls[Math.min(r.endBlock, blockEls.length - 1)]
  const sRoot = getBlockEditableRoot(sEl)
  const eRoot = getBlockEditableRoot(eEl)

  const startPt = sRoot
    ? locateOffsetInRoot(sRoot, r.startOffset, blocks[r.startBlock]?.type === 'CODE')
    : { node: docEl, offset: Math.min(r.startBlock, docEl.childNodes.length) }
  const endPt = eRoot
    ? locateOffsetInRoot(eRoot, r.endOffset, blocks[r.endBlock]?.type === 'CODE')
    : { node: docEl, offset: Math.min(r.endBlock + 1, docEl.childNodes.length) }

  const domRange = document.createRange()
  try {
    domRange.setStart(startPt.node, startPt.offset)
    domRange.setEnd(endPt.node, endPt.offset)
    sel.removeAllRanges()
    sel.addRange(domRange)
  } catch { /* element may be detached during unmount */ }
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
  findHighlight?: { query: string; opts: FindOptions; activeIndex: number; startIndex: number } | null
}>(function RichMarkdownEditor(
  { value, onChange, draft, allNotes, spellCheck, autoCapitalize, onEditTable, onToolbarState, findHighlight },
  ref,
) {
  const [blocks, setBlocks] = useState<RichBlock[]>(() => fromMarkdown(value))
  const [docRange, setDocRange] = useState<RichDocRange>({ startBlock: 0, startOffset: 0, endBlock: 0, endOffset: 0 })
  const [pendingMarks, setPendingMarks] = useState<InlineMark[] | null>(null)
  const [slashIndex, setSlashIndex] = useState(0)
  const [slashDismissedAt, setSlashDismissedAt] = useState(-1)
  const [showTemplates, setShowTemplates] = useState(false)
  const [showSnippets, setShowSnippets] = useState(false)

  const docRef = useRef<HTMLDivElement>(null)
  const blocksRef = useRef(blocks)
  blocksRef.current = blocks
  const rangeRef = useRef<RichDocRange>(docRange)
  rangeRef.current = docRange
  const pendingMarksRef = useRef(pendingMarks)
  pendingMarksRef.current = pendingMarks
  const emittedQueueRef = useRef<string[]>([value])
  const lastHtmlRef = useRef<string>('')

  const templates = store.useStore((s) => s.templates)

  const applyDomSync = useCallback((nextBlocks: RichBlock[], nextRange?: RichDocRange | null, focusDoc = false) => {
    const el = docRef.current
    if (!el) return
    const html = blocksToEditorHtml(nextBlocks)
    if (el.innerHTML !== html) {
      el.innerHTML = html
    }
    lastHtmlRef.current = html
    if (focusDoc && document.activeElement !== el) {
      el.focus()
    }
    if (nextRange && (focusDoc || document.activeElement === el)) {
      setDocSelection(el, nextBlocks, nextRange)
    }
  }, [])

  // Initial mount DOM hydration
  useLayoutEffect(() => {
    const el = docRef.current
    if (!el) return
    const html = blocksToEditorHtml(blocksRef.current)
    if (lastHtmlRef.current !== html) {
      el.innerHTML = html
      lastHtmlRef.current = html
    }
  }, [])

  // Non-mutating in-note find highlights via CSS Custom Highlight API + active block scroll.
  useLayoutEffect(() => {
    const docEl = docRef.current
    const cssHighlights = (globalThis as unknown as { CSS?: { highlights?: Map<string, unknown> } }).CSS?.highlights
    const HighlightCtor = (globalThis as unknown as { Highlight?: new (...ranges: Range[]) => unknown }).Highlight
    const clearHighlights = () => {
      try {
        cssHighlights?.delete('mykeep-find')
        cssHighlights?.delete('mykeep-find-active')
      } catch { /* ignore */ }
      if (docEl) {
        docEl.querySelectorAll('[data-find-active-block]').forEach((n) => n.removeAttribute('data-find-active-block'))
      }
    }
    clearHighlights()
    if (!docEl || !findHighlight?.query) return () => clearHighlights()

    const allRanges: Range[] = []
    const activeRanges: Range[] = []
    let globalCursor = findHighlight.startIndex
    let activeRange: Range | null = null
    let activeBlockEl: HTMLElement | null = null

    const blockEls = getBlockElements(docEl)
    for (const blockEl of blockEls) {
      const bType = blockEl.getAttribute('data-block-type')
      if (bType === 'DIVIDER') continue
      const roots: HTMLElement[] = bType === 'TABLE'
        ? Array.from(blockEl.querySelectorAll<HTMLElement>('th, td'))
        : ([getBlockEditableRoot(blockEl)].filter(Boolean) as HTMLElement[])

      for (const root of roots) {
        // Build flat text node map for this root so matches spanning inline marks (e.g., **bo**ld) highlight cleanly.
        const textNodes: { node: Text; start: number; end: number }[] = []
        let flat = ''
        const walker = document.createTreeWalker(root, NodeFilter.SHOW_TEXT)
        let cur = walker.nextNode()
        while (cur) {
          const t = cur as Text
          const raw = (t.data ?? '').replace(/\u00a0/g, ' ').replace(/\u200b/g, '')
          if (raw.length) {
            textNodes.push({ node: t, start: flat.length, end: flat.length + raw.length })
            flat += raw
          }
          cur = walker.nextNode()
        }
        if (!flat) continue
        const hits = findMatches(flat, findHighlight.query, findHighlight.opts)
        for (const hit of hits) {
          const idx = globalCursor++
          const startInfo = textNodes.find((n) => hit.start >= n.start && hit.start <= n.end)
          const endInfo = textNodes.find((n) => hit.end >= n.start && hit.end <= n.end)
          if (startInfo && endInfo) {
            try {
              const r = document.createRange()
              r.setStart(startInfo.node, Math.min(hit.start - startInfo.start, startInfo.node.length))
              r.setEnd(endInfo.node, Math.min(hit.end - endInfo.start, endInfo.node.length))
              allRanges.push(r)
              if (idx === findHighlight.activeIndex) {
                activeRanges.push(r)
                activeRange = r
                activeBlockEl = blockEl
              }
            } catch { /* ignore detached node */ }
          }
        }
      }
    }

    if (cssHighlights && HighlightCtor) {
      try {
        if (allRanges.length) cssHighlights.set('mykeep-find', new HighlightCtor(...allRanges))
        if (activeRanges.length) cssHighlights.set('mykeep-find-active', new HighlightCtor(...activeRanges))
      } catch { /* ignore */ }
    }
    if (activeBlockEl) {
      activeBlockEl.setAttribute('data-find-active-block', 'true')
    }
    if (activeRange) {
      const scroller = docEl.closest('.editor-scroll')
      const rect = activeRange.getBoundingClientRect()
      if (scroller && rect.height > 0) {
        const sRect = scroller.getBoundingClientRect()
        const relTop = rect.top - sRect.top
        if (relTop < 48 || relTop > sRect.height - 72) {
          scroller.scrollBy({ top: relTop - sRect.height / 3, behavior: 'smooth' })
        }
      } else {
        activeBlockEl?.scrollIntoView({ block: 'center', behavior: 'smooth' })
      }
    }
    return () => clearHighlights()
  }, [findHighlight, blocks])

  // Re-parse only when truly external edits mutate `value` (undo/redo, AI, Quick Math, Focus log, Text Cleanup).
  // Bounded queue of recently emitted values prevents rapid concurrent keystrokes from triggering spurious resets.
  useEffect(() => {
    const hit = emittedQueueRef.current.lastIndexOf(value)
    if (hit >= 0) {
      emittedQueueRef.current = emittedQueueRef.current.slice(hit)
      return
    }
    emittedQueueRef.current = [value]
    const parsed = fromMarkdown(value)
    blocksRef.current = parsed
    setBlocks(parsed)
    const lastIdx = parsed.length - 1
    const endRange: RichDocRange = {
      startBlock: lastIdx,
      startOffset: blockPlainText(parsed[lastIdx]).length,
      endBlock: lastIdx,
      endOffset: blockPlainText(parsed[lastIdx]).length,
    }
    rangeRef.current = endRange
    setDocRange(endRange)
    setPendingMarks(null)
    applyDomSync(parsed, endRange, false)
  }, [value, applyDomSync])

  const commitBlocks = useCallback((
    next: RichBlock[],
    nextRange?: RichDocRange | null,
    group = true,
    forceDomSync = true,
    focusDoc = true,
  ) => {
    const safe = next.length ? next : [makeBlock({ type: 'PARAGRAPH' })]
    const normRange = nextRange
      ? normalizeDocRange(safe, nextRange)
      : normalizeDocRange(safe, rangeRef.current)
    blocksRef.current = safe
    rangeRef.current = normRange
    setBlocks(safe)
    setDocRange(normRange)
    if (forceDomSync) {
      applyDomSync(safe, normRange, focusDoc)
    } else {
      lastHtmlRef.current = blocksToEditorHtml(safe)
    }
    const md = toMarkdown(safe)
    emittedQueueRef.current.push(md)
    if (emittedQueueRef.current.length > 32) emittedQueueRef.current.shift()
    onChange(md, group)
  }, [applyDomSync, onChange])

  const readCurrentRange = useCallback((): RichDocRange => {
    const el = docRef.current
    if (el) {
      const live = getDocSelection(el, blocksRef.current)
      if (live) {
        rangeRef.current = live
        return live
      }
    }
    return normalizeDocRange(blocksRef.current, rangeRef.current)
  }, [])

  // Attach native `change` listener on docRef so checkboxes injected via innerHTML always notify React reliably.
  useEffect(() => {
    const el = docRef.current
    if (!el) return
    const onNativeChange = (ev: Event) => {
      const target = ev.target as HTMLElement | null
      if (!target || target.getAttribute('data-rich-action') !== 'toggle-task') return
      const blockId = target.getAttribute('data-block-id')
      const checked = (target as HTMLInputElement).checked
      const nextType: BlockType = checked ? 'TASK_DONE' : 'TASK_OPEN'
      const next = blocksRef.current.map((b) => (b.id === blockId ? { ...b, type: nextType } : b))
      commitBlocks(next, undefined, false, true, false)
    }
    el.addEventListener('change', onNativeChange)
    return () => el.removeEventListener('change', onNativeChange)
  }, [commitBlocks])

  // Track browser selection changes anywhere inside the unified contentEditable document.
  useEffect(() => {
    const onSelChange = () => {
      const el = docRef.current
      if (!el) return
      const live = getDocSelection(el, blocksRef.current)
      if (!live) return
      const prev = rangeRef.current
      if (
        prev.startBlock !== live.startBlock ||
        prev.startOffset !== live.startOffset ||
        prev.endBlock !== live.endBlock ||
        prev.endOffset !== live.endOffset
      ) {
        rangeRef.current = live
        setDocRange(live)
      }
    }
    document.addEventListener('selectionchange', onSelChange)
    return () => document.removeEventListener('selectionchange', onSelChange)
  }, [])

  // Notify parent toolbar of active block type, marks, link, and selected text.
  useEffect(() => {
    const r = normalizeDocRange(blocks, docRange)
    const b = blocks[r.startBlock] ?? makeBlock()
    const isCodeOrSpecial = b.type === 'CODE' || b.type === 'DIVIDER' || b.type === 'TABLE'
    const activeMarks = isCollapsedRange(r) && pendingMarks !== null
      ? pendingMarks
      : marksAcrossSelection(blocks, r)
    const activeLinkUrl = !isCodeOrSpecial && r.startBlock === r.endBlock
      ? linkUrlAt(b.spans, r.startOffset, r.endOffset)
      : null
    const selectedText = extractSelectedPlainText(blocks, r)
    onToolbarState({ activeType: b.type, activeMarks, activeLinkUrl, selectedText })
  }, [blocks, docRange, pendingMarks, onToolbarState])

  // ------------------------------------------------------------------ Formatting & Toolbar actions

  const handleToggleMark = useCallback((mark: InlineMark) => {
    const r = readCurrentRange()
    if (isCollapsedRange(r)) {
      const b = blocksRef.current[r.startBlock]
      if (!b || b.type === 'CODE' || b.type === 'DIVIDER' || b.type === 'TABLE') return
      const cur = pendingMarksRef.current ?? marksAcrossSelection(blocksRef.current, r)
      const nextPending = cur.includes(mark) ? cur.filter((m) => m !== mark) : [...cur, mark]
      pendingMarksRef.current = nextPending
      setPendingMarks(nextPending)
      const el = docRef.current
      if (el) {
        el.focus()
        setDocSelection(el, blocksRef.current, r)
      }
      return
    }
    pendingMarksRef.current = null
    setPendingMarks(null)
    const next = toggleMarkAcrossSelection(blocksRef.current, r, mark)
    commitBlocks(next, r, false, true, true)
  }, [commitBlocks, readCurrentRange])

  const handleToggleBlock = useCallback((target: BlockType) => {
    const r = readCurrentRange()
    const cur = blocksRef.current
    const idx = r.startBlock
    const block = cur[idx] ?? makeBlock()

    if (target === 'DIVIDER') {
      const divider = makeBlock({ type: 'DIVIDER' })
      const para = makeBlock({ type: 'PARAGRAPH' })
      const next = [...cur]
      next.splice(idx + 1, 0, divider, para)
      commitBlocks(next, { startBlock: idx + 2, startOffset: 0, endBlock: idx + 2, endOffset: 0 }, false, true, true)
      return
    }
    if (target === 'CODE') {
      const next = [...cur]
      if (block.type === 'CODE') {
        const plain = blockPlainText(block)
        next[idx] = { ...block, type: 'PARAGRAPH', language: '', spans: plain ? [{ text: plain, marks: [] }] : [] }
        commitBlocks(next, { startBlock: idx, startOffset: plain.length, endBlock: idx, endOffset: plain.length }, false, true, true)
      } else if (block.type === 'PARAGRAPH') {
        const plain = blockPlainText(block)
        next[idx] = { ...block, type: 'CODE', language: '', spans: plain ? [{ text: plain, marks: [] }] : [] }
        commitBlocks(next, { startBlock: idx, startOffset: plain.length, endBlock: idx, endOffset: plain.length }, false, true, true)
      } else {
        const codeBlock = makeBlock({ type: 'CODE' })
        next.splice(idx + 1, 0, codeBlock)
        commitBlocks(next, { startBlock: idx + 1, startOffset: 0, endBlock: idx + 1, endOffset: 0 }, false, true, true)
      }
      return
    }
    if (r.startBlock === r.endBlock && (block.type === 'DIVIDER' || block.type === 'TABLE' || block.type === 'CODE')) {
      const created = makeBlock({ type: target })
      const next = [...cur]
      next.splice(idx + 1, 0, created)
      commitBlocks(next, { startBlock: idx + 1, startOffset: 0, endBlock: idx + 1, endOffset: 0 }, false, true, true)
      return
    }
    const next = toggleBlockTypeAcrossSelection(cur, r, target)
    commitBlocks(next, r, false, true, true)
  }, [commitBlocks, readCurrentRange])

  const handleIndent = useCallback((delta: number) => {
    const r = readCurrentRange()
    const next = indentAcrossSelection(blocksRef.current, r, delta)
    commitBlocks(next, r, false, true, true)
  }, [commitBlocks, readCurrentRange])

  const handleInsertTable = useCallback((rows: string[][], blockId?: string | null) => {
    const next = [...blocksRef.current]
    if (blockId) {
      const pos = next.findIndex((b) => b.id === blockId)
      if (pos >= 0) {
        next[pos] = { ...next[pos], rows }
        commitBlocks(next, undefined, false, true, false)
        return
      }
    }
    const r = readCurrentRange()
    const idx = r.endBlock
    const tableBlock = makeBlock({ type: 'TABLE', rows })
    const para = makeBlock({ type: 'PARAGRAPH' })
    next.splice(idx + 1, 0, tableBlock, para)
    commitBlocks(next, { startBlock: idx + 2, startOffset: 0, endBlock: idx + 2, endOffset: 0 }, false, true, true)
  }, [commitBlocks, readCurrentRange])

  const handleApplyLink = useCallback((url: string | null, label?: string) => {
    const r = readCurrentRange()
    let working = blocksRef.current
    let bi = r.startBlock
    let s = r.startOffset
    let e = r.endOffset
    if (r.startBlock !== r.endBlock) {
      const plainSel = extractSelectedPlainText(working, r)
      const del = deleteAcrossSelection(working, r, '')
      working = del.blocks
      bi = del.caretBlock
      s = del.caretOffset
      e = del.caretOffset
      const block = working[bi]
      if (!block || block.type === 'CODE' || block.type === 'DIVIDER' || block.type === 'TABLE') return
      const res = applyLink(block.spans, s, e, url, label?.trim() || plainSel)
      const next = working.map((b, i) => (i === bi ? { ...b, spans: res.spans } : b))
      commitBlocks(next, { startBlock: bi, startOffset: res.caret, endBlock: bi, endOffset: res.caret }, false, true, true)
      return
    }
    const block = working[bi]
    if (!block || block.type === 'CODE' || block.type === 'DIVIDER' || block.type === 'TABLE') return
    const res = applyLink(block.spans, s, e, url, label)
    const next = working.map((b, i) => (i === bi ? { ...b, spans: res.spans } : b))
    commitBlocks(next, { startBlock: bi, startOffset: res.caret, endBlock: bi, endOffset: res.caret }, false, true, true)
  }, [commitBlocks, readCurrentRange])

  const handleInsertNoteLink = useCallback((title: string) => {
    const r = readCurrentRange()
    let working = blocksRef.current
    let bi = r.startBlock
    let s = r.startOffset
    let e = r.endOffset
    if (r.startBlock !== r.endBlock) {
      const del = deleteAcrossSelection(working, r, '')
      working = del.blocks
      bi = del.caretBlock
      s = del.caretOffset
      e = del.caretOffset
    }
    const block = working[bi]
    if (!block || block.type === 'CODE' || block.type === 'DIVIDER' || block.type === 'TABLE') return
    const res = insertNoteLink(block.spans, s, e, title)
    const next = working.map((b, i) => (i === bi ? { ...b, spans: res.spans } : b))
    commitBlocks(next, { startBlock: bi, startOffset: res.caret, endBlock: bi, endOffset: res.caret }, false, true, true)
  }, [commitBlocks, readCurrentRange])

  const handleClearFormatting = useCallback(() => {
    const r = readCurrentRange()
    pendingMarksRef.current = null
    setPendingMarks(null)
    const next = clearFormattingAcrossSelection(blocksRef.current, r)
    commitBlocks(next, r, false, true, true)
  }, [commitBlocks, readCurrentRange])

  const insertMarkdownAtCursor = useCallback((mdBlock: string) => {
    const r = readCurrentRange()
    let working = blocksRef.current
    let idx = r.startBlock
    let start = r.startOffset
    let end = r.endOffset
    if (!isCollapsedRange(r)) {
      const del = deleteAcrossSelection(working, r, '')
      working = del.blocks
      idx = del.caretBlock
      start = del.caretOffset
      end = del.caretOffset
    }
    const block = working[idx] ?? makeBlock()
    const parsed = fromMarkdown(mdBlock)
    const next = [...working]
    if (block.type === 'PARAGRAPH' && !blockPlainText(block)) {
      next.splice(idx, 1, ...parsed)
      const lastIdx = idx + parsed.length - 1
      const lastLen = blockPlainText(next[lastIdx]).length
      commitBlocks(next, { startBlock: lastIdx, startOffset: lastLen, endBlock: lastIdx, endOffset: lastLen }, false, true, true)
    } else if (parsed.length === 1 && parsed[0].type === 'PARAGRAPH' && block.type !== 'CODE' && block.type !== 'DIVIDER' && block.type !== 'TABLE') {
      const before = sliceSpans(block.spans, 0, start)
      const after = sliceSpans(block.spans, end, blockPlainText(block).length)
      const merged = normalizeSpans([...before, ...parsed[0].spans, ...after])
      next[idx] = { ...block, spans: merged }
      const caret = start + blockPlainText(parsed[0]).length
      commitBlocks(next, { startBlock: idx, startOffset: caret, endBlock: idx, endOffset: caret }, false, true, true)
    } else {
      next.splice(idx + 1, 0, ...parsed)
      const lastIdx = idx + parsed.length
      const lastLen = blockPlainText(next[lastIdx]).length
      commitBlocks(next, { startBlock: lastIdx, startOffset: lastLen, endBlock: lastIdx, endOffset: lastLen }, false, true, true)
    }
  }, [commitBlocks, readCurrentRange])

  const removeBlock = useCallback((blockId: string) => {
    const idx = blocksRef.current.findIndex((b) => b.id === blockId)
    if (idx < 0) return
    const next = blocksRef.current.filter((b) => b.id !== blockId)
    if (!next.length) {
      const fresh = makeBlock({ type: 'PARAGRAPH' })
      commitBlocks([fresh], { startBlock: 0, startOffset: 0, endBlock: 0, endOffset: 0 }, false, true, true)
    } else {
      const ti = Math.max(0, idx - 1)
      const tl = blockPlainText(next[ti]).length
      commitBlocks(next, { startBlock: ti, startOffset: tl, endBlock: ti, endOffset: tl }, false, true, true)
    }
  }, [commitBlocks])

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
      const el = docRef.current
      if (!el) return
      el.focus()
      setDocSelection(el, blocksRef.current, rangeRef.current)
    },
    getSelectionInfo: () => {
      const r = readCurrentRange()
      const text = extractSelectedPlainText(blocksRef.current, r)
      if (!text) return null
      const pos = value.indexOf(text)
      return pos >= 0 ? { start: pos, end: pos + text.length, text } : null
    },
  }), [handleApplyLink, handleClearFormatting, handleIndent, handleInsertNoteLink, handleInsertTable, handleToggleBlock, handleToggleMark, readCurrentRange, value])

  // ------------------------------------------------------------------ Active block queries (`[[` links & `/` slash commands)

  const normDocRange = useMemo(() => normalizeDocRange(blocks, docRange), [blocks, docRange])
  const activeIdx = normDocRange.startBlock
  const activeBlock = blocks[activeIdx]
  const activePlain = activeBlock ? blockPlainText(activeBlock) : ''
  const activeCaret = activeBlock && isCollapsedRange(normDocRange) ? normDocRange.startOffset : null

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
    const idx = activeIdx
    const before = sliceSpans(activeBlock.spans, 0, lq.start)
    const after = sliceSpans(activeBlock.spans, activeCaret, activePlain.length)
    const clean = title.trim()
    const merged = normalizeSpans([...before, { text: clean, marks: [], linkUrl: null, noteLink: clean }, ...after])
    const next = blocksRef.current.map((b, i) => (i === idx ? { ...b, spans: merged } : b))
    const caret = lq.start + clean.length
    commitBlocks(next, { startBlock: idx, startOffset: caret, endBlock: idx, endOffset: caret }, false, true, true)
  }

  const runSlash = (cmd: SlashCommand) => {
    if (!activeBlock || !sq || activeCaret == null) return
    const idx = activeIdx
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
        commitBlocks(next, { startBlock: idx + 1, startOffset: 0, endBlock: idx + 1, endOffset: 0 }, false, true, true)
      } else {
        next[idx] = { ...next[idx], type: targetType, indent: 0 }
        commitBlocks(next, { startBlock: idx, startOffset: sq.start, endBlock: idx, endOffset: sq.start }, false, true, true)
      }
    } else if (cmd.id === 'divider') {
      commitBlocks(next, { startBlock: idx, startOffset: sq.start, endBlock: idx, endOffset: sq.start }, false, true, true)
      handleToggleBlock('DIVIDER')
    } else if (cmd.id === 'code') {
      commitBlocks(next, { startBlock: idx, startOffset: sq.start, endBlock: idx, endOffset: sq.start }, false, true, true)
      handleToggleBlock('CODE')
    } else if (cmd.id === 'table') {
      commitBlocks(next, { startBlock: idx, startOffset: sq.start, endBlock: idx, endOffset: sq.start }, false, true, true)
      handleInsertTable(blankTable(2, 3))
    } else if (cmd.id === 'template') {
      commitBlocks(next, { startBlock: idx, startOffset: sq.start, endBlock: idx, endOffset: sq.start }, false, true, true)
      setShowTemplates(true)
    } else if (cmd.id === 'snippet') {
      commitBlocks(next, { startBlock: idx, startOffset: sq.start, endBlock: idx, endOffset: sq.start }, false, true, true)
      setShowSnippets(true)
    } else {
      const r = applySlash(cmd.id, activePlain, sq.start, activeCaret)
      const inserted = r.text.slice(sq.start, r.cursor)
      const merged = normalizeSpans([...before, { text: inserted, marks: [], linkUrl: null, noteLink: null }, ...after])
      next[idx] = { ...next[idx], spans: merged }
      const caret = sq.start + inserted.length
      commitBlocks(next, { startBlock: idx, startOffset: caret, endBlock: idx, endOffset: caret }, false, true, true)
    }
  }

  // ------------------------------------------------------------------ Unified DOM event handlers

  const handleDocInput = (e: FormEvent<HTMLDivElement>) => {
    const target = e.target as HTMLElement | null
    // Language input inside a CODE block header updates block.language without re-rendering the doc HTML
    if (target && target.getAttribute('data-rich-action') === 'code-lang') {
      const blockId = target.getAttribute('data-block-id')
      const lang = (target as HTMLInputElement).value.replace(/\n/g, '').slice(0, 24)
      const next = blocksRef.current.map((b) => (b.id === blockId ? { ...b, language: lang } : b))
      target.closest('[data-block-type="CODE"]')?.setAttribute('data-lang', lang)
      commitBlocks(next, undefined, true, false, false)
      return
    }
    if (target && target.getAttribute('data-rich-action') === 'toggle-task') return

    const el = docRef.current
    if (!el) return

    const prevBlocks = blocksRef.current
    const hadStructuredBlocks = getBlockElements(el).length > 0
    const parsed = domEditorToBlocks(el, prevBlocks)

    // Unstructured DOM replacement (e.g. Playwright .fill("line1\nline2") or Ctrl+A followed by IME input)
    if (!hadStructuredBlocks) {
      const lastIdx = parsed.length - 1
      const lastLen = blockPlainText(parsed[lastIdx]).length
      pendingMarksRef.current = null
      setPendingMarks(null)
      commitBlocks(parsed, { startBlock: lastIdx, startOffset: lastLen, endBlock: lastIdx, endOffset: lastLen }, true, true, true)
      return
    }

    const liveSel = getDocSelection(el, parsed)
    const activeI = liveSel?.startBlock ?? Math.min(rangeRef.current.startBlock, parsed.length - 1)
    const activeB = parsed[activeI]

    // Live Markdown shortcuts at the start of a paragraph (e.g. "# ", "- ", "1. ", "[] ", "> ", "---")
    if (activeB && activeB.type === 'PARAGRAPH') {
      const rawText = blockPlainText(activeB)
      const shortcut = detectBlockShortcut(rawText)
      if (shortcut) {
        const next = [...parsed]
        if (shortcut.type === 'DIVIDER') {
          const para = makeBlock({ type: 'PARAGRAPH' })
          next[activeI] = { ...activeB, type: 'DIVIDER', spans: [] }
          next.splice(activeI + 1, 0, para)
          pendingMarksRef.current = null
          setPendingMarks(null)
          commitBlocks(next, { startBlock: activeI + 1, startOffset: 0, endBlock: activeI + 1, endOffset: 0 }, false, true, true)
        } else {
          const restSpans = parseInlineSpans(shortcut.rest)
          const restLen = restSpans.map((s) => s.text).join('').length
          next[activeI] = { ...activeB, type: shortcut.type, spans: restSpans }
          pendingMarksRef.current = null
          setPendingMarks(null)
          commitBlocks(next, { startBlock: activeI, startOffset: restLen, endBlock: activeI, endOffset: restLen }, false, true, true)
        }
        return
      }
    }

    // Apply pending marks toggled on a collapsed cursor before typing
    if (pendingMarksRef.current !== null && activeB && activeB.type !== 'CODE' && activeB.type !== 'DIVIDER' && activeB.type !== 'TABLE') {
      const prevB = prevBlocks.find((b) => b.id === activeB.id) ?? prevBlocks[activeI]
      if (prevB) {
        const nextSpans = applyPlainTextDiff(prevB.spans, blockPlainText(prevB), blockPlainText(activeB), pendingMarksRef.current)
        const next = parsed.map((b, i) => (i === activeI ? { ...b, spans: nextSpans } : b))
        const caret = liveSel?.endOffset ?? blockPlainText(activeB).length
        pendingMarksRef.current = null
        setPendingMarks(null)
        commitBlocks(next, { startBlock: activeI, startOffset: caret, endBlock: activeI, endOffset: caret }, true, true, true)
        return
      }
    }

    // Check if the browser created non-canonical wrapper nodes or stray bare text nodes at root; if so, normalize DOM cleanly.
    const hasUnwrappedRoot = Array.from(el.childNodes).some((c) => {
      if (c.nodeType === Node.TEXT_NODE) return Boolean((c.textContent ?? '').trim())
      if (c.nodeType === Node.ELEMENT_NODE) return !(c as HTMLElement).hasAttribute('data-block-type')
      return false
    })
    commitBlocks(parsed, liveSel, true, hasUnwrappedRoot, hasUnwrappedRoot)
  }

  const handleDocClick = (e: ReactMouseEvent<HTMLDivElement>) => {
    const target = e.target as HTMLElement | null
    const actionEl = target?.closest('[data-rich-action]') as HTMLElement | null
    if (!actionEl) return
    const action = actionEl.getAttribute('data-rich-action')
    const blockId = actionEl.getAttribute('data-block-id') ?? ''
    if (action === 'edit-table') {
      e.preventDefault()
      const b = blocksRef.current.find((x) => x.id === blockId)
      if (b) onEditTable(b.id, b.rows)
    } else if (action === 'remove-block') {
      e.preventDefault()
      removeBlock(blockId)
    }
  }

  const handleDocKeyDown = (e: ReactKeyboardEvent<HTMLDivElement>) => {
    const target = e.target as HTMLElement | null
    if (target && target.getAttribute('data-rich-action') === 'code-lang') return

    const el = docRef.current
    if (!el) return
    const curBlocks = blocksRef.current
    const r = readCurrentRange()
    const idx = r.startBlock
    const current = curBlocks[idx] ?? makeBlock()
    const collapsed = isCollapsedRange(r)
    const mod = e.ctrlKey || e.metaKey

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

    // 3. Select All (Ctrl/Cmd+A) selects EVERY block cleanly including tables, dividers & code blocks
    if (mod && !e.altKey && !e.shiftKey && e.key.toLowerCase() === 'a') {
      e.preventDefault()
      const sel = window.getSelection()
      if (sel) {
        const domRange = document.createRange()
        domRange.selectNodeContents(el)
        sel.removeAllRanges()
        sel.addRange(domRange)
      }
      const lastIdx = curBlocks.length - 1
      const fullRange: RichDocRange = {
        startBlock: 0,
        startOffset: 0,
        endBlock: lastIdx,
        endOffset: blockPlainText(curBlocks[lastIdx]).length,
      }
      rangeRef.current = fullRange
      setDocRange(fullRange)
      return
    }

    // 4. Rich text keyboard shortcuts (work across single-block AND multi-block selections!)
    if (mod && !e.altKey) {
      const k = e.key.toLowerCase()
      if (k === 'b' && !e.shiftKey) { e.preventDefault(); handleToggleMark('BOLD'); return }
      if (k === 'i' && !e.shiftKey) { e.preventDefault(); handleToggleMark('ITALIC'); return }
      if (k === 'u' && !e.shiftKey) { e.preventDefault(); handleToggleMark('UNDERLINE'); return }
      if (k === 'e' && !e.shiftKey) { e.preventDefault(); handleToggleMark('CODE'); return }
      if (k === 'x' && e.shiftKey) { e.preventDefault(); handleToggleMark('STRIKE'); return }
      if (k === 'h' && e.shiftKey) { e.preventDefault(); handleToggleMark('HIGHLIGHT'); return }
    }

    // 5. Cross-block or full-doc deletion / replacement via Backspace, Delete, or typing
    if (!collapsed) {
      const isCrossOrFull =
        r.startBlock !== r.endBlock ||
        (r.startBlock === 0 && r.startOffset === 0 && r.endBlock === curBlocks.length - 1 && r.endOffset >= blockPlainText(curBlocks[curBlocks.length - 1]).length) ||
        current.type === 'DIVIDER' ||
        current.type === 'TABLE'
      if (e.key === 'Backspace' || e.key === 'Delete') {
        if (isCrossOrFull) {
          e.preventDefault()
          const res = deleteAcrossSelection(curBlocks, r, '')
          pendingMarksRef.current = null
          setPendingMarks(null)
          commitBlocks(res.blocks, { startBlock: res.caretBlock, startOffset: res.caretOffset, endBlock: res.caretBlock, endOffset: res.caretOffset }, false, true, true)
          return
        }
      } else if (e.key === 'Enter' && !e.shiftKey) {
        e.preventDefault()
        const del = deleteAcrossSelection(curBlocks, r, '')
        const b = del.blocks[del.caretBlock]
        if (b.type === 'CODE') {
          const plain = blockPlainText(b)
          const updated = plain.slice(0, del.caretOffset) + '\n' + plain.slice(del.caretOffset)
          const next = del.blocks.map((x, i) => (i === del.caretBlock ? { ...x, spans: [{ text: updated, marks: [] }] } : x))
          commitBlocks(next, { startBlock: del.caretBlock, startOffset: del.caretOffset + 1, endBlock: del.caretBlock, endOffset: del.caretOffset + 1 }, false, true, true)
        } else {
          const split = splitBlock(b, del.caretOffset)
          const next = [...del.blocks]
          next.splice(del.caretBlock, 1, ...split)
          const targetIdx = del.caretBlock + split.length - 1
          commitBlocks(next, { startBlock: targetIdx, startOffset: 0, endBlock: targetIdx, endOffset: 0 }, false, true, true)
        }
        return
      } else if (isCrossOrFull && e.key.length === 1 && !mod && !e.altKey) {
        e.preventDefault()
        const res = deleteAcrossSelection(curBlocks, r, e.key, pendingMarksRef.current)
        pendingMarksRef.current = null
        setPendingMarks(null)
        commitBlocks(res.blocks, { startBlock: res.caretBlock, startOffset: res.caretOffset, endBlock: res.caretBlock, endOffset: res.caretOffset }, true, true, true)
        return
      }
    }

    // 6. Tab / Shift+Tab indents lists (works for single or multi-block selection)
    if (e.key === 'Tab') {
      const touchesList = curBlocks.slice(r.startBlock, r.endBlock + 1).some((b) => isListLike(b.type))
      if (touchesList) {
        e.preventDefault()
        handleIndent(e.shiftKey ? -1 : 1)
        return
      }
    }

    // 7. Enter splits block cleanly (or adds newline inside CODE block)
    if (e.key === 'Enter' && !e.shiftKey && collapsed) {
      e.preventDefault()
      // Sync live DOM spans first in case an input event hasn't flushed
      const synced = domEditorToBlocks(el, curBlocks)
      const blockNow = synced[idx] ?? current
      if (blockNow.type === 'CODE') {
        const plain = blockPlainText(blockNow)
        const at = Math.min(r.startOffset, plain.length)
        // Pressing Enter on a trailing empty line at the end of a code block exits to a new paragraph
        if (at === plain.length && plain.endsWith('\n')) {
          const trimmed = plain.slice(0, -1)
          const para = makeBlock({ type: 'PARAGRAPH' })
          const next = [...synced]
          next[idx] = { ...blockNow, spans: trimmed ? [{ text: trimmed, marks: [] }] : [] }
          next.splice(idx + 1, 0, para)
          commitBlocks(next, { startBlock: idx + 1, startOffset: 0, endBlock: idx + 1, endOffset: 0 }, false, true, true)
          return
        }
        const nextCode = plain.slice(0, at) + '\n' + plain.slice(at)
        const next = synced.map((b, i) => (i === idx ? { ...b, spans: [{ text: nextCode, marks: [] }] } : b))
        commitBlocks(next, { startBlock: idx, startOffset: at + 1, endBlock: idx, endOffset: at + 1 }, false, true, true)
        return
      }
      const split = splitBlock(blockNow, r.startOffset)
      const next = [...synced]
      next.splice(idx, 1, ...split)
      const targetIdx = idx + split.length - 1
      pendingMarksRef.current = null
      setPendingMarks(null)
      commitBlocks(next, { startBlock: targetIdx, startOffset: 0, endBlock: targetIdx, endOffset: 0 }, false, true, true)
      return
    }

    // 8. Backspace at offset 0 outdents, converts to paragraph, or merges with previous block
    if (e.key === 'Backspace' && collapsed && r.startOffset === 0) {
      if (current.indent > 0) {
        e.preventDefault()
        handleIndent(-1)
        return
      }
      if (current.type !== 'PARAGRAPH') {
        e.preventDefault()
        const synced = domEditorToBlocks(el, curBlocks)
        const next = synced.map((b, i) => (i === idx ? { ...b, type: 'PARAGRAPH' as BlockType, indent: 0, language: '' } : b))
        commitBlocks(next, { startBlock: idx, startOffset: 0, endBlock: idx, endOffset: 0 }, false, true, true)
        return
      }
      if (idx > 0) {
        e.preventDefault()
        const synced = domEditorToBlocks(el, curBlocks)
        const prev = synced[idx - 1]
        const curBlock = synced[idx]
        const next = [...synced]
        if (prev.type !== 'CODE' && prev.type !== 'DIVIDER' && prev.type !== 'TABLE') {
          const { block: merged, caret } = mergeBlocks(prev, curBlock)
          next.splice(idx - 1, 2, merged)
          commitBlocks(next, { startBlock: idx - 1, startOffset: caret, endBlock: idx - 1, endOffset: caret }, false, true, true)
        } else {
          next.splice(idx - 1, 1)
          commitBlocks(next, { startBlock: idx - 1, startOffset: 0, endBlock: idx - 1, endOffset: 0 }, false, true, true)
        }
        return
      }
    }

    // 9. Delete at the very end of a block merges cleanly with the next block
    if (e.key === 'Delete' && collapsed && r.startOffset >= blockPlainText(current).length && idx < curBlocks.length - 1) {
      e.preventDefault()
      const synced = domEditorToBlocks(el, curBlocks)
      const curBlock = synced[idx]
      const nxt = synced[idx + 1]
      const next = [...synced]
      if (curBlock.type !== 'CODE' && curBlock.type !== 'DIVIDER' && curBlock.type !== 'TABLE' && nxt.type !== 'CODE' && nxt.type !== 'DIVIDER' && nxt.type !== 'TABLE') {
        const { block: merged, caret } = mergeBlocks(curBlock, nxt)
        next.splice(idx, 2, merged)
        commitBlocks(next, { startBlock: idx, startOffset: caret, endBlock: idx, endOffset: caret }, false, true, true)
      } else {
        next.splice(idx + 1, 1)
        commitBlocks(next, { startBlock: idx, startOffset: r.startOffset, endBlock: idx, endOffset: r.startOffset }, false, true, true)
      }
    }
  }

  const handleDocCut = (e: ClipboardEvent<HTMLDivElement>) => {
    const target = e.target as HTMLElement | null
    if (target && target.getAttribute('data-rich-action') === 'code-lang') return
    const r = readCurrentRange()
    if (isCollapsedRange(r)) return
    e.preventDefault()
    const plain = extractSelectedPlainText(blocksRef.current, r)
    e.clipboardData.setData('text/plain', plain)
    const res = deleteAcrossSelection(blocksRef.current, r, '')
    pendingMarksRef.current = null
    setPendingMarks(null)
    commitBlocks(res.blocks, { startBlock: res.caretBlock, startOffset: res.caretOffset, endBlock: res.caretBlock, endOffset: res.caretOffset }, false, true, true)
  }

  const handleDocPaste = (e: ClipboardEvent<HTMLDivElement>) => {
    const target = e.target as HTMLElement | null
    if (target && target.getAttribute('data-rich-action') === 'code-lang') return
    const html = e.clipboardData.getData('text/html')
    const plain = e.clipboardData.getData('text/plain')
    if (!html && !plain) return
    e.preventDefault()

    const r = readCurrentRange()
    let working = blocksRef.current
    let idx = r.startBlock
    let start = r.startOffset
    if (!isCollapsedRange(r)) {
      const del = deleteAcrossSelection(working, r, '')
      working = del.blocks
      idx = del.caretBlock
      start = del.caretOffset
    }

    const current = working[idx] ?? makeBlock()
    if (current.type === 'CODE') {
      const code = blockPlainText(current)
      const inserted = plain.replace(/\r\n/g, '\n')
      const combined = code.slice(0, start) + inserted + code.slice(start)
      const next = working.map((b, i) => (i === idx ? { ...b, spans: combined ? [{ text: combined, marks: [] }] : [] } : b))
      const caret = start + inserted.length
      commitBlocks(next, { startBlock: idx, startOffset: caret, endBlock: idx, endOffset: caret }, false, true, true)
      return
    }

    let pastedBlocks: RichBlock[] = []
    if (html && /<(h[1-6]|strong|b|em|i|u|del|s|mark|code|pre|a|ul|ol|blockquote|table|hr)\b/i.test(html)) {
      pastedBlocks = htmlToBlocks(html)
    }
    if (!pastedBlocks.length && plain) {
      pastedBlocks = fromMarkdown(plain)
    }
    if (!pastedBlocks.length) return

    const next = [...working]
    if (pastedBlocks.length === 1 && pastedBlocks[0].type === 'PARAGRAPH') {
      const before = sliceSpans(current.spans, 0, start)
      const after = sliceSpans(current.spans, start, blockPlainText(current).length)
      const merged = normalizeSpans([...before, ...pastedBlocks[0].spans, ...after])
      next[idx] = { ...current, spans: merged }
      const caret = start + blockPlainText(pastedBlocks[0]).length
      commitBlocks(next, { startBlock: idx, startOffset: caret, endBlock: idx, endOffset: caret }, false, true, true)
    } else if (current.type === 'PARAGRAPH' && !blockPlainText(current)) {
      next.splice(idx, 1, ...pastedBlocks)
      const lastIdx = idx + pastedBlocks.length - 1
      const lastLen = blockPlainText(next[lastIdx]).length
      commitBlocks(next, { startBlock: lastIdx, startOffset: lastLen, endBlock: lastIdx, endOffset: lastLen }, false, true, true)
    } else {
      const before = sliceSpans(current.spans, 0, start)
      const after = sliceSpans(current.spans, start, blockPlainText(current).length)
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
          spliced[spliced.length - 1] = {
            ...spliced[spliced.length - 1],
            spans: normalizeSpans([...spliced[spliced.length - 1].spans, ...after]),
          }
        } else {
          spliced.push(makeBlock({ type: 'PARAGRAPH', spans: after }))
        }
      }
      next.splice(idx, 1, ...spliced)
      const lastIdx = idx + spliced.length - 1
      const lastLen = blockPlainText(next[lastIdx]).length
      commitBlocks(next, { startBlock: lastIdx, startOffset: lastLen, endBlock: lastIdx, endOffset: lastLen }, false, true, true)
    }
  }

  const isEmptyDoc = blocks.length === 1 && blocks[0].type === 'PARAGRAPH' && !blockPlainText(blocks[0])

  return (
    <div className="rich-editor" data-testid="rich-editor">
      <div
        ref={docRef}
        contentEditable
        suppressContentEditableWarning
        role="region"
        aria-label="Note text"
        spellCheck={spellCheck}
        autoCapitalize={autoCapitalize ? 'sentences' : 'off'}
        data-empty={isEmptyDoc ? 'true' : undefined}
        data-placeholder="Start writing…  ·  [[ to link a note, / for tools"
        data-testid="editor-body"
        className="rich-editor-doc"
        onInput={handleDocInput}
        onClick={handleDocClick}
        onKeyDown={handleDocKeyDown}
        onCut={handleDocCut}
        onPaste={handleDocPaste}
        onMouseUp={() => {
          const el = docRef.current
          if (!el) return
          const live = getDocSelection(el, blocksRef.current)
          if (live) { rangeRef.current = live; setDocRange(live) }
        }}
        onKeyUp={() => {
          const el = docRef.current
          if (!el) return
          const live = getDocSelection(el, blocksRef.current)
          if (live) { rangeRef.current = live; setDocRange(live) }
        }}
      />

      {/* Clicking blank space below focuses the end of the document (or appends a blank paragraph) */}
      <div
        className="rich-tail-pad"
        onClick={() => {
          const cur = blocksRef.current
          const lastIdx = cur.length - 1
          const last = cur[lastIdx]
          if (last && last.type === 'PARAGRAPH') {
            const r: RichDocRange = {
              startBlock: lastIdx,
              startOffset: blockPlainText(last).length,
              endBlock: lastIdx,
              endOffset: blockPlainText(last).length,
            }
            rangeRef.current = r
            setDocRange(r)
            const el = docRef.current
            if (el) { el.focus(); setDocSelection(el, cur, r) }
          } else {
            const para = makeBlock({ type: 'PARAGRAPH' })
            const next = [...cur, para]
            commitBlocks(next, { startBlock: next.length - 1, startOffset: 0, endBlock: next.length - 1, endOffset: 0 }, false, true, true)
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
