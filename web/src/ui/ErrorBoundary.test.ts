import { describe, expect, it } from 'vitest'
import { isChunkLoadError } from './ErrorBoundary'

describe('ErrorBoundary chunk error detection', () => {
  it('recognises stale dynamic import and Vite preload failures across browsers', () => {
    expect(isChunkLoadError(new TypeError('Failed to fetch dynamically imported module: https://ddastoor.github.io/MyKeep/assets/screens-old.js'))).toBe(true)
    expect(isChunkLoadError(new Error('Importing a module script failed.'))).toBe(true)
    expect(isChunkLoadError(new Error('error loading dynamically imported module'))).toBe(true)
    expect(isChunkLoadError(new Error('Unable to preload CSS for assets/index.css'))).toBe(true)
    expect(isChunkLoadError(new Error('Regular runtime bug'))).toBe(false)
  })
})
