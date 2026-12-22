# BRIEF — Wave 8 member 3: Android cleartext cleanup

Backlog: cert-check-audit-all-clients (audit finding A5). Source of truth:
~/workspace/tinywebrust/cert-check-audit-2026-12-22.md (read it first).
Mirror reference: iOS has no ATS exceptions and no cleartext path.

## The change and its owners
Owner: Android app config + wire URL validation (the two places that allow
http today):
- Remove android:usesCleartextTraffic="true" from app/src/main/AndroidManifest.xml (line ~42).
- Reject http:// box addresses in entry-code validation: wire Presence.kt
  isValidNodeUrl (~line 305) and app JoiningController.kt (~line 297).
The design has exactly two routes: public name -> CA trust; direct route ->
pin. There is no "no check" route. The box listener is TLS-only, so nothing
working depends on cleartext; this is dead surface removal at its owners, not
a new validation layer elsewhere.

## ROUTES
None — no box write/read paths change; URL validation only.

## NO SHORTCUTS (William, Dec 16, 2026)
No shortcuts or weak shims — no special cases fitted to one setup, no
cross-scope state borrowed because it is nearby, no second writer or second
format for a record, no silent fallback masking a broken path, no copy-pasted
rule where one owner belongs; if the only way to make it work is a shortcut,
the model is wrong — fix the model (ownership, hierarchy, the shared gate)
and say so in the report.

## Verify
Gradle wire + app tests green, APK builds. Add/adjust tests: http:// box URL
rejected, https:// accepted. Write REPORT.md in the worktree root + write
/tmp/certcleartext.done when verified.
