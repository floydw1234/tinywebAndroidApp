# Report: Android family admin — the missing half (mirror iPhone)

Brief: [BRIEF-android-family-admin.md](briefs/BRIEF-android-family-admin.md)
Reference: iOS `~/tinywebIosApp` (`Client.swift`, `FamilyPermissions.swift`,
`FamilyPermissionsView.swift`, `SettingsView.swift`); box `~/TinyWebC/rust/src/api.rs`.
Device REVOKE was not built (out of scope, tracked separately).

## What shipped

| Area | Files |
|---|---|
| Wire types, parsers, bodies, gating | [FamilyAdmin.kt](wire/src/main/kotlin/win/tinyweb/wire/FamilyAdmin.kt), [Chores.kt](wire/src/main/kotlin/win/tinyweb/wire/Chores.kt), [Monitoring.kt](wire/src/main/kotlin/win/tinyweb/wire/Monitoring.kt) |
| HTTP routes | [NodeClient.kt](wire/src/main/kotlin/win/tinyweb/wire/NodeClient.kt) |
| App state and actions | [AppViewModel.kt](app/src/main/java/win/tinyweb/tinyweb/AppViewModel.kt) |
| Utility Room UI | [MainActivity.kt](app/src/main/java/win/tinyweb/tinyweb/MainActivity.kt) |
| Tests | [FamilyAdminTest.kt](wire/src/test/kotlin/win/tinyweb/wire/FamilyAdminTest.kt), [FamilyAdminLiveScratchTest.kt](wire/src/test/kotlin/win/tinyweb/wire/FamilyAdminLiveScratchTest.kt), [FamilyAdminUiTest.kt](app/src/test/java/win/tinyweb/tinyweb/FamilyAdminUiTest.kt) |

## Proof per route

### GET /family/roles — was PARTIAL, now full

| Source | Field list |
|---|---|
| api.rs `handle_family_roles_get` (9603) | `members[]` and `residents[]`; each row `member_pubkey`, `role`, `membership_kind`, `fledgling_sponsor_member_pubkey` (fledgling rows only), `remote_added`, `remote_cleared_at` |
| iOS `FamilyMemberRole` | `member` (from `member_pubkey`), `name`, `role` — iOS drops kind, sponsor and remote fields |
| Android before | `member_pubkey`, `role` only; kind, sponsor and remote fields dropped |
| Android now | All box fields: `memberHex`, `role`, `membershipKind`, `sponsorHex`, `remoteAdded`, `remoteClearedAt`; `residents` parser kept too |

Gating: any enrolled member may read. The People list shows kind ("Helper"),
"Added remotely" and the sponsor name from the new fields.
Live-proven: no. Unit-proven: yes (`rolesKeepKindSponsorAndRemoteFields`,
`residentsExcludeHelpers`, `roleRowsWithoutMemberAreSkipped`).

### POST /family/roles — was MISSING, now built

| Source | Field list |
|---|---|
| api.rs `handle_family_roles_set` (9675) | Body `member_pubkey`, `role` (`super_user`/`user`/`fledgling`; `founder` refused 403), `fledgling_sponsor_member_pubkey` (required for fledgling, refused otherwise), optional `membership_kind`. Reply: the one stored row |
| iOS `setFamilyRole` | Same body minus `membership_kind`; refuses locally when a fledgling has no sponsor |
| Android now | `FamilyAdmin.familyRoleSetBody` + `NodeClient.setFamilyRole`, field-for-field with the box, `membership_kind` sent only when it changes; the reply row is parsed with the GET parser |

Gating (UI, box stays the authority): `FamilyPermissions.assignableRoles` —
founder gets `super_user`, `user`, `fledgling`; a super user gets `user`,
`fledgling`; others get nothing. The Person page only opens for
`canManage` targets (never self, never the founder; a super user manages
`user` and `fledgling` only). A fledgling pick reveals the sponsor picker;
no sponsor means a plain-words refusal, as on iOS.
Live-proven: no. Unit-proven: yes (`roleSetBodyIsFieldForField`,
`roleSetReplyParsesAsOneRow`, `assignableRolesMatchIos`, `canManageMatrix`).

### Monitoring master switch — was MISSING (embedded flag only), now real read/write

| Source | Field list |
|---|---|
| api.rs `handle_family_monitoring_get/put` (9855, 9828) | Reply `{enabled, set_by, updated_at}`. PUT body `{enabled}`; founder exactly, others 403. Default off |
| iOS `getFamilyMonitoring` / `setFamilyMonitoring` | Same fields; `FamilyPermissions.canChangeMonitoring` is founder-only |
| Android before | Only the `monitoring_enabled` flag embedded in the visibility reply; no route |
| Android now | `FamilyMonitoring` type, `NodeClient.familyMonitoring` and `setFamilyMonitoring`; the Utility Room shows "Household monitoring: On/Off" with a Switch that only the founder can move, plus "Only the founder can change this." |

Gating: read for every enrolled member; write founder-only in the UI
(`canChangeMonitoring`) and on the box.
Live-proven: no. Unit-proven: yes (`monitoringRoundTrip`,
`monitoringSwitchIsFounderOnly`).

### Device lists — was MISSING, now read-only

| Source | Field list |
|---|---|
| api.rs `handle_household_devices` (5401) | `founder_member_pubkey`, `members[]` with `member`, `username`, `parents`, `devices[]`; device rows `device_pubkey`, `label`, `status`, `issued_at`, `expires_at`, `revoked_at` |
| api.rs `handle_list_devices` (5349) | `GET /devices?member=` returns `{member, devices}`; caller must be the member or a recorded parent |
| iOS | `getHouseholdDevices`, `listDevices`, `NodeDevice`, `HouseholdMember`; "Your devices" card in Settings, device rows show label and "This phone" |
| Android now | `NodeDevice`, `HouseholdMemberDevices`, `HouseholdDevices`, `NodeClient.householdDevices`, `NodeClient.listDevices`. Person page lists the member's devices (label, status, "This phone"); Settings gains the "Your devices" card; member rows show a device count. No revoke control anywhere |

Gating: household overview for any enrolled member; single-member list is
the box's member-or-parent rule. Both lists are read-only.
Live-proven: no. Unit-proven: yes (`householdDevicesParse`,
`singleMemberDeviceListParses`).

### POST /family/remove — was MISSING, now built (admin-gated UI)

| Source | Field list |
|---|---|
| api.rs `handle_family_remove` (10591) | Body `{member_pubkey}`. Reply `{status` (`removed` or `already_removed`), `member_pubkey`, `removed_at`, `removed_by`}`. Self-removal 403; founder removes anyone else; super users and helpers remove fledglings only |
| iOS `removeFamilyMember` | Same body; `canRemove` gates the button and a confirmation dialog asks first |
| Android now | `NodeClient.removeFamilyMember` returns `FamilyRemoveResult`; the Person page shows "Remove from household" only when `canRemovePerson` passes, behind the same confirmation wording as iOS |

Gating: founder removes any non-founder; a super user removes fledglings
only; nobody removes themselves or the founder.
Live-proven: no. Unit-proven: yes (`removeBodyAndReplies`, `canRemoveMatrix`).

### Household config — was PARTIAL, now aligned

| Source | Field list |
|---|---|
| api.rs `handle_household_config_get/set` (11150, 11175) | Reply and write echo `{enabled_apps, household_name, dataset_kind}`. Write body carries `enabled_apps` and/or `household_name`, at least one field; admin only (founder, super user, or helper) |
| iOS `FamilyConfig`, `fetchFamilyConfig` | Reads `enabled_apps` only; a 404 reads as unrestricted |
| Android before | Read `enabled_apps` only (with a regex fallback); wrote `enabled_apps` only; name and kind dropped; section checkboxes offered to everyone |
| Android now | `HouseholdConfig` type, `householdConfigFull`, `setHouseholdConfigFull`; the name is shown to everyone and editable by admins ("Save household name"), `dataset_kind` is shown, and the section checkboxes are disabled for non-admins with "Only a household admin may change these." |

Gating: read for any enrolled member; writes admin-only in the UI and on
the box.
Live-proven: no. Unit-proven: yes (`householdConfigParseAndBodies`).

### Visibility read/write — MATCH already, not disturbed

`GET|PUT /family/visibility` code paths were not changed. The existing
wire and app tests for them still pass (see test results).

## Gating summary

| Action | Founder | Super user | User / fledgling |
|---|---|---|---|
| See member list and manage a person | All but self and founder | `user` and `fledgling` only | No |
| Assign roles | `super_user`, `user`, `fledgling` | `user`, `fledgling` | None |
| Remove a member | Anyone but self and founder | Fledglings only | No |
| Monitoring master switch | Yes | No | No |
| Visibility controls | Kid (`user`) targets | Kid (`user`) targets | Own row, read-only |
| Household config writes | Yes | Yes | No |
| Device lists | Read-only | Read-only | Read-only |

## Build and test results

| Check | Result |
|---|---|
| `./gradlew :app:assembleDebug` | BUILD SUCCESSFUL; `app/build/outputs/apk/debug/app-debug.apk` (93,253,013 bytes) |
| `./gradlew :wire:test` | 426 tests, 0 failures, 0 errors, 9 skipped (live-gated) |
| `./gradlew :app:testDebugUnitTest` | 216 tests, 0 failures, 0 errors |
| New wire tests | `FamilyAdminTest`: 14 tests, all pass |
| New app tests | `FamilyAdminUiTest`: 4 tests, all pass |

## Live check: not done, and why

No path above is live-proven. A live test exists and is ready:
[FamilyAdminLiveScratchTest.kt](wire/src/test/kotlin/win/tinyweb/wire/FamilyAdminLiveScratchTest.kt)
covers every route in this brief against a scratch node, including the
403 refusals (non-founder monitoring PUT, self role change, non-admin
config write) and the `already_removed` second remove. It is gated on
`TW_LIVE_BASE_URL`, like the existing `K2LiveScratchTest`, and was
skipped in the run above.

It could not run in this worktree session. The scratch node
(`~/TinyWebC/rust/target/release/tinyweb -p 8001`) exits at startup
because its STUN server binds the fixed UDP port 3478, which the
running lab node on port 8000 already holds, and the node offers no
flag or environment setting to move or skip it. Stopping the lab node
was not an option (it is a long-lived process this session did not
start), and network namespaces are not permitted on this host. The
running lab node itself is an already-founded household, so running
the fresh-setup live test against it would mutate shared state.

To live-prove later, on a host where UDP 3478 is free:

```sh
mkdir -p /tmp/tw-scratch && cd /tmp/tw-scratch
~/TinyWebC/rust/target/release/tinyweb -p 8001 -g 19001 &
TW_LIVE_BASE_URL=https://127.0.0.1:8001 ./gradlew :wire:test --tests "win.tinyweb.wire.FamilyAdminLiveScratchTest"
```

## Notes

- `local.properties` and `app/google-services.json` were copied from
  `~/tinyweb-android` so the build can run in this worktree. Both are
  gitignored and are not part of the commits.
- `NodeFamilyRole` gained fields with defaults, so existing callers and
  tests (chores, monitoring) compile and behave as before.
