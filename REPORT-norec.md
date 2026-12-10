# Report — Remove the "nothing is recorded" line from the Android call screen

Branch: `feat/android-norec-line` in worktree `~/tinyweb-android-norec`, from `main` at `afc4835`. Not merged and not pushed.

## Where the line was

Both copies were inline `Text` views in [MainActivity.kt](app/src/main/java/win/tinyweb/tinyweb/MainActivity.kt). There is no string resource for this copy, because `app/src/main/res` holds only `values/styles.xml`.

1. The 1-to-1 call screen, in `CallOverlay`: `Text(if (video) "Video call — nothing is recorded." else "Voice call — nothing is recorded.", ...)` under the peer name and call status.
2. The group call screen, in `GroupCallOverlay`: `Text("Voice call — nothing is recorded.", ...)` under the group name and headcount.

## What was removed

- Removed the `CallOverlay` Text view named above. The peer name, status text, quality and path text, error text, video surfaces, and call controls stay as they were.
- Removed the `GroupCallOverlay` Text view named above. The group name, headcount, error text, tiles, and call controls stay as they were.

No view or string existed only for either line, so nothing else was removed. No call behavior, audio routing, or permission code was touched.

## What was checked and left alone

- `GroupCallSection` (the group lobby card) has no recording line, so it was not changed.
- `LobbyBar` has no recording line, so it was not changed, as the brief asks.
- The only other "Nothing is recorded" text in `MainActivity.kt` is a code comment in `BedroomScreen` above the voice and video call buttons. It is not shown on any screen, so it was left alone. The same applies to comments in `CallEngine.kt` and `AndroidManifest.xml`.

## Tests and build

Run in the foreground in the worktree:

```
./gradlew :app:testDebugUnitTest :app:assembleDebug
```

- `:app:testDebugUnitTest` — 205 tests, 0 failures, 0 errors, 0 skipped, across 31 test suites.
- `:app:assembleDebug` — success. It produced `app/build/outputs/apk/debug/app-debug.apk`.

The first run failed before any test ran because the new worktree lacked the gitignored `app/google-services.json` and `local.properties` files. Both files were copied from the main checkout. They stay ignored and are not part of the commit. The second run passed in full.
