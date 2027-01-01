# Perception V1 / 原始信息接口

Single-owner experiment; no LifeSpace or L2 mutation and no historical migration.
Perception owns Capture, Subscription and Raw Data Storage. RawStore is
provider-neutral logically; the Notion Adapter is the current physical backend.

## Metadata Envelope / 元数据封装

POST /v1/capture accepts Content-Type application/vnd.aloha.capture+json:
version=1, capture_id (stable globally unique client ID), source_id, captured_at
(ISO with timezone), optional captured_until, optional source metadata object,
and payloads (1–16 entries). Each payload carries media_type, optional filename,
base64 data and optional size/sha256 assertions. Server computes size/sha256,
normalizes times to UTC and assigns received_at when staged bytes are first verified. Device
source is enforced by verified credential; owner may select a logical source.
Payload bytes remain immutable. No semantic interpretation or storage IDs in
the envelope. All examples must be synthetic.

Legacy single-payload body remains supported: X-Capture-Id, X-Source, X-Kind,
X-Captured-From / optional X-Captured-To, Content-Type and raw bytes. Limits:
4 MiB combined decoded bytes, 6 MiB transport body, 8 KiB metadata, 16 payloads.
Trace accepts one JSON array of 1–500 unique observations with valid IDs, kinds
and times within the declared interval. Do not change the V8 sampling algorithm.

## Save Queue / 异步保存队列

A single-owner SQLite-backed DO stores immutable reservation, receipt, mutation
marker and state; private R2 holds temporary encoded bytes. Durable reservation
precedes R2 write; verify bytes and persist Accepted before returning HTTP 202.
Same ID/fingerprint returns current receipt; different content returns 409.
Accepted ACK means the server owns retry; Stored means Notion bytes verified.
GET /v1/capture/{id} reads receipt (device restricted to its configured source).
Status: staging (not acknowledged), accepted, saving, retry_wait, reconciling,
blocked, stored. Alarm retry with exponential backoff and Retry-After; after
12 attempts retain data and block. Owner POST /v1/capture/{id}/resume retries
without clearing ambiguous mutation markers. R2 is deleted only after the
Stored state is committed. Unacknowledged interrupted staging can recover if
R2 bytes landed, or be repaired by client retry. No automatic raw-data deletion.

## Notion Adapter

Source × UTC Day page, assigned by acquisition start, including late arrival.
The existing database title property is named Capture ID for compatibility;
new page titles are source × day (not record IDs). Source and Captured are page
properties; no per-capture page or change/migration of existing rows.
One append-only toggle per logical record with versioned JSON envelope in its
rich text; code children with numbered captions for small UTF-8 payloads,
file children for binary or larger content. Supported media use native file
bytes; unknown MIME types use reversible base64 Markdown file parts below 5 MB. Code rich text pieces use at most
900 Unicode code points; request guard 100 children and 450 KB JSON.
Read back payload parts and verify original length/SHA-256 before Stored.
Shared durable bucket reservation prevents concurrent duplicate creation.
Ambiguous create/append outcomes reconcile via provider lookup; if no match
is visible, do not blindly recreate. An operator must investigate unresolved
provider outcomes. No guarantee of exactly-once across an ambiguous provider
write; fail closed rather than duplicate. V1 serializes provider operations
for the single owner and paces Notion API calls; actual provider concurrency
and rate-limit behavior require live acceptance. HTTP redirects are always
handled manually and rejected without forwarding credentials or following a
signed URL redirect. Request-construction, timeout, transport, redirect and
HTTP-status failures are classified without exposing headers, URLs or bodies.

## Reads and reconstruction

Owner GET /v1/raw?source=...&from=...&to=...&cursor=... lists Stored envelope
metadata via durable receipt index; from/to are inclusive ISO UTC timestamps
and match overlap. GET /v1/raw/{id} returns envelope and verified base64
payloads. GET /v1/trace/reconstruct?source=...&from=...&to=... invokes the
unchanged L1 V2 algorithm on verified observations, deduplicated by observation
ID. Bounded 40 batches/16 MiB per request; no silent truncation or L1 persistence.
The DO receipt index is currently required for these APIs; provider-only index
rebuild is not yet implemented.

## Deployment configuration / 私有配置

Set NOTION_TOKEN as a Worker runtime Secret; create a workspace-specific
internal integration with read/insert permissions and grant access to only
the Raw Records database. Never disclose credential values to clients or logs.
NOTION_DATA_SOURCE_ID, DEVICE_SOURCE are deployment-only configuration;
OWNER_TOKEN and DEVICE_TOKEN are distinct high-entropy runtime Secrets.
Bind RAW_PENDING to an isolated private R2 bucket (no public access or
automatic expiry). CAPTURE points to the SQLite-backed CaptureLedger class.
Missing bindings/credentials fail closed. No route is automatically activated.
Automated tests are not real provider acceptance; validate permissions, append
and recovery against isolated synthetic test data before Android integration.

## Android Transport and Trace cloud surface / 客户端接入

The validation Android host explicitly enables a destination (HTTPS root,
source ID, device-only bearer). The token is encrypted with Android Keystore
and excluded from backups; no Network access is granted to the Assistant
WebView. Each newly configured destination stores a rowid high-water mark for
existing raw tables, so historical records are not backfilled. Pause stops new
requests (a request already in flight can complete); re-enable the same scope
to resume. Scope is endpoint + source, independent of token rotation. The
additive SQLite v4 tables preserve original ciphertext, IDs and existing
delivery entries.

A persisted batch manifest freezes capture ID and member IDs before network
I/O. Each body contains unchanged JSON observations, one UTC day, at most 100
observations and 2 MiB. Only matching capture ID, accepted=true and complete
unique ACK set advances local delivery in the same transaction that removes
the manifest. No raw data is deleted. The periodic persisted JobScheduler job
requires network and is best effort (15 min target; OS/vendor throttling and
force-stop may delay it); a one-shot manual job supports immediate scheduling.
Jobs serialize, use bounded timeouts and retry; authentication and other
permanent HTTP failures require correction. Last archive state is separate from
Accepted. Long backlog may require multiple bounded jobs.

Trace cloud is independently built by node apps/trace/src/build-cloud.mjs.
The protected /trace/ surface proxies only GET raw and reconstruct endpoints
through the private named TraceReader Service Binding. The browser uses its existing
Access session; the private entrypoint verifies the signed RS256 assertion, issuer,
audience, expiry and configured owner email before using the internal Owner bearer.
No credential is exposed to the browser. Trace list/reconstruction calls resolve
the current single-device source from DEVICE_SOURCE at the private reader; the
browser only provides time filters, and any client-provided source is replaced.
Missing/invalid source configuration fails closed. Public Perception authentication
and explicit source query contract remain unchanged.
Configure TRACE_ACCESS_ISSUER, TRACE_ACCESS_AUDIENCE and TRACE_ACCESS_OWNER privately
on Perception; missing or invalid identity fails closed. No raw responses are
cached; tiles remain opt-in. Trace BFF uses bounded private input pages (16 batches each, up to 192 batches
and 16 MiB per view) and runs the same L1 V2 algorithm once across the entire
selected interval. No raw input paging endpoint is public; raw comparison is
returned only when requested, or for an otherwise empty timeline. No L0 or L1
query cache is persisted, and no silent truncation or partial trajectory is returned.
The separate public owner reconstruction API retains its existing 40-batch limit. Device credentials can
never read data. Set production route and access policy outside source control.
