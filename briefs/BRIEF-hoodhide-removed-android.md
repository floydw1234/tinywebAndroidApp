# BRIEF — hide removed families from the Android app (record stays on the box)

Backlog: `hood-removed-families-hidden-in-apps` (p2). Branch: `wt-hoodhide-removed`
in tinyweb-android. Decision recorded in ~/workspace/tinywebrust/design-decisions-log.md
(2026-12-22 13:33 entry). Mirrors the iOS slice (BRIEF-hoodhide-removed-ios.md);
Android's view state explicitly mirrors iOS `NeighborhoodMembersViewState`.

## The decision (William, Dec 22, 2026, verbatim)

"Hide removed families from the app entirely (record stays on the box)".

Context: William removed the Lab family from the Dev neighborhood, and the
neighborhood UI then showed "Lab — removed". He chose: the app stops displaying
families whose membership status is `removed`, everywhere a neighborhood's
family list is shown — the neighborhood home family list AND the Front Door
family-management list.

The record does NOT change. The signed removal record (tombstone) stays on the
box permanently: it is the founder-signed proof of removal, and roster sync
re-verifies it. The box API keeps returning the tombstone. Only the app's
display derivation filters it out.

## The one owner

`NeighborhoodMembersViewState.make` in
`app/src/main/java/win/tinyweb/tinyweb/NeighborhoodController.kt` is the single
place both surfaces derive what they may show
(`NeighborhoodMembersSurface.NEIGHBORHOOD_HOME` and `.FRONT_DOOR`, consumed via
`NeighborhoodController.membersViewState`). The filter belongs THERE, at the
shared derivation — not in either screen, and not in the stored
`state.neighborhoodMembers`.

Inside `make`, derive the display list once — the member rows whose
`status != "removed"` — and build every field of the returned state from that
list (`members`, and `removableMembers` which already only admits
`row.isCurrent` rows). Both surfaces get the same rule because both call `make`.

Do NOT filter the raw state: the stale/gone check
(`NeighborhoodFounding.isGone`), the street (`StreetViewModel.houses`, already
active-only), `completePendingAdmissions`, and the founding member-families
derivation all consume the full roster including tombstones, and must keep
doing so. Before changing anything, verify every consumer of the view state's
`members` uses it for display/management UI only; if any non-display logic
consumes it, STOP and report that instead of silently changing its behavior.

## ROUTES (copied from the box parser, TinywebRust rust/src/api/paths.rs)

The two responses whose `members` rows feed `make` (the controller merges both
in `loadNeighborhoodMembers` before deriving the view state). Neither route
changes; both keep returning removed rows.

- `GET /neighborhood/members` — Route::NeighborhoodMembers — "member households of this dataset."
- `GET /neighborhood/clan` — Route::NeighborhoodClan — "clan-config + member households."

## Test

Add a test (alongside the existing `NeighborhoodMembersViewStateTest.kt`)
proving: a roster containing an `active` family, a `pending` family, and a
`removed` family derives, for BOTH surfaces, a view state whose `members`
contains the active and pending families and not the removed one.
Gate: `./gradlew testDebugUnitTest --console=plain -q` green.

## No shortcuts (William, Dec 16, 2026)

No shortcuts or weak shims: no special cases fitted to one setup, no
cross-scope state borrowed because it is nearby, no second writer or second
format for a record, no silent fallback masking a broken path, no copy-pasted
rule where one owner belongs (in particular: NO per-screen/per-composable
filter — one filter at the one owner). If the only way to make it work is a
shortcut, the model is wrong — fix the model and say so in the report.
