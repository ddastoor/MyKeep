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

  it('handles edge cases: empty text, Luhn check, SSN, overlapping names, existing stand-ins and unmask boundaries', () => {
    expect(redact([])).toEqual({ texts: [], items: [] })
    expect(redact([''])).toEqual({ texts: [''], items: [] })

    // Already-masked stand-ins are never double-masked, and unknown stand-ins stay intact on unmask.
    const already = 'Call [phone 1] or mail [email 2]'
    expect(redact([already])).toEqual({ texts: [already], items: [] })
    expect(unmask('', [{ kind: 'phone', value: '1234567890', token: '[phone 1]' }])).toBe('')
    expect(unmask('[phone 99]', [{ kind: 'phone', value: '1234567890', token: '[phone 1]' }])).toBe('[phone 99]')
    expect(unmask('plain', [])).toBe('plain')

    // Luhn-invalid spaced 16-digit sequence is not misclassified as a card; SSN and ungrouped international + phones are masked.
    const mixed = 'Bad card 4111-1111-1111-1112, SSN 123-45-6789, UK +44 12345678, IN +91 9876543210, CVV: 908, date 21/12/2026.'
    const rm = redact([mixed])
    expect(rm.items.some((i) => i.kind === 'card')).toBe(false)
    expect(rm.texts[0]).not.toContain('123-45-6789')
    expect(rm.texts[0]).not.toContain('+44 12345678')
    expect(rm.texts[0]).not.toContain('+91')
    expect(rm.texts[0]).not.toContain('9876543210')
    expect(rm.texts[0]).not.toContain('908')
    expect(rm.texts[0]).toContain('21/12/2026')
    expect(unmask(rm.texts[0], rm.items)).toBe(mixed)

    // Overlapping names match longest first; <=2 char names ignored; special regex characters escaped safely.
    const rn = redact(
      ['Met Priya Sharma, Priya, Al, and Dr. A+ (Jr.) today.'],
      ['Priya', 'Priya Sharma', 'Al', 'Dr. A+ (Jr.)'],
    )
    expect(rn.texts[0]).toContain('[name 1]')
    expect(rn.texts[0]).toContain('[name 2]')
    expect(rn.texts[0]).toContain('Al')
    expect(rn.texts[0]).not.toContain('Priya')
    expect(unmask(rn.texts[0], rn.items)).toBe('Met Priya Sharma, Priya, Al, and Dr. A+ (Jr.) today.')

    // Multiple distinct phones get incrementing stand-ins.
    const rp = redact(['First 9876543210 then 9123456789 then 9876543210'])
    expect(rp.texts[0]).toBe('First [phone 1] then [phone 2] then [phone 1]')
    expect(unmask(rp.texts[0], rp.items)).toBe('First 9876543210 then 9123456789 then 9876543210')
  })
})
