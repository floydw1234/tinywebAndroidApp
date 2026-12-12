# Brief: Android Watch — Join TV / Sit on Couch crash
Backlog: android-watch-tv-couch-crash (p1). Reported live by William, Dec 11, 2026: on Android, tapping "Join TV" or "Sit on couch" in Watch crashes the app. iPhone works.
PROTOCOL: TV state = content type 169, couch seat = 170, couch chat = 171. Routes include /watch/tv and /watch/couch. Ground truth is the box parser in ~/TinyWebC (rust-port, api.rs + protocol/record code) — copy exact field names and shapes from there, never guess.
WORK:
1. Reproduce: trace both tap paths in the Android Watch code; find the crash (likely a shape mismatch, a null/uninitialized state, or an exception in the seat-claim or TV-join flow). If an emulator is available on this machine, reproduce there; otherwise prove the fault by code path + a failing unit test that captures it.
2. Fix the root cause, not the symptom. Never swallow the exception silently — if a join fails, the UI must show a real error (standing rule: never fail silently).
3. Add regression tests for both paths. Fresh gradle run, all suites green, APK builds.
DELIVER: commits on branch wt-watchcrash, REPORT.md in worktree root (root cause, the exact contract rows checked vs api.rs, test counts, what is NOT live-proven). NO merge, NO install.
