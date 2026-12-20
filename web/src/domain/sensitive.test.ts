import { describe, expect, it } from 'vitest'
import { detectSensitive, looksLikeCard, sensitiveLabel } from './sensitive'

describe('sensitive data alert', () => {
  it('finds passwords, card numbers and secret keys', () => {
    expect(detectSensitive('Wifi password: hunter22')).toEqual(['password'])
    expect(detectSensitive('Card 4111 1111 1111 1111 exp 12/29')).toEqual(['card'])
    expect(detectSensitive('key sk-abcdefghijklmnopqrstuvwx')).toEqual(['key'])
    expect(detectSensitive('PIN: 4821\n4111-1111-1111-1111')).toEqual(['password', 'card'])
  })
  it('leaves ordinary notes alone', () => {
    expect(detectSensitive('Buy milk, call mum at 9876543210, order 1234567890123')).toEqual([])
    expect(detectSensitive('I forgot my password again')).toEqual([])
    expect(looksLikeCard('0000000000000000')).toBe(false)
  })
  it('names what it found', () => {
    expect(sensitiveLabel(['password', 'card'])).toBe('a password or PIN and a card number')
  })
})
