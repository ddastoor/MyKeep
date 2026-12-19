import { describe, expect, it } from 'vitest'
import { newChecklistItem, newNote } from '../model'
import {
  applySlash, chatNameFromFile, chatToChecklistItems, chatToNoteBody, checklistToWhatsApp, decodeQrPayload, directionsUrl,
  expiringNotes, isAbsolutelyEmpty, expiryLabel, expiryReminderTime, expiryRemindersToSet, findActions, matchReply, matchSlash, noteExpiry,
  noteToWhatsApp, onThisDay, parseLooseDate, parseMapsShare, parseWhatsAppChat, qrLink, slashQuery, whatsAppNumber,
  whatsAppSendUrl, withExpiryLine,
} from './capture'

const at = (y: number, m: number, d: number, h = 9, min = 0) => new Date(y, m - 1, d, h, min).getTime()
const items = (...t: string[]) => t.map((x, i) => newChecklistItem(x, { sortOrder: i }))

describe('WhatsApp lists', () => {
  it('formats a checklist with boxes and a bold title', () => {
    const list = items('Milk', 'Eggs', '  ')
    list[1].isChecked = true
    expect(checklistToWhatsApp('Groceries', list)).toBe('*Groceries*\n☐ Milk\n☑ Eggs')
    expect(noteToWhatsApp(newNote({ title: 'Hi', body: 'Plain text' }))).toBe('*Hi*\nPlain text')
    expect(whatsAppSendUrl('a b')).toBe('https://wa.me/?text=a%20b')
    expect(whatsAppSendUrl('x', '98765 43210')).toBe('https://wa.me/919876543210?text=x')
  })

  it('ticks items from a reply', () => {
    const list = items('Milk', 'Eggs', 'Brown bread', 'Rice', 'Dal', 'Tomatoes', 'Onion')
    const reply = [
      '[19/12/26, 10:15:30 AM] Mum: ☑ Milk',
      '☐ Eggs',
      'got brown bread and rice',
      'dal ✅',
      'tomato',
      'something else entirely',
    ].join('\n')
    expect(matchReply(reply, list).map((m) => m.text)).toEqual(['Milk', 'Brown bread', 'Rice', 'Dal', 'Tomatoes'])
  })

  it('does not tick on loose words or already ticked items', () => {
    const list = items('Milk', 'Oil')
    list[0].isChecked = true
    expect(matchReply('☑ Milk\nwill buy oil later', list)).toEqual([])
    expect(matchReply('done: oil', list).map((m) => m.text)).toEqual(['Oil'])
  })
})

describe('WhatsApp chat export', () => {
  const android = [
    '19/12/2026, 09:58 - Messages and calls are end-to-end encrypted.',
    '19/12/2026, 10:15 - Mum: Milk',
    'Eggs',
    '- bread',
    '19/12/2026, 10:16 - Dad: <Media omitted>',
    '20/12/2026, 08:01 - Dad: milk',
    '20/12/2026, 08:02 - Mum: ✅ Eggs',
  ].join('\n')
  const ios = '\u200e[19/12/26, 10:15:30 AM] Mum: Milk\n[19/12/26, 10:16:02 AM] Dad: \u200eimage omitted\n[20/12/26, 8:01 PM] Dad: Rice'

  it('reads Android and iPhone formats', () => {
    const a = parseWhatsAppChat(android)
    expect(a.map((m) => m.sender)).toEqual(['Mum', 'Dad', 'Mum'])
    expect(a[0].text).toBe('Milk\nEggs\n- bread')
    const i = parseWhatsAppChat(ios)
    expect(i.map((m) => `${m.sender}:${m.text}`)).toEqual(['Mum:Milk', 'Dad:Rice'])
    expect(i[1].time).toBe('8:01 PM')
  })

  it('turns a chat into a list without repeats', () => {
    expect(chatToChecklistItems(parseWhatsAppChat(android))).toEqual([
      { text: 'Milk', isChecked: false }, { text: 'Eggs', isChecked: true }, { text: 'bread', isChecked: false },
    ])
    expect(chatToNoteBody(parseWhatsAppChat(ios))).toBe('### 19/12/26\n**Mum** 10:15:30 AM: Milk\n\n### 20/12/26\n**Dad** 8:01 PM: Rice')
    expect(chatNameFromFile('WhatsApp Chat with Family Groceries.txt')).toBe('Family Groceries')
  })
})

describe('tap-to-act text', () => {
  it('finds phones, UPI IDs and addresses', () => {
    const text = [
      'Plumber Raju +91 98765 43210, or 080-2345 6789',
      'Pay rent to landlord@okicici (not me@gmail.com)',
      'Address: 12, 5th Cross Road, Indiranagar, Bengaluru 560038',
      'Meeting on 12/03/2027 at 10:30, order 1234',
    ].join('\n')
    expect(findActions(text)).toEqual([
      { kind: 'phone', value: '+91 98765 43210' },
      { kind: 'phone', value: '080-2345 6789' },
      { kind: 'upi', value: 'landlord@okicici' },
      { kind: 'address', value: '12, 5th Cross Road, Indiranagar, Bengaluru 560038' },
    ])
  })

  it('builds WhatsApp numbers and map links', () => {
    expect(whatsAppNumber('+44 20 7946 0958')).toBe('442079460958')
    expect(whatsAppNumber('09876543210')).toBe('919876543210')
    expect(directionsUrl({ lat: 12.97, lng: 77.59 })).toBe('https://www.google.com/maps/dir/?api=1&destination=12.97%2C77.59')
    expect(directionsUrl({ name: 'Cafe', address: 'MG Road' })).toBe('https://www.google.com/maps/dir/?api=1&destination=Cafe%2C%20MG%20Road')
  })
})

describe('Google Maps places', () => {
  it('reads the name, address and link Maps shares', () => {
    expect(parseMapsShare('Toit\n298, 100 Feet Rd, Indiranagar, Bengaluru, Karnataka 560038\nhttps://maps.app.goo.gl/AbC123')).toEqual({
      name: 'Toit', address: '298, 100 Feet Rd, Indiranagar, Bengaluru, Karnataka 560038', url: 'https://maps.app.goo.gl/AbC123', lat: null, lng: null,
    })
    expect(parseMapsShare('Toit, 298 100 Feet Rd https://maps.app.goo.gl/AbC123')).toMatchObject({ name: 'Toit', address: '298 100 Feet Rd' })
    expect(parseMapsShare('https://www.google.com/maps/place/Lalbagh+Botanical+Garden/@12.9507,77.5848,17z/data=x')).toMatchObject({
      name: 'Lalbagh Botanical Garden', lat: 12.9507, lng: 77.5848,
    })
    expect(parseMapsShare('https://maps.app.goo.gl/xyz', 'Shared place')).toMatchObject({ name: 'Shared place' })
    expect(parseMapsShare('just text https://example.com')).toBeNull()
  })
})

describe('slash commands', () => {
  it('finds the command being typed', () => {
    expect(slashQuery('Hello /ta', 9)).toEqual({ start: 6, query: 'ta' })
    expect(slashQuery('/', 1)).toEqual({ start: 0, query: '' })
    expect(slashQuery('and/or', 6)).toBeNull()
    expect(slashQuery('http://x', 8)).toBeNull()
    expect(matchSlash('tab').map((c) => c.id)).toEqual(['table'])
    expect(matchSlash('todo').map((c) => c.id)).toEqual(['checklist'])
  })

  it('inserts text in place of the command', () => {
    expect(applySlash('checklist', 'Shop /ch', 5, 8)).toEqual({ text: 'Shop \n- [ ] ', cursor: 12 })
    expect(applySlash('h2', '/h2', 0, 3)).toEqual({ text: '## ', cursor: 3 })
    expect(applySlash('date', 'Paid on /date', 8, 13, at(2026, 12, 19))).toEqual({ text: 'Paid on 19 Dec 2026', cursor: 19 })
    expect(applySlash('link', 'see /link', 4, 9)).toEqual({ text: 'see [[]]', cursor: 6 })
    expect(applySlash('template', 'a /tem b', 2, 6)).toEqual({ text: 'a  b', cursor: 2, needsTemplate: true })
    expect(applySlash('expiry', '/exp', 0, 4, at(2026, 12, 19)).text).toBe('Expires: 19 Dec 2027')
  })
})

describe('expiry tracker', () => {
  it('reads dates in common formats', () => {
    expect(parseLooseDate('2027-03-12')).toBe(at(2027, 3, 12))
    expect(parseLooseDate('12/03/2027')).toBe(at(2027, 3, 12))
    expect(parseLooseDate('12 March 2027')).toBe(at(2027, 3, 12))
    expect(parseLooseDate('Mar 12th, 2027')).toBe(at(2027, 3, 12))
    expect(parseLooseDate('03/2027')).toBe(at(2027, 3, 31))
    expect(parseLooseDate('Feb 2028')).toBe(at(2028, 2, 29))
    expect(parseLooseDate('31/02/2027')).toBeNull()
    expect(parseLooseDate('soon')).toBeNull()
  })

  it('finds the expiry line and reminds 30 days before', () => {
    const n = newNote({ title: 'Passport', body: 'No. Z1234567\nValid until: 12 Mar 2027' })
    expect(noteExpiry(n)).toBe(at(2027, 3, 12))
    expect(expiryReminderTime(at(2027, 3, 12), at(2026, 12, 19))).toBe(at(2027, 3, 12) - 30 * 86_400_000)
    expect(expiryReminderTime(at(2027, 1, 2), at(2026, 12, 19, 15))).toBe(at(2026, 12, 20))
    expect(expiryReminderTime(at(2026, 1, 2), at(2026, 12, 19))).toBeNull()
    expect(expiryLabel(at(2026, 12, 29), at(2026, 12, 19, 20))).toBe('Expires in 10 days')
    expect(expiryLabel(at(2026, 12, 16), at(2026, 12, 19))).toBe('Expired 3 days ago')
  })

  it('writes and replaces the expiry line', () => {
    expect(withExpiryLine('Policy 42', at(2027, 1, 5))).toBe('Expires: 5 Jan 2027\nPolicy 42')
    expect(withExpiryLine('A\nExpires: 5 Jan 2027', at(2028, 2, 1))).toBe('A\nExpires: 1 Feb 2028')
    expect(withExpiryLine('Expires: 5 Jan 2027\nA', null)).toBe('A')
  })

  it('lists expiring notes and plans reminders once', () => {
    const a = newNote({ title: 'Insurance', body: 'Expires: 1 Mar 2027' })
    const b = newNote({ title: 'Warranty', body: 'Expiry date - 2027-01-10', reminderTimeMillis: 5 })
    const c = newNote({ title: 'Old', body: 'Expires: 1 Jan 2020' })
    const d = newNote({ title: 'Locked', body: 'Expires: 1 Jan 2028', isLocked: true })
    expect(expiringNotes([a, b, c, d]).map((x) => x.note.title)).toEqual(['Old', 'Warranty', 'Insurance'])
    const plan = expiryRemindersToSet([a, b, c], new Set(), at(2026, 12, 19))
    expect(plan).toEqual([{ id: a.id, key: `${a.id}@${at(2027, 3, 1)}`, at: at(2027, 3, 1) - 30 * 86_400_000 }])
    expect(expiryRemindersToSet([a], new Set([plan[0].key]), at(2026, 12, 19))).toEqual([])
  })
})

describe('on this day', () => {
  it('finds notes from this date in earlier years', () => {
    const now = at(2026, 12, 19, 14)
    const notes = [
      newNote({ title: 'Two years', createdAt: at(2024, 12, 19, 8) }),
      newNote({ title: 'Last year', createdAt: at(2025, 12, 19, 22) }),
      newNote({ title: 'Today', createdAt: at(2026, 12, 19, 8) }),
      newNote({ title: 'Other day', createdAt: at(2025, 12, 18) }),
      newNote({ title: 'Trashed', createdAt: at(2023, 12, 19), isTrashed: true }),
    ]
    expect(onThisDay(notes, now).map((x) => `${x.note.title}:${x.yearsAgo}`)).toEqual(['Last year:1', 'Two years:2'])
  })
})

describe('share via QR', () => {
  it('round-trips a note through the link', () => {
    const n = newNote({ title: 'Groceries', noteType: 'CHECKLIST', checklist: items('Milk', 'Eggs') })
    n.checklist[1].isChecked = true
    const { url, truncated } = qrLink(n)
    expect(truncated).toBe(false)
    expect(url.startsWith('https://ddastoor.github.io/MyKeep/#/qr?d=')).toBe(true)
    expect(decodeQrPayload(url.split('d=')[1])).toEqual({ t: 'Groceries', b: '', c: [['Milk', 0], ['Eggs', 1]] })
    expect(decodeQrPayload('garbage')).toBeNull()
  })

  it('cuts long notes down to fit', () => {
    let body = ''
    let seed = 7
    for (let i = 0; i < 4000; i++) { seed = (seed * 1103515245 + 12345) % 2147483648; body += String.fromCharCode(33 + (seed % 90)) }
    const { url, truncated } = qrLink(newNote({ title: 'Long', body }))
    expect(truncated).toBe(true)
    expect(url.split('d=')[1].length).toBeLessThanOrEqual(2100)
  })
})

describe('empty notes', () => {
  it('only a note with nothing at all counts as empty', () => {
    expect(isAbsolutelyEmpty(newNote({ title: '  ', checklist: items('', ' ') }))).toBe(true)
    expect(isAbsolutelyEmpty(newNote({ checklist: items('Milk') }))).toBe(false)
    expect(isAbsolutelyEmpty(newNote({ tagIds: ['t'] }))).toBe(false)
    expect(isAbsolutelyEmpty(newNote({ reminderTimeMillis: 5 }))).toBe(false)
    expect(isAbsolutelyEmpty(newNote({ locationName: 'Home' }))).toBe(false)
  })
})
