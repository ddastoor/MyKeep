import { afterEach, describe, expect, it } from 'vitest'
import {
  clearGoogleImagesKey,
  detectRasterMime,
  downloadSelectedWebImages,
  getGoogleImagesKey,
  googleImagesBrowserUrl,
  searchWebImages,
  setGoogleImagesKey,
  setWebImageFetchForTests,
  type WebImageResult,
} from './webImages'

describe('webImages search & download', () => {
  afterEach(() => {
    setWebImageFetchForTests(null)
    clearGoogleImagesKey()
  })

  it('stores and clears the optional Serper Google Images key locally and builds browser fallback URLs', () => {
    expect(getGoogleImagesKey()).toBe('')
    setGoogleImagesKey('  serper_test_key_123  ')
    expect(getGoogleImagesKey()).toBe('serper_test_key_123')
    clearGoogleImagesKey()
    expect(getGoogleImagesKey()).toBe('')
    expect(googleImagesBrowserUrl('Goa sunset')).toBe('https://www.google.com/search?tbm=isch&q=Goa%20sunset')
    expect(googleImagesBrowserUrl('   ')).toBe('https://images.google.com/')
  })

  it('interleaves Openverse and Wikimedia results, falling back to Wikipedia when Commons CirrusSearch is busy', async () => {
    const urlsSeen: string[] = []
    setWebImageFetchForTests((async (input: RequestInfo | URL) => {
      const url = String(input)
      urlsSeen.push(url)
      if (url.includes('api.openverse.org')) {
        return new Response(JSON.stringify({
          page_count: 3,
          results: [
            { id: '1', title: 'Goa Beach Sunset', url: 'https://live.staticflickr.com/goa1.jpg', thumbnail: 'https://api.openverse.org/v1/images/1/thumb/', source: 'flickr', width: 1024, height: 680 },
            { id: '2', title: 'Unsafe skipped', url: 'javascript:alert(1)', thumbnail: '' },
          ],
        }), { status: 200 })
      }
      if (url.includes('commons.wikimedia.org')) {
        return new Response(JSON.stringify({ error: { code: 'cirrussearch-too-busy-error' } }), { status: 200 })
      }
      if (url.includes('en.wikipedia.org')) {
        return new Response(JSON.stringify({
          continue: { gsroffset: 16 },
          query: {
            pages: {
              '101': {
                pageid: 101,
                title: 'Goa',
                index: 1,
                thumbnail: { source: 'https://upload.wikimedia.org/wikipedia/commons/goa_thumb.jpg', width: 640, height: 420 },
                original: { source: 'https://upload.wikimedia.org/wikipedia/commons/goa_full.jpg', width: 1200, height: 800 },
              },
            },
          },
        }), { status: 200 })
      }
      return new Response('{}', { status: 404 })
    }) as typeof fetch)

    const res = await searchWebImages('Goa beach', { engine: 'free', page: 1 })
    expect(res.hasMore).toBe(true)
    expect(res.notice).toBeNull()
    expect(res.results.map((r) => [r.provider, r.title])).toEqual([
      ['openverse', 'Goa Beach Sunset'],
      ['wikimedia', 'Goa'],
    ])
    expect(urlsSeen.some((u) => u.includes('en.wikipedia.org'))).toBe(true)
  })

  it('surfaces a helpful notice when Openverse hits its daily free rate limit while still returning Wikimedia', async () => {
    setWebImageFetchForTests((async (input: RequestInfo | URL) => {
      const url = String(input)
      if (url.includes('api.openverse.org')) return new Response('rate limited', { status: 429 })
      return new Response(JSON.stringify({
        query: {
          pages: {
            '5': {
              pageid: 5,
              title: 'File:Sony_XM5.jpg',
              index: 1,
              imageinfo: [{ url: 'https://upload.wikimedia.org/xm5.jpg', thumburl: 'https://upload.wikimedia.org/xm5_640.jpg', mime: 'image/jpeg', width: 800, height: 600 }],
            },
          },
        },
      }), { status: 200 })
    }) as typeof fetch)

    const res = await searchWebImages('Sony XM5', { engine: 'free' })
    expect(res.results).toHaveLength(1)
    expect(res.results[0].title).toBe('Sony XM5')
    expect(res.notice).toContain('Openverse daily free limit reached')
  })

  it('queries Serper.dev Google Images with X-API-KEY and reports rejected or quota-exhausted keys cleanly', async () => {
    let seenHeaders: Record<string, string> = {}
    let seenBody: any = null
    setWebImageFetchForTests((async (_input: RequestInfo | URL, init?: RequestInit) => {
      seenHeaders = (init?.headers ?? {}) as Record<string, string>
      seenBody = JSON.parse(String(init?.body ?? '{}'))
      return new Response(JSON.stringify({
        images: [
          { title: 'Sony WH-1000XM5 Silver', imageUrl: 'https://cdn.sony.com/xm5.jpg', thumbnailUrl: 'https://encrypted-tbn0.gstatic.com/t1', source: 'Sony', link: 'https://sony.com/xm5', imageWidth: 1200, imageHeight: 900 },
          { title: 'Dup', imageUrl: 'https://cdn.sony.com/xm5.jpg', thumbnailUrl: 'https://encrypted-tbn0.gstatic.com/t1' },
        ],
      }), { status: 200 })
    }) as typeof fetch)

    const r = await searchWebImages('Sony WH-1000XM5', { engine: 'google', googleApiKey: 'sk-serper-1' })
    expect(seenHeaders['X-API-KEY']).toBe('sk-serper-1')
    expect(seenBody).toEqual({ q: 'Sony WH-1000XM5', num: 20, page: 1 })
    expect(r.results).toHaveLength(1)
    expect(r.results[0].provider).toBe('google')
    expect(r.results[0].source).toBe('Sony')

    setWebImageFetchForTests((async () => new Response('unauthorized', { status: 403 })) as typeof fetch)
    await expect(searchWebImages('test', { engine: 'google', googleApiKey: 'bad' })).rejects.toThrow(/rejected/)
  })

  it('downloads selected images with thumbnail fallback and cleanly separates CORS-blocked hosts', async () => {
    const pngBytes = new Uint8Array([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a])
    setWebImageFetchForTests((async (input: RequestInfo | URL) => {
      const url = String(input)
      if (url === 'https://origin-fails.example/big.jpg') return new Response('err', { status: 500 })
      if (url === 'https://api.openverse.org/thumb.jpg') return new Response(pngBytes, { status: 200, headers: { 'content-type': 'image/png' } })
      if (url.includes('cors-blocked.example')) throw new TypeError('Failed to fetch')
      return new Response('', { status: 404 })
    }) as typeof fetch)

    const items: WebImageResult[] = [
      { id: 'ok', title: 'Beach', imageUrl: 'https://origin-fails.example/big.jpg', thumbnailUrl: 'https://api.openverse.org/thumb.jpg', pageUrl: 'https://flickr.com/1', source: 'flickr', attribution: 'flickr', width: 800, height: 600, provider: 'openverse' },
      { id: 'cors', title: 'Locked Site', imageUrl: 'https://cors-blocked.example/img.jpg', thumbnailUrl: 'https://cors-blocked.example/thumb.jpg', pageUrl: 'https://cors-blocked.example', source: 'Blog', attribution: 'Blog', width: 800, height: 600, provider: 'google' },
    ]
    const report = await downloadSelectedWebImages(items)
    expect(report.downloaded).toHaveLength(1)
    expect(report.downloaded[0].caption).toBe('Beach · flickr')
    expect(report.downloaded[0].mimeType).toBe('image/png')
    expect(report.corsBlocked.map((x) => x.id)).toEqual(['cors'])
  })

  it('validates raster magic bytes and falls back to thumbnail when full URL returns spoofed HTML or SVG', async () => {
    const jpgBytes = new Uint8Array([0xff, 0xd8, 0xff, 0xe0, 0x00, 0x10])
    const htmlBytes = new TextEncoder().encode('<!DOCTYPE html><html>blocked</html>')
    const svgBytes = new TextEncoder().encode('<svg xmlns="http://www.w3.org/2000/svg"></svg>')

    expect(detectRasterMime(jpgBytes)).toBe('image/jpeg')
    expect(detectRasterMime(htmlBytes)).toBeNull()
    expect(detectRasterMime(svgBytes)).toBeNull()

    setWebImageFetchForTests((async (input: RequestInfo | URL) => {
      const url = String(input)
      if (url === 'https://origin.example/fake.jpg') return new Response(htmlBytes, { status: 200, headers: { 'content-type': 'image/jpeg' } })
      if (url === 'https://origin.example/thumb.jpg') return new Response(jpgBytes, { status: 200, headers: { 'content-type': 'application/octet-stream' } })
      if (url === 'https://origin.example/logo.svg') return new Response(svgBytes, { status: 200, headers: { 'content-type': 'image/svg+xml' } })
      return new Response('', { status: 404 })
    }) as typeof fetch)

    const items: WebImageResult[] = [
      { id: 'fallback', title: 'Sunset', imageUrl: 'https://origin.example/fake.jpg', thumbnailUrl: 'https://origin.example/thumb.jpg', pageUrl: 'https://origin.example', source: 'Web', attribution: 'Web', width: 800, height: 600, provider: 'google' },
      { id: 'svg', title: 'Vector', imageUrl: 'https://origin.example/logo.svg', thumbnailUrl: 'https://origin.example/logo.svg', pageUrl: 'https://origin.example', source: 'Web', attribution: 'Web', width: 400, height: 400, provider: 'google' },
    ]
    const report = await downloadSelectedWebImages(items)
    expect(report.downloaded).toHaveLength(1)
    expect(report.downloaded[0].result.id).toBe('fallback')
    expect(report.downloaded[0].mimeType).toBe('image/jpeg')
    expect(report.downloaded[0].blob.type).toBe('image/jpeg')
    expect(report.failed.map((f) => f.result.id)).toEqual(['svg'])
  })
})
