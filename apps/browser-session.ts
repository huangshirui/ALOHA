/** Access returns an HTTP 401 for expired AJAX sessions with this header.
 * Never follow authentication redirects as API requests or replay mutations.
 * https://developers.cloudflare.com/cloudflare-one/access-controls/access-settings/session-management/#ajax
 */
export const accessRequestHeaders = { 'X-Requested-With': 'XMLHttpRequest' } as const

export class BrowserConnectionError extends Error {
  constructor() {
    super(typeof navigator !== 'undefined' && navigator.onLine === false
      ? '当前设备已离线，请联网后重试。'
      : '暂时无法连接服务，请检查网络或重新登录后重试。')
    this.name = 'BrowserConnectionError'
  }
}

/** Keep aborts and other errors intact; a failed fetch alone cannot prove expiry. */
export async function authenticatedFetch(input: RequestInfo | URL, init: RequestInit = {}): Promise<Response> {
  const headers = new Headers(init.headers)
  headers.set('X-Requested-With', accessRequestHeaders['X-Requested-With'])
  try {
    return await fetch(input, { ...init, headers, cache: 'no-store', redirect: 'manual' })
  } catch (error) {
    if (error instanceof TypeError && !init.signal?.aborted) throw new BrowserConnectionError()
    throw error
  }
}

export function isAuthenticationRedirect(response: Response): boolean {
  return response.type === 'opaqueredirect' || (response.status >= 300 && response.status < 400)
}
