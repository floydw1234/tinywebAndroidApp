# BRIEF: Android lobby is a facade — implement the real 177/178 lobby protocol

## Root cause (diagnosed live, Dec 10, 2026, 08:10 MST)
William tested the lobby with his iPhone and Pixel in the dev
household: no audio, and neither phone could see the other in the
lobby. Box log shows NO lobby rejections this morning — because the
Pixel never speaks to the lobby at all.

The Android app has NO implementation of the lobby protocol: no
type-177 presence, no type-178 signals, no LobbyPresence code
anywhere in the app. Its "lobby" is a group call on a special group
id (AppViewModel.isLobbyGroupId / lobbyRouteForGroup, pair engines),
wearing the lobby's name and (after last night) the lobby's clothes.
The iPhone uses the real protocol: presence records (177) and mesh
signals (178) through the box, room "game-room". Two different
systems = mutual invisibility, no audio path. The Dec 7 parity audit
missed this; last night's UI rebuild (feat/android-lobby-ui) only
changed presentation, per its brief.

## Spec — read all three before writing code
1. The box parser (the contract): ~/TinyWebC/rust/src/lobby.rs —
   parse_lobby_presence_payload, parse_lobby_signal_payload, the
   digest functions, occupant handling, caps (6 per room).
2. The iPhone client (the reference behavior):
   ~/tinywebIosApp/TinyWeb/Protocol/Lobby.swift (payloads, envelope
   builders), Protocol/Digests.swift (lobbyPresenceDigest,
   lobbySignalDigest), Calls/LobbySession.swift (join / heartbeat
   20s / leave, occupant poll 3s, mesh sync), Calls/
   LobbyAudioEngine.swift (audio claim, speaker default).
3. The bench client in the TinyWebC webui worktree, if it implements
   the lobby, as a third reference for the wire format.

## What to build (worktree ~/tinyweb-android-lobbyproto, branch
feat/android-lobby-protocol from Android main d1a0972)
1. A real Android lobby client mirroring iOS LobbySession:
   - Presence: build/sign/submit type-177 records (join, heartbeat
     every 20s, leave) with the exact JSON field set and digest the
     box parser requires (actor_member_pubkey, actor_device_pubkey,
     signature by the DEVICE key over the lobby presence digest).
   - Occupants: poll the box's lobby presence read (same endpoint
     iOS's Client.getLobbyPresence uses) and drive the lobby bar's
     occupant line from it.
   - Signals: type-178 offer/answer/ice mesh using the app's
     existing WebRTC CallEngine, addressed per occupant device,
     capped at 6, exactly as iOS's mesh sync does.
   - Audio: the lobby bar built last night (Join/Mute/Leave,
     speakerphone default, Speaker/Handset/Bluetooth selector) must
     drive THIS engine — keep last night's UI and routing work,
     rewire it from the group-call facade to the real lobby session.
2. Remove the facade: the isLobbyGroupId group-call lobby path goes
   away so there is exactly one lobby mechanism. Real group calls
   (bulletin and otherwise) must keep working unchanged.
3. Contract tests: unit tests with fixed vectors proving the
   presence/signal JSON and digests match lobby.rs byte-for-byte
   (compute expected values from the Rust spec, not from the Kotlin
   code under test). Gradle suite green: :app:testDebugUnitTest
   :app:assembleDebug, in the foreground.
4. Do NOT merge. Write REPORT-android-lobbyproto.md in the worktree
   root: what the facade was, what you built, which iOS files you
   mirrored, the contract-test evidence, suite counts, and what live
   proof remains (two phones in the dev household lobby — that is
   William's test, name it as owed).
