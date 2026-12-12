# Report: Remove the photo wall slideshow (Android)

Brief: [BRIEF-remove-slideshow-android.md](briefs/BRIEF-remove-slideshow-android.md)
Backlog: remove-photo-wall-slideshow. No merge. No install.

## What was removed

- Slideshow composable and screen: `PhotoSlideshowScreen` in [MainActivity.kt](app/src/main/java/win/tinyweb/tinyweb/MainActivity.kt), including its auto-advance timer, tap-to-pause, horizontal swipe, and Previous, Pause or Resume, and Next buttons.
- Auto-advance and prefetch logic: the 6-second `LaunchedEffect` delay and the next-photo prefetch `LaunchedEffect` that called `fetchWallPhotoImage` for the next post. `fetchWallPhotoImage` itself stays because the wall feed and the photo detail still use it.
- Slideshow state machine: `PhotoWallSlideshow` in [PhotoWall.kt](app/src/main/java/win/tinyweb/tinyweb/PhotoWall.kt), with `currentIndex`, `isPaused`, `timerEpoch`, `tick`, `advance`, `goBack`, `togglePause`, `setPaused`, `clamp`, `currentPost`, and `ADVANCE_INTERVAL_SECONDS`.
- Entry points: the second Living Room tile that opened the slideshow, `vm.openPhotoSlideshow()` in [AppViewModel.kt](app/src/main/java/win/tinyweb/tinyweb/AppViewModel.kt), the `Screen.PHOTO_SLIDESHOW` route, its dispatch in `MainActivity.kt`, and its back handling in [Navigation.kt](app/src/main/java/win/tinyweb/tinyweb/Navigation.kt).
- Dead strings and wording: the `Slideshow` subtitle, `Paused`, and the slideshow-only `Previous`, `Resume`, and `Next` labels went with the screen. The comment on `photoCommentCountLabel` no longer calls it slideshow wording.

## What remains of the photo wall

- The static photo wall stays as a designed feature. It keeps the Living Room `Photo Wall` tile with the unseen-count badge, and it stays behind `appOn("photos")`.
- It keeps the feed in `PhotoWallScreen`, the `PhotoPostCard` list, posting a photo with a caption, and the empty and error states.
- It keeps photo viewing in `PhotoDetailScreen`. System back still goes from the detail to the wall, and from the wall to the Living Room.
- It keeps comments, author labels, comment counts, unseen tracking, the wall strip, image loading, and image preparation. [PhotoWall.kt](app/src/main/java/win/tinyweb/tinyweb/PhotoWall.kt) now holds only `PhotoWallImagePrep`.

## Tests and build

- Updated [PhotosUiTest.kt](app/src/test/java/win/tinyweb/tinyweb/PhotosUiTest.kt): removed the three slideshow state-machine tests, removed the slideshow wiring and wording checks, and added `noSlideshowRemainsInAppSources`. The file now has 9 tests. It still covers unseen counts, author labels, the wall strip, and image preparation.
- Updated [SystemBackTest.kt](app/src/test/java/win/tinyweb/tinyweb/SystemBackTest.kt): removed the `PHOTO_SLIDESHOW` row. Every remaining screen still has a back decision.
- Fresh clean Gradle run: `./gradlew clean :wire:test :app:testDebugUnitTest :app:assembleDebug`. The build passed.
- Test counts: wire 441 tests, app 219 tests. There were 0 failures, 0 errors, and 10 skipped tests in wire. The app had 0 skipped tests.
- The APK built at `app/build/outputs/apk/debug/app-debug.apk`. It was not installed, and this change was not merged.
