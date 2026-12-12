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

## What shipped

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
