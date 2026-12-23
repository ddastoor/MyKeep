import { describe, expect, it } from 'vitest'
import { candidateImageUrls } from './WebImageLightbox'
import type { WebImageResult } from '../domain/webImages'

const sample: WebImageResult = {
  id: 'wm-1',
  title: 'Arvind (company)',
  imageUrl: 'https://upload.wikimedia.org/wikipedia/commons/a/arvind.jpg',
  thumbnailUrl: 'https://thumb.wikimedia.org/wikipedia/commons/thumb/a/640px-arvind.jpg',
  pageUrl: 'https://en.wikipedia.org/wiki/Arvind_(company)',
  source: 'Wikipedia',
  attribution: 'Wikipedia',
  width: 960,
  height: 640,
  provider: 'wikimedia',
}

describe('candidateImageUrls', () => {
  it('orders thumbnail first for tiles and full-res first for lightbox preview', () => {
    expect(candidateImageUrls(sample, false)).toEqual([sample.thumbnailUrl, sample.imageUrl])
    expect(candidateImageUrls(sample, true)).toEqual([sample.imageUrl, sample.thumbnailUrl])
  })

  it('deduplicates identical URLs and rejects unsafe schemes', () => {
    expect(candidateImageUrls({ ...sample, thumbnailUrl: sample.imageUrl }, false)).toEqual([sample.imageUrl])
    expect(candidateImageUrls({ ...sample, imageUrl: 'javascript:alert(1)', thumbnailUrl: 'file:///etc/passwd' }, true)).toEqual([])
    expect(candidateImageUrls({ ...sample, thumbnailUrl: '' }, false)).toEqual([sample.imageUrl])
  })
})
