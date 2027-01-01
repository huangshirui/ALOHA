# ALOHA architecture baseline

This document records the current target boundary for the ALOHA repository.

ALOHA is one personal digital-life product and one LifeSpace Application Context with multiple first-party PWA surfaces. ALOHA Assistant is the Agent-oriented surface; Health, Finance and future domain surfaces are peer product surfaces, not sub-agents or separate LifeSpace applications.

## Product surface topology

```text
                         ALOHA
                one product / application
                           |
          +----------------+----------------+
          |                |                |
          v                v                v
     Assistant PWA      Health PWA      future PWA
      /assistant/         /health/       /<surface>/
          |                |                |
          |                |                |
          +-------- shared platform/backend boundaries -------+
                           |
                        LifeSpace
```

Each PWA surface is independently buildable and independently releasable. Its install identity, manifest, icon, UI and route scope belong to that surface.

PWA deployment separation does not imply duplicated application identity, duplicated authorization systems or duplicated backend services.

See `docs/pwa-deployment.md` for the deployment contract and staged migration state.

## ALOHA Assistant architecture

Assistant is the Agent-oriented ALOHA surface. Preserve the logical path:

```text
ALOHA Assistant PWA / future Assistant channels
              |
              v
       Gateway（网关）
  ALOHA Interaction Protocol
              |
              v
 Agent Control（智能体控制层） <---- LifeSpace Identity
  Conversation / Run state
  Identity / Context / Policy
              |
              v
Canonical Run Envelope（规范运行信封）
              |
              v
 Runtime Adapter（运行时适配器）
              |
              v
      Runtime Backend
      n8n Agent (MVP)
              |
      +-------+---------+---------+
      |       |         |         |
      v       v         v         v
 LifeSpace  n8n      Search /   future
 Core Tool  Workflow  other Tool  Tools
```

The Assistant architecture has two stable protocol boundaries:

1. **Gateway -> Agent Control:** ALOHA Interaction Protocol（ALOHA 交互协议）.
2. **Agent Control -> Runtime Adapter:** Canonical Run Envelope（规范运行信封）under the Runtime Contract（运行时契约）.

The Runtime Adapter converts the Envelope into the selected Runtime request and normalizes Runtime output back into ALOHA events.

Agent Control is not the model/runtime engine and does not own a generic Tool Loop.

## Other PWA surfaces

A domain surface such as Health is not required to send ordinary structured data access through Agent Control.

The following must be decided explicitly when a domain is implemented:

- the owning domain/model source of truth;
- the trusted API/BFF path used by the browser;
- read/write authorization and attribution;
- offline/cache/sync behavior where applicable;
- any Agent-assisted actions and whether they enter the Assistant/Agent-Control path.

Do not infer these choices from the Assistant architecture.

The Health prototype is merged; Draft PR #37 adds a same-origin trusted LifeSpace BFF for seven Console-published domain models, and a separate per-user SQLite-backed Durable Object for ALOHA-only body-point/attention presentation state. This historical prototype description does not impose a mandatory staging acceptance gate. The current release policy is Production-first; see `docs/pwa-deployment.md`.

## Gateway（网关）

Gateway is the shared Assistant channel/transport boundary and may also expose shared ALOHA API routes where an explicit contract assigns that responsibility.

For Assistant it owns:

- external request admission and authentication handoff;
- first-party / future channel adaptation;
- ALOHA Interaction Protocol transport;
- HTTP/SSE/session transport and routing;
- transport-level controls.

Gateway does **not** own model reasoning, Tool Loop, Conversation / Run product state, Confirmation policy or domain business semantics.

Do not route every future domain surface through Gateway by default merely because Gateway already exists.

## Agent Control（智能体控制层）

Agent Control is an Assistant/Agent product boundary, not the backend for every ALOHA screen.

For Assistant it owns:

1. **Conversation / Run state** — durable ALOHA Conversation and Run lifecycle.
2. **Trusted identity binding** — bind verified LifeSpace Principal, ALOHA Agent Actor and ALOHA Application Context.
3. **Context / policy assembly** — attach only Context and ALOHA product policy required by the current Run.
4. **Canonical Run Envelope** — emit the stable Runtime-facing ALOHA request.
5. **Canonical events** — normalize Runtime status/result/error into ALOHA semantics.

Agent Control does not own the model/reasoning loop or generic Tool Loop.

## Runtime Contract / Runtime Backend

The Runtime Backend is replaceable. The MVP Runtime remains **n8n Agent**.

Runtime Adapter has one main job:

> translate the Canonical Run Envelope into the concrete Runtime request, then translate Runtime output back into ALOHA semantics.

Runtime-specific SDK/protocol/session/event details stay behind the adapter. Do not build generic multi-runtime negotiation for the MVP.

## LifeSpace boundary

LifeSpace remains the authority for Identity（身份）, Principal（权限主体）, Actor（执行者）, Application Context（应用上下文）, Space/Grant and Shared Reality（共享现实）for the data it owns.

All ALOHA PWA surfaces remain part of the same registered ALOHA LifeSpace Application by default.

### Assistant identity path

For a real authenticated Assistant Run:

```text
Principal = LifeSpace User / usr_*
Actor     = ALOHA Agent / agt_*
Application = ALOHA
```

Agent Control resolves trusted identity server-side. Client-supplied IDs, grants or scopes are not authorization authority.

### LifeSpace Core as capability/domain provider

LifeSpace Core remains an independent Shared Reality and domain capability provider. Assistant may reach it through a Runtime Tool / MCP / adapter path. A structured domain PWA may later use a different explicitly designed trusted API path.

Neither path moves LifeSpace domain authorization logic into ALOHA.

## Capability and Confirmation boundary

Two Assistant concepts remain separate:

- **ALOHA-managed Capability（ALOHA 管理能力）** — capability exposed through an ALOHA-controlled invocation path.
- **Runtime Tool（运行时工具）** — tool configured for the Runtime, such as LifeSpace Tool or n8n Workflow Tool.

Confirmation is an ALOHA Agent product behavior, not a substitute for LifeSpace domain authorization. High-impact confirmation enforcement must remain outside the model.

## ALOHA Hub, common /settings route and AISR account (implemented / 2026-10-30)

The **ALOHA Hub is a shared UI component**, not a new Identity provider or
account database. `@aloha/ui/AlohaHub.vue` is consumed by Health and Assistant.
`@aloha/ui/AlohaHubSettings.vue` is the shared settings page presentation.

```text
aloha.aisr.online/
  /assistant/*  -> ALOHA Assistant PWA (migration still pending)
  /health/*     -> ALOHA Health PWA
  /settings*    -> ALOHA shared Settings utility (not an installable PWA)
```

- **Settings**: `aloha.aisr.online/settings` canonicalizes to `/settings/`.
  Unlike the domain PWAs, this is a non-installable, shared, independently
  deployable utility page, served by `apps/settings` / `aloha-app-settings`.
  It is **not nested under** Health or Assistant; `/health/hub/settings`
  and `/assistant/hub/settings` were superseded and are not supported URLs.
- **Account center**: Hub and Settings open `https://account.aisr.online/`
  in a new tab. Account editing/security belongs there, in another project.
- **User profile**: LifeSpace Identity `GET /api/v1/me` owns the global
  `displayName` and `avatarUrl` (same as HomeMew Web); family Person
  nicknames/avatars are Space-scoped data and **not** account profile.
  The Settings BFF independently authenticates signed Access evidence through
  LifeSpace Identity and proxies only the current user's bounded profile/avatar,
  never browser-exposed backend credentials.
- **ALOHA workspace binding (candidate)**: one current Space pointer per verified LifeSpace User, stored by a per-user SQLite Durable Object owned by Settings Worker. On first use or confirmed loss of membership, Settings explicitly offers creation of a normal Space or binding an existing current member Space. No browser preference, migration, implicit first match or automatic retry after an ambiguous Core create. Valid binding is reused and is not an authority grant; Account remains the management entry. Health resolves through its trusted BFF; every Core operation retains its own authorization and own-Person check. Assistant currently has no personal Space routing; future domain operations must resolve the same binding, not invent a second selection.
- **Staging isolation**: keep the original Named Preview per Worker, with its automatically isolated DO namespace. Production Health calls Settings' private read-only WorkspaceReader Service Binding. Named Health Preview cannot bind another Preview, so it calls the existing Settings Named Preview over HTTPS using a narrowly scoped Cloudflare Access service token and forwards the original verified user assertion; Settings re-verifies the user through staging Identity and only returns that user's binding. Health verifies the returned user and current Core membership. The HTTP route is Preview-only, read-only and not exposed in Production. No cross-environment fallback; no extra Worker. When a live cross-Preview experiment is needed, deploy Settings Preview before Health Preview. Ordinary releases use Production Settings before dependent Production Health; no mandatory Preview parity.
- **Health MVP boundary**: manual health CRUD, observations/trends, files
  and relationships are the baseline candidate. AI import/Agent (Issue #43)
  and HealthRegimen ↔ Task/Recurrence (Issue #44) are later work.

No Production route is automatically activated merely by checking in this code.


## Multi-PWA deployment boundary

Target production topology:

```text
aloha.aisr.online/
  /assistant/*  -> Assistant PWA + thin Gateway Worker
  /health/*     -> Health PWA + domain BFF Worker
  /finance/*    -> Finance PWA + domain BFF Worker
  /things/*     -> Things PWA + domain BFF Worker
  /settings*    -> Settings + application configuration Worker

Assistant/Gateway -> private Agent Control Worker -> Runtime Backends
```

PWA scopes must not overlap. The root path is not a fifth installable PWA in the target topology. Target six logical Workers: five product-facing deployment units plus private Agent Control. DO/D1/R2/Queue are owned by the responsible Worker, not independent services by default. Gateway remains a logical transport boundary within the Assistant deployment until a concrete separate-channel need justifies a split. Domain BFFs call LifeSpace directly for ordinary CRUD; Settings is only for shared application configuration, not a data proxy. External professional Runtime Backends are not additional ALOHA Workers. Finance and Things remain scaffolds until needed. This is the target, not a migration of Assistant in this change.

### Current migration state

- `apps/web` has been retired.
- `apps/assistant` owns the existing Assistant UI.
- Assistant still uses the transitional root-scope manifest and is physically served with the Gateway Worker in production. This remains until the current LifeSpace-dependent Assistant upgrade/cutover is ready.
- `apps/health` owns Health UI and the `/health/` PWA identity with an independent Preview Worker; trusted LifeSpace BFF and the per-user DO state class are merged, with Production activation still separate.
- the production `/health/*` route is not activated yet.

This staged state is deliberate: repository ownership can be corrected without forcing a production routing migration at the same time.

## Repository responsibilities

### `apps/assistant`

ALOHA Assistant PWA and its first-party Agent interaction experience.

### `apps/health`

ALOHA Health PWA. Interactive prototype merged; trusted seven-model LifeSpace BFF and user-owned SQLite DO display state are staged in Draft PR #37, not Production.

### future `apps/<surface>`

Independent PWA surfaces with non-overlapping install scopes and release boundaries.

### `workers/gateway`

Shared external transport/API boundary. It continues to serve Assistant static assets only as a transitional production arrangement.

### `workers/agent-control`

Assistant Conversation / Run control, trusted identity/context assembly, Canonical Run Envelope production, Runtime selection and canonical event normalization.

### `packages/contracts`

Stable shared ALOHA/Assistant interaction, Run, Context and Runtime-facing contracts. Do not add a domain contract here merely because two UIs might theoretically use it.

### `packages/runtime-n8n`

Concrete mapping between the ALOHA Runtime Contract and the controlled n8n Agent workflow.

### `packages/capabilities`

ALOHA-managed capability registry/adapters. Do not use this package as a generic registry for all Runtime-native Tools or domain APIs.

## Current implementation order

1. Keep existing Assistant M0-M3 behavior stable while the required LifeSpace upgrade is completed.
2. Keep the independently deployed Health PWA boundary. Publish the seven ordinary Health models through LifeSpace Console; validate the BFF and DO integration with automated checks, direct Production smoke checks, and isolated testing where risk warrants it under the Production-first policy.
3. When LifeSpace-dependent Assistant work is ready, finish Assistant integration and separately cut Assistant production from root/Gateway static hosting to its independent `/assistant/` PWA Worker.
4. Activate Health production routing only when Health has a release-ready UI, final icon assets and an explicitly designed trusted data/API boundary.
5. Add Finance or other surfaces only when their product scope is concrete; reuse the same independent-PWA pattern rather than copying Assistant internals.

## Assistant Android host / Android 客户端

Assistant has two client forms within the same product and application identity:
the existing standalone PWA and an Android native host that bundles its shared
Web application. Records, Assistant interaction and dynamic application UI
belong to the shared Web code; background location and connected-device capture
belong to the Android native layer. A native collector does not depend on the
WebView lifecycle.

Target local-data boundary: a common application-facing storage contract with
browser-backed persistence in standalone PWA and native persistence in Android.
Each installation has its own local store. Offline writes must be durable before
sync; sync must use verified user authority, stable identifiers, idempotent
retry and an explicit remote data contract. Device observations and human
confirmations are raw information (L0); inferred results must not overwrite them.
Do not cache authenticated HTML or bypass the existing Gateway trust boundary.

Initial implementation under `apps/assistant/android` is a local-only development
baseline: packaged Web shell, native location capture and encrypted local store.
It does not yet implement authenticated network transport, shared record storage,
cloud sync, boot recovery or maps. The Footprint validation build has an
ALOHA-owned adaptive sampling policy with replaceable local positioning, motion
and software boundary-evidence contracts. Native Android is the initial adapter;
optional third-party adapters may replace or supplement these capabilities, not
own the L0 observations or scheduling policy. A per-session runtime configuration and local diagnostics/export support device experiments. The second validation algorithm separates provisional scheduling evidence, delayed consistency assessments and derived sample selection from immutable L0 observations. Coarse evidence may inform movement but cannot prove a precise route or stop; gaps form separate segments. The encrypted diagnostics table is additive to the raw store. No third-party adapter or production service boundary is changed. Effectiveness, migration and energy impact require device validation. This is not a new
deployable PWA surface and does not activate or modify any production route.
See [Android development baseline](../apps/assistant/android/README.md).

## Perception V1 / 原始信息采集实验

Perception owns Capture, Subscription and Raw Data Storage, not semantic
interpretation. Raw Data Storage uses a versioned Metadata Envelope and an
asynchronous Save Queue (SQLite-backed DO + Alarm + private temporary R2).
The Notion RawStore adapter writes append-only blocks under Source × UTC Day
pages, with distinct Accepted and verified Stored acknowledgements. This single-owner
experiment does not change LifeSpace, publish L2 models or migrate existing
records. The device credential is limited to its configured Trace source and
write-only; the owner credential is separate. Storage IDs and secrets are
deployment-only. Trace L1 V2 is a derived, on-demand result, never an L0 mutation.
See the Perception API contract for limits and failure semantics.

## Perception Trace V1 read boundary / 足迹查询认证

Trace is an independent PWA and does not require a second browser credential.
Its BFF forwards only allowlisted GET reads and the signed Access assertion to
Perception’s private named TraceReader entrypoint. Perception verifies issuer,
audience, signature, lifetime and the configured single-owner identity before
using its server-side Owner credential against the existing ledger. The public
Capture API retains its distinct device and owner bearer authentication. Neither
LifeSpace nor the L2 model nor the capture algorithm is affected.

Trace BFF paginates internal verified L0 inputs, then reconstructs once across the
complete bounded interval using the same L1 V2 algorithm. No additional lasting
raw or derived store is introduced; the browser receives only the final result
and optional raw-point overlay.
