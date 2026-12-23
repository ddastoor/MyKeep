// Resilient remote web image thumbnails + full-screen preview lightbox (1:1 parity with Android WebImagePreviewDialog.kt).
// Used by Deeper Insights Suggested images and Search web images so users can inspect full-res previews before adding.
import { useEffect, useMemo, useRef, useState } from 'react'
import { createPortal } from 'react-dom'
import { isAllowedImageUrl } from '../domain/captureAppend'
import type { WebImageResult } from '../domain/webImages'
import { Icon } from './Icon'

/** Ordered distinct http(s) URLs to try for a remote web image (thumbnail ↔ full-res fallback). */
export function candidateImageUrls(item: WebImageResult, preferFullRes = false): string[] {
  const ordered = preferFullRes
    ? [item.imageUrl, item.thumbnailUrl]
    : [item.thumbnailUrl, item.imageUrl]
  const seen = new Set<string>()
  const out: string[] = []
  for (const raw of ordered) {
    const u = (raw ?? '').trim()
    if (!u || !isAllowedImageUrl(u) || seen.has(u)) continue
    seen.add(u)
    out.push(u)
  }
  return out
}

export function WebImageThumb({
  item,
  preferFullRes = false,
  alt,
  className = '',
  darkSurface = false,
  zoomed = false,
}: {
  item: WebImageResult
  preferFullRes?: boolean
  alt?: string
  className?: string
  darkSurface?: boolean
  zoomed?: boolean
}) {
  const candidates = useMemo(
    () => candidateImageUrls(item, preferFullRes),
    [item.thumbnailUrl, item.imageUrl, preferFullRes],
  )
  const key = candidates.join('\n')
  const [attemptIdx, setAttemptIdx] = useState(0)
  const [loaded, setLoaded] = useState(false)
  const [allFailed, setAllFailed] = useState(candidates.length === 0)

  useEffect(() => {
    setAttemptIdx(0)
    setLoaded(false)
    setAllFailed(candidates.length === 0)
  }, [key, candidates.length])

  const activeUrl = candidates[attemptIdx]

  return (
    <div className={`web-img-thumb-wrap${darkSurface ? ' dark' : ''}${loaded ? ' loaded' : ''}${className ? ' ' + className : ''}`}>
      {activeUrl && !allFailed && (
        <img
          key={activeUrl}
          src={activeUrl}
          alt={alt ?? (item.title || 'Suggested web image')}
          referrerPolicy="no-referrer"
          loading={preferFullRes ? 'eager' : 'lazy'}
          className={zoomed ? 'zoomed' : undefined}
          onLoad={() => setLoaded(true)}
          onError={() => {
            if (attemptIdx + 1 < candidates.length) {
              setLoaded(false)
              setAttemptIdx((i) => i + 1)
            } else {
              setLoaded(false)
              setAllFailed(true)
            }
          }}
        />
      )}
      {!loaded && !allFailed && <span className="web-img-loading" aria-hidden="true" />}
      {allFailed && (
        <div className="web-img-unavail" data-testid="web-image-unavailable">
          <Icon name="image" size={20} />
          <span>Preview unavailable</span>
        </div>
      )}
    </div>
  )
}

export function WebImageLightbox({
  images,
  initialIndex,
  isCompleted,
  isBusy = false,
  actionLabel = (_, done) => (done ? 'Added' : 'Add to note'),
  allowActionWhenCompleted = false,
  onPrimaryAction,
  onClose,
}: {
  images: WebImageResult[]
  initialIndex: number
  isCompleted: (item: WebImageResult) => boolean
  isBusy?: boolean
  actionLabel?: (item: WebImageResult, completed: boolean) => string
  allowActionWhenCompleted?: boolean
  onPrimaryAction?: (item: WebImageResult) => void
  onClose: () => void
}) {
  const [index, setIndex] = useState(() => Math.max(0, Math.min(images.length - 1, initialIndex)))
  const [zoomed, setZoomed] = useState(false)
  const closeBtnRef = useRef<HTMLButtonElement>(null)
  const closeRef = useRef(onClose)
  closeRef.current = onClose

  useEffect(() => {
    setIndex(Math.max(0, Math.min(images.length - 1, initialIndex)))
  }, [images, initialIndex])

  useEffect(() => {
    setZoomed(false)
  }, [index])

  useEffect(() => {
    const prev = document.activeElement as HTMLElement | null
    closeBtnRef.current?.focus()
    const onKey = (e: KeyboardEvent) => {
      if (e.key === 'Escape') {
        e.preventDefault()
        e.stopPropagation()
        e.stopImmediatePropagation()
        closeRef.current()
      } else if (e.key === 'ArrowLeft') {
        e.preventDefault()
        setIndex((i) => Math.max(0, i - 1))
      } else if (e.key === 'ArrowRight') {
        e.preventDefault()
        setIndex((i) => Math.min(images.length - 1, i + 1))
      }
    }
    window.addEventListener('keydown', onKey, true)
    return () => {
      window.removeEventListener('keydown', onKey, true)
      prev?.focus?.()
    }
  }, [images.length])

  if (!images.length) return null
  const current = images[Math.min(index, images.length - 1)]
  const done = isCompleted(current)
  const canOpenSource = isAllowedImageUrl(current.pageUrl)
  const meta = [current.source, images.length > 1 ? `${index + 1} / ${images.length}` : ''].filter(Boolean).join(' · ')
  const primaryDisabled = isBusy || (done && !allowActionWhenCompleted)
  const primaryText = isBusy ? 'Adding…' : actionLabel(current, done)

  return createPortal(
    <div
      className="web-img-lightbox"
      role="dialog"
      aria-modal="true"
      aria-label={current.title || 'Web image preview'}
      data-testid="web-image-lightbox"
    >
      <div className="web-img-lb-top">
        <button
          ref={closeBtnRef}
          type="button"
          className="icon-btn"
          aria-label="Close preview"
          data-testid="web-image-preview-close"
          onClick={onClose}
        >
          <Icon name="close" />
        </button>
        <div className="web-img-lb-head">
          <div className="web-img-lb-title" data-testid="web-image-preview-title">
            {current.title || current.source || 'Web image'}
          </div>
          {meta && (
            <div className="web-img-lb-meta" data-testid="web-image-preview-counter">
              {meta}
            </div>
          )}
        </div>
        {canOpenSource && (
          <a
            className="icon-btn"
            href={current.pageUrl}
            target="_blank"
            rel="noopener noreferrer"
            aria-label="Open image source"
            title="Open image source"
            data-testid="web-image-preview-source"
          >
            <Icon name="open_in_new" />
          </a>
        )}
      </div>

      <div
        className={`web-img-lb-stage${zoomed ? ' zoomed' : ''}`}
        data-testid="web-image-preview-stage"
        data-zoomed={zoomed ? 'true' : 'false'}
        onClick={() => setZoomed((z) => !z)}
        title={zoomed ? 'Click to fit screen' : 'Click to zoom in'}
      >
        <WebImageThumb
          item={current}
          preferFullRes
          darkSurface
          zoomed={zoomed}
          className="web-img-lb-media"
        />
      </div>

      <div className="web-img-lb-foot">
        {images.length > 1 ? (
          <div className="web-img-lb-nav">
            <button
              type="button"
              className="icon-btn"
              aria-label="Previous image"
              disabled={index <= 0}
              data-testid="web-image-preview-prev"
              onClick={() => setIndex((i) => Math.max(0, i - 1))}
            >
              <Icon name="back" />
            </button>
            <button
              type="button"
              className="icon-btn"
              aria-label="Next image"
              disabled={index >= images.length - 1}
              data-testid="web-image-preview-next"
              onClick={() => setIndex((i) => Math.min(images.length - 1, i + 1))}
            >
              <span style={{ display: 'inline-flex', transform: 'scaleX(-1)' }}><Icon name="back" /></span>
            </button>
          </div>
        ) : <span />}

        <div className="web-img-lb-actions">
          <button
            type="button"
            className="btn web-img-lb-close-btn"
            data-testid="web-image-preview-done"
            onClick={onClose}
          >
            Close
          </button>
          {onPrimaryAction && (
            <button
              type="button"
              className={`btn ${done ? 'tonal' : 'primary'}`}
              disabled={primaryDisabled}
              data-testid="web-image-preview-add"
              onClick={() => onPrimaryAction(current)}
            >
              <Icon name={done ? 'check' : 'add'} size={16} />
              {primaryText}
            </button>
          )}
        </div>
      </div>
    </div>,
    document.body,
  )
}
