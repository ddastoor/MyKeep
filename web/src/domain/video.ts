// Size and length caps for camera videos, the same as Android's VideoLimits.kt: at most a minute,
// 720p, about 2.5 Mbit/s (roughly 20 MB a minute), so videos sync through Drive like photos.

export const MAX_VIDEO_MS = 60_000
export const VIDEO_WIDTH = 1280
export const VIDEO_HEIGHT = 720
export const VIDEO_BITS_PER_SECOND = 2_500_000
export const AUDIO_BITS_PER_SECOND = 96_000
/** A video bigger than this isn't attached. */
export const MAX_VIDEO_BYTES = 50 * 1024 * 1024

/**
 * The recording format: MP4 (H.264/AAC) where the browser can record it, since every phone and
 * browser plays it back; WebM otherwise (Android plays that too). Empty when nothing fits.
 */
export function pickVideoMime(isSupported: (mime: string) => boolean): string {
  const options = [
    'video/mp4;codecs=avc1.42E01E,mp4a.40.2',
    'video/mp4;codecs=avc1,mp4a',
    'video/mp4',
    'video/webm;codecs=vp9,opus',
    'video/webm;codecs=vp8,opus',
    'video/webm',
  ]
  return options.find((m) => { try { return isSupported(m) } catch { return false } }) ?? ''
}

/** File extension for a recorded video's MIME type. */
export function videoExtension(mime: string): string {
  const base = mime.split(';')[0].trim().toLowerCase()
  return base === 'video/mp4' ? 'mp4' : base === 'video/quicktime' ? 'mov' : 'webm'
}
