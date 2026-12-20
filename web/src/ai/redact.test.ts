import { describe, expect, it } from 'vitest'
import { redact, unmask } from './redact'

describe('masking personal details', () => {
  it('masks contact details, cards, IDs, secrets and addresses, and puts them back', () => {
    const text = [
      'Call Priya on +91 98765 43210 or 020-2612-3456, mail priya.s@example.com.',
      'Card 4111 1111 1111 1111, account 123456789012, PAN ABCDE1234F, IBAN GB82 WEST 1234 5698 7654 32.',
      'Wifi password: blue-falcon-42. OTP 482913.',
      'Deliver to 221B Baker Street, Flat 4B Sunrise Apartments.',
    ].join('\n')
    const r = redact([text])
    const out = r.texts[0]
    for (const secret of ['98765 43210', '020-2612-3456', 'priya.s@example.com', '4111 1111 1111 1111', '123456789012', 'ABCDE1234F', 'GB82 WEST', 'blue-falcon-42', '482913', 'Baker Street', 'Flat 4B'])
      expect(out, secret).not.toContain(secret)
    expect(out).toContain('[phone 1]')
    expect(out).toContain('[email 1]')
    expect(out).toContain('[card 1]')
    expect(out).toContain('[secret 1]')
    expect(out).toContain('[address 1]')
    expect(unmask(out, r.items)).toBe(text)
  })

  it('leaves ordinary text, dates, prices, years and product names alone', () => {
    const text = 'Dell KB216 keyboard, ₹1,299. Bought 12 March 2026 (2026-03-12). Pin it to the board. Hot Keys: Volume, Mute. Model 2024 2025.'
    const r = redact([text])
    expect(r.texts[0]).toBe(text)
    expect(r.items).toEqual([])
  })

  it('uses one stand-in per value across texts, and masks names only when given', () => {
    const r = redact(['Ask Ravi Kumar at ravi@x.io', 'Ravi Kumar again: ravi@x.io'], ['Ravi Kumar'])
    expect(r.texts).toEqual(['Ask [name 1] at [email 1]', '[name 1] again: [email 1]'])
    expect(redact(['Ask Ravi Kumar']).texts[0]).toBe('Ask Ravi Kumar')
  })
})
