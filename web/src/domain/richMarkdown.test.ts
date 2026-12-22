import { describe, expect, it } from 'vitest'
import {
  applyLink,
  applyPlainTextDiff,
  blockPlainText,
  blocksToEditorHtml,
  clearFormatting,
  clearFormattingAcrossSelection,
  deleteAcrossSelection,
  detectBlockShortcut,
  displayNumberAt,
  domEditorToBlocks,
  extractSelectedPlainText,
  fromMarkdown,
  htmlToMarkdown,
  indentAcrossSelection,
  insertNoteLink,
  isSafeLinkUrl,
  linkUrlAt,
  makeBlock,
  marksAcrossSelection,
  marksAt,
  mergeBlocks,
  parseInlineSpans,
  serializeInlineSpans,
  spansToHtml,
  splitBlock,
  toggleBlockType,
  toggleBlockTypeAcrossSelection,
  toggleMark,
  toggleMarkAcrossSelection,
  toMarkdown,
} from './richMarkdown'

describe('RichMarkdown bidirectional Markdown engine', () => {
  it('round-trips every block and inline Markdown tag cleanly', () => {
    const sample = [
      '# Main Title',
      '## From the web',
      '### Section Three',
      '#### Subheading Four',
      'https://patidarfinancialfreedom.com/',
      '',
      '- **Firm Name:** Patidar Financial Freedom',
      '- **AMFI Registration:** *Verified* and <u>active</u>',
      '  - Nested ~~old~~ ==important== `ARN-364941`',
      '1. First step with ***bold italic***',
      '2. Second step linking [Official Site](https://example.com) and [[Related Note]]',
      '- [ ] Open task',
      '- [x] Finished task',
      '> Remember to verify dates carefully.',
      '---',
      '```kotlin',
      'val rate = 12.5',
      'println(rate)',
      '```',
      '| Item | Cost |',
      '| --- | --- |',
      '| Milk | ₹65 |',
    ].join('\n')

    const blocks = fromMarkdown(sample)
    expect(blocks[0].type).toBe('H1')
    expect(blockPlainText(blocks[0])).toBe('Main Title')
    expect(blocks[1].type).toBe('H2')
    expect(blocks[2].type).toBe('H3')
    expect(blocks[3].type).toBe('H4')
    expect(blocks[5].type).toBe('PARAGRAPH')
    expect(blockPlainText(blocks[5])).toBe('')

    const bullet0 = blocks[6]
    expect(bullet0.type).toBe('BULLET')
    expect(blockPlainText(bullet0)).toBe('Firm Name: Patidar Financial Freedom')
    expect(bullet0.spans[0].marks).toEqual(['BOLD'])

    const nested = blocks[8]
    expect(nested.indent).toBe(1)
    expect(nested.spans.some((s) => s.marks.includes('STRIKE') && s.text === 'old')).toBe(true)
    expect(nested.spans.some((s) => s.marks.includes('HIGHLIGHT') && s.text === 'important')).toBe(true)
    expect(nested.spans.some((s) => s.marks.includes('CODE') && s.text === 'ARN-364941')).toBe(true)

    expect(displayNumberAt(blocks, 10)).toBe(2)
    expect(blocks[10].spans.some((s) => s.linkUrl === 'https://example.com' && s.text === 'Official Site')).toBe(true)
    expect(blocks[10].spans.some((s) => s.noteLink === 'Related Note' && s.text === 'Related Note')).toBe(true)

    expect(blocks.some((b) => b.type === 'TASK_OPEN' && blockPlainText(b) === 'Open task')).toBe(true)
    expect(blocks.some((b) => b.type === 'TASK_DONE' && blockPlainText(b) === 'Finished task')).toBe(true)
    expect(blocks.some((b) => b.type === 'QUOTE' && blockPlainText(b) === 'Remember to verify dates carefully.')).toBe(true)
    expect(blocks.some((b) => b.type === 'DIVIDER')).toBe(true)
    expect(blocks.some((b) => b.type === 'CODE' && b.language === 'kotlin' && blockPlainText(b).includes('val rate = 12.5'))).toBe(true)
    expect(blocks.some((b) => b.type === 'TABLE' && b.rows.length === 2 && b.rows[1][0] === 'Milk')).toBe(true)

    const serialized = toMarkdown(blocks)
    const reparsed = fromMarkdown(serialized)
    expect(reparsed.map((b) => [b.type, blockPlainText(b)])).toEqual(blocks.map((b) => [b.type, blockPlainText(b)]))
    expect(reparsed.map((b) => b.spans)).toEqual(blocks.map((b) => b.spans))
  })

  it('guards math expressions, snake_case, unsafe links, whitespace outside markers, and embedded backticks', () => {
    const plain = '2 * 3 * 4 = 24 and foo_bar_baz and a == b and [bad](javascript:alert(1))'
    const spans = parseInlineSpans(plain)
    expect(spans).toHaveLength(1)
    expect(spans[0].marks).toEqual([])
    expect(spans[0].linkUrl).toBeNull()
    expect(serializeInlineSpans(spans)).toBe(plain)
    expect(isSafeLinkUrl('javascript:alert(1)')).toBe(false)
    expect(isSafeLinkUrl('https://ddastoor.github.io/MyKeep/')).toBe(true)

    const bolded = toggleMark([{ text: 'hello world today', marks: [] }], 5, 12, 'BOLD')
    expect(serializeInlineSpans(bolded)).toBe('hello **world** today')
    expect(serializeInlineSpans([{ text: 'a`b', marks: ['CODE'] }])).toBe('`` a`b ``')
  })

  it('handles diffs, toggles, links, note links, clear, split, merge, and live shortcuts', () => {
    const initial = parseInlineSpans('**Firm Name:** Patidar')
    const edited = applyPlainTextDiff(initial, 'Firm Name: Patidar', 'Firm Name: Patidar Wealth')
    expect(serializeInlineSpans(edited)).toBe('**Firm Name:** Patidar Wealth')
    expect(marksAt(edited, 0, 5)).toEqual(['BOLD'])

    const unbolded = toggleMark(edited, 0, 10, 'BOLD')
    expect(serializeInlineSpans(unbolded)).toBe('Firm Name: Patidar Wealth')

    const linked = applyLink(unbolded, 11, 25, 'https://patidar.in')
    expect(serializeInlineSpans(linked.spans)).toBe('Firm Name: [Patidar Wealth](https://patidar.in)')
    expect(linkUrlAt(linked.spans, 12, 18)).toBe('https://patidar.in')

    const noteLinked = insertNoteLink([{ text: 'See ', marks: [] }], 4, 4, 'Project Atlas')
    expect(serializeInlineSpans(noteLinked.spans)).toBe('See [[Project Atlas]]')

    expect(serializeInlineSpans(clearFormatting(linked.spans, 0, 25))).toBe('Firm Name: Patidar Wealth')

    const bullet = makeBlock({ type: 'BULLET', indent: 1, spans: [{ text: 'Hello world', marks: [] }] })
    const split = splitBlock(bullet, 5)
    expect(split).toHaveLength(2)
    expect(split[1].type).toBe('BULLET')
    expect(split[1].indent).toBe(1)
    expect(mergeBlocks(split[0], split[1]).caret).toBe(5)

    expect(toggleBlockType(bullet, 'BULLET').type).toBe('PARAGRAPH')
    expect(detectBlockShortcut('## News')).toEqual({ type: 'H2', rest: 'News' })
    expect(detectBlockShortcut('- Milk')).toEqual({ type: 'BULLET', rest: 'Milk' })
    expect(detectBlockShortcut('1. First')).toEqual({ type: 'NUMBERED', rest: 'First' })
    expect(detectBlockShortcut('[] Call')).toEqual({ type: 'TASK_OPEN', rest: 'Call' })
    expect(detectBlockShortcut('> Wise')).toEqual({ type: 'QUOTE', rest: 'Wise' })
    expect(detectBlockShortcut('---')).toEqual({ type: 'DIVIDER', rest: '' })
  })

  it('converts rich pasted HTML (from Docs/webpages/emails) into clean Markdown while stripping scripts', () => {
    const html = `
      <h2>From the web</h2>
      <ul>
        <li><strong>Firm Name:</strong> Patidar <em>Wealth</em></li>
        <li><input type="checkbox" checked />Done <u>check</u> <del>old</del> <mark>key</mark> <code>ARN</code></li>
      </ul>
      <blockquote>Important <a href="https://example.com">Source</a></blockquote>
      <script>alert('xss')</script>
      <a href="javascript:alert(1)">Bad link</a>
      <hr />
      <table><tr><th>Col A</th><th>Col B</th></tr><tr><td>1</td><td>2</td></tr></table>
    `
    const md = htmlToMarkdown(html)
    expect(md).toContain('## From the web')
    expect(md).toContain('- **Firm Name:** Patidar *Wealth*')
    expect(md).toContain('- [x] Done <u>check</u> ~~old~~ ==key== `ARN`')
    expect(md).toContain('> Important [Source](https://example.com)')
    expect(md).not.toContain('alert(')
    expect(md).not.toContain('javascript:')
    expect(md).toContain('---')
    expect(md).toContain('| Col A | Col B |')
    expect(spansToHtml(parseInlineSpans('**Hi** ==there=='))).toBe('<strong>Hi</strong> <mark>there</mark>')
  })

  it('supports unified multi-block selection: Select All delete, partial cross-block delete/replace, multi-block formatting, and DOM round-trip', () => {
    const md = [
      '# Weekly Plan',
      '- **Buy** groceries',
      '- Call mom',
      '- [ ] File taxes',
      '> Stay focused',
      '---',
      '```ts',
      'const ok = true',
      '```',
    ].join('\n')
    const blocks = fromMarkdown(md)

    // 1. Unified editor HTML <-> DOM round-trip preserves every block type and inline span!
    const root = document.createElement('div')
    root.innerHTML = blocksToEditorHtml(blocks)
    const roundTripped = domEditorToBlocks(root, blocks)
    expect(toMarkdown(roundTripped)).toBe(md)

    // 2. Select All + Backspace clears the ENTIRE document (including divider and code block) to empty!
    const cleared = deleteAcrossSelection(blocks, {
      startBlock: 0,
      startOffset: 0,
      endBlock: blocks.length - 1,
      endOffset: blockPlainText(blocks[blocks.length - 1]).length,
    })
    expect(toMarkdown(cleared.blocks)).toBe('')
    expect(cleared.caretBlock).toBe(0)
    expect(cleared.caretOffset).toBe(0)

    // 3. Partial cross-block delete: from middle of H1 ("Weekly ") across Bullet 0 into Bullet 1 ("Call " -> leaves "mom")
    const partial = deleteAcrossSelection(blocks, {
      startBlock: 0,
      startOffset: 7,
      endBlock: 2,
      endOffset: 5,
    })
    expect(partial.caretBlock).toBe(0)
    expect(partial.caretOffset).toBe(7)
    expect(toMarkdown(partial.blocks)).toMatch(/^# Weekly mom\n- \[ ] File taxes\n> Stay focused/)

    // 4. Cross-block replacement with typed character
    const replaced = deleteAcrossSelection(blocks, {
      startBlock: 1,
      startOffset: 4,
      endBlock: 2,
      endOffset: 8,
    }, 'fresh fruit')
    expect(toMarkdown(replaced.blocks)).toContain('- **Buy** fresh fruit\n- [ ] File taxes')

    // 5. Multi-block Bold, Bullet conversion, Indent, Clear formatting, and selected plain text extraction
    const range = { startBlock: 2, startOffset: 0, endBlock: 3, endOffset: 10 }
    expect(extractSelectedPlainText(blocks, range)).toBe('Call mom\nFile taxes')
    const bolded = toggleMarkAcrossSelection(blocks, range, 'BOLD')
    expect(toMarkdown(bolded)).toContain('- **Call mom**\n- [ ] **File taxes**')
    expect(marksAcrossSelection(bolded, range)).toEqual(['BOLD'])
    const unbolded = toggleMarkAcrossSelection(bolded, range, 'BOLD')
    expect(toMarkdown(unbolded)).not.toContain('**Call mom**')

    const bulleted = toggleBlockTypeAcrossSelection(blocks, range, 'BULLET')
    expect(bulleted[2].type).toBe('BULLET')
    expect(bulleted[3].type).toBe('BULLET')
    const indented = indentAcrossSelection(bulleted, range, 1)
    expect(indented[2].indent).toBe(1)
    expect(indented[3].indent).toBe(1)
    const clearedFmt = clearFormattingAcrossSelection(bolded, range)
    expect(clearedFmt[2].type).toBe('PARAGRAPH')
    expect(clearedFmt[3].type).toBe('PARAGRAPH')
    expect(toMarkdown(clearedFmt)).not.toContain('**Call mom**')
  })
})
