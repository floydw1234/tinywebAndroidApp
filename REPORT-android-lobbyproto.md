# REPORT: Android lobby — real 177/178 protocol

Date: Dec 10, 2026. Branch: `feat/android-lobby-protocol` (from Android main `d1a0972`). Not merged.

## What the facade was

The Android "lobby" was a group call on a special group id. `AppViewModel.isLobbyGroupId` named the bulletin group as the lobby, `lobbyRouteForGroup` gave its pair engines the lobby audio route, and `isLobbyCall` dressed that bulletin group call in the lobby bar. Join, presence, and mesh all rode group-call notes (173) and 1:1 call signals (168). No type-177 presence, no type-178 signal, and no `LobbyPresence` code existed anywhere in the app, so the Pixel never spoke to the box lobby at all. The iPhone uses the real protocol — presence records (177) and mesh signals (178) through the box, room `game-room` — so the two phones were mutually invisible and no audio path existed between them. Last night's UI rebuild only changed presentation, per its brief.

## What was built

A real Android lobby client mirroring iOS `LobbySession`:

- **Presence (177).** `LobbyRecords.buildPresenceEnvelope` builds, signs, and submits join, heartbeat (every 20 s), and leave records with the exact JSON field set the box parser requires (`room`, `action`, `ts`, `actor_member_pubkey`, `actor_device_pubkey`, `signature`). The signature is Ed25519 by the DEVICE key over the lobby presence digest (`TWLOBBYP`), and the envelope is device-signed the same way. `LobbySession.join` posts `join` before marking joined and starts the heartbeat loop; `leave` tears down the mesh, then posts `leave`.
- **Occupants.** `NodeClient.getLobbyPresence` polls the same signed `GET /lobby/presence?room=game-room` read iOS `Client.getLobbyPresence` uses (the box wraps the list as `members`). The 3 s game-room poll drives the lobby bar's named occupant line from it, joined or not.
- **Signals (178).** `LobbyRecords.buildSignalEnvelope` builds offer, answer, and ice payloads signed by the from-device key over the lobby signal digest (`TWLOBBYS`). `LobbySession.poll` syncs the mesh exactly as iOS does: one voice-only `WebRtcCallEngine` per occupant device, the lexicographically smaller device hex offers (`LobbyPairing.isOfferer`), answers and ICE flow per peer, departing occupants are disconnected, and peers are capped so the room holds at most 6. Signals are fetched from `GET /lobby/signals`, deduped with a bounded 512-key set, and a failed signal is left unmarked so a re-delivery can retry it.
- **Audio.** Last night's lobby bar (Join, Mute and Leave, speakerphone default, Speaker and Handset and Bluetooth selector) now drives this session. Mute flips every lobby engine's local track, and the route selector applies the chosen route to every live lobby engine at once. Leaving resets the route to Speaker.
- **Facade removed.** `isLobbyGroupId`, `lobbyRouteForGroup`, and `isLobbyCall` are gone, and group pair engines no longer carry a lobby route. There is exactly one lobby mechanism. Real group calls keep working unchanged: their notes, roster, mesh, banners, and full-screen surface are untouched, and `showsGroupCallOverlay` now means a real group call only.

## Which iOS files were mirrored

| Android | iOS / Rust source |
|---|---|
| [Lobby.kt](/home/william/tinyweb-android-lobbyproto/wire/src/main/kotlin/win/tinyweb/wire/Lobby.kt) payloads, `LobbyRecords`, `LobbyPairing`, `NodeLobbyOccupant`, `NodeLobbySignal` | `TinyWeb/Protocol/Lobby.swift` (`LobbyPresencePayload`, `LobbySignalPayload`, `LobbyRecords`, `LobbyPairing`) and `~/TinyWebC/rust/src/lobby.rs` (`parse_lobby_presence_payload`, `parse_lobby_signal_payload`) |
| [Digests.kt](/home/william/tinyweb-android-lobbyproto/wire/src/main/kotlin/win/tinyweb/wire/Digests.kt) `lobbyPresenceDigest`, `lobbySignalDigest` | `TinyWeb/Protocol/Digests.swift` (`lobbyPresenceDigest`, `lobbySignalDigest`) and Rust `lobby_presence_digest`, `lobby_signal_digest` in `lobby.rs` |
| [NodeClient.kt](/home/william/tinyweb-android-lobbyproto/wire/src/main/kotlin/win/tinyweb/wire/NodeClient.kt) `getLobbyPresence`, `getLobbySignals` | `TinyWeb/Protocol/Client.swift` `getLobbyPresence`, `getLobbySignals` |
| [LobbySession.kt](/home/william/tinyweb-android-lobbyproto/app/src/main/java/win/tinyweb/tinyweb/LobbySession.kt) join, heartbeat 20 s, leave, mesh sync, signal ingest | `TinyWeb/Calls/LobbySession.swift` (join, heartbeat 20 s, leave, occupant poll, mesh sync) |
| Lobby engines: the app's existing `WebRtcCallEngine` with the lobby route, speaker default | `TinyWeb/Calls/LobbyAudioEngine.swift` (audio-only peers, speaker-default voice session) |
| [AppViewModel.kt](/home/william/tinyweb-android-lobbyproto/app/src/main/java/win/tinyweb/tinyweb/AppViewModel.kt) `joinLobby`, `leaveLobby`, `refreshLobbyPresenceSuspending`, 3 s poll | `TinyWeb/UI/AppModel.swift` `joinGameRoomLobby`, `leaveGameRoomLobby`, `refreshGameRoomLobbyPresence`, `startGamePolling` |

The bench client in the TinyWebC webui worktree was checked for a third wire reference. It has no lobby implementation, so the box parser and the iPhone client are the two references used.

## Contract-test evidence

[LobbyTest.kt](/home/william/tinyweb-android-lobbyproto/wire/src/test/kotlin/win/tinyweb/wire/LobbyTest.kt) holds 10 tests with fixed vectors. The expected digests and signatures were computed from the Rust spec in `lobby.rs` with an independent Python implementation (SHA-256 over the domain string plus length-prefixed fields, Ed25519 by the device key over that digest), not from the Kotlin code under test. They pin:

- The presence digest `972ab457…ebdebb2` and the signal digest `6054a4e6…55b28ae` for fixed byte-range keys.
- The exact sorted-keys presence JSON in the built 177 envelope, byte for byte, with the fixed device signature `9015c950…1ad2406` for the seeded test device (seed `0x42` repeated, public key `2152f8d1…881db12` derived independently).
- The fixed signal digest `d028dad8…5ece809` and signature `b026d6fd…edd6fd08`, plus a tampered-payload verification failure.
- Box-order JSON parsing (the Rust `json!` key order), rejection of an unknown presence action (`dance`) and an unknown signal kind (`ring`), the box presence rule (join and heartbeat count, 60 s TTL boundary), the box's `members` and `signals` reply shapes, and the one-offerer pairing rule.

[LobbyProtocolTest.kt](/home/william/tinyweb-android-lobbyproto/app/src/test/java/win/tinyweb/tinyweb/LobbyProtocolTest.kt) pins the app wiring: the session submits join, heartbeat, and leave presence and 178 signals, the bar drives the real session and not the group call, and real group calls still use their notes. The tests that pinned the facade (`lobbyRouteForGroup`, `isLobbyCall`, lobby route on group pairs) were updated to pin its absence.

## Suites

Run in the foreground with `ANDROID_HOME=/home/william/sdk/android`:

`./gradlew :app:testDebugUnitTest :app:assembleDebug` — BUILD SUCCESSFUL. App unit tests: 212 run, 0 failures, 0 errors, 0 skipped. The debug APK built at `app/build/outputs/apk/debug/app-debug.apk`.

`./gradlew :wire:test` — BUILD SUCCESSFUL. Wire tests: 411 run, 0 failures, 0 errors, 8 skipped (pre-existing skips), including the 10 new lobby contract tests.

The worktree needed the gitignored `local.properties` and `app/google-services.json` copied from `~/tinyweb-android` to build. Both stay gitignored and are not in the commit.

## Live proof still owed

No live proof was done in this task. William's test is still owed: two phones in the dev household lobby — the Pixel and the iPhone join the game-room voice lobby, see each other in the named occupant line, and hear each other, with Mute, Leave, and the Speaker, Handset, and Bluetooth selector working on the real 177 and 178 path.
