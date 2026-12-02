import { afterEach, describe, expect, it, vi } from 'vitest'
import { authenticatedFetch, BrowserConnectionError, isAuthenticationRedirect } from '../../browser-session'
import { getAlohaWorkspace, HealthApiError } from './health-api'
afterEach(() => vi.unstubAllGlobals())
describe('Access session recovery', () => {
  it('requests explicit HTTP 401, never caches or follows redirects', async () => {
    const fetch = vi.fn(async (_input: RequestInfo | URL, init?: RequestInit) => {
      expect(new Headers(init?.headers).get('X-Requested-With')).toBe('XMLHttpRequest')
      expect(init?.cache).toBe('no-store')
      expect(init?.redirect).toBe('manual')
      return new Response(null, {status:401})
    })
    vi.stubGlobal('fetch', fetch)
    await expect(getAlohaWorkspace()).rejects.toMatchObject({status:401})
    expect(fetch).toHaveBeenCalledTimes(1)
  })
  it('does not retry or follow ambiguous mutation redirects', async () => {
    const fetch = vi.fn(async () => new Response(null,{status:302}))
    vi.stubGlobal('fetch',fetch)
    expect(isAuthenticationRedirect(await authenticatedFetch('/api/synthetic',{method:'POST'}))).toBe(true)
    expect(fetch).toHaveBeenCalledTimes(1)
    await expect(getAlohaWorkspace()).rejects.toBeInstanceOf(HealthApiError)
  })
  it('distinguishes network failure from a confirmed 401 and preserves aborts',async()=>{
    const fetch=vi.fn().mockRejectedValue(new TypeError('Failed to fetch'))
    vi.stubGlobal('fetch',fetch)
    await expect(getAlohaWorkspace()).rejects.toBeInstanceOf(BrowserConnectionError)
    const controller=new AbortController();controller.abort()
    await expect(authenticatedFetch('/api/synthetic',{signal:controller.signal})).rejects.toBeInstanceOf(TypeError)
  })
})
