# REPORT: Android voice-lobby UI — iPhone mirror

Date: Dec 10, 2026. Branch: `feat/android-lobby-ui`. Not merged.

## What the iPhone lobby shows

Read from the spark iOS mirror at current main, `cec4543`
(`~/tinywebIosApp`, fetched from both the local mirror and GitHub;
both agreed, checkout already at that commit). Source:
`TinyWeb/UI/GameViews.swift`, `TinyWeb/Protocol/Lobby.swift`,
`TinyWeb/UI/AppModel.swift`, `TinyWeb/Calls/LobbyAudioEngine.swift`.

There is no separate lobby screen. `GameRoomVoiceLobbySection` is
the last section at the bottom of the game room screen, and the
same section sits on the match screen. It shows:

- The heading "Voice lobby".
- Until the first successful join only: "Step in and talk while
  you play — a standing room, not a call. It never rings anyone."
- Who is in, named, when anyone is present: "In the lobby: " plus
  the occupants' names. Occupants come from lobby presence
  (content type 177); WebRTC signals ride type 178. There is no
  per-person talking or speaking highlight in the iPhone source:
  presence and the named list are the whole indication.
- A card with a people icon, green when the lobby is live, then
  "Someone is in the lobby" or "Quiet right now", and when full
  "Full — 6 people max" with a "Full" label instead of a button.
- A "Join" button when not in the lobby. It is disabled during a
  1:1 call or a group call.
- While in the lobby, `LobbyBarView` replaces that card: green
  people icon, "In the voice lobby", "Mute" or "Unmute", and a
  destructive "Leave". There is no call UI, no video, and no
  button that reopens a call surface.

## What the Android lobby showed before

The Android lobby rides the bulletin group call. Starting or
joining it opened `GroupCallOverlay`: a full-screen dark
video-chat-style surface with a tile grid, a headcount, and Hide
and Leave controls. A slim lobby bar appeared only when that
surface was minimised, and it carried a "Show call" button that
reopened the call surface. So entering the lobby took over the
screen, which is the video-chat look William reported.

The audio also did not match the brief. The state claimed
speakerphone, but each voice-only pair engine routed to the
earpiece, because a voice call defaults to speaker off. There
was no way to choose another audio route in the lobby.

## What changed

Presentation only. No wire behaviour changed: lobby presence,
join, leave, mute, and the pair signalling keep using the same
Android group-call notes and call signals as before, and the
real 1:1 video call and real group call screens keep their look.

- The lobby no longer takes over the screen. A new pure check,
  `isLobbyCall`, recognises the bulletin group call as the lobby,
  and `showsGroupCallOverlay` excludes it. Only a real group call
  opens the full-screen group-call surface now.
- The game room and the match screen show the iPhone shape at
  the bottom: "Voice lobby", the first-join explanation, the
  named occupant line, "Someone is in the lobby" or "Quiet right
  now", the full note, and "Join". While in the lobby they show
  "In the voice lobby" with "Mute" or "Unmute" and "Leave", plus
  the named occupant line. There is no "Show call" button.
- Lobby audio defaults to speakerphone for real. Pair engines
  for the bulletin group now start with the lobby route, and the
  answer path keeps it. Real group calls get no lobby route.
- The in-lobby bar carries an audio-route selector labelled
  "Speaker", "Handset", or "Bluetooth", with "Speaker" as the
  default. Choosing one applies it to every live lobby pair at
  once. On Android 12 and later it uses the matching
  communication device; on older phones it uses the speakerphone
  flag for the speaker and clears it for the other routes.
  Leaving the lobby resets the route to "Speaker".

## Files

- [AppViewModel.kt](/home/william/tinyweb-android-lobby/app/src/main/java/win/tinyweb/tinyweb/AppViewModel.kt): `isLobbyCall`, `showsGroupCallOverlay`, `isLobbyGroupId`, `lobbyRouteForGroup`, the `lobbyAudioRoute` state, `setLobbyAudioRoute`, and passing the lobby route into both group pair engine starts.
- [MainActivity.kt](/home/william/tinyweb-android-lobby/app/src/main/java/win/tinyweb/tinyweb/MainActivity.kt): the overlay gate, the rebuilt `LobbyBar` with the occupant line and route selector, and the iPhone wording in `GameRoomLobbyBar`, the game room, and the match screen.
- [CallEngine.kt](/home/william/tinyweb-android-lobby/app/src/main/java/win/tinyweb/tinyweb/CallEngine.kt): the optional lobby route on `start`, lobby routing in the call-audio setup, and `setLobbyAudioRoute`.
- [CallAudioPolicy.kt](/home/william/tinyweb-android-lobby/app/src/main/java/win/tinyweb/tinyweb/CallAudioPolicy.kt): `LobbyAudioRoute`, the speaker default, route labels, and the communication-device type mapping.
- [CallAudioPolicyTest.kt](/home/william/tinyweb-android-lobby/app/src/test/java/win/tinyweb/tinyweb/CallAudioPolicyTest.kt): speaker default, device mapping, labels, and that the lobby route applies only to the bulletin group.
- [GameRoomRedesignTest.kt](/home/william/tinyweb-android-lobby/app/src/test/java/win/tinyweb/tinyweb/GameRoomRedesignTest.kt): the lobby stays in the room, a real group call keeps its screen, and the selector wiring.
- [GroupCallTest.kt](/home/william/tinyweb-android-lobby/app/src/test/java/win/tinyweb/tinyweb/GroupCallTest.kt): the voice-only engine-start assertions updated for the new route argument.

## Suites

Run in the foreground with `ANDROID_HOME=/home/william/sdk/android`:

`./gradlew :app:testDebugUnitTest :app:assembleDebug` — BUILD
SUCCESSFUL. Unit tests: 209 run, 0 failures, 0 errors, 0 skipped.
The debug APK built at `app/build/outputs/apk/debug/app-debug.apk`.

The worktree needed the gitignored `local.properties` and
`app/google-services.json` copied from `~/tinyweb-android` to
build; both stay gitignored and are not in the commit.

## Live proof still owed

No live proof was done in this task. A person still needs to
join the lobby from the Pixel and see the iPhone-style room: the
lobby strip at the bottom of the game room, the named occupants,
Mute and Leave, audio coming from the speaker by default, and
the Speaker, Handset, and Bluetooth selector changing where the
sound plays. Lobby interop with an iPhone in the same lobby also
still needs that live check.
