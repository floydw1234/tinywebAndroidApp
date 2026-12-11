# Report: Revoke alignment — Android slice (+ server verification)

Brief: [BRIEF-revoke-alignment-android.md](briefs/BRIEF-revoke-alignment-android.md)
Settled rule (William, Dec 2, 2026): the founder is the ONLY revoker of member devices. No self-revocation, no parent/super-user revocation. The founder is never a valid target, including by themself.

## Server verdict (Step 1, read-only)

The server in `~/TinyWebC` on branch `rust-port` ALREADY enforces the settled rule. No server fix was needed, so no `~/wt-revokealign-server` worktree was created and `~/TinyWebC` was not modified.

What the parser and handler do, exactly:

- Routing: `POST /devices/revoke` maps to `Route::RevokeDevice` in [api.rs](</home/william/TinyWebC/rust/src/api.rs:930>), and the dispatcher calls `handle_revoke_device` for `POST` only (405 otherwise) in [api.rs](</home/william/TinyWebC/rust/src/api.rs:2287>). The path is also in the body-signed `POST, OPTIONS` allowlist in [api.rs](</home/william/TinyWebC/rust/src/api.rs:1057>).
- Handler: `handle_revoke_device` in [api.rs](</home/william/TinyWebC/rust/src/api.rs:5513>) parses the JSON body, then checks in this order:
  1. Body must be valid JSON (400 `Invalid JSON body`), with hex 32-byte `member_pubkey` (400 `Missing or invalid member_pubkey`) and `device_pubkey` (400 `Missing or invalid device_pubkey`). `reason` is optional and defaults to `""`.
  2. Founder-as-target check first, before any authorization or device-existence check: if the target member's stored role is `founder`, it returns 403 `Founder cannot be revoked`.
  3. Founder authorization is the only authorization. Missing `founder_member_pubkey` or `founder_device_pubkey` returns 403 `Founder authorization required`. Missing `timestamp` returns 403 `Missing timestamp`. A missing or non-64-byte hex `signature` returns 403 `Missing or invalid signature`.
  4. The signer must be the household founder: `member_role_get(founder_member_pubkey)` must be `Founder`, else 403 `Not the household founder`. A parent or super user therefore gets 403, and a `parent_links` row grants nothing.
  5. The founder device must be trusted (`device_is_trusted`), else 403 `Founder device not trusted`. The timestamp must be inside the request window, else 403 `Authorization timestamp out of window`.
  6. The Ed25519 signature must verify over `device_revocation_digest(member, device, timestamp, reason)` with the founder device key, else 403 `Invalid founder device signature`. The digest is `SHA256("TWDEVREVOKE\0" || member || device || u64le(timestamp) || SHA256(utf8(reason)))` in [identity.rs](</home/william/TinyWebC/rust/src/identity.rs:142>).
  7. Only then does it check that the device exists (404 `Device not found`, 500 `Store error`) and call `device_revoke`. Success is 200 with `revoked` the first time and `already_revoked` after that.
- There is no self-revocation path on the server. A request signed only with a member TWREQUEST key and no founder authorization is refused 403, including a member revoking their own device.
- The household device list already helps clients gate this action. `GET /household/devices` returns `founder_member_pubkey` as a top-level field in [api.rs](</home/william/TinyWebC/rust/src/api.rs:5418>).
- Server test coverage already exists. The test `devices_revoke_founder_only_for_other_members_devices` in [api.rs](</home/william/TinyWebC/rust/src/api.rs:17024>) covers a stranger, a super user who is a recorded parent, a signer with only a parent link, a wrong signature, a stale timestamp, the founder as target, self-revocation, a founder revoking a child and a super user, and an unknown device. I did not run the Rust tests, because Step 1 was read-only for `~/TinyWebC`.

### Exact revoke route and fields (copied from api.rs)

Route:

```text
POST /devices/revoke
```

Request body (`handle_revoke_device`):

| Field | Type | Required | Meaning |
|---|---|---|---|
| `member_pubkey` | hex, 32 bytes | yes | Target member |
| `device_pubkey` | hex, 32 bytes | yes | Target device |
| `reason` | string | no, defaults to `""` | Covered by the signature digest |
| `founder_member_pubkey` | hex, 32 bytes | yes | Founder member who is revoking |
| `founder_device_pubkey` | hex, 32 bytes | yes | Founder device key that signs |
| `timestamp` | unsigned integer, seconds | yes | Must be inside the server time window |
| `signature` | hex, 64 bytes | yes | Ed25519 by the founder device key over the TWDEVREVOKE digest |

Success reply (200):

```json
{"status":"revoked","member_pubkey":"<hex>","device_pubkey":"<hex>"}
```

A second revoke of the same device returns 200 with `"status":"already_revoked"`. Refusals return `{"error":"<message>"}` with 400, 403, 404 or 500 as listed above.

## Android changes (Step 2, this worktree)

Before this change, Android had no revoke action at all. The device lists were read-only, and there was no self-revoke, parent revoke or founder revoke in the app. This change adds only the founder path and adds no self-revoke path.

Wire:

- [Digests.kt](/home/william/wt-revokealign/wire/src/main/kotlin/win/tinyweb/wire/Digests.kt:93) adds `deviceRevocationDigest`, byte-identical to the Rust `device_revocation_digest`.
- [FamilyAdmin.kt](/home/william/wt-revokealign/wire/src/main/kotlin/win/tinyweb/wire/FamilyAdmin.kt:65) adds `RevokeDeviceResult`, and `revokeDeviceBody` plus `parseRevokeDeviceResult` in [FamilyAdmin.kt](/home/william/wt-revokealign/wire/src/main/kotlin/win/tinyweb/wire/FamilyAdmin.kt:187). The body is field-for-field with the server route above.
- [NodeClient.kt](/home/william/wt-revokealign/wire/src/main/kotlin/win/tinyweb/wire/NodeClient.kt:1334) adds `revokeDevice`. It signs the digest with the founder device key (`identity.deviceSecret`) and sends the request body-signed, with no TWREQUEST identity, the same pattern as `/enroll/approve`. A non-200 reply throws `NodeHttpException`, so a refusal is never silently dropped.
- [Monitoring.kt](/home/william/wt-revokealign/wire/src/main/kotlin/win/tinyweb/wire/Monitoring.kt:299) adds `FamilyPermissions.canRevokeDevice` and `canRevokeDeviceMember`. They return true only when the viewer role is `founder`, the target is not the founder, the target is not the viewer, and the device is still `active`. A super user, a parent, a plain member and the device's own member all return false.

App:

- [AppViewModel.kt](/home/william/wt-revokealign/app/src/main/java/win/tinyweb/tinyweb/AppViewModel.kt:4062) adds `canRevokeDeviceFor`, which also refuses when the target hex equals the household founder hex from `GET /household/devices`, even if a role row is stale.
- [AppViewModel.kt](/home/william/wt-revokealign/app/src/main/java/win/tinyweb/tinyweb/AppViewModel.kt:4441) adds `revokeDevice`. It refuses the founder target with "The founder's devices cannot be revoked." and refuses a non-founder viewer with "Only the founder can revoke a device." A server refusal is shown through `revokeRefusalMessage`, which maps `Founder cannot be revoked` and `Not the household founder` to those same plain messages and otherwise shows the server's own `error` text. On success it reloads people and devices, so the screen shows the box's state.
- [MainActivity.kt](/home/william/wt-revokealign/app/src/main/java/win/tinyweb/tinyweb/MainActivity.kt:2398) shows a "Revoke device" button on a person's device row only when `canRevokeDeviceFor` is true, with a confirmation dialog before the call. A non-founder sees "Only the founder can revoke a device." and no button. The founder's own page cannot be opened from the People list, and the "Your devices" card in Settings stays read-only, so no self-revoke button exists for anyone.

Tests:

- [FamilyAdminTest.kt](/home/william/wt-revokealign/wire/src/test/kotlin/win/tinyweb/wire/FamilyAdminTest.kt:216) covers the digest against an independent recomputation, founder-device signature verification, the exact request body, both success replies, and the full gating matrix.
- [RevokeAlignmentUiTest.kt](/home/william/wt-revokealign/app/src/test/java/win/tinyweb/tinyweb/RevokeAlignmentUiTest.kt:1) covers the wire route, the ViewModel gating and refusal surfacing, and the absence of a self-revoke entry point.
- [FamilyAdminLiveScratchTest.kt](/home/william/wt-revokealign/wire/src/test/kotlin/win/tinyweb/wire/FamilyAdminLiveScratchTest.kt:89) now also covers, against a scratch node only, self-revocation refused 403, the founder as target refused 403, a founder revoke, `already_revoked`, and the device showing `revoked` in the household list. It stays skipped unless `TW_LIVE_BASE_URL` is set.

## Proof

Fresh run in this worktree:

```text
ANDROID_HOME=/home/william/sdk/android ./gradlew clean :wire:test :app:testDebugUnitTest :app:assembleDebug
BUILD SUCCESSFUL
wire: 431 tests, 9 skipped, 0 failures, 0 errors
app:  219 tests, 0 skipped, 0 failures, 0 errors
APK:  app/build/outputs/apk/debug/app-debug.apk (89M)
```

The first focused run failed before the fix, because the new tests referenced the revoke digest, body and gating that did not exist yet. After the fix, the focused and full runs pass.

The worktree needed the gitignored `local.properties` and `app/google-services.json` files copied from `~/tinyweb-android`. Both stay gitignored and are not part of the commit.

## What is NOT live-proven

- No live node proof. The scratch-node live test was skipped because `TW_LIVE_BASE_URL` is not set, and no scratch node was started for this job.
- No emulator or real-device proof, and the APK was not installed, as the brief requires.
- The Rust server tests were not run, because Step 1 for `~/TinyWebC` was read-only. The verdict rests on reading the handler, the digest and the existing server test.
- iOS was not touched. Its old self-revoke and parent-revoke code remains a separate Mac job.

## Delivery

Changes are committed on branch `wt-revokealign` in this worktree only. No merge and no install were done.
