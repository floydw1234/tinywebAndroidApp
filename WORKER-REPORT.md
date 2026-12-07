# Worker report — Android monitoring view (A2 + A3)

Branch: `feat/android-monitoring-view` (off Android main 965e4db). Not merged, not pushed.

## Files changed

Added:
- `wire/src/main/kotlin/win/tinyweb/wire/Monitoring.kt` — wire types, parsers, logic, presentation, gating (below).
- `wire/src/test/kotlin/win/tinyweb/wire/MonitoringTest.kt` — 19 wire tests mirroring iOS MonitoringTests + MonitoringVisibilityTests.
- `app/src/test/java/win/tinyweb/tinyweb/MonitoringUiTest.kt` — 9 app tests (pure UI helpers + wiring source checks, ChoresUiTest style).
- `WORKER-REPORT.md` — this report.

Changed:
- `wire/src/main/kotlin/win/tinyweb/wire/NodeClient.kt` — signed monitoring/visibility methods.
- `app/src/main/java/win/tinyweb/tinyweb/AppViewModel.kt` — UiState monitoring/visibility state, pure UI helpers, loaders, decryption, writes, navigation.
- `app/src/main/java/win/tinyweb/tinyweb/MainActivity.kt` — People & permissions section in the Utility Room, person page, monitoring member screen, read-only thread screen.
- `app/src/main/java/win/tinyweb/tinyweb/Navigation.kt` — back decisions for the three new screens.
- `app/src/test/java/win/tinyweb/tinyweb/SystemBackTest.kt` — extended the every-screen map for the new screens (existing contract, not weakened).

## What was built

Wire (`Monitoring.kt`, Chores.kt house style, no JSON library — `NodeClient.extractJson*` parsing):
- `VisibilityLevel` (wire `none`/`recipients_and_times`/`full`, exact displayNames, tolerant `fromWire`), `FlexibleID` (Number/Text, `stringValue`, `isHexDigest`).
- Parsers: `MonitoringConversationsResponse`, `MonitoringRecord` + `MonitoringEnvelope`, `MonitoringThreadResponse`, `MonitoringMessagesResponse`, `MonitoringFlagsResponse` (flexible `flag_id`/`message_id`; numeric and 64-hex forms covered), `FamilyVisibilityResponse` (single + list forms), `FamilyVisibilityWriteResult`, and `Monitoring.familyVisibilityPutBody` (level always present; `monitored` only when non-null — switch flip carries current level, level change omits it).
- `Monitoring.envelopeToMessage` / `recordToMessage` rebuild the existing `TinyMessage` from the stored envelope.
- `MonitoringLogic`: `sortedConversations`, `newestRecordByGroup`, `targetRecord(flag, records)` by `message_id` equality, `search(query, feed, texts)`, `showsContents`.
- `FamilyVisibilityPresentation` with `liveLevel = (monitoringEnabled && monitored) ? effectiveLevel : none`, exact `dormantNote` / `switchOffNote` strings, and `FamilyPermissions.canChangeVisibility` (admin viewer + `user` target only) / `showsMonitoringControls` (`user` targets only).

NodeClient (signed via the existing TWREQUEST machinery, errors keep `NodeHttpException` status): `monitoringConversations`, `monitoringThread(…, limit=100, before?)`, `monitoringMessages(…, limit=searchIndexLimit)`, `monitoringFlags`, `familyVisibility` (list), `familyVisibilityFor` (single), `setFamilyVisibility(…, monitored?)` returning the stored write result.

App (A2): Utility Room → "People & permissions" section listing household members with flag-count badges for `user`-role members (best effort; 403 leaves no badge) → person page → "Messages" (user-role members only). Monitoring member screen: "Messages of <name>" + "Full access"/"People & times only" banner, 403 → "Monitoring isn't on for this member", Flagged section pinned on top with the exact honesty line, Full-only search over the decrypted feed ("No matches."), conversation list with feed previews at Full only. Thread screen is strictly read-only (no compose/reply/reactions/edit/delete), shows "Message contents are off at this level." at metadata level without calling thread, "Load older messages" paging with `before` = smallest held id, flag/search jump with brief highlight, "Flagged message not in this thread view" and the can't-be-matched note. Only the four monitoring GETs (+ visibility GETs) are issued; no writes in the monitoring view.

App (A3): person page for admin viewer + `user` target only (nothing, not even a disabled switch, for founder/super_user/fledgling targets): Monitored toggle (PUT carries current level), visibility picker with the three display names (PUT omits monitored), "Sharing right now: <liveLevel>", dormant/switch-off notes, master-off 403 surfaced as the plain dormant note, stored PUT values rendered after success. Kid's own read-only "Monitoring" section (Monitored / Your visibility level / Sharing right now + notes) shows directly in the Utility Room people card for `user`-role sign-ins — no controls, not hidden behind a menu. Founder master-switch UI, box key-holder promotion, removal/role changing were not built (out of scope).

## Decryption reuse

No new crypto. `Monitoring.recordToMessage` rebuilds a `TinyMessage`, then `AppViewModel.decryptMonitoringText` reuses the existing chat path exactly as the normal thread loader does: `Chat.decryptDirectMessage` (backed by `PayloadCrypto`) for keywrap records (`session_id` null), `GroupSessions.decrypt` (Records.kt, which parses `GroupMessagePayload`) for sender-session records — after accepting group key shares the same way `loadChatInternal` does — followed by `PayloadV2.parse` text extraction in both cases.

## Messages limit

`/monitoring/messages` index fetch limit: **500** (`MonitoringLogic.searchIndexLimit`, same value as iOS). Thread page size 100 (`threadPageLimit`).

## Undecryptable records

A record that cannot be decrypted with held keys (bad envelope hex, no keywrap for us, no receiver session) yields no entry in the texts map and renders the existing chat placeholder **"[could not decrypt]"** in the thread (and no preview/snippet elsewhere). The row is never dropped and never crashes.

## Server source vs brief

Re-verified every field name against `~/TinyWebC/rust/src/api.rs` (`monitoring_authorize`, `monitoring_message_json`, `monitoring_flag_ref_json`, the four monitoring handlers, `handle_family_visibility_get/put`) before coding. **No disagreements** — shapes, status codes (400 malformed, 403 everything else), flexible flag ids, and the single-GET `effective_level = monitoring ? level : none` behavior all match the brief; the presentation-layer compensation is mirrored, not "fixed".

## Tests

Fresh run (SDK via local `local.properties`, gitignored): `./gradlew :wire:test :app:testDebugUnitTest :app:assembleDebug --rerun-tasks`

- `:wire:test` — **328 tests, 0 failures, 0 errors** (8 skipped, pre-existing live-scratch skips), including 19 new `MonitoringTest` tests.
- `:app:testDebugUnitTest` — **138 tests, 0 failures, 0 errors**, including 9 new `MonitoringUiTest` tests.
- `:app:assembleDebug` — **success**.

One intermediate failure (`SystemBackTest.everyScreenHasABackDecision`) was the existing exhaustive screen map needing the three new screens; it was extended and the suite is green.
