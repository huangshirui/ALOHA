# Assistant Lite / 临时实验版

Disposable branch-only structured personal workspace. Not the formal Agent Assistant, not a Named Preview and not a new LifeSpace application. First version: today (today's events and due/overdue tasks), seven-day agenda, pending/completed tasks, create/edit and Task complete/reopen Actions, and Activity list/create/edit with explicit planned/active/completed/cancelled lifecycle Actions. Activity is an undertaking (e.g. a trip), not a calendar occurrence. New Activity follows Core's active default; reset sets planned. The separate Activity page loads only on demand; Today does not query it. Activity detail browses outgoing and incoming relates_to edges (20/page), with hydrated labels; existing Event, Task, Activity, Goal, Habit, DayRecord, Anniversary and Wish candidates can be searched and selected (20/page, at most 20 per atomic batch). Targets use current Core read authority within the same bound Space, not a second participant restriction; the container itself must include the current Person. Incoming links are read-only. Outgoing unlink removes only the edge. New related Event/Task uses atomic native create + relation_create with clientRef. Other target creation remains in its owning app. No custom relation table or new model. Only records involving the verified current Person in the existing bound Space. No cross-space aggregation, private persistence, Agent runtime, new models, offline data, or installable PWA scope. Current Host entry is /lite/ on the existing protected ALOHA origin. Relative assets and API URLs support both this mount and the historical independent Worker comparison. The root service worker must not use navigation fallback or cache Lite HTML/API; verify existing installed browsers.

## Independent Worker baseline (retained for comparison, release paused)

The owner accepted the Dynamic Application Host + Durable Object Facet experiment as the next implementation. Do not deploy the independent baseline while this candidate is evaluated. See ../../workers/dynamic-app-host/README.md.

## Single operational environment / 单环境发布

Owner requested no staging/production split for this disposable application. Deploy exactly one Worker `aloha-assistant-lite` using `wrangler deploy` and the existing live ALOHA Application/Settings/Core. No Named Preview, no staging Worker, no main merge. The formal Assistant and all other surfaces keep their existing release policies.

GitHub Actions CI on the experiment branch is verification only. A new branch-only workflow_dispatch workflow is not discoverable from the default branch, so do not depend on one or merge the experiment to enable it. Use the following reviewed CLI release path from the repository root, with a locally authenticated Wrangler session and the correct account selected. No secrets in command arguments, logs or source.

1. Checkout `experiment/assistant-lite` and verify the exact reviewed commit has passed CI. Install dependencies and run `node apps/assistant-lite/release.mjs --check` (root checks, isolated tests, configuration assertion and dry-run).
2. First-time bootstrap only: `node apps/assistant-lite/release.mjs --bootstrap`. This creates the independent Worker without a public route, workers.dev or Preview URL. It intentionally does not require secrets until the Worker exists; it refuses to bootstrap an existing Worker. Do not activate a domain yet.
3. Set the three runtime secrets using the Cloudflare dashboard or interactive `wrangler secret put` in `apps/assistant-lite`: `LIFESPACE_APPLICATION_CREDENTIAL` (dedicated credential under the existing ALOHA Application), `LIFESPACE_IDENTITY_BASE_URL`, `LIFESPACE_CORE_BASE_URL`. Verify WorkspaceReader binding. Do not copy secret values from other Workers. Confirm model publication and app policy in the actual backend.
4. Use `node apps/assistant-lite/release.mjs --deploy` for a configured release. It verifies binding names before deploy, checks the isolated branch and clean worktree, runs tests/dry-run, and requires explicit interactive confirmation. It does not add any routes or Access applications.
5. Protect the chosen dedicated hostname with Cloudflare Access before exposing it; register that Access audience under the existing ALOHA Application via Identity control plane. Confirm the policy admits only intended users. Then attach the custom domain to this Worker and verify anonymous denial, authenticated read-only smoke, mobile/desktop and permitted real operations. Do not replace the existing ALOHA route or audience. Do not use a public bypass.

For repeat releases use the same `--deploy` path. Do not create a second environment. A code rollback affects only this Worker and does not undo shared LifeSpace records/relations.

## Release gates (not deployed)
- Use only the experiment branch. Run root npm install --legacy-peer-deps and npm run check, plus node --experimental-strip-types --test apps/assistant-lite/*.test.mjs.
- Verify Event temporal-range overlap (including timed and all-day records), Task and Activity predicates, response shape, current membership, relation source/target authorization, atomic batch and action permissions against isolated synthetic data. Run Worker-level deny-path and browser checks before activating a live route.
- Configure a separate protected Worker origin with Cloudflare Access, register its audience under the existing ALOHA application, and inject the live Identity/Core URL and application credential as runtime configuration (never commit values). No public workers.dev or preview URLs. Verify the Settings WorkspaceReader binding and actual Event/Task/Activity read/write authorization plus optional relation target read authorization. Do not use production for preview experiments. This branch is for a separately reviewed operational temporary release, not a staging preview.
- Use the single-environment CLI release path above. No auto deployment, no main merge, no change to existing routes.
- Smoke test missing/expired assertion, cross-origin write, missing binding, revoked membership, another Person's record, stale version, no-store, page bounds, mobile and desktop. Never write real user records merely for tests.

Retirement: remove temporary route and Access audience, revoke/remove the Worker-scoped credential/configuration as appropriate, delete only the temporary Worker; keep all LifeSpace Event/Task/Activity facts, existing application and Settings binding. Do not merge this code as the formal implementation.
## Current experiment order

Ordinary DO Dynamic Application Host first; independent Worker remains comparison only and is not released. Shared generated app-logic.mjs and facet wrapper support both adapters. See ../../workers/dynamic-app-host/README.md for package compatibility and release gates.

The current release uses only the ordinary DO Host, not the historical independent Worker steps above. Reuse the shared ALOHA Access audience, do not revoke it when retiring Lite. Add/remove only exact Lite routes and scoped credentials/configuration.

## Minimal reusable ordinary Host
`manifest.json` and `business.mjs` are the current application contract; handler.mjs is the retained independent Worker comparison. The Host build discovers reviewed manifests, compiles the app and activates the release on first authenticated access. Do not use the old independent/Facet release instructions for this runtime. See ../../workers/dynamic-app-host/README.md.
