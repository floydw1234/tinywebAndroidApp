# Brief: Revoke alignment — Android slice (+ server verification)
Backlog: client-revoke-founder-alignment (audit P0 #11: both clients wrong vs the settled rule).
SETTLED RULE (William, Dec 2, 2026): the founder is the ONLY revoker of member devices. No self-revocation, no parent/super-user revocation. The founder is never a valid target, including by themself.
STEP 1 (verify, read-only): check the server in ~/TinyWebC (rust-port, api.rs) — does the revoke route enforce founder-only and reject founder-as-target? Report exactly what the parser/handler does. If the server does NOT enforce it, implement the server fix in a TinyWebC worktree of your own (~/wt-revokealign-server off rust-port) with tests.
STEP 2 (Android, this worktree): align the client — revoke UI/actions only for the founder, never offer the founder as a target, remove any self-revoke path; surface the server refusal as a real message, never silently.
ROUTES: copy the exact revoke route + fields from api.rs into REPORT.md.
DELIVER: tests green (fresh gradle run), APK builds, REPORT.md (server verdict + client changes + what is NOT live-proven), commits on branch wt-revokealign. NO merge, NO install. iOS slice is a separate Mac job — do not touch iOS.
