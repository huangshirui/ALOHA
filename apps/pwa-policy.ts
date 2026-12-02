/** Authenticated HTML must reach Access on every navigation. Only build-time
 * static assets may be precached; never cache API responses or login HTML.
 * Independent app scopes and auto-update remain owned by each surface.
 */
export function authenticatedPwaWorkbox(extraIgnores: string[] = []) {
  return {
    navigateFallback: null,
    cleanupOutdatedCaches: true,
    globIgnores: ['**/node_modules/**/*', '**/*.html', ...extraIgnores],
  }
}
