# Brief: Android group-send abort (shim-group-send-abort, audit B4 / CB-6)

Backlog: **shim-group-send-abort**. Work ONLY in `~/wt-groupsend-android`
(branch `wt-groupsend-android`, off Android main **f50b548** in
`~/tinyweb-android`). Fix audit finding **B4** (silent empty audience on
group send). **No server changes.** No merges, no push.

## Hierarchy and ownership

- **`NodeClient.groupShareRecipients`** (`wire/NodeClient.kt`) owns the
  signed fetch of the box's B4 distribution (`GET …/share-recipients`).
  Non-200 replies throw via `httpFailure` — never swallowed.
- **`ShareRecipientSet`** (`wire/NodeClient.kt`) owns the decoded crypto
  audience for a *new* sender session: member device pairs plus
  `box_reader_pubkeys`. Read-only lookups (bulletin roster, call roster)
  may still read `.devices` only; only the **share-building** path uses
  the full set.
- **`Chat.fetchGroupShareRecipientsForNewSession`** (`wire/Chat.kt`) is
  the single gate for “may we start a new own session and distribute
  shares?” — fetch (propagate errors) then
  `requireNonEmptyCryptoAudience()`. **`Chat.distributeSessionShares`**
  keeps the existing “every attempted share failed” throw; zero attempts
  is not an error at that layer.
- **`AppViewModel`** (`app/…/AppViewModel.kt`) owns UI-visible abort:
  `sendMessage` / `sendGroupMedia` call the gate **before**
  `GroupSessions.createOwn`, set `UiState.error` on failure, and do not
  call `submitMessage` when the gate fails. **`GroupSessions`** /
  `Records.kt` remain the owner of persisted ratchet state.

## iPhone parity (read on spark / ios-watchslice3)

`GroupSession.ensureSession` fetches share recipients with `try await`
(no empty fallback), then `startSession`. All-failed share distribution
throws when `attempted > 0`. This slice adds the missing Android pieces:
no `catch → ShareRecipientSet(empty, empty)`, fetch before
`createOwn`, and explicit abort when `attempted == 0`. **iOS
ratchet-persist slice** (if any) remains owed separately — not in this
branch.

## NO SHORTCUTS (William, Dec 16, 2026)

No silent fallbacks, no second format, no special-casing one lab setup.
If the only fix were to catch and send anyway, the model is wrong — fix
ownership and the shared gate instead.

## ROUTES (group-send wire paths vs `~/TinywebRust/rust/src/api.rs` on spark)

| Route | `api.rs` | Android use in this slice |
|-------|----------|---------------------------|
| `GET /groups/:id/share-recipients?sender_device=<hex>` | `Route::GroupShareRecipients` → `handle_group_share_recipients` | `NodeClient.groupShareRecipients` via `Chat.fetchGroupShareRecipientsForNewSession` |
| `POST /content/submit` | `Route::ContentSubmit` → `handle_content_submit` | `Chat.distributeSessionShares` → `NodeClient.submitContent` (type GROUP_KEY_SHARE envelopes) |
| `POST /messages/submit` | `Route::SubmitMessage` → `handle_submit_message` | `NodeClient.submitMessage` after session exists and audience was validated |

Group **media** send also uses blob announce + PUT (unchanged in this
slice): `POST /content/submit` (type 165), `PUT /blobs/:id`, then
`POST /messages/submit`.

## Verify

Foreground `./gradlew :wire:test :app:test` with exact counts; assemble
debug APK. Report `~/worker-logs/groupsend-android-report.md`; touch
`/tmp/groupsend-android.done` only when complete.