# Brief: Android TLS pinning fix — blob paths bypass pin (wt-tlspin)

## Job

Fix the production defect found live in `~/worker-logs/android-labproof-report.md`:
in the Android wire module, `NodeClient.putBlob` and `NodeClient.rangedBlobGet`
open `HttpsURLConnection` **without** installing the box pinning trust manager
that `openConnection` uses (`NodeTlsPin.apply`). Against any HTTPS box the JVM
default validator rejects the self-signed box cert:

```text
javax.net.ssl.SSLHandshakeException: (certificate_unknown) PKIX path building failed
    at win.tinyweb.wire.NodeClient.putBlob(NodeClient.kt:1122)
```

Impact: photo blob upload, watch library upload, and ranged streaming all fail
live. Backup keys / announcements / monitoring / family admin / enroll all PASS
live (they go through `openConnection`). Route `putBlob` and `rangedBlobGet`
(and any other connection-opening path in `NodeClient` that bypasses pinning —
audit them all) through the same pinning setup as `openConnection`.

## Defect detail (from the lab proof)

- Worktree for the proof: `~/wt-labproof` at Android main `2d915f1`; this fix
  worktree `~/wt-tlspin` (branch `wt-tlspin`, off Android main `2d915f1`).
- `Dec7LiveScratchTest` reached blob upload then failed with
  `SSLHandshakeException: PKIX path building failed` at
  `NodeClient.putBlob` (`NodeClient.kt:1122`); the preceding 165 announce via
  `submitContent` succeeded. Photo post/comment/read were never reached.
- `K5LiveScratchTest.libraryUploadItemStreamRangeAndProgress` FAILED at
  `NodeClient.putBlob` (`K5LiveScratchTest.kt:40` → `NodeClient.kt:1122`, same
  PKIX error); `K6LiveScratchTest` FAILED identically at
  `K6LiveScratchTest.kt:50`. Item/progress/stream steps after upload were never
  reached.
- `openConnection` (NodeClient.kt:114-163) installs the pin:
  `if (conn is HttpsURLConnection && usesHttps()) { pinning = NodeTlsPin.apply(conn, tlsCertSha256) }`,
  records `lastObservedTlsCertSha256` from `pinning?.observedPin` in `finally`,
  and rethrows `TlsPinException`. `putBlob` (NodeClient.kt:1109-1136) and
  `rangedBlobGet` (NodeClient.kt:1148-1159) cast `URL(...).openConnection()`
  to `HttpURLConnection` and never apply the pin.

## Fix scope

- `putBlob` and `rangedBlobGet`: apply `NodeTlsPin.apply` when the connection
  is an `HttpsURLConnection` on an HTTPS base URL, exactly as `openConnection`
  does, including `lastObservedTlsCertSha256` observation where applicable.
- Audit every connection-opening path in `NodeClient` (and the wire module)
  for the same bypass; list them in the report. Expected audit: only
  `openConnection` (pinned, correct), `putBlob`, and `rangedBlobGet` open
  connections — verify, do not assume.
- Keep the change minimal; no unrelated refactors; remove verifiably dead code
  only in the touched area.

## ROUTES (copied from the box parser in ~/TinywebRust rust/src/api.rs — verbatim rows, do not invent)

Blob transfer route (route enum, api.rs:885-886):

```rust
    /// `PUT|GET /blobs/:id` — blob ciphertext transfer (Phase D1).
    Blob { blob_id: String },
```

Blob path matching (api.rs:1147-1153):

```rust
            if let Some(rest) = path.strip_prefix("/blobs/") {
                if !rest.is_empty() && !rest.contains('/') {
                    return Route::Blob {
                        blob_id: rest.to_string(),
                    };
                }
            }
```

Blob dispatch (api.rs:3325-3340):

```rust
        Route::Blob { blob_id } => match request.method.as_str() {
            "PUT" => handle_blob_put(state, request, &blob_id),
            "GET" => handle_blob_get(state, request, &blob_id),
            // HEAD is the GET answer with no body on the wire:
            // media players probe stream URLs this way, and a
            // 405 here reads to them as a dead stream.
            "HEAD" => {
                let mut response = handle_blob_get(state, request, &blob_id);
                response.suppress_body = true;
                response
            }
            _ => Response::json_error(405, "Method Not Allowed"),
        },
```

Allowed methods for blob paths (api.rs:1273):

```rust
        _ if path.starts_with("/blobs/") => "GET, HEAD, PUT, OPTIONS",
```

Blob handlers (api.rs:8141, 8233): `fn handle_blob_put(state: &ApiState, request: &Request, blob_id_hex: &str) -> Response` — upload one blob's ciphertext; the id is the SHA-256 of the ciphertext, length checked against the signed announcement. `fn handle_blob_get(state: &ApiState, request: &Request, blob_id_hex: &str) -> Response` — download one blob's ciphertext; `?stream_token=` authenticates as the issuing member for this blob only when no signed-auth headers are present, and `Range` is served via `blob_bytes_response(bytes, &content_type, request.header("Range"))` (api.rs:8291) with `parse_range` (api.rs:8316).

Watch routes that ride on blobs (route enum, api.rs:909-917):

```rust
    /// `GET /watch/items` — Watch library listing.
    WatchItems,
    /// `DELETE /watch/items/:id` — remove one library item.
    WatchItem { item_id: String },

/// `GET /watch/progress` — own Watch resume progress.
    WatchProgress,
    /// `POST /watch/stream-token` — issue a playback token.
    WatchStreamToken,
```

Watch path matching (api.rs:1086-1088) and watch-item prefix (api.rs:1161-1167):

```rust
        "/watch/items" => Route::WatchItems,
        "/watch/progress" => Route::WatchProgress,
        "/watch/stream-token" => Route::WatchStreamToken,
            if let Some(rest) = path.strip_prefix("/watch/items/") {
                if !rest.is_empty() && !rest.contains('/') {
                    return Route::WatchItem {
                        item_id: rest.to_string(),
                    };
                }
            }
```

Allowed methods for watch paths (api.rs:1239-1241):

```rust
        "/watch/items" | "/watch/progress" => "GET, OPTIONS",
        _ if path.starts_with("/watch/items/") => "DELETE, OPTIONS",
        "/watch/stream-token" => "POST, OPTIONS",
```

Photo routes (route enum, api.rs:940-943):

```rust
    /// `GET /photo-comments` — comments on one photo blob.
    PhotoComments,
    /// `GET /photo-posts` — photo-wall posts (live photo blobs + posts).
    PhotoPosts,
```

Content types that use blobs — `POST /content/submit` doc (api.rs:6827-6834) for 165:

```rust
/// - 165 (`CONTENT_BLOB_ANNOUNCEMENT`): a blob announcement
///   version, verified in full by
///   [`crate::blobs::verify_blob_envelope`]; the requester
///   must be the record's acting member. The stored envelope
///   is folded into the blobs projection before replying,
///   and a tombstone sweeps the blob's bytes. (Signed but
///   not encrypted, like events/reactions/locations; the
///   blob bytes themselves move via `PUT /blobs/:id`.)
```

Content-submit dispatch rows (api.rs:7314, 7343, 7368, 7558):

```rust
            crate::blobs::CONTENT_BLOB_ANNOUNCEMENT => {
            crate::watch::CONTENT_WATCH_LIBRARY_ITEM => {
            crate::watch::CONTENT_WATCH_PROGRESS => {
            crate::photoposts::CONTENT_PHOTO_POST => {
```

Pinned numeric values (api.rs tests: 165 at blobs.rs:78 `pub const CONTENT_BLOB_ANNOUNCEMENT: u32 = 165;`; 166/167 at api.rs:24293-24294 `assert_eq!(crate::watch::CONTENT_WATCH_LIBRARY_ITEM, 166);` / `assert_eq!(crate::watch::CONTENT_WATCH_PROGRESS, 167);` with definitions watch.rs:29/32; 184 at photoposts.rs:24 `pub const CONTENT_PHOTO_POST: u32 = 184;`, referenced in api.rs guest-shared types api.rs:424 `| crate::photoposts::CONTENT_PHOTO_POST` and relay allows api.rs:14848). Watch item creation refuses media not yet uploaded (api.rs:7355-7362): `if !crate::blobs::blob_has_bytes(&state.blob_dir, &mid) { ... return Response::json_error(400, "Media blob is not held by this node"); }`. Stream token issuance (api.rs:8075-8079): `POST /watch/stream-token` — the blob must exist, be uploaded, and have a live (non-tombstoned) announcement, else 404.

## Tests / live re-proof

- Unit: run the wire unit suite (gradle) with exact counts.
- Live: fresh scratch node per test class (method in the lab proof: scratch
  node on a free unused port, `TW_LIVE_BASE_URL`, one fresh-gated class per
  fresh node). Rerun `K5LiveScratchTest` and `K6LiveScratchTest` and the
  `Dec7LiveScratchTest` photo path (that test file is untracked in
  `~/wt-labproof` — copy it into this worktree's wire tests if needed).
  Success = blob upload + ranged get complete live with no PKIX failure.
- Hard rules: no Mac simulator runs, never touch floyd/prod, do not restart or
  write to the running dev/lab nodes (scratch nodes only, on unused ports),
  do not merge, do not push.

## Report

Write the report to `~/worker-logs/android-tlspin-report.md` (files changed,
audit list of connection paths, unit counts, live proof results per test
class, what is still unproven). Commit work on `wt-tlspin`. When the report is
written and verified on disk, touch `/tmp/android-tlspin.done`.
