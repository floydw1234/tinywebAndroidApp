# Report: Android Watch UI parity (mirror iPhone WatchViews)

Brief: [BRIEF-android-watch-ui-parity.md](briefs/BRIEF-android-watch-ui-parity.md)
iOS source read first: `~/tinywebIosApp/TinyWeb/UI/WatchViews.swift` (1129 lines: `TVLibraryPicker`, `TVLibraryRow`, `TVCardView`, `CouchChatStrip`, `TVPlayerView`), plus `PlayerChrome.swift`, `Protocol/TV.swift`, `AppModel.swift` (`tvStandingByText`, `couchMemberNames`, `pendingRemoteRequest`), and `HouseViews.swift` (`LivingRoomView`).

## What changed (presentation/layout/wording only)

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
