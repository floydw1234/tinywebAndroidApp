# BRIEF — group-chat-as-tile-both-scopes, Android slice (Wave 9 member 3)

Backlog item: group-chat-as-tile-both-scopes (p2). Repo: tinyweb-android, branch wt-grouptile-android, base main 06609b0.

## Decision of record (William, Dec 22, 2026)
Everywhere — in families and in neighborhoods — the group chat should NOT automatically show up on the home screen. It should be a tile like the photo wall, and tapping it expands into the normal chat window. Scope for this slice: family home group chat AND neighborhood group chat, Android only, mirroring the iPhone app (the iPhone is the reference for Android: read the matching iOS home/chat sources in ~/tinywebIosApp on this machine first and mirror its layout and wording; the iOS slice of this same change is being built in parallel in ~/ios-grouptile — mirror the settled iPhone behavior, not a guess).

## Task
1. Read the iOS family-home and neighborhood-home chat presentation and the photo-wall tile first.
2. Find how Android currently renders the group chat on the family home and neighborhood home; replace the auto-shown group chat with a tile on both surfaces, mirroring iPhone. Tapping the tile opens the SAME chat surface the window opens today — one presentation owner for chat; the tile is an entry point, not a second chat implementation.
3. Preserve unread/badge behavior if the current surface carries it (report how), monitoring/visibility rules, and all send/read paths unchanged.
4. Run the full gate in the foreground (gradle wire + app tests, assembleDebug) and report exact counts.

## ROUTES (from the box parser, ~/TinywebRust/rust/src/api/paths.rs)
Presentation-only change: no new or changed write paths; the chat read/send routes the existing surface uses stay exactly as they are — no request shape, field, or digest changes. If the tile seems to need a server change, STOP and report it instead.

## NO SHORTCUTS (William, Dec 16, 2026)
No shortcuts or weak shims — no special cases fitted to one setup, no cross-scope state borrowed because it is nearby, no second writer or second format for a record, no silent fallback masking a broken path, no copy-pasted rule where one owner belongs; if the only way to make it work is a shortcut, the model is wrong — fix the model (ownership, hierarchy, the shared gate) and say so in the report. State how the change fits the existing hierarchy and who owns the state it touches. A duplicated chat view for the tile is a shortcut and a blocker at review.

## Report
Write ~/worker-logs/grouptile-android-report.md and /tmp/grouptile-android.done when verified complete: iOS reference files read, where the chat auto-showed before, the tile owner, diff summary, exact test counts, nothing merged or installed.
