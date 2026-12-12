# Report: Android messaging gaps (audit P1 #16-18)

Brief: [BRIEF-android-messaging-gaps.md](briefs/BRIEF-android-messaging-gaps.md)
Ground truth read field-by-field: the box parser at `~/TinywebRust/rust/src`
(`api.rs` route table and `handle_get_conversations`, `groupcalls.rs`
`group_call_note_digest` and `verify_group_call_note_envelope_inner`,
`store.rs` `message_store_fetch_conversations`) and the proto schemas at
`~/TinywebRust/src/proto/api.proto` and `content.proto`; iPhone at
`~/tinywebIosApp` (`Protocol/Messaging.swift`, `Protocol/Client.swift`,
`Wire/Messages.swift`, `Protocol/GroupSession.swift`,
`Protocol/GroupCalls.swift`).
Not merged. Not installed. Live proof: **UNPROVEN** (see the last section).
# Report: Android Watch UI parity (mirror iPhone WatchViews)

Brief: [BRIEF-android-watch-ui-parity.md](briefs/BRIEF-android-watch-ui-parity.md)
iOS source read first: `~/tinywebIosApp/TinyWeb/UI/WatchViews.swift` (1129 lines: `TVLibraryPicker`, `TVLibraryRow`, `TVCardView`, `CouchChatStrip`, `TVPlayerView`), plus `PlayerChrome.swift`, `Protocol/TV.swift`, `AppModel.swift` (`tvStandingByText`, `couchMemberNames`, `pendingRemoteRequest`), and `HouseViews.swift` (`LivingRoomView`).

## What changed (presentation/layout/wording only)

| Area | Files |
|---|---|
| `ConversationSummary` / `ConversationList` (api.proto fields 1-4 / 1-2) | [Messages.kt](wire/src/main/kotlin/win/tinyweb/wire/Messages.kt) |
| GroupMessage fields 3-4 on the payload type | [Messages.kt](wire/src/main/kotlin/win/tinyweb/wire/Messages.kt) |
| `GET /messages/conversations` call | [NodeClient.kt](wire/src/main/kotlin/win/tinyweb/wire/NodeClient.kt) |
| Group send carries media ref and reply timestamp | [Chat.kt](wire/src/main/kotlin/win/tinyweb/wire/Chat.kt) |
| Group read returns the full payload | [Records.kt](wire/src/main/kotlin/win/tinyweb/wire/Records.kt) |
| Type 173 field 10, roster media, start-note media | [GroupCalls.kt](wire/src/main/kotlin/win/tinyweb/wire/GroupCalls.kt), [AppViewModel.kt](app/src/main/java/win/tinyweb/tinyweb/AppViewModel.kt) |
| Tests (7 new) | [MessagingGapsTest.kt](wire/src/test/kotlin/win/tinyweb/wire/MessagingGapsTest.kt) |

## Per-route contract table vs the box parser

| # | Route / record | Box (ground truth) | iOS | Android before | Android now |
|---|---|---|---|---|---|
| 16 | `GET /messages/conversations?user=<hex>` | `api.rs` route `Conversations`; `handle_get_conversations` requires a signed request, rejects `user` other than the requester with 403, fixes the limit at 100 and never parses `limit`; reply is protobuf `ConversationList` (`api.proto`: repeated `ConversationSummary conversations = 1`, `uint32 total_count = 2`). `store.rs` fills `unread_count = 0` and an empty preview, partners ordered by last timestamp descending. | `Client.getConversations`: signed GET, `user=` query only, protobuf accept, returns `ConversationList.conversations`; `AppModel.loadConversations` drops a row whose partner is the caller. | No call. Thread badges were derived from `GET /messages/recent` reads. | `NodeClient.conversations(identity, userHex)`: signed GET, path `/messages/conversations`, query `user=<hex>` only (no `limit`, matching the box), protobuf reply parsed by the new `ConversationList.parseList`. The request shape and reply parse are test-proven against a local stub server. The existing house badge derivation from recent reads is unchanged. |
| 16a | `ConversationSummary` fields | `api.proto`: `bytes partner_pubkey = 1`, `uint64 last_message_timestamp = 2`, `uint32 unread_count = 3`, `bytes last_message_preview = 4`. | `Messaging.swift` `ConversationSummary`: fields 1-4, same order and types; an empty preview decodes as absent. | Missing. | `ConversationSummary` in [Messages.kt](wire/src/main/kotlin/win/tinyweb/wire/Messages.kt): fields 1-4, same order and types, proto3 elision on write; parse keeps an empty preview as an empty byte array. An independently encoded two-row fixture parses and re-serializes byte-for-byte. |
| 17 | `GroupMessage` plaintext (inside sender-session messages) | `content.proto`: `string text = 1`, `bytes group_id = 2`, `bytes media_ref = 3`, `uint64 reply_to_timestamp = 4`. The box decodes the full record (`api.rs` monitoring decode reads `.text` after a full prost decode, so fields 3-4 are carried, never rejected). | `Wire/Messages.swift` `GroupMessage`: fields 1-4 on encode and decode. The current iOS send site passes an empty media ref and a zero reply timestamp, so the values ride only when a caller sets them. | `GroupMessagePayload` wrote and read fields 1-2 only, so a media reference and a reply timestamp were dropped on both paths. | `GroupMessagePayload` writes and reads fields 1-4. `Chat.buildSessionMessage` takes `mediaRef` and `replyToTimestamp` (both default to the old empty and zero, so existing sends are byte-identical). `GroupSessions.decryptPayload` returns the full payload and `decrypt` now delegates to it, so fields 3-4 survive the group read path and the plaintext cache. An independently encoded fixture and a full share, seal, and open round-trip prove both fields end to end. |
| 18 | Type 173 `GroupCallNote`, field 10 media | `content.proto` `GroupCallNote` has fields 1-9 only; there is no field 10. `groupcalls.rs` digest `TWGCALL` covers fields 1-8 (group, call, length-prefixed kind, actor member, actor device, `created_at` u64 LE, participant count u32 LE, duration u64 LE) and the signature (field 9) is excluded. Prost decoding skips unknown fields, so a note carrying field 10 verifies and folds on the box exactly as before. | `GroupCalls.swift` `GroupCallNoteRecord`: fields 1-9 plus extension `string media = 10`, written only on `started` notes (`video` or `voice`, empty from older writers), excluded from the digest, and folded into the roster with a voice default when absent. | `GroupCallNote` carried fields 1-9 only; field 10 was skipped on parse, never written, and the roster had no media. | `GroupCallNote` carries field 10 on write and read. `GroupCalls.buildNoteEnvelope` keeps media only on `started` notes, rejects a start media other than empty, `voice`, or `video`, and strips it from every other kind, mirroring iOS `buildEnvelope`. `Digests.groupCallDigest` is unchanged (fields 1-8), so a signature still verifies when field 10 changes, which a test proves on purpose. `GroupCallRoster.media` folds the start note, with `video` kept and anything else, including an absent field, folding as `voice`. The app start path posts `started` with `media = "voice"`, because the Android mesh is voice-only. |

## Tests

New: [MessagingGapsTest.kt](wire/src/test/kotlin/win/tinyweb/wire/MessagingGapsTest.kt), 7 tests:

- `conversationListParsesBoxShapeAndRoundTrips` — independent fixture, fields 1-4, elision, byte-exact re-serialize.
- `conversationsRouteIsSignedGetWithUserQueryAndProtobufReply` — local stub server captures method, path, query, and the signed `X-User-Pubkey` header, and returns the fixture.
- `groupMessageFields3And4ParseAndRoundTrip` — independent fixture for fields 3-4.
- `groupMessageLegacyFields1And2DefaultMediaAndReply` — old writers still parse with empty and zero defaults.
- `groupSessionRoundTripCarriesMediaRefAndReplyTimestamp` — share, seal, and open through `GroupSessions.decryptPayload`.
- `groupCallNoteField10ParsesAndSurvivesEnvelopeRoundTrip` — independent video fixture, envelope round-trip, digest exclusion proven by a media-only change still verifying.
- `groupCallNoteMediaOnlyOnStartAndDefaultsToVoiceInRoster` — non-start stripping, video fold, voice default.

Exact counts, run in the foreground in this worktree:

| Suite | Tests | Failures | Errors | Skipped |
|---|---|---|---|---|
| `:wire:test` | 448 | 0 | 0 | 10 |
| `:app:testDebugUnitTest` | 221 | 0 | 0 | 0 |

The 10 skipped wire tests are the pre-existing live-scratch tests
(`LiveScratchTest`, `K2`-`K7LiveScratchTest`, `EnrollApproveLiveScratchTest`,
`FamilyAdminLiveScratchTest`, `LiveScratchHashTest`), which stay skipped
without a live scratch node. `:app:assembleDebug` also passes.
Baseline before this change was wire 441 and app 221, so the wire gain is
exactly the 7 new tests and nothing regressed.

## What is NOT live-proven

- No live box was contacted. The conversations route was proven only against
  a local stub server that returns an independently encoded protobuf reply;
  a real box reply, including its 403 for another user and its fixed limit
  of 100, is not live-proven.
- No two-device or iPhone-to-Android exchange was run. That an iPhone video
  start note folds as video on Android, and that an Android start note folds
  on an iPhone, follows from the shared field layout and digest exclusion
  proven in unit tests, but it is not live-proven.
- Group media itself is not wired to any app surface: no Android screen
  attaches media to a group message or renders a media reference, and the
  reply timestamp field is carried on the wire without a screen reading it.
  The app still shows group replies through the payload v2 text, as before.
- Nothing was merged and nothing was installed. The debug build was only
  assembled, never installed on a device.
No wire shape, record field, digest, or route changed. No data Android does not fetch was invented. The merged crash guards (`launchTvAction`, `seekThumbStartDp` clamp) are untouched and covered by a new guard test.

Files: [MainActivity.kt](/home/william/wt-watchui/app/src/main/java/win/tinyweb/tinyweb/MainActivity.kt) (TV card, living-room order, shelf), [TvPlayerScreen.kt](/home/william/wt-watchui/app/src/main/java/win/tinyweb/tinyweb/TvPlayerScreen.kt) (picker rows, player chrome), [PlayerChrome.kt](/home/william/wt-watchui/app/src/main/java/win/tinyweb/tinyweb/PlayerChrome.kt) (pure display helpers), [WatchUiParityTest.kt](/home/william/wt-watchui/app/src/test/java/win/tinyweb/tinyweb/WatchUiParityTest.kt) (new), [WatchPlayerTests.kt](/home/william/wt-watchui/app/src/test/java/win/tinyweb/tinyweb/WatchPlayerTests.kt) (position-label expectations).

## Screen-by-screen mapping (iPhone vs Android)

| iOS screen / element | Before on Android | Now on Android |
|---|---|---|
| `LivingRoomView` order: TV card first, photo wall, other groups, bulletin | TV buried at the bottom after photo wall, bulletin, and groups; section header "Groups" | TV card first, then Photo Wall, bulletin, "Other groups", then the shelf — same order family as `LivingRoomView` |
| `TVCardView`: glass card (rounded 20, padding 14), header `tv` icon + "Living Room TV" + status word (Standing by / Playing / Paused) | Black player-coloured card headed "TV" / "📺 The TV is off", with inline transport, couch-chat, and pass-remote controls | Glass card, "Living Room TV" header with bold status word on the right; no transport or chat on the card |
| `TVCardView` off state: "TV is off" + one full-width glass "Put something on" button opening `TVLibraryPicker` sheet ("Put on the TV", Cancel) | Explanatory sentence plus every shelf row inlined in the card | "TV is off" plus one full-width "Put something on" button; it opens a "Put on the TV" picker with "Cancel" and the shared picker rows; picking still calls the existing `turnOnTv` funnel (which seats and opens the player) |
| `TVCardView` on state: one tappable row — 96×54 landscape poster (rounded 10), title, standby text or display position, "Remote: <name>", "On the couch: <names>", chevron, then "Tap to join the TV" | Text-only title, "Playing at / Paused at / Finished at" lines, "Nobody is on the couch yet.", plus Join / Sit / Play / +30s / Turn off / Ask / Parent / Pass buttons and an embedded couch-chat strip | Same tappable row: landscape poster, title, `tvStandingByText` or `formatTvPosition` display position, remote name, couch names only when seats exist, chevron, "Tap to join the TV". Tap uses the existing funnels (`sitOnCouch()` then `openTvPlayer()`), the same pairing the old Sit + Join buttons and the turn-on path used |
| `TVCardView` notice: orange caption inside the card | Refusal text printed above the black card | `tvNotice` shown in orange inside the card; `tvRefusal` kept, in error colour, also inside the card |
| `TVLibraryRow`: 44×66 poster (rounded 6, tv/film icon fallback), headline title (2 lines), "show · Sx Ey" or "Movie", checkmark "Watched" label, or progress bar + "<position> left", trailing play-circle | Same shape but emoji fallbacks (📺/🎬), "✓ Watched", filled play arrow, no 2-line title cap | Tv/Movie icons, `CheckCircle` + "Watched", progress bar and "… left" unchanged, trailing `PlayCircle`; subtitle comes from the new pure `watchItemSubtitle` helper |
| Shelf (no iOS counterpart in WatchViews; library is reached only via the picker) | Each item in its own card with a delete button | Plain list rows (the shared picker row) with dividers and the same "Delete from shelf" action. Add-a-video form kept unchanged — see "Android-only, retained" below |
| `TVPlayerView` top bar: X in a 36dp glass circle, title, episode "show · S · E", status/standby line, glass-circle chat and lock-open buttons ("Lock gestures") | Back arrow, plain icon buttons, "Standing by" only when standing by | X (`Close`) in a 36dp glass circle (`ChromeRoundButton`), episode line via `watchEpisodeLine`, standby via `tvStandingByText`, chat and `LockOpen` in glass circles |
| `TVPlayerView` transport (holder): −10s / play-pause (52dp glass circle) / +30s icons with no text labels; captions/audio menus; "Change what's on"; overflow menu | Same actions but every button had a text label under it ("−10s", "Play", "+30s") | Icon-only: plain −10s/+30s icons around the one 52dp play/pause circle; track menus, change, and overflow unchanged |
| `TVPlayerView` transport (non-holder): "Remote: <name>" + glass "Ask for the remote" button + "Take the remote" overflow | "Remote:" text plus an icon and a stray "Ask" label | Labelled pill: hand icon + "Ask for the remote"; overflow "Take the remote" unchanged |
| Standby row: "Standing by — <title> finished" + glass "Replay" label button | Icon button with a separate "Replay" caption | Same words as a single labelled pill via `tvStandingByText` |
| Seek row / skip flash / level / locked / unlocked overlays | Already mirrored in earlier slices | Unchanged, except the seek labels now use the iOS hour format (below) |
| `CouchChatStrip`: bold sender name + `TV.chatDisplayText` ("<name> asked for the remote"), empty "Nothing said yet.", field placeholder "Say something…" | "🙋 <name> asks for the remote", "No lines yet — say hello.", field labelled "Say something (n/500)" | Bold name + text via the new pure `couchChatDisplayText` helper (remote requests read "<name> asked for the remote"), "Nothing said yet.", placeholder "Say something…"; the 500-character cap is still enforced |
| Couch row chips: name + crown "remote", "Pass" for the holder | "👑 remote" emoji text | Plain "remote" word (Material has no crown icon); "Pass" unchanged |
| "Change what's on" picker: sheet titled "Change what's on" with Cancel | Full-screen overlay with an X | "Cancel" text action added, title kept; rows are the mirrored picker rows |
| `formatTVPosition`: `h:mm:ss` at/past one hour, else `m:ss` | Hours folded into minutes ("60:00" for one hour) | Exact iOS format; `WatchPlayerTests.positionLabels` updated ("1:00:00", "1:01:01") and expanded |

## Pure helpers added (PlayerChrome.kt)

`formatTvPosition` (now iOS `h:mm:ss`), `tvStatusLabel`, `tvStandingByText`, `watchItemSubtitle`, `watchEpisodeLine`, and `couchChatDisplayText` — all mirroring `WatchViews.swift` / `TV.swift` wording and unit-tested directly.

## Tests and build (all foreground)

New: `WatchUiParityTest` (8 tests: status/standby wording, picker subtitles, couch-chat text, TV-card wording and removed clutter, picker wiring, living-room order, picker row, crash guards). Updated: `WatchPlayerTests.positionLabels`.

Command: `./gradlew :wire:test :app:testDebugUnitTest :app:assembleDebug` — **BUILD SUCCESSFUL**.

Exact counts from the test-result XML: **wire 476 tests, 0 failures, 0 errors, 10 skipped** (pre-existing live-scratch tests); **app 255 tests, 0 failures, 0 errors, 0 skipped**. `app-debug.apk` built (about 90 MB). Not installed and not merged, per the brief.

## Android-only, retained (noted, not removed)

- The shelf itself ("On the shelf", add-a-video, delete) has no screen in iOS `WatchViews.swift` — iOS reaches the library only through the TV picker. Removing it would delete shipped Android functionality from the watch-submit work, so it was restyled to the picker-row look and kept below the living-room groups. No new data is fetched for it.
- Standing-by / live position on the TV card is computed from the already-fetched `TvStateRow` and item runtime (`TvMath`), as before.

## What is NOT live-proven

- No device or emulator ran the new layouts; no screenshot or Compose UI test exists in this repo's style, so visual parity is proven only by code structure, wording assertions, and the JVM suites above.
- No live TinyWeb box: turn-on from the new picker, tap-to-join seating, playback sync, remote pass/ask, couch chat, and progress saves were not exercised end to end. They ride the same ViewModel funnels as before, but that is wiring evidence, not live proof.
- The TV card's position/status refresh on the living-room screen follows the existing TV polling recomposition; its 1-second tick on iOS (`TimelineView`) has no exact Android counterpart and was not device-timed.
- Poster bitmaps in the new 96×54 landscape frame reuse the existing in-memory poster cache; cropping on odd aspect ratios was not visually checked on hardware.
