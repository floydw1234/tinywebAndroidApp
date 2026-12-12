# Report: Android Watch — Join TV / Sit on Couch crash

Brief: [BRIEF-android-watch-tv-couch-crash.md](briefs/BRIEF-android-watch-tv-couch-crash.md)
Branch: `wt-watchcrash`. Not merged. Not installed. Live proof: **UNPROVEN** (see the last section).

## Root cause

There were two faults, and each tap hit one of them. iPhone works because neither fault exists there.

**Join the TV.** The button opens the TV player in [AppViewModel.kt](/home/william/wt-watchcrash/app/src/main/java/win/tinyweb/tinyweb/AppViewModel.kt:1852). The player then draws its seek bar in [TvPlayerScreen.kt](/home/william/wt-watchcrash/app/src/main/java/win/tinyweb/tinyweb/TvPlayerScreen.kt:176). The thumb used `Modifier.padding(start = (maxWidth * fraction) - 7.dp)`, so at position 0 the start padding was -7 dp. Compose padding must be non-negative, and this was confirmed in the Compose 1.7.0 AAR, so the first composition threw `IllegalArgumentException` and killed the app. Because the seek position starts at 0 on every join, this crash was deterministic.

**Sit on couch.** The button runs the seat-claim publish in [AppViewModel.kt](/home/william/wt-watchcrash/app/src/main/java/win/tinyweb/tinyweb/AppViewModel.kt:1805). That publish ran in a bare `viewModelScope.launch` with no error handler, so any failure in the publish could escape the coroutine and kill the app. The failure could come from hex decoding, the shared watch stamper and its persist, signing, or the network call. The same unguarded pattern covered leave couch, couch chat, ask for remote, turn on, play and pause, seek, pass remote, and turn off, so all of them now use the new guarded launcher.

## What shipped

| Area | Files |
|---|---|
| Seek thumb offset clamped at 0 dp | [PlayerChrome.kt](/home/william/wt-watchcrash/app/src/main/java/win/tinyweb/tinyweb/PlayerChrome.kt:76), [TvPlayerScreen.kt](/home/william/wt-watchcrash/app/src/main/java/win/tinyweb/tinyweb/TvPlayerScreen.kt:176) |
| Couch and TV taps show a real error and never crash | [AppViewModel.kt](/home/william/wt-watchcrash/app/src/main/java/win/tinyweb/tinyweb/AppViewModel.kt:1657) |
| Watch TV, couch, and chat replies parsed via testable functions | [NodeClient.kt](/home/william/wt-watchcrash/wire/src/main/kotlin/win/tinyweb/wire/NodeClient.kt:305) |
| Regression tests for both tap paths | [WatchTvCouchCrashTest.kt](/home/william/wt-watchcrash/app/src/test/java/win/tinyweb/tinyweb/WatchTvCouchCrashTest.kt:1), [WatchTvCouchContractTest.kt](/home/william/wt-watchcrash/wire/src/test/kotlin/win/tinyweb/wire/WatchTvCouchContractTest.kt:1) |

The guarded launcher, `launchTvAction`, logs the technical detail and sets `tvRefusal` from `HumanError.forThrowable`. So a failed join or seat now shows plain words on the TV card, and nothing is swallowed silently. HTTP refusals still go through `publishTvEnvelope`, so the holder and stale wording is unchanged.

## Contract rows checked

Ground truth was the box at `~/TinyWebC/rust/src/api.rs` (`handle_watch_tv`, `handle_watch_couch`, `handle_watch_chat`), `~/TinyWebC/rust/src/tv.rs` (digests and envelope checks), and `~/TinyWebC/src/proto/content.proto` (records 169, 170, 171). No field mismatch was found on the wire. Each Android row is the box row in the new contract tests.

| Route or record | Box fields | Android result |
|---|---|---|
| `GET /watch/tv` on | item, status, position, stamped, remote pair, session, updated, actor pair | Match |
| `GET /watch/tv` off | empty ids, status off, zeros | Match |
| `GET /watch/couch` | seats of member and updated_at, plus count | Match |
| `GET /watch/chat` | lines of message, member, kind, text, created_at, plus count | Match |
| TvState 169 | proto fields 1 to 11, TWTV digest | Match |
| CouchSeat 170 | proto fields 1 to 6, TWSEAT digest | Match |
| CouchChat 171 | proto fields 1 to 8, TWCHAT digest | Match |

The reply parsers were moved into the `NodeClient` companion as `parseTvStateRow`, `parseCouchSeats`, and `parseCouchChat`. The instance methods use them, so the tests exercise the production parsing code. The seat test also checks that the on-shape session decodes to exactly 16 bytes, because the seat claim requires that size.

## Tests

The new app tests were run before the fix, and all 5 failed. That run captured both faults on the old code. After the fix, both suites were run fresh in the foreground in this worktree.

| Suite | Command | Result |
|---|---|---|
| Wire | `./gradlew :wire:test` | 448 tests, 0 failures, 0 errors, 10 skipped |
| App | `./gradlew :app:testDebugUnitTest` | 227 tests, 0 failures, 0 errors, 0 skipped |
| APK | `./gradlew :app:assembleDebug` | Build successful |

New maintained coverage: 6 app tests in `WatchTvCouchCrashTest` (thumb offset values, the clamped seek bar, and guarded sit, leave, chat, ask, turn on, play and pause, seek, pass, and turn off taps) and 7 wire tests in `WatchTvCouchContractTest` (the box reply shapes above, plus seat and TV envelope round trips that verify and then fail after tampering). The 10 skipped wire tests are the env-gated live-scratch tests.

## Live-proof status: UNPROVEN

No emulator or attached device is available on this machine, so the taps were not exercised on Android hardware. The fault was proven by code path plus the failing tests described above, as the brief allows.

A scratch box was not used for a live wire proof. Starting the box binary here reported that STUN port 3478 was already in use, which is the known shared-node constraint from earlier reports. The shared lab node was not touched. When a device and a scratch node are available, the live check is to turn the TV on from another client, then tap Sit on couch and Join the TV on Android and confirm that the seat appears and the player opens at the live position.
