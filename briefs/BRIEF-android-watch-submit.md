# Brief: Android watch submit wiring (audit P1 #14-15, #23)

## Job
Wire the Android app to actually call the watch write paths it already has builders for, and add the missing delete call. Mirror iOS behaviour where iOS has it (progress submit); shelf submit and delete are box routes neither phone calls today — Android goes first here per the audit item.

## ROUTES (copied from ANDROID-ROUTE-AUDIT.md, verified against the box parser before coding — re-verify each in ~/TinyWebC/rust/src/api.rs + watch.rs)
- Row 14: Type 167 watch progress submit — PARTIAL: Android wire builder matches the box (watch.rs:32, api.rs:6231) but the app never calls it. iOS: Watch.swift:174-214, AppModel.swift:3067-3074. Wire the app call so solo watch progress saves (on pause/stop and periodically while playing, matching iOS timing).
- Row 15: Type 166 watch item submit — PARTIAL both-wrong: Android wire builder matches (Watch.kt:315, watch.rs:29, api.rs:6206), no app call; iOS has no builder. Add the Android app call (shelf add from the watch UI).
- Row 23: DELETE /watch/items/:id — MISSING both clients: box route exists (api.rs:7266), neither client calls it. Add wire + app call (shelf item delete) with the box exact path/fields.
- GET /watch/progress (api.rs:940,7433) is MATCH — use it to prove resume works.

## Rules
- Contract-check every field/digest against the box parser code, never another client memory. Report per-route proof in REPORT.md.
- Never fail silently: a failed submit surfaces in the UI/log, per standing rule.
- Tests: unit tests for the new wiring + full suites ./gradlew :wire:test :app:testDebugUnitTest and :app:assembleDebug. Do NOT install the APK. Do NOT merge.
- Write REPORT.md in the worktree root: what shipped, per-route contract proof, exact test counts, what is NOT live-proven.
