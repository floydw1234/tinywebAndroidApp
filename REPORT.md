# Report: Android audit partials slice 2 — rows 25-33

Branch: `wt-partials-slice2`. Base: `8faa248`. Not merged, not pushed, not installed. Unit tests only — no live box proof.

## Per-row verdicts

| Row | Verdict | What changed or was found |
|---|---|---|
| 25 Bulletin group selection | Fixed | Android now selects like iOS and never creates a group on this path. |
| 26 Approximate location rounding | Analyzed only | No behavior changed, by instruction. The joint rule is written below. |
| 27 Type 162 event create | Fixed | Android create now uses the direct `POST /events` route, like iOS. |
| 28 GET /events | Fixed | Android now asks for the iOS 30-day window by default. |
| 29 Recent type 176 photo-comment merge | Fixed | Android now merges fresh comments from `/content/recent`, like iOS. |
| 30 Recent type 179 announcement read | Fixed | Android now resolves the member from the household roster by device. |
| 31 POST /content/submit label | Fixed | Android now labels the body `application/x-protobuf`, like iOS. |
| 32 GET/POST /household/config | No Android change | The Android write is a valid extra. It is an iOS follow-up, noted below. |
| 33 GET /health and POST /auth/login | Fixed (wire only) | Small wire counterparts were added. No app screen calls them, as on iOS they are sanity and discovery calls. |

## Row 25 — Bulletin group selection

The new pure helper is `bulletinGroup` in [AppViewModel.kt](/home/william/wt-partials2/app/src/main/java/win/tinyweb/tinyweb/AppViewModel.kt:392). It returns the first group whose members contain every known member. So a group with extra members still matches. If no group contains everyone, it returns the first group. If there are no groups, it returns null. With no known members, it returns the first group. This matches `House.bulletinGroup` in `~/tinywebIosApp/TinyWeb/UI/House.swift:305`.

The Bulletin step in `loadHouse` now uses this helper only. So it no longer needs exact member equality. It also no longer calls `createGroup` to make a "Living Room" group. Because the step is now read-only, its `HouseStep` is marked idempotent again.

The box has no bulletin concept. Its groups routes only store and return groups. So this selection stays a client-only rule.

## Row 26 — Approximate location rounding (analyzed only, no change)

Android is in `Approximate.round` in [Locations.kt](/home/william/wt-partials2/wire/src/main/kotlin/win/tinyweb/wire/Locations.kt:58). It moves each point down to the start of its cell, because it uses `floor`. The app then widens the accuracy, because `LocationSharing.kt:92` sends at least 1000 meters.

iOS is in `Locations.approximate` in `~/tinywebIosApp/TinyWeb/Protocol/Locations.swift:114`. It moves each point to the nearest grid point, because it uses `rounded()`. It sends the accuracy value unchanged.

The box does not choose a side. In `~/TinywebRust/rust/src/locations.rs:291`, it only checks that the values are finite, in range, and not negative. So it stores both forms as given. This means one fix can show as two different pins, one per platform.

The box-consistent joint rule for the follow-up is this. Both clients should use one shared rule before they sign the record. The rule is to snap latitude to the nearest point of a 1000-meter grid, where the step is `1000 / 111320` degrees. Then the longitude step should come from that rounded latitude, with the cosine kept at or above 0.01. Then the longitude should snap to the nearest point of its step. Both clients should also send accuracy as the larger of the reported accuracy and 1000 meters, so a rounded pin never claims a tighter fix than the grid. A precise fix should still pass through unchanged on both clients.

This rule is consistent with the box, because the box accepts any finite and in-range values with a non-negative accuracy. But it needs a joint iOS and Android change, so no code changed here.

## Row 27 — Type 162 event create

Android now has `submitEvent` in [NodeClient.kt](/home/william/wt-partials2/wire/src/main/kotlin/win/tinyweb/wire/NodeClient.kt:967). It sends `POST /events` with the signed envelope as `application/x-protobuf`. The app create path in `createEvent` now calls it, instead of the generic submit.

The box accepts this, because `handle_create_event` in `~/TinywebRust/rust/src/api.rs:12817` uses the same event core as the generic path. It checks that the envelope is a type 162 event. The generic path stays in place for the other types.

## Row 28 — GET /events

`events` in [NodeClient.kt](/home/william/wt-partials2/wire/src/main/kotlin/win/tinyweb/wire/NodeClient.kt:1695) now asks for `[now, now + 30 days)` by default. This matches `loadEvents` in `~/tinywebIosApp/TinyWeb/UI/AppModel.swift:2334`. Callers can still pass an explicit `from` and `to`, and can pass `includeDeleted = true`.

The box rule is in `handle_list_events` in `~/TinywebRust/rust/src/api.rs:12970`. It returns events whose start is in `[from, to)`, plus series that began before `to`. It hides deleted rows unless `include_deleted=1` is sent. Android keeps its local deleted filter, so an explicit include-deleted read still shows live rows only.

## Row 29 — Recent type 176 photo-comment merge

The new pure helper is `Photos.mergeCommentsFromRecent` in [Photos.kt](/home/william/wt-partials2/wire/src/main/kotlin/win/tinyweb/wire/Photos.kt:312). It checks the envelope signature first. It then reads the payload, and it keeps only comments for the open photo. It maps my own device to my member. For other devices, it maps the device to a member through the household roster. It drops a comment when no member can be found, so it never shows a device hex as a person. It treats a comment as a duplicate when the time, the text, and the member all match. The result is oldest first. This mirrors `mergeFeedCommentsFromRecent` in `~/tinywebIosApp/TinyWeb/UI/AppModel.swift:4673`.

The app now calls this helper after the dedicated comments read in `loadFeedComments`. If the merge fetch fails, the app keeps the dedicated list. If the roster is empty, the app tries one roster read first, and it still maps my own device without it.

One small Android choice differs from iOS. iOS builds a comment id from the time and a text hash, but Android keeps the real `comment_id` from the payload. The duplicate rule is still the iOS rule, so this does not change which comments show.

## Row 30 — Recent type 179 announcement read

The new helper is `Announcements.withResolvedMember` in [Announcements.kt](/home/william/wt-partials2/wire/src/main/kotlin/win/tinyweb/wire/Announcements.kt:133). It keeps a member that is already set. When the member is empty, it resolves the device through `FamilyAdmin.memberHexForDevice`, which maps only active devices. This mirrors the iOS path in `loadAnnouncements` in `~/tinywebIosApp/TinyWeb/UI/AppModel.swift:3557`.

The app now applies this helper to every recent announcement before the merge. If the roster is empty, it tries one `GET /household/devices` read first. The old Android comment that said the member is never resolved was removed, because Android does have a household-devices client now.

## Row 31 — POST /content/submit label

Both `submitContent` and `submitContentRaw` in [NodeClient.kt](/home/william/wt-partials2/wire/src/main/kotlin/win/tinyweb/wire/NodeClient.kt:940) now send `application/x-protobuf`. The body bytes and the digests did not change.

This is a label-only fix. The box handler `handle_content_submit` in `~/TinywebRust/rust/src/api.rs:5864` decodes the body as an envelope and does not read the label. So no box contract changes.

## Row 32 — GET/POST /household/config (no Android change)

Android reads with `householdConfigFull` and writes with `setHouseholdConfigFull` in [NodeClient.kt](/home/william/wt-partials2/wire/src/main/kotlin/win/tinyweb/wire/NodeClient.kt:1530). iOS only reads, in `fetchFamilyConfig` in `~/tinywebIosApp/TinyWeb/Protocol/Client.swift`.

The box accepts both. `handle_household_config_get` and `handle_household_config_set` are in `~/TinywebRust/rust/src/api.rs:12511`. The write needs an admin and at least one of `enabled_apps` or `household_name`.

The iOS follow-up is small. iOS should add a signed `POST /household/config` call with the same body shape, and it should surface a box refusal in plain words. No Android change is needed.

## Row 33 — GET /health and POST /auth/login

These fit the current wire patterns, so both were added to [NodeClient.kt](/home/william/wt-partials2/wire/src/main/kotlin/win/tinyweb/wire/NodeClient.kt:950). `health()` sends an unsigned `GET /health` and returns the raw body text. `login(identity)` sends a signed `POST /auth/login` with the JSON body `{}` and returns the raw body text. This matches `health()` and `login()` in `~/tinywebIosApp/TinyWeb/Protocol/Client.swift:1022`.

The box routes are in `~/TinywebRust/rust/src/api.rs:2189` and `~/TinywebRust/rust/src/api.rs:3310`. Health returns the same body as node info. Login checks the signed request and then checks that the user exists. No app screen calls either new method yet, because no current Android flow needs them. They are wire counterparts only, and they were not deferred.

## Contract mismatches found vs the box parser

- The box ignores the `/content/submit` label (row 31), so the old Android label still worked. The fix is for cross-client sameness only.
- The box accepts a type 162 event on both `/content/submit` and `POST /events` (row 27), because both paths use one event core. The fix is for cross-client sameness only.
- The box has no bulletin concept (row 25), so there is no box parser to match. The iOS selection rule is the only contract.
- The box does not enforce any location rounding (row 26). So neither current client is box-wrong in a way the box can reject, but the two clients still disagree with each other.
- For row 33, the box health reply is the node-info body, not a short health word. Android returns it raw, as iOS does, so callers must not expect a fixed health string.

## Tests

New tests:

- `PartialsSlice2WireTest` in [PartialsSlice2WireTest.kt](/home/william/wt-partials2/wire/src/test/kotlin/win/tinyweb/wire/PartialsSlice2WireTest.kt:1) covers the direct events route, the protobuf label, the events window and deleted filter, health and login, the active-device roster rule, the announcement member rule, and the 176 merge with fresh, duplicate, own-device, unknown-device, wrong-photo, and forged cases.
- `PartialsSlice2UiTest` in [PartialsSlice2UiTest.kt](/home/william/wt-partials2/app/src/test/java/win/tinyweb/tinyweb/PartialsSlice2UiTest.kt:1) covers the bulletin superset match, the first-group fallback, the empty case, the case-insensitive match, and the app wiring for the fixed paths.

Exact counts from the test result XML, with `ANDROID_HOME=/home/william/sdk/android`:

| Suite | Tests | Failures | Errors | Skipped |
|---|---:|---:|---:|---:|
| `:wire:test` | 507 | 0 | 0 | 10 |
| `:app:testDebugUnitTest` | 273 | 0 | 0 | 0 |

The 10 skipped wire tests are the pre-existing live-scratch tests. `./gradlew assembleDebug` passes, and it builds `app-debug.apk` at about 90 MB. The worktree needed the gitignored `app/google-services.json` copied from the main Android checkout, and that file is not committed.

## Risks and unproven paths

- **Unproven:** a live box accepting the direct `POST /events` create, the 30-day events read, and the new health and login calls. The unit tests use a local test server and box-shaped payloads only.
- **Unproven:** a live `/content/recent` reply with a fresh 176 comment and a fresh 179 announcement from another member. The merge and roster rules are proven on signed unit envelopes only.
- **Unproven:** the app screens on a real device. `assembleDebug` builds, but nothing was installed.
- Row 26 still shows different pins per platform until the joint iOS and Android follow-up lands.
