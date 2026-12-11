# BRIEF: Android family admin — build the missing half (mirror iPhone)

## Context
The Dec 10 route audit found Android family admin largely absent. iPhone is the
reference: read the iOS screens/source first (spark mirror ~/tinywebIosApp,
Client.swift + Utility Room / family admin views) and mirror layout, contents
and wording. Server rules that bind this work: flat roles (founder / super user
/ user / fledgling), exactly one founder; monitoring master switch is
founder-only, default OFF; per-member visibility none / recipients & times /
full. Device REVOKE is OUT of scope — it is tracked separately
(client-revoke-founder-alignment) because both clients are wrong vs the
founder-only rule; do not build revoke here.

## ROUTES (from ANDROID-ROUTE-AUDIT.md, Family admin table — verify vs api.rs)
- GET  /family/roles — PARTIAL: NodeClient.kt drops membership kind, sponsor
  and remote-added fields the box sends. Keep them.
- POST /family/roles — MISSING on Android (api.rs:9675-9720). Build it.
- Monitoring master switch — MISSING (api.rs:9827-9862); Android has only an
  embedded flag. Build the real read/write.
- Device lists — MISSING (api.rs:5349-5478). Build the read-only list.
- POST /family/remove — MISSING (api.rs:10591-10650). Build it (admin-gated UI).
- Household config — PARTIAL: align read/write with iOS + box (api.rs:928).
- Visibility read/write — MATCH already; do not disturb.

## Task
Implement the above in the Android app (Kotlin, ~/tinyweb-android), admin
sections visible only to founder/super user as the iOS app gates them. Wire
every write path field-for-field against the api.rs handlers (exact JSON field
names, digests, signatures) — the pre-delivery contract check applies: no
calling this done on unit tests alone. Build the APK and run the app test
suite. If a live check against the lab node is possible with the existing test
rig, do it and report it; otherwise name the paths as not live-proven.

## Proof required in your report
Per route: iOS field list vs Android field list vs api.rs handler, the gating
rule applied, build result, test results, and which paths were live-checked
against the lab vs only unit-tested.
