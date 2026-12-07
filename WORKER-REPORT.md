# Worker report — Android photo wall mirror (types 184 + 165 + 176)

Branch: `feat/android-photos` (off Android main 23821a9). Not merged, not pushed.

## Files changed

Added:
- `wire/src/main/kotlin/win/tinyweb/wire/Photos.kt` — PhotoPostPayload + build/encode/verify, NodePhotoPost tolerant decode, PhotoCommentPayload + build/encode/verify, NodePhotoComment decode (member_pubkey naming + author_member_pubkey alias), NodeWallPhoto derivation from BlobAnnouncement (reuse, not re-implemented), type-165 photo announcement builder with fresh blob key wrapped to own device, PhotoWallSeen marker/unseen logic.
- `wire/src/test/kotlin/win/tinyweb/wire/PhotosTest.kt` — 15 wire tests.
- `app/src/main/java/win/tinyweb/tinyweb/PhotoWall.kt` — PhotoWallSlideshow state machine (6s interval, wrap, pause, clamp, timer epoch) + PhotoWallImagePrep caps (2048px longest side, JPEG 85).
- `app/src/test/java/win/tinyweb/tinyweb/PhotosUiTest.kt` — 11 app tests.

Changed:
- `wire/src/main/kotlin/win/tinyweb/wire/Digests.kt` — TWPOST, TWPOSTID (derivedPhotoPostId), TWPHOTO digest helpers. TWBLOB already existed, not duplicated.
- `wire/src/main/kotlin/win/tinyweb/wire/Messages.kt` — ContentTypes.PHOTO_COMMENT (176) + PHOTO_POST (184); 165 already existed as BLOB_ANNOUNCEMENT.
- `wire/src/main/kotlin/win/tinyweb/wire/NodeClient.kt` — `photoPosts(identity)`, `photoComments(identity, photoHex, since=0)`, `submitPhotoPost`, `submitPhotoComment`; reuses submitContent/contentRecent/putBlob/getBlob.
- `app/src/main/java/win/tinyweb/tinyweb/AppViewModel.kt` — UiState photo-wall state, refreshPhotoPosts on Living Room entry, wall strip load, image cache/fetch with content-hash check, post flow (prep → announce 165 → putBlob → submit 184), comment load/submit, SharedPreferences seen-store (`photos.seen.v1.<familyId>`) + unseen count, family-switch clearing. Errors go to state + log, never silent.
- `app/src/main/java/win/tinyweb/tinyweb/MainActivity.kt` — Living Room tiles gated on `appOn("photos")` ("Photo Wall" + "N new" badge, "Photo Wall"/"Slideshow"), PhotoWallScreen (feed cards, Add photo picker + caption sheet, "Posting…" disabled state), PhotoDetailScreen, PhotoSlideshowScreen (auto-advance, tap pause/resume, swipe/buttons next/prev, caption+author overlay, prefetch next).
- `app/src/main/java/win/tinyweb/tinyweb/Navigation.kt` — PHOTO_WALL/PHOTO_DETAIL/PHOTO_SLIDESHOW back decisions.
- `app/src/test/java/win/tinyweb/tinyweb/SystemBackTest.kt` — exhaustive screen map extended for the three new screens (existing contract, not weakened).
- `WORKER-REPORT.md` — this report.

## Box contract check

Every wire shape was field-checked against `~/TinyWebC/rust/src/photoposts.rs`, `photocomments.rs`, `blobs.rs` and `api.rs` (`handle_photo_posts`, `handle_photo_comments`), not just iOS. No iOS/Rust disagreements found: seven-field payloads, derived post_id (first 16 bytes of SHA256("TWPOSTID\0"||blob_id)), TWPOST/TWPHOTO digest layouts, random 16-byte comment_id, reply renaming actor_* → member_pubkey/device_pubkey, /photo-posts aux fields, and the live-announcement wrap requirement (non-library blobs) all match. Blob bytes are verified against their SHA-256 id on download, as iOS fetchBlob does.

## Tests

Fresh run: `./gradlew :app:testDebugUnitTest :wire:test :app:assembleDebug`

- `:wire:test` — **343 tests, 0 failures, 0 errors** (8 skipped, pre-existing live-scratch skips), including 15 new `PhotosTest` tests.
- `:app:testDebugUnitTest` — **149 tests, 0 failures, 0 errors**, including 11 new `PhotosUiTest` tests.
- `:app:assembleDebug` — **success**.

Note: the brief's literal `:wire:testDebugUnitTest` task does not exist — `:wire` is a pure JVM module whose test task is `:wire:test` (same as the previous mirror's report). The brief command therefore fails on task lookup before running anything; the equivalent green command above was used.

## UNPROVEN live

No live box run was performed (none expected per the brief): the 184/176 submit paths, the announce-then-PUT ordering, /photo-posts and /photo-comments replies, blob upload/download, and the slideshow/feed on a real device are all UNPROVEN live. Everything above is unit-test and compile evidence only.
