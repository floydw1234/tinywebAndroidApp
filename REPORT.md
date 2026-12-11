# Report: Android enroll approve v2/v3 + fledgling begin (audit P0 #12-13, #39)

Brief: [BRIEF-android-enroll-approve.md](briefs/BRIEF-android-enroll-approve.md)
Contract sources read field-by-field: the box at `~/TinyWebC/rust/src/api.rs`
(`handle_enroll_begin`, `handle_enroll_approve`, `parse_approval_version`,
`parse_enroll_member_role`, `parse_membership_kind`, `parse_fledgling_marker`,
`pending_entry`, test `approve_v3_as_parent`) and `~/TinyWebC/rust/src/identity.rs`
(`enrollment_approval_digest` v1, `enrollment_approval_digest_v2` v2,
`enrollment_approval_digest_v3` v3, role/kind byte constants); iOS at
`~/tinywebIosApp` (`Digests.swift:225-248`, `Client.swift:1111-1145` begin and
`1272-1307` approve, `Enrollment.swift:883-941`, `FamilyPermissions.swift`
join-approval role helpers, `JoinPeopleViews.swift:335-420`). iOS has v2 only;
for v3 the box and its Rust test are the spec, as the brief states.
Not merged. Not installed. Live proof: **UNPROVEN** (see the last section).

## What shipped

| Area | Files |
|---|---|
| Version/role/kind selection, bytes, validation | [EnrollApprove.kt](wire/src/main/kotlin/win/tinyweb/wire/EnrollApprove.kt) |
| v2/v3 signing digests | [Digests.kt](wire/src/main/kotlin/win/tinyweb/wire/Digests.kt) |
| Begin/approve bodies, pending fledgling fields, HTTP calls | [NodeClient.kt](wire/src/main/kotlin/win/tinyweb/wire/NodeClient.kt) |
| Approver picks carried per nearby row | [AppViewModel.kt](app/src/main/java/win/tinyweb/tinyweb/AppViewModel.kt), [JoinFlow.kt](app/src/main/java/win/tinyweb/tinyweb/JoinFlow.kt) |
| Role/kind/sponsor pickers on the invite screen | [MainActivity.kt](app/src/main/java/win/tinyweb/tinyweb/MainActivity.kt) |
| Tests | [EnrollApproveTest.kt](wire/src/test/kotlin/win/tinyweb/wire/EnrollApproveTest.kt), [EnrollApproveLiveScratchTest.kt](wire/src/test/kotlin/win/tinyweb/wire/EnrollApproveLiveScratchTest.kt), [EnrollApproveUiTest.kt](app/src/test/java/win/tinyweb/tinyweb/EnrollApproveUiTest.kt), updated [NodeClientInviteTest.kt](wire/src/test/kotlin/win/tinyweb/wire/NodeClientInviteTest.kt) |

## POST /enroll/approve — was DIFFERENT (legacy v1 only), now v2/v3

### Digest contract (approver device key signs)

| Version | Box (identity.rs) | iOS (Digests.swift) | Android before | Android now |
|---|---|---|---|---|
| v1 | `SHA256("TWENROLLAPPROVE\0" ‖ member ‖ device ‖ cert_hash ‖ u64le(ts))` | Same as `enrollmentApprovalDigest` | Only version; digest at old `Digests.kt:92-101` | Kept, unchanged and vector-checked; no longer used by the normal approve path |
| v2 | `SHA256("TWENROLLAPPROVE2\0" ‖ member ‖ device ‖ cert_hash ‖ u64le(ts) ‖ role_byte ‖ sponsor_or_zero)` | Same, `enrollmentApprovalDigestV2` | Missing | `Digests.enrollApproveDigestV2`, byte-for-byte with both |
| v3 | `SHA256("TWENROLLAPPROVE3\0" ‖ …v2 layout… ‖ kind_byte)` after the sponsor | None (iOS has no v3) | Missing | `Digests.enrollApproveDigestV3`, from the box and `approve_v3_as_parent` |

Bytes: role `user`/`founder` = 0, `super_user` = 1, `fledgling` = 2
(box `enroll_role_byte`); kind `resident` = 0, `helper` = 1
(box `enroll_kind_byte`); `sponsor_or_zero` is the sponsor member pubkey for a
fledgling and 32 zero bytes otherwise. Digest test vectors were computed
independently with Python `hashlib` from the box layout and are asserted as
hex in `EnrollApproveTest` (v1 `67370a5a…`, v2 user `8e365c18…`, v2 fledgling
`8be8b87a…`, v3 helper `b1bf92cc…`, v3 super-user resident `58968f74…`).

### Body contract

| Source | Field list |
|---|---|
| Box `handle_enroll_approve` | One of `code`/`code_hash`, `timestamp`, `signature` (64-byte hex), `approver_member_pubkey`, `approver_device_pubkey`, required `presence_nonce` + `presence_signature`; `approval_version` absent/1 = v1, 2 binds role+sponsor, 3 also binds `membership_kind`; `role` (`super_user`/`user`/`fledgling`), `fledgling_sponsor_member_pubkey` required for a fledgling; helper requires version 3; helper+fledgling refused; `super_user` requires a founder approver |
| iOS `Client.enrollApprove` | Always `approval_version: 2`; `role` only when a non-default role is passed; sponsor only for a fledgling (local refusal without one); caller signs the v2 digest with the effective role (default `user`) |
| Android before | No `approval_version`, no `role`, no `membership_kind`, no sponsor; v1 digest only, so every approval enrolled a plain resident `user` and a helper request could never be granted |
| Android now | `NodeClient.enrollApprove` picks the version from the signed pick: helper kind → v3, anything else → v2; it signs that version's digest and sends `approval_version`, `role`, the sponsor for a fledgling, and `membership_kind` at v3 only — the box's `approve_v3_as_parent` body shape. The body builder still defaults to the legacy v1 shape (no version/role/kind fields) for the old raw/test callers |

Local refusals mirror the box so a bad pick never burns the single-use
presence challenge: unknown role/kind, helper at anything but v3,
helper+fledgling, and a fledgling with no sponsor all fail before signing.
Unit-proven: yes — digest vectors, byte maps, version choice, v1/v2/v3 body
shapes, code-hash identification, sponsor binding, and a sign/verify check
that a v3 signature does not verify under the v2 digest. Live-proven: no.

### App flow (approver picks/confirms, as on iOS)

| Step | iOS | Android before | Android now |
|---|---|---|---|
| Pending fields read | `is_fledgling`, `fledgling_sponsor_member_pubkey` on `EnrollPendingResult` | Dropped by `parsePendingInfo` | Parsed into `PendingInfo.isFledgling` / `fledglingSponsorMemberPubkey` (box `pending_entry` sends them only on fledgling pendings) |
| Default pick | Effective role defaults to `user`; the row's picker starts there | No pick existed | Row starts at the pending's own marker: a fledgling pending starts as role `fledgling` with its begun sponsor (`EnrollApproval.defaultRoleFor` / `defaultSponsorFor`), others as `user`/`resident`; earlier picks survive nearby refreshes |
| Picker | Role segmented picker (`user`/`super_user`/`fledgling`, founder-gated for super user) + sponsor menu for a fledgling | Allow button only | Per-row Role radios (same three roles, "Only the founder can add a super user." note), Kind radios (`Resident`/`Helper`, hidden for a fledgling), and Sponsor radios for a fledgling from the family roles, excluding the joiner |
| Gate before the exchange | Founder check for `super_user`, sponsor required for a fledgling | None | `approvalPickError` gives the same plain-words refusals and disables Allow; `approveNearby` re-checks before any challenge is minted |
| Submit | v2 digest + version-2 body | v1 digest + unversioned body | `presenceApproveAttempt` passes the row's role/kind/sponsor into `enrollApprove`, so a Helper pick produces a v3 approval — never a v1/v2 the box rejects |

Unit-proven: yes (`EnrollApproveUiTest`: pick helpers, error matrix, and
source checks that the screen offers the pickers and the view model passes
the pick through). Live-proven: no.

## POST /enroll/begin — was PARTIAL, now iOS-shaped

| Source | Field list |
|---|---|
| Box `handle_enroll_begin` | `member_pubkey`, `device_pubkey`, `display_name`, `device_cert`, optional `invite_id`; the fledgling marker from `parse_fledgling_marker` (`is_fledgling` true requires `fledgling_sponsor_member_pubkey`). Any `invite_code` field is ignored |
| iOS `Client.enrollBegin` | The four base fields; `invite_id` only when scanned; `is_fledgling: true` + sponsor when the role is fledgling (local refusal without a sponsor), `is_fledgling: false` for any other named role, neither when no role is given; never `invite_code` |
| Android before | Base fields + `invite_id`, plus the box-ignored `invite_code` on a separate parameter; no fledgling marker at all |
| Android now | `enrollBeginBody` / `enrollBegin` match iOS field-for-field: `invite_code` is gone (parameter and field), the fledgling marker rides exactly as iOS sends it, and the app's join flow forwards only `inviteId` (its scanned join code still gates the flow locally, it just never reaches the box) |

Unit-proven: yes — fledgling/named-role/plain begin bodies, the sponsorless
fledgling refusal, and the updated invite tests that assert no `invite_code`
field ever appears. Live-proven: no (the gated live test begins a fledgling
with a sponsor and reads the marker back from the pending, but it has not run).

## Tests

Both suites were run in the foreground in this worktree after the final edit:

| Suite | Command | Result |
|---|---|---|
| Wire | `./gradlew :wire:test` | 441 tests, 0 failures, 0 errors, 10 skipped (the env-gated live-scratch tests) |
| App | `./gradlew :app:testDebugUnitTest` | 221 tests, 0 failures, 0 errors, 0 skipped |

New maintained coverage: 14 wire tests in `EnrollApproveTest` (digest vectors,
bytes, version choice, body shapes, begin markers, pending parsing, sign/verify),
1 gated live test in `EnrollApproveLiveScratchTest`, 5 app tests in
`EnrollApproveUiTest`, plus the re-contracted `enrollBeginBodyNeverCarriesInviteCode`
in `NodeClientInviteTest`. Existing approve callers keep compiling through the
unchanged default signatures, which now sign v2 for a plain resident instead
of v1; the raw no-presence-proof path (`enrollApproveRaw`) is untouched and
stays v1, as it exists only to prove the box refuses it.

## Live-proof status: UNPROVEN

`EnrollApproveLiveScratchTest` is gated exactly like
`FamilyAdminLiveScratchTest` (skipped unless `TW_LIVE_BASE_URL` names a
scratch node on port 8001; it starts and stops nothing). It was **not run**:
no scratch node was started for this brief, and the shared lab node was not
touched — its STUN 3478 binding is the known constraint from the family-admin
report. When a scratch node is available, one command proves the whole slice
end to end (default v2 resident, v3 helper with no residency, fledgling begin
marker read back from the pending and approved with its sponsor):

```sh
TW_LIVE_BASE_URL=http://127.0.0.1:8001 ./gradlew :wire:test --tests "win.tinyweb.wire.EnrollApproveLiveScratchTest"
```

Until that runs against a real box, every claim above is unit-proof and
contract-reading only, not live proof.
