# Brief — Android parity for the iOS hierarchy rounds (Dec 16, 2026)

William asked for this directly (Dec 16, 21:32 MST). Android main is 8085ac8
(380 tests, current through the Dec 16 morning merge drain) but does NOT have
the three iOS hierarchy rounds from the evening of Dec 16. iOS is the
reference: read the iOS source and diffs first (~/tinywebIosApp on spark),
mirror the behavior in Androids own idiom.

The three iOS rounds, all one disease — state owned by "whatever is on
screen" instead of by the family/neighborhood it belongs to:

1. wt-ctxscope bf2b27eb (merged to iOS main b41a2312) — per-neighborhood
   AppModel; the global client swap on neighborhood enter/leave is gone;
   house-only loaders refuse to run on a neighborhood model;
   per-neighborhood badges/photos/errors. Live-proven on Williams phone.
2. wt-groupkeys c08e23ac — group chat key files bound per family (before:
   whichever family was active at launch), with careful first-launch
   adoption (write per-family files, read back, only then remove the
   shared file).
3. wt-familymodels bac06e4a — a PhoneModel over per-family AppModels; late
   responses cannot land in the wrong family; incoming calls ring for the
   family actually called; one Front Door invite card per neighborhood and
   the invite goes to the picked one; location sharing per family.

## Job

1. AUDIT FIRST, before changing anything. Likely places: AppViewModel.kt,
   Street.kt, ClanSpaces.kt, FamilyStateManifest.kt, SettingsScoping.kt.
   Check exactly six flaws:
   (a) a shared/swapped client for neighborhood vs house;
   (b) group key files bound to whichever family was active, not the family
       they belong to;
   (c) family switching empties and refills one shared model (late responses
       can land in the wrong family);
   (d) location sharing phone-wide instead of per family;
   (e) incoming-call lookup checks only the active family;
   (f) the house Front Door invite picks the first neighborhood instead of
       the picked one.
   Write the audit table (flaw -> exists on Android? -> where, file:line)
   to ~/worker-logs/android-parity-audit.md BEFORE coding. Do not assume
   Android copied every iOS mistake; if Android structured one correctly
   already, say so and move on.
2. Fix the flaws that exist: one branch per fix off Android main, worktree
   per branch (~/android-parity-<slug>, branch wt-parity-<slug>), mirroring
   the iOS behavior and ownership model. Per-family key files need the same
   adoption care as iOS: write the per-family files, read them back, only
   then remove the shared file — never strand existing keys.
3. Run the Android test suite on spark (baseline: 380 tests on main) and
   report exact counts before/after. Add tests matching the iOS ones where
   the fix has an iOS counterpart (GroupKeyFileAdoptionTests,
   PhoneModelTests). State the exact gradle task you ran.
4. Commit and push each branch. DO NOT merge to main.

## ROUTES

Client-side state ownership only: no route is added, removed, or reshaped,
and request signing is unchanged. What changes is WHICH context issues the
existing routes — the same paths must go to the dataset they belong to.
Checked against the box parser (~/TinywebRust/rust/src/api.rs):

- Dataset scoping is by path prefix: the parser strips "/d/<dataset>"
  (api.rs:2130, api.rs:2990) and routes to that dataset store. Neighborhood
  calls must be issued by the neighborhood-scoped client against the hood
  dataset; house calls against the primary dataset. The parser REFUSES
  house-only routes on the hood dataset (neighborhood_refuses_route,
  api.rs:382) — a house loader running on a hood client fails by design.
- Routes whose issuing context this work touches: /locations (per-family
  location setting), /calls/signals (incoming-call lookup must consult the
  family the call belongs to, not only the active one),
  /messages/conversations and group-session routes (keys now read from the
  owning familys file), /neighborhood/members, /household/config.
- If the audit finds a route-usage change beyond issuing context (a route
  called with different fields or a different dataset than iOS), STOP and
  name it in the report instead of improvising.

## NO SHORTCUTS (William, Dec 16, 2026 — verbatim in substance)

No shortcuts or weak shims: no special cases fitted to one setup, no
cross-scope state borrowed because it is nearby, no second writer or
second format for a record, no silent fallback masking a broken path, no
copy-pasted rule where one owner belongs. If the only way to make it work
is a shortcut, the model is wrong — fix the model (ownership, hierarchy,
the shared gate) and say so in the report. This brief fits the hierarchy
thus: a family owns its model, its client, and its key file; a neighborhood
owns its model and client under its family; the phone owns only
phone-level state (the family list, push, the call screen). State in your
report how each fix preserves that ownership.

## Hard limits

No server changes, no request-signing changes, no product-model changes
(iOS behavior after the three rounds is the spec). No Android emulator or
device install; build + tests on spark is the gate. No merging.

## Report

~/worker-logs/android-parity-report.md plus /tmp/androidparity.done when
verified complete: the audit table summary, per-fix branches with tips and
what changed, test counts before/after, and anything you stopped on.
