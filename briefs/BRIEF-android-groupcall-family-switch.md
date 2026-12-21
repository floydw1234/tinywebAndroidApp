# BRIEF — android-groupcall-family-switch (Wave 2, Android)

Backlog: `android-groupcall-family-switch` (p2). Repo: tinyweb-android,
branch `wt-groupswitch`, worktree `~/wt-groupswitch`. Base: main 25b6b11.

## The bug (grounded in the code, Dec 21, 2026)

Switching family in the middle of a group call ends the call on this phone
but never tells the box, so the other members still see you in the call and
the old family's room can keep showing it (found by Claude in the Android
split; present on main).

The two paths, as they stand on main:

- The leave path that DOES tell the box:
  `GroupCallsController.leaveGroupCall()` —
  app/src/main/java/win/tinyweb/tinyweb/GroupCallsController.kt:259.
- The switch path that does not:
  `PhoneModel.switchFamily(id)` — PhoneModel.kt:188, entered from
  `AppViewModel.switchFamily(index)` — AppViewModel.kt:1419.

## How this fits the hierarchy / who owns the state

- GroupCallsController owns this phone's group-call membership as the box
  sees it. Leaving a call — for any reason — is ONE act with ONE owner:
  the existing leave path.
- PhoneModel owns which family is active. A family switch while a group
  call is live is a leave followed by a switch, performed in that order,
  through the controller's existing leave — never a second, copied leave
  implementation inside the switch path, and never a silent local teardown.
- The 1:1 call case: check whether the same hole exists for an active 1:1
  call on family switch (CallsController.kt). If it does, the same rule
  applies — leave through the call's own leave path before switching. Say
  in the report which case(s) you found and fixed.

## What to build

1. On family switch with a group call active, the phone leaves the group
   call through GroupCallsController's existing leave path (box is told,
   in the old family's dataset) BEFORE the switch takes effect.
2. Same for an active 1:1 call if the hole exists there.
3. Switching family with no call active behaves exactly as today.
4. If the leave cannot reach the box (offline), the switch still proceeds
   locally but the failure is honest — follow the existing error/leave
   behavior of the leave path; do not invent a silent retry queue.

## ROUTES (copied from ~/workspace/tinywebrust/ANDROID-ROUTE-AUDIT.md)

| Route | iOS | Android | Box | Status |
|---|---|---|---|---|
| Type 168 signal | Calls.swift:34-127, Client.swift:1915-1916 | Calls.kt:102-168, AppViewModel.kt:1833 | calls.rs:40, api.rs:5715 | MATCH |
| GET /calls/signals | Client.swift:1960-1969 | NodeClient.kt:983-988 | api.rs:942,7564 | MATCH |
| Group mesh types 173 and 168 | GroupCalls.swift:224-263,477-495 | GroupCalls.kt:87-101,267-282 | groupcalls.rs and calls.rs dispatch | MATCH |

This item changes NO route or wire shape — it makes the app send the leave
it already knows how to send, from the switch path. If your fix needs a
wire change, STOP and say so in the report.

## Tests (all must pass; add what is missing)

- Unit test: family switch while a group call is active triggers the
  controller's leave (box told) before the switch completes.
- Unit test: family switch with no active call sends no leave.
- Full gate: `./gradlew testDebugUnitTest --console=plain -q` green.

## NO SHORTCUTS (standing rule, William Dec 16, 2026)

No shortcuts or weak shims: no special cases fitted to one setup, no
cross-scope state borrowed because it is nearby, no second writer or second
format for a record, no silent fallback masking a broken path, no
copy-pasted rule where one owner belongs. If the only way to make it work
is a shortcut, the model is wrong — fix the model (ownership, hierarchy,
the shared gate) and say so in the report. In particular: do NOT copy the
leave signaling into PhoneModel; the switch must call the one leave path
that already exists.

## Deliverable

- Code + tests committed on branch `wt-groupswitch` in this worktree.
- Report at `~/worker-logs/groupswitch-report.md`: what changed (files),
  whether the 1:1 hole existed and what you did about it, test results
  (counts), anything left unproven (e.g. live two-phone behavior is NOT
  proven by unit tests — say so).
- Touch `/tmp/groupswitch.done` only when the work is verified complete
  (gate green, report written).
