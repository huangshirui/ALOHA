# ALOHA Trace V8 validation candidate / V8 验证候选

## Boundaries / 边界

Capture stores original observations, not L1 interpretation. Trace L0 determines when and what to request; V7 remains selectable. Android's existing version-1 L1 export is unchanged and is not the future cloud path. Trace L1 V2 is deterministic and versioned, keeps original evidence references, never replaces the original record, and runs on the server. Trace PWA is a separate /trace/ surface in the same ALOHA Application Context.

This candidate includes the Android encrypted SQLite non-destructive migration and destination-scoped pending/acknowledged records, Wi-Fi and Bluetooth system connection events (no active scans and no identifiers), distance/time route budget, and local server/PWA validation. It **does not** activate automatic upload or a private-data cloud route: an authenticated staging LifeSpace published L0 model contract and application policy, current Space authorization, device login/session integration, and isolated protected preview must be provisioned/verified first. Do not embed a trusted credential in an APK or use a production fallback. The in-memory scoped reference repository is for tests only, not a LifeSpace replacement. The loopback server processes imported inputs in memory, does not expose a public endpoint or persist imported data; use only in a trusted local environment. Do not commit historical observations.

## Validation / 验证
- `node --test apps/trace/test/*.test.mjs`
- `node apps/trace/src/server.mjs` opens a localhost-only preview at `http://127.0.0.1:8788/trace/`; optional map tiles disclose the requested map area to the tile provider.
- Android CI: existing assistant debug workflow. Test signing is unchanged.
- Historical V4/V6/V7 export regression: run reconstruct on the private files locally, not on GitHub.
- No Android L1 V2 and no production deployment.

## Isolated cloud preview / 隔离测试部署

The synthetic-only Worker is built using `node apps/trace/src/build-preview.mjs`. It serves the Trace PWA and reconstructs synthetic data on the server, rejects all POST requests, has no LifeSpace or persistence bindings, and must be deployed only behind an existing owner-only Access policy. The validation deployment has been created; unauthenticated HTTPS requests redirect to Access. Authenticated browser acceptance remains pending. No production route was changed.

## Remaining acceptance / 待验收
Device capture/background behavior, Wi-Fi/Bluetooth callbacks, GPS duty cycle and location quality need real-device validation. Native system geofence and shared active-request coordinator across independent consumers are not yet implemented. The initial L1 reconstruction is a baseline: indoor/outdoor and transport type are unknown unless evidence is reliable; place resolution, confirmed L0 ingestion and affected-window durable recomputation are not yet integrated. Private upload cannot be enabled before a real verified authority and published data contract.
