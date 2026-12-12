# Report: Android push + call stats device pubkey (audit P1 #20-22)

Brief: [BRIEF-android-push-devicekey.md](briefs/BRIEF-android-push-devicekey.md)
Not merged. Not installed. Live proof: **UNPROVEN** (see the last section).
# Report: Android Watch UI parity (mirror iPhone WatchViews)

Brief: [BRIEF-android-watch-ui-parity.md](briefs/BRIEF-android-watch-ui-parity.md)
iOS source read first: `~/tinywebIosApp/TinyWeb/UI/WatchViews.swift` (1129 lines: `TVLibraryPicker`, `TVLibraryRow`, `TVCardView`, `CouchChatStrip`, `TVPlayerView`), plus `PlayerChrome.swift`, `Protocol/TV.swift`, `AppModel.swift` (`tvStandingByText`, `couchMemberNames`, `pendingRemoteRequest`), and `HouseViews.swift` (`LivingRoomView`).

## What changed (presentation/layout/wording only)
## ROUTES re-verification (before coding)

Every brief row was re-checked against the current box parser in
`~/TinywebRust/rust/src/api.rs` and `push.rs`, and against the iOS writers in
`~/tinywebIosApp`. No row disagrees with the parser. Only the brief's line
numbers have drifted: the route table is now at `api.rs:951-953` (brief said
944-946), `handle_call_stats` at `api.rs:9115`, `handle_push_register` at
`api.rs:9345`, and `handle_push_unregister` at `api.rs:9410`.

## What shipped

| Area | Files |
|---|---|
| Push register/unregister bodies and routes carry `device_pubkey`; register also carries `environment` | [NodeClient.kt](wire/src/main/kotlin/win/tinyweb/wire/NodeClient.kt) |
| Call stats summary carries `devicePubkey`, omitted when empty | [CallReliability.kt](wire/src/main/kotlin/win/tinyweb/wire/CallReliability.kt) |
| App passes this device's hex into the stats summary | [AppViewModel.kt](app/src/main/java/win/tinyweb/tinyweb/AppViewModel.kt) |
| App derives push environment from the build and passes it at register | [PushRegistrar.kt](app/src/main/java/win/tinyweb/tinyweb/PushRegistrar.kt), [PushWake.kt](app/src/main/java/win/tinyweb/tinyweb/PushWake.kt) |
| Tests: updated K24 bodies, new stub-route tests, app wiring tests | [K24PushTest.kt](wire/src/test/kotlin/win/tinyweb/wire/K24PushTest.kt), [PushDeviceKeyTest.kt](wire/src/test/kotlin/win/tinyweb/wire/PushDeviceKeyTest.kt), [PushWakeTest.kt](app/src/test/java/win/tinyweb/tinyweb/PushWakeTest.kt), [CallReliabilityTest.kt](app/src/test/java/win/tinyweb/tinyweb/CallReliabilityTest.kt) |

## Per-route contract table

| # | Route and field | Box parser (ground truth) | iOS | Android before | Android now |
|---|---|---|---|---|---|
| 20 | `POST /calls/stats`, `device_pubkey` | `api.rs:951` route; `handle_call_stats` at `api.rs:9115` reads optional `device_pubkey` as a hex string. A named device must be trusted, or the box returns 403. Without it, the sole trusted device is used, several trusted devices is a 400, and none is a 403. It also reads `call_id`, `role`, `path`, `ended_reason` as strings and `duration_seconds`, `packets_lost_pct`, `jitter_ms`, and `rtt_ms` as numbers. | `CallReliability.swift:295-350`: `CallStatsSummary.devicePubkey` maps to `device_pubkey`, and the key is omitted when the value is empty. | `CallStatsSummary.toJson` sent the eight base fields only, so the box used its fallback. | `CallStatsSummary` has `devicePubkey` with an empty default, and `toJson` adds `device_pubkey` only when it is not empty. `CallStatsTracker.summary` takes the device hex, and `AppViewModel.finishCallStats` passes `identity().deviceHex()`. So a real post names this device, and an empty value keeps the old box fallback. |
| 21 | `POST /push/register`, `device_pubkey` and `environment` | `api.rs:952` route; `handle_push_register` at `api.rs:9345` reads `platform` as `apns` or `fcm`, a non-empty `token`, and `environment`. `environment` may be omitted for the default `sandbox`, but a present value must be `sandbox` or `production` (`push.rs:30-42`), or the box returns 400. `resolve_push_device` at `api.rs:9266` reads optional `device_pubkey` as hex for a trusted device of the caller. Without it, the sole trusted device is used, several is a 400, and none is a 403. | `PushWake.swift:56-67` `registerBody` sends `platform` as `apns`, `token`, `environment`, and `device_pubkey` when the hex is not empty. `apnsEnvironment` at `PushWake.swift:23-29` is `sandbox` in debug builds and `production` in release builds. `Client.swift:1919-1929` signs the request. | `pushRegisterBody(token)` sent only `platform` as `fcm` and `token`. There was no `environment` and no `device_pubkey`. | `pushRegisterBody(token, devicePubkeyHex, environment)` sends `platform` as `fcm`, `token`, `environment`, and `device_pubkey` when the hex is not empty, in that order. `NodeClient.pushRegister` passes `identity.deviceHex()`. `PushRegistrar` passes `PushRegistrationLogic.pushEnvironment(BuildConfig.DEBUG)`, which is `sandbox` for debug and `production` for release. |
| 22 | `POST /push/unregister`, `device_pubkey` | `api.rs:953` route; `handle_push_unregister` at `api.rs:9410` reads `platform` as `apns` or `fcm` and uses the same `resolve_push_device` rule as register. Deleting a row that does not exist is still a 200. | `PushWake.swift:69-76` `unregisterBody` sends `platform` as `apns` and `device_pubkey` when the hex is not empty. `Client.swift:1931-1939` signs the request. | `pushUnregisterBody()` sent only `platform` as `fcm`, so the box could delete the wrong device's row for a multi-device member. | `pushUnregisterBody(devicePubkeyHex)` sends `platform` as `fcm` and `device_pubkey` when the hex is not empty. `NodeClient.pushUnregister` passes `identity.deviceHex()`. It sends no token, as before. |

The platform value stays `fcm` on Android and `apns` on iOS because that field
names the push service, not the phone maker. The new fields use the same names,
types, and empty-omission rule as iOS.

## Tests

New and changed tests:

- [K24PushTest.kt](wire/src/test/kotlin/win/tinyweb/wire/K24PushTest.kt), 5 tests: exact register body with token, environment, and device; token escaping; empty device omitted on register; exact unregister body with device and no token; empty device omitted on unregister.
- [PushDeviceKeyTest.kt](wire/src/test/kotlin/win/tinyweb/wire/PushDeviceKeyTest.kt), 4 tests: a local stub server captures method, path, signed `X-User-Pubkey` header, and exact body for push register, push unregister, and call stats; a tracker summary carries the device hex; an empty device omits `device_pubkey` so the box fallback still applies.
- [PushWakeTest.kt](app/src/test/java/win/tinyweb/tinyweb/PushWakeTest.kt): `pushEnvironment` is `sandbox` for debug and `production` for release.
- [CallReliabilityTest.kt](app/src/test/java/win/tinyweb/tinyweb/CallReliabilityTest.kt): the view model passes the identity device hex into the tracker summary, and the registrar passes the build-derived environment to `pushRegister`.

Exact counts, parsed from the JUnit XML after a foreground run of
`ANDROID_HOME=$HOME/sdk/android ./gradlew :wire:test :app:testDebugUnitTest :app:assembleDebug`:

| Suite | Tests | Failures | Errors | Skipped |
|---|---|---|---|---|
| `:wire:test` | 489 | 0 | 0 | 10 |
| `:app:testDebugUnitTest` | 248 | 0 | 0 | 0 |

`:app:assembleDebug` also passes. The 10 skipped wire tests are the
pre-existing live-scratch tests (`LiveScratchTest`, `K2`-`K7LiveScratchTest`,
`EnrollApproveLiveScratchTest`, `FamilyAdminLiveScratchTest`,
`LiveScratchHashTest`), which stay skipped without a live scratch node. This
change adds 6 wire tests (K24 grew from 3 to 5, plus 4 in `PushDeviceKeyTest`)
and 2 app tests. The worktree needed the gitignored `app/google-services.json`
and `local.properties` copied from `~/tinyweb-android` to build; both stay
gitignored and are not in the commit.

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
- No request was sent to a live box. Push register, push unregister, and call stats are proven only against a local stub server and exact body strings.
- The box's multi-device rule is not live-proven: no test shows a live box accepting the named trusted device, or returning 400 when several devices exist and none is named, or 403 for a device that is not trusted.
- No FCM token was registered with a real box, and no wake was delivered to a phone. Token delivery and call wake-up are unproven.
- The `call_stats` row in a live box database is not checked, so per-device attribution on the box is unproven.
- Only a debug build was assembled and tested here. The `production` environment value for release is unit-test proven as a string mapping, but no release build registered with a box.
- The APK was not installed on a phone, and no on-device call, push registration, or unregister was run.
