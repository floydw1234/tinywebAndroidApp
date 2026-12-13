# Report: Android audit partials — rows 19 and 24 only

Branch: `wt-partials19-24`. Not merged, not pushed, not installed.

## Commits

| Commit | What |
|---|---|
| `a61ff3b` | Row 24 escaper fix in the 181 chore encoder, plus the new and extended wire tests for rows 19 and 24 |
| This report commit | `REPORT.md` only (its own hash is the branch HEAD) |

Base: `e201264` (merge of `wt-p5android`).

## Row 19 — GET /family/roles read

This row was already retained in the wire and app models on this branch, so no production change was needed here. I verified it field by field against the box and added one extending test.

The earlier fix is in `a0e1f13`. The wire model is `NodeFamilyRole` in [Chores.kt](/home/william/wt-partials/wire/src/main/kotlin/win/tinyweb/wire/Chores.kt), the parser is `FamilyAdmin.parseFamilyRole` in [FamilyAdmin.kt](/home/william/wt-partials/wire/src/main/kotlin/win/tinyweb/wire/FamilyAdmin.kt), and the app keeps the values in `familyRoleDetailLines` in [AppViewModel.kt](/home/william/wt-partials/app/src/main/java/win/tinyweb/tinyweb/AppViewModel.kt).

The iPhone model does not help here. `FamilyMemberRole` in `~/tinywebIosApp/TinyWeb/Protocol/FamilyPermissions.swift:111` keeps only the member, the name, and the role, so it drops the same three fields. The box contract in the brief wins, and Android keeps more than iOS on this row.

### Per-row contract table

| Box field name | Android field name | Box evidence |
|---|---|---|
| `member_pubkey` | `NodeFamilyRole.memberHex` | `~/TinywebRust/rust/src/api.rs:9676` |
| `role` | `NodeFamilyRole.role` | `~/TinywebRust/rust/src/api.rs:9677` |
| `membership_kind` | `NodeFamilyRole.membershipKind` | `~/TinywebRust/rust/src/api.rs:9678` |
| `fledgling_sponsor_member_pubkey` | `NodeFamilyRole.sponsorHex` | `~/TinywebRust/rust/src/api.rs:9681` |
| `remote_added` | `NodeFamilyRole.remoteAdded` | `~/TinywebRust/rust/src/api.rs:9643` and `~/TinywebRust/rust/src/api.rs:9655` |
| `remote_cleared_at` | `NodeFamilyRole.remoteClearedAt` | `~/TinywebRust/rust/src/api.rs:9644` and `~/TinywebRust/rust/src/api.rs:9656` |

The box adds `remote_added` and `remote_cleared_at` on both the `members` list and the `residents` list in `handle_family_roles_get` at `~/TinywebRust/rust/src/api.rs:9623`. The sponsor key is present only for fledglings, and it is null when there is no sponsor. The Android parser reads absent or null sponsors as null, and absent kind or remote fields keep the resident and false defaults.

## Row 24 — Type 181 chore definition

`Chores.esc` in [Chores.kt](/home/william/wt-partials/wire/src/main/kotlin/win/tinyweb/wire/Chores.kt) escaped only the backslash, the quote, `\n`, and `\r`. A tab or any other control character went out raw, so the JSON was invalid.

The escaper now follows the JSON rules. It uses the short forms for `\b`, `\f`, `\n`, `\r`, and `\t`, and it writes every other character below 0x20 as `\u00XX`. The same private escaper also builds the 182 update payload, so that payload gets the same safe escaping, and its id and action values are not changed in practice.

The box parses this payload with serde_json in `parse_chore_definition_payload` at `~/TinywebRust/rust/src/chores.rs:203`, and serde_json rejects raw control characters in a string. The iPhone encodes the same payload with `JSONEncoder` in `~/tinywebIosApp/TinyWeb/Protocol/Chores.swift:131`, which escapes control characters, and Android now matches that result.

### Per-row contract table

| Box field or rule | Android handling | Box evidence |
|---|---|---|
| `title` string, valid JSON | `ChoreDefinitionPayload.title`, escaped by `Chores.esc` | `~/TinywebRust/rust/src/chores.rs:204` |
| `kid` hex string | `ChoreDefinitionPayload.kid` | `~/TinywebRust/rust/src/chores.rs:203` |
| `repeat` string | `ChoreDefinitionPayload.repeat` | `~/TinywebRust/rust/src/chores.rs:203` |
| No raw controls below 0x20 | `\t` short form, other controls as `\u00XX` | `~/TinywebRust/rust/src/chores.rs:204` |

## Tests

New and extended tests:

- `ChoresTest.definitionPayloadEscapesTabAndAllControlChars` in [ChoresTest.kt](/home/william/wt-partials/wire/src/test/kotlin/win/tinyweb/wire/ChoresTest.kt) builds a title with every character from 0x00 to 0x1F. It checks the escaped forms, checks that no raw control character remains, and checks that the payload and the signed 181 envelope parse back to the exact title.
- `FamilyAdminTest.rolesPayloadRoundTripsKindSponsorAndRemoteAddedIntact` in [FamilyAdminTest.kt](/home/william/wt-partials/wire/src/test/kotlin/win/tinyweb/wire/FamilyAdminTest.kt) checks the kind, the sponsor, the remote-added mark, and the cleared-at value on both `members` and `residents`. It also checks the absent-field defaults.
- The earlier tests still cover this area. They are `FamilyAdminTest.rolesKeepKindSponsorAndRemoteFields` and the app test `MultiFamilyP4Test.membershipDetailLinesNeverDropKindSponsorOrRemote`.

Exact counts from the test result XML, with `ANDROID_HOME=/home/william/sdk/android`:

| Suite | Tests | Failures | Errors | Skipped |
|---|---:|---:|---:|---:|
| `:wire:test` | 500 | 0 | 0 | 10 |
| `:app:testDebugUnitTest` | 269 | 0 | 0 | 0 |

The 10 skipped wire tests are the pre-existing live-scratch tests. `./gradlew assembleDebug` passes, and it builds `app-debug.apk` at about 90 MB. The worktree needed the gitignored `app/google-services.json` copied from the main Android checkout, and that file is not committed.

## Risks and unproven paths

- **Unproven:** live acceptance of the escaped 181 record by a real box. The unit test parses with the Android decoder, and strict JSON validity follows from the escaped forms and the lack of raw controls. No live box was run.
- **Unproven:** a live `GET /family/roles` reply from a real household with a helper, a fledgling, and a remote-added member. The parser is proven only on box-shaped unit payloads.
- **Unproven:** the app screens on a real device. `assembleDebug` builds, but nothing was installed.
- `NodeClient.jsonEscapeValue` was left alone. It is not the escaper used for the 181 record, and changing it would touch other rows, which the brief forbids. It already escapes tab, but not every control character.
