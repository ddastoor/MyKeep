import { describe, expect, it } from 'vitest'
import { newChecklistItem, newNote } from '../model'
import {
  appendFocusLog,
  applyMathResult,
  changeCase,
  cleanBlankLines,
  convertListStyle,
  deduplicateLines,
  detectInText,
  evaluateLine,
  extractOpenTasks,
  filterOpenTasks,
  formatCountdown,
  groupTasksByNote,
  noteToRichHtml,
  noteToRichPlainText,
  sortLines,
  tickMarkdownTaskLine,
} from './productivity'

describe('Open Tasks Inbox (1:1 with Android ProductivityTools.kt)', () => {
  it('extracts unticked checklist & Markdown tasks, excludes archived/trashed/private, and sorts pinned -> due -> updated', () => {
    const notes = [
      newNote({
        id: 'regular', title: 'Errands', noteType: 'CHECKLIST', updatedAt: 100, tagIds: ['t1'],
        checklist: [
          newChecklistItem('Buy milk', { id: 'c1', sortOrder: 0, isChecked: false }),
          newChecklistItem('Paid bill', { id: 'c2', sortOrder: 1, isChecked: true }),
          newChecklistItem('   ', { id: 'c3', sortOrder: 2, isChecked: false }),
        ],
      }),
      newNote({
        id: 'pinned', title: 'Launch', noteType: 'TEXT', isPinned: true, updatedAt: 50, tagIds: ['t2'],
        body: 'Notes\n- [ ] Ship v1.61\n- [x] Old step\n  * [ ] Double check docs',
      }),
      newNote({
        id: 'due', title: 'Urgent', noteType: 'TEXT', reminderTimeMillis: 5000, updatedAt: 10,
        body: '- [ ] Call dentist',
      }),
      newNote({ id: 'archived', title: 'Old', isArchived: true, body: '- [ ] Should not show' }),
      newNote({ id: 'trashed', title: 'Bin', isTrashed: true, body: '- [ ] Should not show' }),
      newNote({ id: 'locked', title: 'Vault', isLocked: true, body: '- [ ] Secret task' }),
      newNote({ id: 'sensitive', title: 'Pass', sensitiveKey: 's|k', body: '- [ ] Private task' }),
    ]

    const tasks = extractOpenTasks(notes)
    expect(tasks.map((t) => `${t.noteId}:${t.text}`)).toEqual([
      'pinned:Ship v1.61',
      'pinned:Double check docs',
      'due:Call dentist',
      'regular:Buy milk',
    ])
    expect(JSON.stringify(tasks)).not.toContain('Secret task')
    expect(JSON.stringify(tasks)).not.toContain('Private task')

    expect(filterOpenTasks(tasks, 'ship launch').map((t) => t.text)).toEqual(['Ship v1.61'])
    expect(filterOpenTasks(tasks, '', new Set(['t1'])).map((t) => t.text)).toEqual(['Buy milk'])
    expect(groupTasksByNote(tasks).map((g) => `${g.noteId}(${g.tasks.length})`)).toEqual([
      'pinned(2)', 'due(1)', 'regular(1)',
    ])
  })

  it('ticks an exact Markdown task line while preserving indentation and bullet symbol', () => {
    const body = 'Header\n- [ ] First\n  * [ ] Nested\n- [x] Done'
    expect(tickMarkdownTaskLine(body, 2)).toBe('Header\n- [ ] First\n  * [x] Nested\n- [x] Done')
    expect(tickMarkdownTaskLine(body, 0)).toBe(body)
    expect(tickMarkdownTaskLine(body, 99)).toBe(body)
    expect(tickMarkdownTaskLine(body, -1)).toBe(body)
  })
})

describe('Inline Quick Calculator & Unit Converter', () => {
  it('evaluates arithmetic, operator precedence, parentheses, Unicode ops, powers, and currency', () => {
    expect(evaluateLine('(1450 + 380) / 4')?.formattedValue).toBe('457.5')
    expect(evaluateLine('0.1 + 0.2')?.formattedValue).toBe('0.3')
    expect(evaluateLine('1,450 + 380 =')?.formattedValue).toBe('1830')
    expect(evaluateLine('6 × 7 ÷ 2')?.formattedValue).toBe('21')
    expect(evaluateLine('2 ^ 8')?.formattedValue).toBe('256')
    expect(evaluateLine('$12.50 + $7.50')?.formattedValue).toBe('$20')
    expect(evaluateLine('- Rent: ₹15,000 + ₹2,500')?.formattedValue).toBe('₹17500')
  })

  it('evaluates percentages cleanly', () => {
    expect(evaluateLine('18% of 2400')?.formattedValue).toBe('432')
    expect(evaluateLine('Tax: 18% of ₹4,800')?.formattedValue).toBe('₹864')
    expect(evaluateLine('450 + 12%')?.formattedValue).toBe('504')
    expect(evaluateLine('$200 - 15%')?.formattedValue).toBe('$170')
  })

  it('converts length, weight, volume, temperature, time, and data units', () => {
    expect(evaluateLine('12 km to miles')?.formattedValue).toBe('7.4565 mi')
    expect(evaluateLine('250 g to oz')?.formattedValue).toBe('8.8185 oz')
    expect(evaluateLine('2 cups in ml')?.formattedValue).toBe('473.1765 ml')
    expect(evaluateLine('8 fl oz to ml')?.formattedValue).toBe('236.5882 ml')
    expect(evaluateLine('72 F to C')?.formattedValue).toBe('22.2222 °C')
    expect(evaluateLine('0 C to F')?.formattedValue).toBe('32 °F')
    expect(evaluateLine('0 C to K')?.formattedValue).toBe('273.15 K')
    expect(evaluateLine('3.5 hrs to min')?.formattedValue).toBe('210 min')
    expect(evaluateLine('2 gb to mb')?.formattedValue).toBe('2048 MB')
  })

  it('rejects false positives (bare numbers, dates, phones, division by zero, bad units, already solved, deep nesting)', () => {
    expect(evaluateLine('42')).toBeNull()
    expect(evaluateLine('-42')).toBeNull()
    expect(evaluateLine('$100')).toBeNull()
    expect(evaluateLine('2026-12-21')).toBeNull()
    expect(evaluateLine('12/21/2026')).toBeNull()
    expect(evaluateLine('555-1234')).toBeNull()
    expect(evaluateLine('+1-555-123-4567')).toBeNull()
    expect(evaluateLine('10 / 0')).toBeNull()
    expect(evaluateLine('10 kg to km')).toBeNull()
    expect(evaluateLine('2 ^ 500')).toBeNull()
    expect(evaluateLine('('.repeat(40) + '1+1' + ')'.repeat(40))).toBeNull()
    expect(evaluateLine('2 + 2 = 4')).toBeNull()
    expect(evaluateLine('12 km to miles = 7.4565 mi')).toBeNull()
  })

  it('detects unsolved lines and applies results cleanly with or without trailing =', () => {
    const text = 'Trip budget\n1200 + 350 =\n2 + 2 = 4\n10 km to miles'
    const hits = detectInText(text)
    expect(hits.map((h) => [h.lineIndex, h.formattedValue])).toEqual([[1, '1550'], [3, '6.2137 mi']])
    let out = text
    for (const h of hits) out = applyMathResult(out, h)
    expect(out).toBe('Trip budget\n1200 + 350 = 1550\n2 + 2 = 4\n10 km to miles = 6.2137 mi')
    expect(detectInText(out)).toEqual([])
  })
})

describe('Copy Formatted (Rich HTML + XSS safety)', () => {
  it('renders headings, formatting, lists, tables, code, links and checklists, escaping unsafe HTML & javascript: URLs', () => {
    const html = noteToRichHtml(
      'Plan <script>alert(1)</script>',
      '## Goals\n**Ship** *clean* `code` ~~old~~ [Docs](https://example.com) [Bad](javascript:alert(1))\n\n| Item | Cost |\n| --- | --- |\n| Milk | $4 |\n\n- [ ] Open\n- [x] Done\n\n> Quoted\n\n```\n<b>raw</b>\n```',
      'TEXT',
      [newChecklistItem('Pack bag', { isChecked: true, indentLevel: 1 })],
    )
    expect(html).toContain('<h1>Plan &lt;script&gt;alert(1)&lt;/script&gt;</h1>')
    expect(html).not.toContain('<script>')
    expect(html).toContain('<h2>Goals</h2>')
    expect(html).toContain('<strong>Ship</strong> <em>clean</em> <code>code</code> <s>old</s>')
    expect(html).toContain('<a href="https://example.com">Docs</a>')
    expect(html).not.toContain('javascript:')
    expect(html).toContain('<table><thead><tr><th>Item</th><th>Cost</th></tr></thead><tbody><tr><td>Milk</td><td>$4</td></tr></tbody></table>')
    expect(html).toContain('<li>☐ Open</li><li>☑ <s>Done</s></li>')
    expect(html).toContain('<blockquote>Quoted</blockquote>')
    expect(html).toContain('<pre><code>&lt;b&gt;raw&lt;/b&gt;</code></pre>')
    expect(html).toContain('margin-left:20px')

    const plain = noteToRichPlainText('Title', 'Body', [newChecklistItem('Item', { isChecked: false })])
    expect(plain).toBe('Title\n\nBody\n\n☐ Item')
  })
})

describe('Focus Timer & Text Cleanup Utilities', () => {
  it('formats countdowns and appends focus session logs without duplicating the heading', () => {
    expect(formatCountdown(-5)).toBe('00:00')
    expect(formatCountdown(59)).toBe('00:59')
    expect(formatCountdown(1500)).toBe('25:00')
    expect(formatCountdown(3661)).toBe('1:01:01')

    const ts = new Date(2026, 11, 21, 9, 30).getTime()
    const first = appendFocusLog('Drafting spec', 25, ts)
    expect(first).toContain('Drafting spec\n\n## Focus log\n- Focus session: 25 min · ')
    const second = appendFocusLog(first, 15, ts)
    expect(second.match(/## Focus log/g)).toHaveLength(1)
    expect(second).toContain('- Focus session: 15 min · ')
    expect(appendFocusLog('', 5, ts)).toMatch(/^## Focus log\n- Focus session: 5 min · /)
  })

  it('sorts, deduplicates, cleans blank lines, converts list styles, and changes case cleanly', () => {
    expect(sortLines('banana\nApple\ncherry')).toBe('Apple\nbanana\ncherry')
    expect(sortLines('banana\nApple\ncherry', true)).toBe('cherry\nbanana\nApple')
    expect(deduplicateLines('Milk\nmilk\nEggs\n\n\nEGGS\nBread')).toBe('Milk\nEggs\n\nBread')
    expect(cleanBlankLines('\n\nLine 1   \n\n\n\nLine 2\t\n\n')).toBe('Line 1\n\nLine 2')
    expect(convertListStyle('1. First\n- [x] Second\n\n  * Third', 'bullets')).toBe('- First\n- Second\n\n  - Third')
    expect(convertListStyle('- A\n- B\n\n- C', 'numbered')).toBe('1. A\n2. B\n\n1. C')
    expect(convertListStyle('Milk\nEggs', 'tasks')).toBe('- [ ] Milk\n- [ ] Eggs')
    expect(convertListStyle('- [ ] Milk\n2. Eggs', 'plain')).toBe('Milk\nEggs')
    expect(changeCase('hello WORLD. second line!\nthird? yes', 'sentence')).toBe('Hello world. Second line!\nThird? Yes')
    expect(changeCase('hello world from mykeep', 'title')).toBe('Hello World From Mykeep')
  })
})
