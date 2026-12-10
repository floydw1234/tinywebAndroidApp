# BRIEF: Android core-functionality route audit (read-only)

## Why
Dec 10, 2026: William's live lobby test failed because Android's
"lobby" was a group-call facade — it never implemented the box's
lobby routes (content types 177/178) at all, and the Dec 7 parity
audit missed it because it compared screens, not wire routes.
William has now ordered a full audit: build the checklist from the
routes the iPhone actually uses, and verify Android uses the SAME
routes in the SAME way. Fix nothing in this pass — audit, document,
and report. The lobby gap itself is already being fixed separately
(branch feat/android-lobby-protocol); mark it KNOWN-GAP and move on.

## Sources (all on spark, read-only)
- iPhone (the reference): ~/tinywebIosApp (main) — Protocol/
  Client.swift for HTTP routes, the Protocol/*.swift record
  builders + Wire/Messages.swift for content types and digests.
- Android (the subject): ~/tinyweb-android (main) — NodeClient,
  AppViewModel, wire/, calls/, and every record builder.
- The box (ground truth): ~/TinyWebC/rust/src/api.rs route table +
  the per-type parsers (lobby.rs, reactions.rs, groupcalls.rs,
  photocomments.rs, etc.) and store.rs content-type handling.

## Method
1. INVENTORY the iPhone first. For every feature area below, list:
   the HTTP endpoints it calls (method + path), the content types
   it submits and reads, and how each record is signed (digest
   scheme + which key). Cite file:line for each row.
2. CHECK Android against each row: same endpoint, same method,
   same payload fields, same content type, same digest/signature
   construction. Cite file:line, or state plainly that no
   counterpart exists.
3. CHECK both against the box: a route both clients call the same
   WRONG way is still a finding (name which side the box agrees
   with).
4. Verdict per row: MATCH / MISSING (Android lacks it) / FACADE
   (Android does something else under the same feature name) /
   DIFFERENT (same feature, different route or payload) / PARTIAL
   (subset implemented). No verdict without evidence on both sides.

## Feature areas (one checklist section each)
- Enrollment & identity: enroll begin/approve, presence challenge,
  remote invite create/redeem/cancel, backup-key bless, device add
- Messaging: DM + group message submit/read, replies, reactions,
  missed-call + group-call notes
- House: announcement, bulletin group, intercom
- Events: event records, RSVP
- Photos: blob announce, photo post, photo comments
- Watch together: watch items, progress, TV state, couch seats,
  couch chat
- Calls: 1:1 + group signaling, TURN fetch, push registration
- Lobby: presence + signals (KNOWN-GAP, inventory only)
- Games: game records + game chat
- Chores: chore definitions + updates
- Location: location records + keywrap handling
- Monitoring: flag read path, parent-view queries, monitored-kid
  message scan inputs
- Family admin: member list, roles, visibility/monitoring
  settings, device revocation
- Sync plumbing: the generic content submit route, changes/feed
  polling or push, blob upload/download

## Deliverables (in this worktree, branch audit/routes)
1. ANDROID-ROUTE-AUDIT.md — the full checklist: one section per
   feature area, one row per route/type with iOS evidence,
   Android evidence, box evidence, and the verdict. Plus a
   FINDINGS section at the top ranking every non-MATCH row by
   customer impact.
2. REPORT-android-route-audit.md — how you worked, rows counted per
   verdict, and anything you could not determine (say so plainly;
   an unverified row is UNVERIFIED, never MATCH).
Commit both on the branch. Do not merge, do not change app code.
