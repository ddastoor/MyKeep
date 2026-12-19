import { describe, expect, it } from 'vitest'
import { newChecklistItem, newNote } from '../model'
import { gmailComposeUrl, inline, markdownToHtml, noteToHtml } from './noteHtml'

describe('note HTML (Google Docs export)', () => {
  it('renders Markdown blocks and inline styles like Android', () => {
    expect(markdownToHtml('# Plan\n- [x] book\n- [ ] pack\n\n1. one\n> quote\n---')).toBe(
      '<h2>Plan</h2><ul><li>&#9745; <s>book</s></li><li>&#9744; pack</li></ul><ol><li>one</li></ol><blockquote>quote</blockquote><hr/>')
    expect(inline('**b** *i* ~~s~~ `x<y` [a](https://e.com) [[Note]] <tag>')).toBe(
      '<b>b</b> <i>i</i> <s>s</s> <code>x&lt;y</code> <a href="https://e.com">a</a> Note &lt;tag&gt;')
  })
  it('adds the title, a link back and the checklist', () => {
    const n = newNote({ title: 'Packing', noteType: 'CHECKLIST', checklist: [newChecklistItem('Socks', { isChecked: true, sortOrder: 0 }), newChecklistItem('Hat', { indentLevel: 1, sortOrder: 1 })] })
    const html = noteToHtml(n, 'https://x/#/notes?note=1')
    expect(html).toContain('<h1>Packing</h1><p><a href="https://x/#/notes?note=1">Open this note in MyKeep</a></p>')
    expect(html).toContain('<li>&#9745; <s>Socks</s></li><li style="margin-left:24px">&#9744; Hat</li>')
  })
  it('builds a Gmail compose link', () => {
    expect(gmailComposeUrl('Hi & bye', 'a\nb')).toBe('https://mail.google.com/mail/?view=cm&fs=1&su=Hi%20%26%20bye&body=a%0Ab')
  })
})
