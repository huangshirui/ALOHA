import assert from 'node:assert/strict'
import {readFileSync} from 'node:fs'

// Check emitted workers, not only the Vite config. A protected page must
// never be satisfied by a precache route or a navigation fallback.
for (const surface of ['assistant','health','finance','things']) {
  const dir = surface === 'assistant' ? 'dist' : 'dist/' + surface
  const worker = readFileSync('apps/' + surface + '/' + dir + '/sw.js','utf8')
  assert.match(worker,/precacheAndRoute/,`${surface}: static precache missing`)
  assert.match(worker,/cleanupOutdatedCaches/,`${surface}: outdated precache cleanup missing`)
  assert.doesNotMatch(worker,/\.html\b|NavigationRoute|createHandlerBoundToURL|registerRoute/,
    `${surface}: cached HTML or a runtime/navigation fallback can intercept Access`)
  console.log(`${surface}: authenticated navigation and static precache boundary verified`)
}
