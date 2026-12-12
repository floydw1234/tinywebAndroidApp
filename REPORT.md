# Report: Android remote invite (mirror iOS)

Brief: [BRIEF-android-remote-invite.md](briefs/BRIEF-android-remote-invite.md)
Reference: iOS `~/tinywebIosApp` (`RemoteInvite.swift`, `RemoteInviteViews.swift`, `Client.swift`, `AppModel.swift`, `RemoteInviteTests.swift`); box `~/TinyWebC/rust/src/api.rs` + `identity.rs`.

## What shipped

| Area | Files |
|---|---|
| Wire crypto, words, link, bodies, parsers | [RemoteInvite.kt](wire/src/main/kotlin/win/tinyweb/wire/RemoteInvite.kt), word list [remote-words.txt](wire/src/main/resources/remote-words.txt) (same 2048 words as iOS) |
| HTTP routes | [NodeClient.kt](wire/src/main/kotlin/win/tinyweb/wire/NodeClient.kt) |
| App state and actions | [AppViewModel.kt](app/src/main/java/win/tinyweb/tinyweb/AppViewModel.kt) |
| Front Door founder card and first-run joiner card | [MainActivity.kt](app/src/main/java/win/tinyweb/tinyweb/MainActivity.kt) |
| Tests | [RemoteInviteTest.kt](wire/src/test/kotlin/win/tinyweb/wire/RemoteInviteTest.kt), [RemoteInviteUiTest.kt](app/src/test/java/win/tinyweb/tinyweb/RemoteInviteUiTest.kt) |

Founder flow (Front Door, founders only): remote-add switch on the same card, role (Member and Super user and Fledgling) and kind (Resident and Helper) pickers, sponsor picker for a fledgling, Create, then the 3 words in large type with the voice-only warning, Copy Link and Share, and a waiting card with link, expiry, role and kind and sponsor, wrong-word attempts, a 5-second poll, Check again, and Cancel. One outstanding invite is shown instead of the create form, and a 409 is shown plainly and refreshes the status.

Joiner flow (first run): paste the link, type the 3 words, local unseal preview of role and kind and household, and Join. A failed local preview does not block the redeem, because the box counts the attempt. On success the joiner makes fresh keys and a device certificate, redeems with no approval step, and lands enrolled in the House. A link opened with the app also reaches the card, and paste stays the reliable path. The box refusal text is shown verbatim.

Rules kept: founder-only create and cancel in the UI and on the box; words never travel in the link (tested); the link is sealed with the key from the words; 5 wrong words burns the invite on the box and that text is shown; 24-hour expiry; single use; one outstanding invite.

## Proof per route (vs the api.rs parser)

| Route | Box shape checked | Client |
|---|---|---|
| `GET /family/remote-add` | `remote_add_json`: `{enabled, set_by, updated_at}`; any enrolled member | signed `remoteAdd` |
| `PUT /family/remote-add` | body `{enabled}` only; founder exactly, else 403 `Only the founder may change remote add` | signed `setRemoteAdd` |
| `POST /enroll/remote-invite` | body `invite_id` (32 lower hex), `role`, `membership_kind`, `fledgling_sponsor_member_pubkey` only for fledgling, `expires_at` within 24h, `signature` (64 bytes hex), `household_id` must match, `verifier_hash` (32 bytes hex), `sealed_payload`; founder only, switch on, one outstanding (409), daily cap (429) | signed `issueRemoteInvite` with the locally prepared body |
| `GET /enroll/remote-invite` | reply `{invite: remote_invite_json or null, remote_add_enabled, remote_used_last_24h, remote_per_day_max, household_id}`; household admin only | signed `remoteInviteStatus` |
| `POST /enroll/remote-invite/cancel` | body `{invite_id}`; founder only; reply `{status: cancelled, invite_id}` | signed `cancelRemoteInvite` |
| `POST /enroll/remote-redeem` | body `invite_id, word_key, member_pubkey, device_pubkey, display_name, device_cert`; reply `{status: enrolled, member_pubkey, device_pubkey, role, membership_kind, sponsor, household_id, remote: true, remote_added: true}`; wrong key 401 with the attempt count, burned, used, cancelled, expired and switch-off texts as in `handle_remote_redeem` | unsigned `remoteRedeem` |

Crypto checked byte for byte against `identity.rs`: `word_key = SHA256("TWREMOTEWORDS1\0" || invite || normalized words)`, `verifier_hash = SHA256("TWREMOTEVERIFIER\0" || word_key)`, and the founder digest `SHA256("TWREMOTEINVITE2\0" || invite || role_byte || sponsor || kind_byte || SHA256(household) || expires u64 LE || verifier)` signed with the founder MEMBER key. Role bytes are user 0, super_user 1 and fledgling 2, and kind bytes are resident 0 and helper 1. The link seal is AES-GCM with wire bytes IV(12) then ciphertext then tag(16), in base64url with no padding, and it opens a seal made outside this code (Python `cryptography`).

Vectors (same as iOS, checked with Python hashlib): word key `5b66c78d72f400ddd4e95f1deef86a1d12f189a911bda044a1b5e93ca034b732`, verifier `11b8ce271c5cb9b26a5252c10a546289a750cf09667eeb9ed17522f635ba1cc1`, and founder digest `f98373546827d48cf0f00d31dec5c83f8eb0b0285103cb89b60e87f5bbf8ded7`.

Exact fields only: the Android parsers accept the box field names above and no fallback keys, in the same style as the family-admin work. This is stricter than the tolerant iOS decode.

Household id: the founder asks the box for the status first and uses its `household_id` when it sends one, else this founder member pubkey. That matches the box, because its household id is the dataset founder pubkey.

## Tests and build

Fresh run: `./gradlew :wire:test :app:testDebugUnitTest --rerun-tasks` — wire 443 tests, 0 failures (9 skipped: the pre-existing live-scratch tests that need a real box), and app 223 tests, 0 failures. New tests: wire 17 (vectors, word list, seal and unseal, link, bodies and parsers, prepared-invite signature, and signed and unsigned requests over a stub HTTP server) and app 7 (route wiring, UI wording, state defaults, verbatim refusals, and the founder gate).

APK: `./gradlew :app:assembleDebug` builds `app/build/outputs/apk/debug/app-debug.apk` (about 90 MB). The APK contains `remote-words.txt`, so the word list ships with the app. Not installed, as the brief says.

## What is NOT live-proven

No live box was used. The founder create, status and cancel, the remote-add switch, and the joiner redeem were not run against a real `TinyWebC` box in this work, and no phone ran the APK. The household-id choice, the TLS pin after redeem, and the word-list load from the APK on a device still need that live check. The box side is already proven on the server (42 of 42, per the brief), so this work was checked against the `api.rs` parser, the `identity.rs` digests, the iOS vectors, and stub HTTP servers only.
