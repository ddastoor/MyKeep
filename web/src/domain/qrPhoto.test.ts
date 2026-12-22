import { describe, expect, it } from 'vitest'
import { buildCleanQrSvg, CLEAN_QR_CAPTION_PREFIX, describeQrPayload, hasMatchingCleanQr, isCleanQrCaption } from './qrPhoto'
import type { Attachment } from '../model'

describe('qrPhoto domain helpers', () => {
  it('describes UPI, Wi-Fi, URL, vCard, tel, mailto, and plain QR payloads clearly', () => {
    const upi = describeQrPayload('upi://pay?pa=pavwalla@paytm&pn=Pavwalla%20Shop&am=150')
    expect(upi.kind).toBe('UPI')
    expect(upi.title).toBe('UPI · Pavwalla Shop')
    expect(upi.subtitle).toContain('pavwalla@paytm')
    expect(upi.subtitle).toContain('₹150')
    expect(isCleanQrCaption(upi.caption)).toBe(true)

    const wifi = describeQrPayload('WIFI:T:WPA;S:Studio5G;P:pass;;')
    expect(wifi.kind).toBe('WIFI')
    expect(wifi.title).toBe('Wi-Fi · Studio5G')

    const url = describeQrPayload('https://www.example.com/pay?id=42')
    expect(url.kind).toBe('URL')
    expect(url.title).toBe('Link · example.com')

    const vcard = describeQrPayload('BEGIN:VCARD\nVERSION:3.0\nFN:Meera Nair\nTEL:+919820012345\nEND:VCARD')
    expect(vcard.kind).toBe('CONTACT')
    expect(vcard.title).toBe('Contact · Meera Nair')

    const tel = describeQrPayload('tel:+919820012345')
    expect(tel.kind).toBe('PHONE')
    expect(tel.title).toContain('+919820012345')

    const mail = describeQrPayload('mailto:shop@example.com')
    expect(mail.kind).toBe('EMAIL')
    expect(mail.title).toContain('shop@example.com')

    const text = describeQrPayload('Order pickup #882')
    expect(text.kind).toBe('TEXT')
    expect(text.title).toContain('Order pickup')
  })

  it('detects matching clean QR attachments and rejects non-matching ones', () => {
    const payload = 'upi://pay?pa=pavwalla@paytm&pn=Pavwalla'
    const raw: Attachment = {
      id: 'a1',
      type: 'IMAGE',
      mimeType: 'image/jpeg',
      caption: '',
      durationMs: 0,
      transcript: '',
      createdAt: 1,
    }
    const clean: Attachment = {
      id: 'a2',
      type: 'IMAGE',
      mimeType: 'image/png',
      caption: `${CLEAN_QR_CAPTION_PREFIX} · Pavwalla`,
      durationMs: 0,
      transcript: payload,
      createdAt: 2,
    }
    expect(isCleanQrCaption('')).toBe(false)
    expect(isCleanQrCaption(clean.caption)).toBe(true)
    expect(hasMatchingCleanQr([raw], payload)).toBe(false)
    expect(hasMatchingCleanQr([raw, clean], payload)).toBe(true)
    expect(hasMatchingCleanQr([raw, clean], 'https://other.example')).toBe(false)
  })

  it('builds a crisp square SVG path with 4-module quiet zone for any payload', () => {
    const svg = buildCleanQrSvg('upi://pay?pa=pavwalla@paytm&pn=Pavwalla')
    expect(svg.box).toBeGreaterThanOrEqual(29) // >= 21 modules + 8 quiet-zone padding
    expect(svg.d).toContain('M4,4h1v1h-1z')   // top-left finder module starts after 4-module quiet zone
  })
})
