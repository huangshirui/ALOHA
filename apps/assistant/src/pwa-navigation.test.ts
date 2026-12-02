import { describe, expect, it } from 'vitest'
import { authenticatedPwaWorkbox } from '../../pwa-policy'

describe('authenticated PWA navigation boundary', () => {
  it('does not provide a cached navigation fallback for any route', () => {
    expect(authenticatedPwaWorkbox().navigateFallback).toBeNull()
    expect(authenticatedPwaWorkbox().globIgnores).toContain('**/*.html')
    expect(authenticatedPwaWorkbox().cleanupOutdatedCaches).toBe(true)
  })
  it('preserves surface-specific exclusions', () => {
    expect(authenticatedPwaWorkbox(['**/pdf-assets/**']).globIgnores).toContain('**/pdf-assets/**')
  })
})
