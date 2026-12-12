# BRIEF — Neighborhood P4, Android slice: multi-family completion

Implements cross-family-build-plan.md P4 for Android (backlog cf-p4-app-multifamily).
The server + bench slices are merged (server household-name via /household/config;
bench multi-family live-proven Dec 9). multifamily-plan.md governs the model:
FamilyStore/FamilyRecord, per-family keys, switch-rebuilds-session, Settings
"Your families", migration of the single enrollment.

## Scope
1. FamilyRecord gains a kind: home / hosted / clan (display + behavior; the
   field must not need a second migration when clan records arrive in P5).
2. A family record node address may be a hosted base (box URL + /d/<name>,
   P1 routing). Join/setup flows carry that base through enrollment unchanged;
   a hosted family added from its /d/<name> base enrolls and works.
3. Household display names: read the node-side household name from
   GET /household/config and show it in the family switcher and in Settings
   "Your families" (no more raw ids / optional polish).
4. Helper memberships (P3) display as "you help run this house" with NO
   bedroom/room tab for that family.
5. Stop dropping membership fields the box sends: membership kind, sponsor,
   remote-added (audit row 19).

## ROUTES (route gate — verify against ~/TinywebRust box parser before use)
- Row 32: GET and POST /household/config (PARTIAL) — box accepts both; the
  household_name field name is exactly "household_name" (bench contract-checked
  Dec 9: postHouseholdName sends {household_name}, parser reads that field).
- Row 19: GET family roles read — box sends membership kind, sponsor and
  remote-added fields; Android currently drops them.

## Reference
iPhone is the reference for screens: consult the iOS multi-family code in the
spark mirror of tinywebIosApp before designing the Android UI pieces.

## Proof expected in the report
Unit/wire tests for: two-family fixture switch both ways, per-family signing,
hosted /d/<name> enroll path, helper display rule, household name rendering.
Full test suites green (wire + app), APK builds. State plainly what is NOT
live-proven (no real-box proof from this slice).
