# Brief: Family switcher UI clarity pass (Android)

Backlog item: `switcher-clarity` (Android mirror of iOS `BRIEF-switcher-clarity-ios`)
Worktree: `~/wt-switcher-android`, branch `wt-switcher-android`
Reference iOS commit: `7584911` on `~/ios-switcher` branch `wt-switcher`
Proof bar: switching families is a labeled, deliberate action with the
current family always visible.

## Rule (as commissioned)

Make the active family unmistakably labeled wherever the switcher
appears, make switching an explicit labeled action (no accidental
tap-to-switch), and surface in words, before/at the switch, what changes.
Mirror the iPhone wording/layout where Android patterns allow (`AlertDialog`,
`Card` without row click, trailing action button). Keep it a small pass.

## ROUTES

ROUTES: none — client-only UI clarity change; no server routes, fields, or record types added or changed (verify against ~/TinywebRust/rust/src/api.rs and state the result).

Verification result: checked `~/TinywebRust/rust/src/api.rs` (`route(path)` at line 1039 ff. and the `Route` enum). Family switching on Android is purely local — `FamilyStore` persist + `AppViewModel.switchFamily(index)` rebuild the local session; no request names a "switch family" operation. The existing `/family/*` routes (`/family/roles`, `/family/visibility`, `/family/monitoring`, `/family/remote-add`, `/family/remove`, `/family/parent-links`, `/family/box-capabilities`) are roster/config operations and are untouched by this pass. No route, field, or record type is added or changed.

## Code of record (Android before pass)

- `MainActivity.kt` — `YourFamiliesCard`: shared by Front Door and Utility Room;
  each family row is a `Card(onClick = { vm.switchFamily(i) })` with
  `" — active"` suffix on the title; doc comment says "tap a family to switch".
- `AppViewModel.switchFamily(index)` — teardown + reload; semantics unchanged.
- `Family.switcherTitle` / `displayHouseholdName` — household name or member name.

## Scope (the contract)

| Surface | Change |
|---|---|
| `YourFamiliesCard` (Front Door + Utility Room) | Banner + explicit "Switch to …" + confirmation |
| `AppViewModel.switchFamily` | Unchanged |

### User-visible pass (matches iOS `FamilySwitcherClarity`)

1. Banner: `You're in <ActiveName>` + caption `People, Messages and Events show this family.`
2. Active row: `Current family` with checkmark (not bare "active").
3. Non-active rows: plain row; one `Switch to <Name>` button only.
4. `AlertDialog`: title `Switch to <Target>?`, confirm `Switch to <Target>`,
   message names both families and states nothing is deleted.

## Build

1. `FamilySwitcherClarity.kt` — pure strings/gates (mirror iOS).
2. `FamilySwitcherClarityTest.kt` — pure-logic tests + static source probe on `YourFamiliesCard`.
3. Update `YourFamiliesCard` only; no wire/server changes.

## Verification bar

`./gradlew :wire:test :app:test` with exact counts; assemble debug APK.
No merge, no install.