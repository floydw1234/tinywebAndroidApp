# Report: Android watch submit wiring (audit P1 #14-15, #23)

Brief: [BRIEF-android-watch-submit.md](briefs/BRIEF-android-watch-submit.md)
Contract sources read field-by-field: the box at `~/TinyWebC/rust/src/api.rs`
(`/content/submit` per-type checks at 6223-6262, `handle_watch_items`,
`handle_watch_item_delete` at 7286, `handle_watch_progress` at 7453) and
`~/TinyWebC/rust/src/watch.rs` (`watch_item_digest`, `watch_progress_digest`,
`verify_watch_item_envelope`, `verify_watch_progress_envelope`, types
166/167); iOS at `~/tinywebIosApp` (`Watch.swift:174-214` progress envelope,
`AppModel.swift:3057-3092` `saveWatchProgress`, `WatchViews.swift:1035`
15 s periodic save, `:437-439` and `:614` save on close,
`Client.swift:1862-1865` `submitWatchProgress` over `POST /content/submit`).
Not merged. Not installed. Live proof: **UNPROVEN** (see the last section).

## What shipped

| Area | Files |
|---|---|
| Progress (167) and item (166) submit calls, DELETE wire call | [NodeClient.kt](wire/src/main/kotlin/win/tinyweb/wire/NodeClient.kt) |
| Tombstone builder, 15 s save interval and due rule, adder device on listed items | [Watch.kt](wire/src/main/kotlin/win/tinyweb/wire/Watch.kt) |
| Progress save path, shelf add, shelf delete in the view model | [AppViewModel.kt](app/src/main/java/win/tinyweb/tinyweb/AppViewModel.kt) |
| Picked-video probe, poster frame, byte copy for shelf add | [WatchAdd.kt](app/src/main/java/win/tinyweb/tinyweb/WatchAdd.kt) |
| Shelf add form, per-item delete button, honest add progress and refusals | [MainActivity.kt](app/src/main/java/win/tinyweb/tinyweb/MainActivity.kt) |
| Periodic, pause, and stop progress saves in the TV player | [TvPlayerScreen.kt](app/src/main/java/win/tinyweb/tinyweb/TvPlayerScreen.kt) |
| Tests | [WatchSubmitWireTest.kt](wire/src/test/kotlin/win/tinyweb/wire/WatchSubmitWireTest.kt), [WatchSubmitWiringTest.kt](app/src/test/java/win/tinyweb/tinyweb/WatchSubmitWiringTest.kt), updated [WatchAddRemovalTest.kt](app/src/test/java/win/tinyweb/tinyweb/WatchAddRemovalTest.kt) |

Design notes, stated plainly:

- There is no solo player to wire: K53 removed it under the togetherness
  rule, and the iOS progress saves the brief cites also happen in the
  shared TV player. So "solo watch progress" here means each viewer's own
  per-member progress row (167), saved from the Android TV player.
- Shelf add supersedes the K23 web-only rule for the submit call, as the
  brief orders (Android goes first). Only MP4 with H.264 video and AAC
  sound goes up as-is. Anything else is refused in plain words before
  any upload. On-device conversion was **not** restored, because the
  Media3 Transformer dependency was removed in K23 and the brief asks
  for the submit wiring, not the converter.
- The solo-player half of K53 still holds: no `playerItem` or `playerUrl`
  state came back, and the updated removal test still pins that.

## Per-route contract proof

### Row 14: Type 167 watch progress submit — was PARTIAL (builder, no call), now wired

| Source | Contract |
|---|---|
| Box `watch.rs` | `CONTENT_WATCH_PROGRESS = 167`; digest `SHA256("TWPROG\0" ‖ item_id raw ‖ position u64 LE ‖ watched 1 byte ‖ updated_at u64 LE ‖ actor_member raw ‖ actor_device raw)`, signature (field 7) excluded; item id must be 16 bytes; header timestamp must equal `updated_at`; no recipients, group, or key wraps; actor must be enrolled with a trusted device; a save older than the held row, or a different save at the same stamp, is refused as stale |
| Box `api.rs:6248-6262` | `POST /content/submit` verifies the envelope, then requires the progress actor member to be the signed requester (403 otherwise), then projects `watch_progress` |
| iOS | `Watch.buildProgressEnvelope` builds the same record and envelope; `AppModel.saveWatchProgress` stamps from a monotonic stamper, computes watched from the 90% rule, mirrors the row locally, and submits; saves fire every 15 s while playing and on close |
| Android before | `Watch.buildWatchProgressEnvelope` and `Digests.watchProgressDigest` matched the box (already KAT-proven in `K5WireTest`), but no app code ever called them |
| Android now | `NodeClient.submitWatchProgress` posts the envelope to `POST /content/submit`, exactly as iOS `submitWatchProgress` does. `AppViewModel.saveWatchProgress` is the one save path: watched from `WatchMath.isWatched` (effective runtime, 90%), stamp from the shared per-family monotonic stamper (`nextWatchStamp`), local row mirrored at once, and resume still reads back through `GET /watch/progress` (the MATCH route) via `loadWatch` and `WatchMath.resumePositionSeconds` |

Save triggers, matching iOS timing:

| Trigger | Where |
|---|---|
| Every 15 s while playing | [TvPlayerScreen.kt](app/src/main/java/win/tinyweb/tinyweb/TvPlayerScreen.kt) ticker: `WatchMath.isProgressSaveDue` against `Watch.PROGRESS_SAVE_INTERVAL_SECONDS = 15`, gated on the player having joined (resume seek landed) and playing |
| On pause | `AppViewModel.tvPlayPause` saves the current item at the current position whenever playing becomes paused, so every pause funnel (player transport, TV card, two-finger tap) saves |
| On stop | `turnOffTvInternal` saves at the live position before publishing off, and leaving the player (back, system back, TV off) saves in the player dispose path, gated on joined so an early save at about 0 never overwrites the resume row |

Never fail silently: a failed save is logged (`TinyWebWatch`) and shown
on the shelf through `watchWarning` in plain words. The next periodic,
pause, or stop save retries with a newer stamp. Unit-proven: yes (wire
test posts a real type-167 envelope to a local server and checks the
method, path, and bytes; the 15 s due rule is unit-tested). Live-proven: no.

### Row 15: Type 166 watch item submit — was PARTIAL (builder, no call), now wired

| Source | Contract |
|---|---|
| Box `watch.rs` | `CONTENT_WATCH_LIBRARY_ITEM = 166`; digest `SHA256("TWWATCH\0" ‖ item_id raw ‖ lp(title) ‖ lp(kind) ‖ lp(show_title) ‖ season u32 LE ‖ episode u32 LE ‖ runtime u64 LE ‖ media_blob_id raw ‖ poster_blob_id raw ‖ lp(format) ‖ added_by_member raw ‖ added_by_device raw ‖ created_at u64 LE ‖ updated_at u64 LE ‖ deleted 1 byte ‖ actor_member raw ‖ actor_device raw)`; item id 16 bytes, media blob 32 bytes, poster empty or 32 bytes; a movie has no show title or season/episode, an episode must name its show; only the adder may issue versions of an item; creation refuses a media blob the node does not hold |
| Box `api.rs:6223-6247` | `POST /content/submit` verifies the envelope, requires the actor to be the requester, and refuses with 400 when the media blob bytes are not held |
| Android before | `Watch.buildWatchItemEnvelope` matched and was KAT-proven, but no app code called it; iOS has no builder at all |
| Android now | `NodeClient.submitWatchItem` posts the envelope to `POST /content/submit`. `AppViewModel.addVideo` announces the media as a library blob (type 165, library flag set, no key wraps), uploads its bytes with `putBlob`, does the same for a poster frame when one can be grabbed, and only then submits the item — the order the box requires |

The add form sits in the Living Room shelf: title (blank uses the file
name), Movie or Episode, and show name plus season and episode for an
episode, then "Pick a video to add". Copy and upload progress are shown
as percentages, and every refusal lands in the add message in plain
words, including the not-yet-MP4 refusal and the episode-without-a-show
refusal, both before anything is uploaded. Unit-proven: yes (type-166
envelope posted to a local server; builder and digest already KAT-proven).
Live-proven: no. Not covered: on-device format conversion (see above).

### Row 23: DELETE /watch/items/:id — was MISSING both clients, now wired

| Source | Contract |
|---|---|
| Box `api.rs:7286-7449` | Signed `DELETE /watch/items/:id`, where the id is 16 or 32 bytes of hex (item id, or a media/poster blob id). Parent-only: a non-parent gets 403 "Only a parent may delete a watch item" before the body is read. The body must be the signed tombstone envelope: a type-166 item with `deleted = true`, a newer `updated_at`, the same item id as the path, and an actor who is both the signed requester and the item's adder. A bare DELETE gets 400, a missing item 404, an id mismatch 400. Success stores and broadcasts the tombstone, confirms the item no longer lists, reclaims blob bytes only when nothing else references them, and returns `{"deleted":true,"item_id":...}` |
| Android now | `NodeClient.deleteWatchItem` sends DELETE to the exact path with the serialized tombstone as the body, mirroring the existing `deleteEvent` precedent, and throws on any non-200 reply. `Watch.buildWatchItemTombstone` re-issues the listed item with `deleted = true`, preserving its title, kind, show fields, runtime, media and poster blob ids, adder member and device, and `created_at`. Listed items now also carry `added_by_device_pubkey` from `GET /watch/items`, which the box already sent and the client used to drop |

In the app, each shelf row has "Delete from shelf".
`AppViewModel.deleteWatchItem` stamps the tombstone at the later of the
shared monotonic stamp and the item's `updated_at + 1`, so the box's
stale-version rule cannot refuse a fresh delete, removes the item and
its progress row locally on success, then reloads the shelf. Failures
surface in plain words on the shelf (parent-only, not-the-adder, or
already gone), never silently, with the full detail in the log.
Unit-proven: yes (DELETE method, exact path, tombstone bytes, and the
403 surfacing are all tested against a local server; the tombstone
verifies under the existing item signature check). Live-proven: no.

### GET /watch/progress — MATCH, used as the resume proof path

Unchanged. `loadWatch` reads items and own progress together, and
`tvStartPositionSeconds` resumes from those rows. Progress saved by the
new type-167 path is read back by this route on the next load, which is
the resume proof the brief asks for. Unit-proven: parsing was already
covered in `K5WireTest`. Live-proven: no.

## Tests

Both suites and the build were run in the foreground in this worktree
after the final edit, with test tasks cleaned first so the counts are
fresh:

| Suite | Command | Result |
|---|---|---|
| Wire | `./gradlew :wire:test` | 447 tests, 0 failures, 0 errors, 10 skipped (the env-gated live-scratch tests) |
| App | `./gradlew :app:testDebugUnitTest` | 227 tests, 0 failures, 0 errors, 0 skipped |
| Build | `./gradlew :app:assembleDebug` | Success; APK built but **not installed** |

Before this change the suites were 441 wire and 221 app. New maintained
coverage: 6 wire tests in `WatchSubmitWireTest` (tombstone preservation
and signature, the 15 s due rule, type-167 and type-166 posts with
method, path, and envelope bytes captured by a local HTTP server, the
DELETE path and body, and the parent-only 403 surfacing), 6 app tests
in `WatchSubmitWiringTest` (view-model entry points, wire-path usage,
failure surfacing, player save triggers, shelf add and delete UI, and
no solo player resurrected), and `WatchAddRemovalTest` updated from the
K23 web-only contract to the brief's add-and-delete contract while
keeping the no-solo-player pin. The new tests were run before the
implementation and failed with unresolved references, as expected.

## What is NOT live-proven

Nothing here has run against a real box, phone, or TV. In particular:

- No live type-167 save has been submitted and read back through
  `GET /watch/progress` on a real box, so resume after a real save is
  proven only by the shared envelope and digest tests, not end to end.
- No live type-166 add has created an item on a real box: the
  announce-then-upload-then-submit order, and the box's held-media
  check, are proven only from the parser code and local-server tests.
- No live DELETE has removed an item: the parent gate, the
  adder-signed tombstone, blob byte reclamation, and the 404 and
  stale-version replies are proven only from `handle_watch_item_delete`
  and its Rust test, plus the local-server tests.
- The 15 s periodic, pause, and stop saves have not been observed on a
  device: there is no emulator or instrumented run in this change, so
  the player timing is unit- and source-proven only.
- Whether the box's blob byte cleanup keeps shared media after a delete
  is box behavior (`watch_item_delete_keeps_shared_blob_bytes` in the
  box tests); the app neither controls nor re-checks it.

Not merged. Not installed.
