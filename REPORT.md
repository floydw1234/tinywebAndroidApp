# Report: Call while in lobby — auto-leave (Android)

Brief: [BRIEF-call-lobby-android.md](briefs/BRIEF-call-lobby-android.md)
Decision (William, Dec 10, 2026): when a call starts while you are in the voice lobby, you leave the lobby automatically. No prompt.
Branch: `wt-calllobby`. Not merged. APK not installed.

## What shipped

| File | Change |
|---|---|
| [AppViewModel.kt](app/src/main/java/win/tinyweb/tinyweb/AppViewModel.kt) | New `leaveLobbyForCall` helper, called from `startCall` (outgoing) and `acceptCall` (incoming) before any call engine is created |
| [LobbySession.kt](app/src/main/java/win/tinyweb/tinyweb/LobbySession.kt) | `leave()` now sends the 177 leave before mesh teardown, and teardown runs even when that send fails |
| [CallLobbyAutoLeaveTest.kt](app/src/test/java/win/tinyweb/tinyweb/CallLobbyAutoLeaveTest.kt) | 5 new tests pinning the wiring, the ordering, and the failure rule |

No wire-format change was needed, so nothing in `wire/` changed. The 177 leave, the 178 mesh, and the 168 call invite and accept keep the exact shapes already verified against `~/TinyWebC/rust/src/lobby.rs` and `~/TinyWebC/rust/src/calls.rs` (content types 177, 178, and 168, as in `api.rs`).

## How it works

`startCall` resolves the peer phone first, then calls `leaveLobbyForCall("outgoing")`, and only then fetches relay servers and starts the call engine. Because the engine is what sends the 168 invite, the 177 leave is always submitted before the invite.

`acceptCall` calls `leaveLobbyForCall("incoming")` at the top of its work, before the answer engine starts. Because that engine is what sends the 168 accept, the 177 leave is always submitted before the accept.

`leaveLobbyForCall` does nothing when you are not in the lobby. When you are, it runs the normal `LobbySession.leave()`, which cancels the heartbeat, submits the 177 `leave` record for room `game-room`, and closes every lobby mesh peer engine (the local half of the 178 mesh; the lobby has no 178 leave signal, so closing the peers is the teardown). It then clears `inLobby`, mute, and the audio route in the UI state. There is no prompt and no confirmation anywhere on this path.

## Contract rows checked

| Row | Check | Result |
|---|---|---|
| Outgoing call while lobby-joined leaves first | `leaveLobbyForCall("outgoing")` sits before `newCallEngine` and `engine.start` in `startCall` | Unit-proven (`outgoingCallLeavesLobbyBeforeCallEngineStarts`) |
| Accepting a call while lobby-joined leaves first | `leaveLobbyForCall("incoming")` sits before `newCallEngine` and `engine.start` in `acceptCall` | Unit-proven (`acceptingCallLeavesLobbyBeforeAnswerEngineStarts`) |
| Clean leave: 177 sent, mesh torn down | `LobbySession.leave()` builds `Lobby.ACTION_LEAVE` (177) before `tearDownPeers()` (178 mesh engines) | Unit-proven (`lobbyLeaveSends177BeforeMeshTeardownAndTeardownSurvivesFailure`); 177 bytes unchanged from [LobbyTest.kt](wire/src/test/kotlin/win/tinyweb/wire/LobbyTest.kt) |
| No prompt | The helper has no dialog and sets no `callError` | Unit-proven (`autoLeaveIsNoPromptAndNeverBlocksTheCall`) |
| A failed leave never blocks the call | `LobbySession.leave()` logs `leave record failed` and still tears down; the helper logs `proceeding with call`, clears lobby state in `finally`, and both call paths then continue | Unit-proven (same two tests above) |
| Not in the lobby: call path unchanged | The helper returns at once when `inLobby` is false | Unit-proven (`autoLeaveIsNoPromptAndNeverBlocksTheCall`) |
| Declining keeps you in the lobby | `declineCall` has no auto-leave call | Unit-proven (`decliningOrMissingACallDoesNotLeaveTheLobby`) |
| A start that finds no peer phone keeps you in the lobby | The no-device return in `startCall` sits before the auto-leave | Unit-proven (`decliningOrMissingACallDoesNotLeaveTheLobby`) |
| Call proceeds exactly as today after the leave | No change to `startOutgoing`, `acceptIncoming`, fingerprints, relay fetch, or engine start beyond the inserted leave | Source-checked; full suites green below |

Scope note: this covers the 1:1 call paths named in the brief (`startCall` and `acceptCall`, which every call button and the incoming-call screen route through). Group calls, decline, end, and ICE restart paths are unchanged, and joining the lobby while in a call is still refused as before.

## Suites

Fresh run in this worktree with `ANDROID_HOME=/home/william/sdk/android`:

`./gradlew clean :app:testDebugUnitTest :wire:test :app:assembleDebug` — BUILD SUCCESSFUL.

- App unit tests: 221 run, 0 failures, 0 errors, 0 skipped (includes the 5 new tests).
- Wire tests: 426 run, 0 failures, 0 errors, 9 skipped (pre-existing skips).
- Debug APK built at `app/build/outputs/apk/debug/app-debug.apk` (89 MB). Not installed.

The build used the gitignored `local.properties` and `app/google-services.json` copied from `~/tinyweb-android`. Both stay gitignored and are not in the commit.

## What is NOT live-proven

No live proof was done. Still owed on real devices: join the game-room lobby on the Pixel, then (a) start a 1:1 call and (b) accept an incoming 1:1 call, and confirm the lobby occupant line drops you, the other lobby members stop hearing you, the 177 leave lands on the box before the 168 invite or accept, and the call connects normally. The failed-leave path (for example with the box unreachable) is also not live-proven: the unit tests pin that the call proceeds and the failure is logged, but nobody has watched it happen on a phone. iOS and bench slices are separate jobs, per the brief.
