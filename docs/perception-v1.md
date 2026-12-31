# Perception V1 / 原始信息接口

Experimental one-owner API. All private endpoints require TLS and Bearer auth;
owner and device tokens must be separately configured, high-entropy, revocable
and never embedded in source/APK. Device credential only permits Trace writes
from the server-configured DEVICE_SOURCE. No client-supplied identity is trusted.

POST /v1/capture with immutable X-Capture-Id, X-Source, X-Kind,
X-Captured-From / optional X-Captured-To (ISO timestamps), Content-Type, raw body
(max 4 MiB). Trace kind expects a JSON array of at most 500 immutable observations
with id, kind and epoch timestamp. Explicit durable ACK only after provider
attachment download matches SHA-256 and size. Retries must retain exact ID and
bytes. Notion is authoritative; the DO stores only the idempotency ledger.
Unknown create outcomes enter reconciliation_required; retry checks Notion again
but never blindly recreates a page. An operator must reconcile genuinely absent
pages before releasing the ledger entry. No automatic data deletion.

Owner GET /v1/raw?source=...&cursor=... lists metadata; GET /v1/raw/{id}
returns verified original bytes. GET /v1/trace/reconstruct?source=... uses the
unchanged V2 algorithm with all returned batches (40 batches/16 MiB bounded
experiment; no partial result or silent truncation). No persistence of L1.
Provider limits and real runtime authorization require live acceptance.
