import { describe, expect, it } from 'vitest'
import { MAX_VIDEO_MS, VIDEO_BITS_PER_SECOND, pickVideoMime, videoExtension } from './video'

describe('camera video', () => {
  it('records MP4 where the browser can, WebM otherwise', () => {
    expect(pickVideoMime((m) => m.startsWith('video/mp4'))).toMatch(/^video\/mp4/)
    expect(pickVideoMime((m) => m === 'video/webm;codecs=vp8,opus')).toBe('video/webm;codecs=vp8,opus')
    expect(pickVideoMime(() => false)).toBe('')
    expect(pickVideoMime(() => { throw new Error('no') })).toBe('')
  })
  it('names files by their format', () => {
    expect(videoExtension('video/mp4;codecs=avc1')).toBe('mp4')
    expect(videoExtension('video/webm')).toBe('webm')
    expect(videoExtension('video/quicktime')).toBe('mov')
  })
  it('keeps a minute of video around 20 MB, like the phone', () => {
    expect(MAX_VIDEO_MS).toBe(60_000)
    expect((VIDEO_BITS_PER_SECOND * 60) / 8 / 1024 / 1024).toBeLessThan(20)
  })
})
