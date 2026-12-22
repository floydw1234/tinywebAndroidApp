# Brief: hood-family-management-to-front-door — Android mirror slice (Dec 22, 2026)

Backlog: hood-family-management-to-front-door (p2). William's decision, Dec 21, 2026, made while testing on his iPhone: the neighborhood home screen shows a member-families section with Withdraw and Dissolve buttons and Invite — that management belongs in the Front Door, not on the neighborhood home screen. The Front Door is where founder and joining business lives (the founder inbox already sits there); the neighborhood home is for being in the neighborhood.

The iOS slice LANDED Dec 22, 2026 (tinywebIosApp main `0e7700d2`, branch commits `de6956e1` + `15d0d826`): member-family management (invite a family, withdraw our family, dissolve) moved off the neighborhood home screen to the Front Door, the neighborhood home keeps showing families read-only, and the invite gate has ONE owner. This brief is the Android mirror: mirror its layout, contents and wording. iPhone is the reference for Android.

## Premise check on Android main `80b8d96` (read before writing this brief)

The task premise said `StreetScreens.kt` still carries `NeighborhoodInvite` plus "Withdraw our family" / "Dissolve neighborhood" around lines 109-227 on the neighborhood (Street) screen. That does not match the code at `80b8d96`:

- [StreetScreens.kt](/home/william/tw-android-hoodfront/app/src/main/java/win/tinyweb/tinyweb/StreetScreens.kt) is 190 lines and carries no invite/withdraw/dissolve at all; its lines 109-127 are the read-only `StreetHouseCardContent`. The Street screen already shows families (houses) without management buttons.
- The cited lines 109-227 match [FrontDoorScreens.kt](/home/william/tw-android-hoodfront/app/src/main/java/win/tinyweb/tinyweb/FrontDoorScreens.kt) instead: `NeighborhoodInvite` at line 111, `NeighborhoodMembersCard` at line 191 with Remove (line 208), "Withdraw our family" (line 213), "Dissolve neighborhood" / "Delete this neighborhood from this phone" (line 216) and the embedded invite (line 227). Management already lives on the Front Door surface.

So the file move the premise describes is already done on Android. What has NOT landed — the real mirror gap against iOS `0e7700d2` — is:

1. The neighborhood home ([HouseScreen.kt](/home/william/tw-android-hoodfront/app/src/main/java/win/tinyweb/tinyweb/HouseScreen.kt) in clan mode) shows no member families at all. iOS `NeighborhoodHomeView` shows the read-only `NeighborhoodMemberListCard` ("Member families", household name + status, "No families on the member list yet.") with no controls.
2. The display gates have no single owner. The invite gate is read inline in two places from two different state holders — `Capability.APPROVE_FAMILIES in hoodState.neighborhoodCan` for the per-neighborhood invite cards on the family Front Door ([FrontDoorScreens.kt:67](/home/william/tw-android-hoodfront/app/src/main/java/win/tinyweb/tinyweb/FrontDoorScreens.kt:67)) and `founded = Capability.APPROVE_FAMILIES in s.neighborhoodCan` inside `NeighborhoodMembersCard` ([FrontDoorScreens.kt:193](/home/william/tw-android-hoodfront/app/src/main/java/win/tinyweb/tinyweb/FrontDoorScreens.kt:193)) — and the remove/withdraw gates are inline view expressions (lines 207, 212). iOS fixed exactly this in `15d0d826`: one owner, `NeighborhoodMembersViewState.make` via `hood.membersViewState(for: .frontDoor).canInvite`, read by every surface.

Work below is scoped to those two gaps. Do not re-move what is already on the Front Door, and do not touch the Street screen's read-only houses.

## ROUTES (copied from the box parser, Dec 22, 2026)

`route()` lives in `~/TinywebRust/rust/src/api/paths.rs` (the task text says `api.rs route()`; `api.rs` is the dispatcher that matches on the `Route` values `route()` returns). Copied verbatim:

From `paths.rs` `route()` (lines 368-376):

```
"/neighborhood/members" => Route::NeighborhoodMembers,
"/neighborhood/clan" => Route::NeighborhoodClan,
"/neighborhood/remove" => Route::NeighborhoodRemove,
"/neighborhood/withdraw" => Route::NeighborhoodWithdraw,
"/neighborhood/invite" => Route::NeighborhoodInvite,
```

From `api.rs` dispatch (lines 985-1019): `Route::NeighborhoodMembers` answers `GET` with `handle_neighborhood_members`, `Route::NeighborhoodClan` answers `GET` with `handle_neighborhood_clan`, `Route::NeighborhoodRemove` / `Route::NeighborhoodWithdraw` / `Route::NeighborhoodInvite` answer `POST` with `handle_neighborhood_remove` / `handle_neighborhood_withdraw` / `handle_neighborhood_invite`; any other method is a 405.

Verified against the Android wire client ([NodeClient.kt](/home/william/tw-android-hoodfront/wire/src/main/kotlin/win/tinyweb/wire/NodeClient.kt)): `neighborhoodMembers` sends `GET /neighborhood/members`, `neighborhoodClan` sends `GET /neighborhood/clan`, `inviteToNeighborhood` posts to `/neighborhood/invite`, `removeNeighborhoodFamily` posts to `/neighborhood/remove`, `withdrawFromNeighborhood` posts to `/neighborhood/withdraw` — the exact paths above, signed, with bodies built by `NeighborhoodFounding` (`buildInvite`/`removeBody`/`withdrawBody`).

**No wire change.** No new routes, no changed routes, no changed request/response shapes. The moved UI must send byte-identical requests through the same controller functions it already calls.

## Hierarchy / ownership

- The Front Door owns joining/leaving/management for families; the neighborhood screen is a read-only view of who is there. On Android the Front Door surface is [FrontDoorScreens.kt](/home/william/tw-android-hoodfront/app/src/main/java/win/tinyweb/tinyweb/FrontDoorScreens.kt) (`FrontDoorScreen`, `NeighborhoodMembersCard`, `NeighborhoodInvite`) and the neighborhood home is [HouseScreen.kt](/home/william/tw-android-hoodfront/app/src/main/java/win/tinyweb/tinyweb/HouseScreen.kt) in clan mode plus the Street in [StreetScreens.kt](/home/william/tw-android-hoodfront/app/src/main/java/win/tinyweb/tinyweb/StreetScreens.kt).
- The existing owners keep their state: member families, capabilities and clan config stay on `UiState` (`neighborhoodMembers`, `neighborhoodCan`, `cachedClanConfig`), loaded by [NeighborhoodController.kt](/home/william/tw-android-hoodfront/app/src/main/java/win/tinyweb/tinyweb/NeighborhoodController.kt) (`loadNeighborhoodMembers`) and acted on through its existing functions (`inviteFamilyToNeighborhood`, `removeNeighborhoodFamily`, `withdrawFromNeighborhood`, `forgetNeighborhoodLocally`); founding/inbox stay with [FrontDoorController.kt](/home/william/tw-android-hoodfront/app/src/main/java/win/tinyweb/tinyweb/FrontDoorController.kt). Move the UI surface to the Front Door owner; do not create a second invite/withdraw path, a second members store, or a second request builder.
- The display gates get ONE owner, mirroring iOS: a pure `NeighborhoodMembersViewState.make(members, neighborhoodCan, myPubkeyHex, canWithdraw, forgetButtonTitle, surface)` owned by the neighborhood model surface (`NeighborhoodController.membersViewState(surface)`), exactly as iOS `NeighborhoodModel.membersViewState(for:)`. For `.neighborhoodHome` it exposes the members and no management (`canInvite`/`canWithdraw` false, no removable members, no forget title, `showsManagement` false) even when the box grants every capability; for `.frontDoor` it exposes exactly the gated controls. Every view reads the gate from there and re-implements nothing. The box's own enforcement in `inviteFamilyToNeighborhood` (refusing non-founders before sending) is unchanged — it is enforcement, not a second display gate.
- Who can do what does not change: only the neighborhood founder sees/uses invite and remove; a household founder sees/uses withdraw for their own family; remove never applies to your own family; forget/dissolve is offered at the Front Door whenever the neighborhood is on this phone. Wording is copied from the current Android UI, which already matches iOS: "Member families", "No families on the member list yet.", "Remove", "Withdraw our family", "Dissolve neighborhood", "Delete this neighborhood from this phone", "Invite a family to <name>", "Send invite by box address", and the forget confirmation "This removes the neighborhood from this phone only. Other families keep their neighborhood, and you can join again if you are invited."

## Work

1. Add `NeighborhoodMembersSurface` + `NeighborhoodMembersViewState` (pure, total) and `NeighborhoodController.membersViewState(surface)`, mirroring iOS `NeighborhoodModel.swift` at `0e7700d2`. Android keeps its case-insensitive hex comparison for the own-family remove exclusion.
2. `NeighborhoodMembersCard` (Front Door) reads every gate from `membersViewState(FRONT_DOOR)`; the per-neighborhood invite cards on the family Front Door read the same `canInvite` from the same state. No inline `Capability` gate remains for invite/remove/withdraw/forget display.
3. Add the read-only `NeighborhoodMemberListCard` ("Member families", name + status, no buttons) to the neighborhood home ([HouseScreen.kt](/home/william/tw-android-hoodfront/app/src/main/java/win/tinyweb/tinyweb/HouseScreen.kt), clan mode, after the Street card, before the Front Door row), reading `membersViewState(NEIGHBORHOOD_HOME)` and loading members on appear like iOS `.task`. The Street screen is unchanged.
4. Tests mirroring iOS `FoundingTests.testMemberManagementStateOnlyAtFrontDoor` and `NeighborhoodModelTests.testHomeShowsMembersWithoutManagementFrontDoorHasIt`: home state never carries management even with every capability; Front Door state carries exactly the gated actions (no remove for your own or a removed family, invite only for the founder gate).

## Tests

Run gradle unit tests + `assembleDebug` foreground with exact counts (`./gradlew :app:testDebugUnitTest :wire:testDebugUnitTest assembleDebug` as the project supports). No Mac simulator. Not installed, no live proof claimed.

## No shortcuts

No shortcuts or weak shims — no special cases fitted to one setup, no cross-scope state borrowed because it is nearby, no second writer or second format for a record, no silent fallback masking a broken path, no copy-pasted rule where one owner belongs; if the only way to make it work is a shortcut, the model is wrong — fix the model (ownership, hierarchy, the shared gate) and say so in the report. (William, Dec 16, 2026.)

## Report

Write `~/worker-logs/hoodfront-android-report.md`: premise correction, what moved/was added, which files, the gate's single owner, test changes with exact counts, and the build result. Touch `/tmp/hoodfront-android.done` only when verified complete. Commit on `wt-hoodfront-android`. No merges, no pushes. Do not touch floyd/prod.
