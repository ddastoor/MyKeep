// Search web images modal (1:1 parity with Android WebImageSearchDialog.kt):
// - Zero-setup free search (Openverse + Wikimedia Commons / Wikipedia, CORS-clean downloads)
// - Optional real Google Images via Serper.dev BYOK key (saved on this device only)
// - "Open Google Images" quick-launch link + Paste image (Ctrl+V / drop) or Paste image URL
// - Multi-select grid with numbered badges -> downloads locally as offline IMAGE attachments
import { useEffect, useMemo, useRef, useState } from 'react'
import { isAllowedImageUrl, sanitizeImageCaption } from '../domain/captureAppend'
import {
  clearGoogleImagesKey,
  downloadSelectedWebImages,
  fetchImageBlob,
  getGoogleImagesKey,
  googleImagesBrowserUrl,
  searchWebImages,
  setGoogleImagesKey,
  type DownloadedWebImage,
  type ImageSearchEngine,
  type WebImageResult,
} from '../domain/webImages'
import { Icon } from './Icon'
import { Dialog } from './common'
import { WebImageLightbox, WebImageThumb } from './WebImageLightbox'

export interface SelectedWebImageFile {
  blob: Blob
  mimeType: string
  caption: string
  sourceUrl?: string
}

export function WebImageDialog({
  onClose,
  onAdd,
  onAddToExisting,
  targetLabel,
  initialQuery = '',
}: {
  onClose: () => void
  /** Adds downloaded images to the current target (open note, pinned existing note, or new note). */
  onAdd: (images: SelectedWebImageFile[]) => Promise<void> | void
  /** Optional secondary footer button when opened from Home in New-note mode. */
  onAddToExisting?: (images: SelectedWebImageFile[]) => Promise<void> | void
  /** Label shown on the primary submit button when targeting a specific existing note. */
  targetLabel?: string | null
  initialQuery?: string
}) {
  const [savedKey, setSavedKey] = useState(() => getGoogleImagesKey())
  const [engine, setEngine] = useState<ImageSearchEngine>(() => (getGoogleImagesKey() ? 'google' : 'free'))
  const [query, setQuery] = useState(initialQuery)
  const [lastQuery, setLastQuery] = useState('')
  const [page, setPage] = useState(1)
  const [results, setResults] = useState<WebImageResult[]>([])
  const [hasMore, setHasMore] = useState(false)
  const [notice, setNotice] = useState<string | null>(null)
  const [searching, setSearching] = useState(false)
  const [downloading, setDownloading] = useState(false)
  const [error, setError] = useState('')
  const [selectedIds, setSelectedIds] = useState<string[]>([])
  const [showKeySetup, setShowKeySetup] = useState(false)
  const [keyDraft, setKeyDraft] = useState(() => getGoogleImagesKey())
  const [pasteUrl, setPasteUrl] = useState('')
  const [pasteError, setPasteError] = useState('')
  const [pastedFiles, setPastedFiles] = useState<{ id: string; blob: Blob; mimeType: string; caption: string; previewUrl: string }[]>([])
  const [corsBlocked, setCorsBlocked] = useState<WebImageResult[]>([])
  const [previewIdx, setPreviewIdx] = useState<number | null>(null)
  const abortRef = useRef<AbortController | null>(null)

  useEffect(() => () => {
    abortRef.current?.abort()
  }, [])
  useEffect(() => () => {
    pastedFiles.forEach((p) => URL.revokeObjectURL(p.previewUrl))
  }, [pastedFiles])

  // Native Ctrl+V image paste straight into the picker (ideal after copying any image from Google Images!).
  useEffect(() => {
    const onPaste = (e: ClipboardEvent) => {
      const items = [...(e.clipboardData?.items ?? [])]
      const imgItems = items.filter((it) => it.type.startsWith('image/'))
      if (!imgItems.length) return
      e.preventDefault()
      const next: typeof pastedFiles = []
      for (const it of imgItems) {
        const f = it.getAsFile()
        if (!f) continue
        next.push({
          id: `paste-${Date.now()}-${Math.random().toString(36).slice(2, 7)}`,
          blob: f,
          mimeType: f.type || 'image/png',
          caption: f.name && f.name !== 'image.png' ? f.name : 'Pasted image',
          previewUrl: URL.createObjectURL(f),
        })
      }
      if (next.length) {
        setPastedFiles((prev) => [...prev, ...next])
        setPasteError('')
      }
    }
    window.addEventListener('paste', onPaste)
    return () => window.removeEventListener('paste', onPaste)
  }, [])

  const runSearch = async (nextQuery = query, nextEngine = engine, nextPage = 1, append = false) => {
    const q = nextQuery.trim()
    if (!q) return
    if (nextEngine === 'google' && !savedKey) {
      setShowKeySetup(true)
      setError('Add a free Serper.dev API key below to search Google Images directly, or use Free web search.')
      return
    }
    abortRef.current?.abort()
    const ctrl = new AbortController()
    abortRef.current = ctrl
    setSearching(true)
    setError('')
    setCorsBlocked([])
    if (!append) {
      setResults([])
      setSelectedIds([])
      setPreviewIdx(null)
      setNotice(null)
    }
    try {
      const r = await searchWebImages(q, { engine: nextEngine, page: nextPage, googleApiKey: savedKey, signal: ctrl.signal })
      setLastQuery(q)
      setPage(nextPage)
      setHasMore(r.hasMore)
      setNotice(r.notice)
      setResults((prev) => (append ? [...prev, ...r.results.filter((x) => !prev.some((p) => p.imageUrl === x.imageUrl))] : r.results))
    } catch (e) {
      if ((e as Error).name !== 'AbortError') setError((e as Error).message || 'Image search failed.')
    } finally {
      setSearching(false)
    }
  }

  const toggleSelect = (id: string) => {
    setSelectedIds((prev) => (prev.includes(id) ? prev.filter((x) => x !== id) : [...prev, id]))
  }

  const selectedItems = useMemo(
    () => selectedIds.map((id) => results.find((r) => r.id === id)).filter((x): x is WebImageResult => !!x),
    [selectedIds, results],
  )
  const totalSelected = selectedItems.length + pastedFiles.length

  const addFromPastedUrl = async () => {
    const u = pasteUrl.trim()
    if (!u) return
    if (!isAllowedImageUrl(u)) {
      setPasteError('Enter a valid http(s) image link.')
      return
    }
    setPasteError('')
    setDownloading(true)
    try {
      const { blob, mimeType } = await fetchImageBlob(u)
      const caption = sanitizeImageCaption(u.split('/').pop()?.split('?')[0] ?? 'Web image', new URL(u).hostname.replace(/^www\./, ''))
      setPastedFiles((prev) => [...prev, {
        id: `url-${Date.now()}-${Math.random().toString(36).slice(2, 6)}`,
        blob,
        mimeType,
        caption,
        previewUrl: URL.createObjectURL(blob),
      }])
      setPasteUrl('')
    } catch {
      setPasteError('That website blocked direct browser download. Open the image in a tab, right-click → Copy image, then press Ctrl+V here.')
    } finally {
      setDownloading(false)
    }
  }

  const collectAndSubmit = async (dest: 'primary' | 'existing') => {
    if (!totalSelected || downloading) return
    setDownloading(true)
    setError('')
    setCorsBlocked([])
    try {
      const ready: SelectedWebImageFile[] = pastedFiles.map((p) => ({
        blob: p.blob,
        mimeType: p.mimeType,
        caption: p.caption,
      }))
      if (selectedItems.length > 0) {
        const report = await downloadSelectedWebImages(selectedItems)
        for (const d of report.downloaded as DownloadedWebImage[]) {
          ready.push({ blob: d.blob, mimeType: d.mimeType, caption: d.caption, sourceUrl: d.result.pageUrl })
        }
        if (report.corsBlocked.length > 0) {
          setCorsBlocked(report.corsBlocked)
          if (ready.length === 0) {
            setError('Those websites block direct browser download. Click "Open image" below, right-click → Copy image, then press Ctrl+V here.')
            return
          }
        } else if (ready.length === 0 && report.failed.length > 0) {
          setError(`Couldn't download selected image(s): ${report.failed[0].reason}`)
          return
        }
      }
      if (!ready.length) return
      if (dest === 'existing' && onAddToExisting) await onAddToExisting(ready)
      else await onAdd(ready)
    } finally {
      setDownloading(false)
    }
  }

  const primaryLabel = downloading
    ? 'Downloading…'
    : targetLabel
      ? `Add ${totalSelected || ''} to ${targetLabel}`
      : onAddToExisting
        ? `New note (${totalSelected})`
        : totalSelected === 1
          ? 'Add 1 image'
          : `Add ${totalSelected} images`

  return (
    <Dialog
      title="Search web images"
      onClose={onClose}
      wide
      testId="web-image-dialog"
      footer={
        <>
          <button type="button" className="btn text" onClick={onClose}>Cancel</button>
          <span style={{ flex: 1 }} />
          {onAddToExisting && (
            <button
              type="button"
              className="btn tonal"
              disabled={!totalSelected || downloading}
              data-testid="web-image-add-existing"
              onClick={() => void collectAndSubmit('existing')}
            >
              Add to existing note…
            </button>
          )}
          <button
            type="button"
            className="btn primary"
            disabled={!totalSelected || downloading}
            data-testid="web-image-submit"
            onClick={() => void collectAndSubmit('primary')}
          >
            {primaryLabel}
          </button>
        </>
      }
    >
      <form
        className="row"
        style={{ gap: 8, flexWrap: 'wrap', marginBottom: 8 }}
        onSubmit={(e) => { e.preventDefault(); void runSearch(query, engine, 1, false) }}
      >
        <input
          className="input"
          style={{ flex: '1 1 220px', minWidth: 0 }}
          value={query}
          autoFocus
          placeholder="Search images on the web (e.g. Goa beach, Sony XM5)…"
          aria-label="Search images on the web"
          data-testid="web-image-query"
          onChange={(e) => setQuery(e.target.value)}
        />
        <button
          type="submit"
          className="btn primary"
          disabled={!query.trim() || searching}
          data-testid="web-image-search-btn"
        >
          <Icon name="search" size={16} />{searching ? 'Searching…' : 'Search'}
        </button>
      </form>

      <div className="row small" style={{ gap: 6, flexWrap: 'wrap', alignItems: 'center', marginBottom: 10 }}>
        <button
          type="button"
          className={`chip${engine === 'free' ? ' selected' : ''}`}
          aria-pressed={engine === 'free'}
          data-testid="web-image-engine-free"
          onClick={() => {
            setEngine('free')
            setError('')
            if (query.trim()) void runSearch(query, 'free', 1, false)
          }}
        >
          Free web
        </button>
        <button
          type="button"
          className={`chip${engine === 'google' ? ' selected' : ''}`}
          aria-pressed={engine === 'google'}
          data-testid="web-image-engine-google"
          onClick={() => {
            setEngine('google')
            setError('')
            if (!savedKey) setShowKeySetup(true)
            else if (query.trim()) void runSearch(query, 'google', 1, false)
          }}
        >
          Google Images{savedKey ? '' : ' (key)'}
        </button>
        <button
          type="button"
          className="btn text sm"
          data-testid="web-image-key-toggle"
          onClick={() => setShowKeySetup((v) => !v)}
        >
          <Icon name="settings" size={15} />{savedKey ? 'Google Images key ✓' : 'Google Images key'}
        </button>
        <a
          className="btn text sm"
          href={googleImagesBrowserUrl(query)}
          target="_blank"
          rel="noopener noreferrer"
          data-testid="web-image-open-google"
        >
          <Icon name="open_in_new" size={15} />Open Google Images
        </a>
      </div>

      {showKeySetup && (
        <div className="panel" style={{ padding: 12, marginBottom: 10 }} data-testid="web-image-key-panel">
          <p className="small" style={{ margin: '0 0 6px' }}>
            <strong>Real Google Images search (optional):</strong> Get a free API key at{' '}
            <a href="https://serper.dev" target="_blank" rel="noopener noreferrer">serper.dev</a> (2,500 free searches, no credit card). Saved on this device (also travels encrypted if you turn on AI key sync).
          </p>
          <div className="row" style={{ gap: 8, flexWrap: 'wrap' }}>
            <input
              type="password"
              className="input"
              style={{ flex: '1 1 200px', minWidth: 0 }}
              value={keyDraft}
              placeholder="Paste Serper.dev API key"
              aria-label="Serper.dev Google Images API key"
              data-testid="web-image-key-input"
              onChange={(e) => setKeyDraft(e.target.value)}
            />
            <button
              type="button"
              className="btn primary sm"
              disabled={!keyDraft.trim()}
              data-testid="web-image-key-save"
              onClick={() => {
                const clean = keyDraft.trim()
                setGoogleImagesKey(clean)
                void import('../ai/keyVault').then((m) => m.notifySyncableChange())
                setSavedKey(clean)
                setEngine('google')
                setShowKeySetup(false)
                setError('')
                if (query.trim()) void runSearch(query, 'google', 1, false)
              }}
            >
              Save key
            </button>
            {savedKey && (
              <button
                type="button"
                className="btn text sm"
                data-testid="web-image-key-clear"
                onClick={() => {
                  clearGoogleImagesKey()
                  void import('../ai/keyVault').then((m) => m.notifySyncableChange())
                  setSavedKey('')
                  setKeyDraft('')
                  setEngine('free')
                  setShowKeySetup(false)
                }}
              >
                Remove
              </button>
            )}
          </div>
        </div>
      )}

      <div className="row" style={{ gap: 6, flexWrap: 'wrap', alignItems: 'center', marginBottom: 10 }}>
        <input
          className="input"
          style={{ flex: '1 1 200px', minWidth: 0, fontSize: 13 }}
          value={pasteUrl}
          placeholder="Or paste an image URL, or press Ctrl+V to paste any copied image…"
          aria-label="Paste image URL"
          data-testid="web-image-paste-url"
          onChange={(e) => setPasteUrl(e.target.value)}
          onKeyDown={(e) => { if (e.key === 'Enter') { e.preventDefault(); void addFromPastedUrl() } }}
        />
        <button
          type="button"
          className="btn tonal sm"
          disabled={!pasteUrl.trim() || downloading}
          data-testid="web-image-paste-add"
          onClick={() => void addFromPastedUrl()}
        >
          Add URL
        </button>
      </div>
      {pasteError && <p className="error-text small" role="alert" style={{ marginTop: 0 }}>{pasteError}</p>}

      {pastedFiles.length > 0 && (
        <div className="web-img-pasted" data-testid="web-image-pasted-list">
          <span className="muted small">Ready to add ({pastedFiles.length}):</span>
          <div className="web-img-pasted-row">
            {pastedFiles.map((p) => (
              <div key={p.id} className="web-img-pasted-thumb">
                <img src={p.previewUrl} alt={p.caption} />
                <button
                  type="button"
                  className="icon-btn sm"
                  aria-label={`Remove ${p.caption}`}
                  onClick={() => {
                    URL.revokeObjectURL(p.previewUrl)
                    setPastedFiles((prev) => prev.filter((x) => x.id !== p.id))
                  }}
                >
                  <Icon name="close" size={14} />
                </button>
              </div>
            ))}
          </div>
        </div>
      )}

      {notice && <p className="muted small" style={{ margin: '4px 0 8px' }}>{notice}</p>}
      {error && <p className="error-text small" role="alert" data-testid="web-image-error">{error}</p>}

      {corsBlocked.length > 0 && (
        <div className="panel" style={{ padding: 10, marginBottom: 10 }} data-testid="web-image-cors-notice">
          <p className="small" style={{ margin: '0 0 6px' }}>
            Some sites block direct browser download. Open the image, right-click → <strong>Copy image</strong>, then press <strong>Ctrl+V</strong> here:
          </p>
          <ul className="dash-list" style={{ margin: 0 }}>
            {corsBlocked.map((b) => (
              <li key={b.id} className="small">
                <a href={b.imageUrl} target="_blank" rel="noopener noreferrer">{b.title || b.source}</a>
                <span className="muted"> · {b.source}</span>
              </li>
            ))}
          </ul>
        </div>
      )}

      {results.length > 0 && (
        <>
          <div className="web-img-grid" data-testid="web-image-grid">
            {results.map((item, idx) => {
              const selIdx = selectedIds.indexOf(item.id)
              const selected = selIdx >= 0
              return (
                <div
                  key={item.id}
                  className={`web-img-tile${selected ? ' selected' : ''}`}
                >
                  <button
                    type="button"
                    className="web-img-tile-main"
                    aria-pressed={selected}
                    aria-label={`${selected ? 'Deselect' : 'Select'} ${item.title}`}
                    data-testid={`web-image-tile-${idx}`}
                    onClick={() => toggleSelect(item.id)}
                  >
                    <div className="web-img-media">
                      <WebImageThumb item={item} />
                    </div>
                    <span className="web-img-cap">{item.title}</span>
                    <span className="web-img-src">{item.source}</span>
                  </button>
                  <button
                    type="button"
                    className="web-img-preview-btn"
                    aria-label={`Preview ${item.title || 'web image'}`}
                    title="Preview larger"
                    data-testid={`web-image-preview-btn-${idx}`}
                    onClick={() => setPreviewIdx(idx)}
                  >
                    <Icon name="fullscreen" size={14} />
                  </button>
                  {selected && <span className="web-img-badge" aria-hidden="true">{selIdx + 1}</span>}
                </div>
              )
            })}
          </div>
          {hasMore && (
            <div style={{ textAlign: 'center', marginTop: 10 }}>
              <button
                type="button"
                className="btn tonal sm"
                disabled={searching}
                data-testid="web-image-more"
                onClick={() => void runSearch(lastQuery || query, engine, page + 1, true)}
              >
                {searching ? 'Loading…' : 'Load more'}
              </button>
            </div>
          )}
        </>
      )}

      {!searching && !error && results.length === 0 && (
        <p className="muted small" style={{ margin: '12px 0' }} data-testid="web-image-empty">
          {lastQuery
            ? `No images found for “${lastQuery}”. Try different keywords or open Google Images above and paste an image with Ctrl+V.`
            : 'Type keywords above to search free web images (Openverse + Wikimedia) or switch to Google Images with a free Serper.dev key.'}
        </p>
      )}

      {previewIdx != null && results.length > 0 && (
        <WebImageLightbox
          images={results}
          initialIndex={previewIdx}
          isCompleted={(img) => selectedIds.includes(img.id)}
          actionLabel={(_, isSelected) => (isSelected ? 'Selected' : 'Select')}
          allowActionWhenCompleted
          onPrimaryAction={(img) => toggleSelect(img.id)}
          onClose={() => setPreviewIdx(null)}
        />
      )}
    </Dialog>
  )
}
