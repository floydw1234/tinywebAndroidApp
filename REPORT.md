# Report: Android push + call stats device pubkey (audit P1 #20-22)

Brief: [BRIEF-android-push-devicekey.md](briefs/BRIEF-android-push-devicekey.md)
Not merged. Not installed. Live proof: **UNPROVEN** (see the last section).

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

- No request was sent to a live box. Push register, push unregister, and call stats are proven only against a local stub server and exact body strings.
- The box's multi-device rule is not live-proven: no test shows a live box accepting the named trusted device, or returning 400 when several devices exist and none is named, or 403 for a device that is not trusted.
- No FCM token was registered with a real box, and no wake was delivered to a phone. Token delivery and call wake-up are unproven.
- The `call_stats` row in a live box database is not checked, so per-device attribution on the box is unproven.
- Only a debug build was assembled and tested here. The `production` environment value for release is unit-test proven as a string mapping, but no release build registered with a box.
- The APK was not installed on a phone, and no on-device call, push registration, or unregister was run.
