# Brief — Android messaging gaps (audit P1 #16-18)

Backlog: android-messaging-gaps (p3). Mirror iPhone; box parser is ground truth.

## ROUTES (copied from ANDROID-ROUTE-AUDIT.md, Dec 10 — verify against the box parser before coding)

- #16 GET /messages/conversations (MISSING on Android) — Android has no conversation-list call and derives threads from recent/conversation reads instead. Add the call iOS makes, same route and reply shape.
- #17 GroupMessage payload (PARTIAL) — Android writes fields 1 and 2 only and drops the media reference and reply timestamp on read, so group media and threaded context are lost. Match the iOS/box field set (fields 3-4) on write and read.
- #18 Type 173 group-call note parse (PARTIAL) — Android drops the iOS field-10 media extension on start notes (audit table: GroupCalls.swift fields to 10 vs GroupCalls.kt drops field 10; box groupcalls.rs fields 1-8 — check the box parser for how field 10 is carried/parsed and match iOS read behaviour without breaking the box shape).

## Rules
- Read the iPhone source first (Messaging.swift / GroupCalls.swift on spark's iOS mirror) and mirror field-for-field.
- Contract-check every write path against ~/TinywebRust/rust/src (api.rs, groupcalls.rs, messaging/group message record code) — exact field numbers/names, digest specs, signature requirements.
- Regression tests for: conversations route request/response parse, GroupMessage round-trip incl. media ref + reply ts, type 173 parse incl. field 10.
- Run full gradle suites (:wire:test :app:testDebugUnitTest) + :app:assembleDebug, foreground only.
- Write REPORT.md in the worktree root: per-route contract table vs the box parser, exact test counts, what is NOT live-proven.
- Do NOT merge, do NOT install. Branch: wt-msggaps from Android main.
