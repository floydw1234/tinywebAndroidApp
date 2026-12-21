# BRIEF — android-phonemodel-test-flake (Wave 1, Dec 20, 2026)

Backlog: android-phonemodel-test-flake (p3). Test-only fix: PhoneModelTest.forgettingTheFamilyThatIsRingingEndsItsCall is timing-flaky on CI.

## Hierarchy / ownership
Test code only, in the Android repo's existing test harness. The fix uses the harness's existing `eventually()` wait helper — the same helper its neighbouring tests already use — owned by that test file/harness. No production code, no new helper, no second waiting mechanism.

## ROUTES
- None. No server write path is touched, added, or changed. Verified against the box parser by inspection: this change is confined to app/src/test/java/win/tinyweb/tinyweb/PhoneModelTest.kt.

## Work
1. In PhoneModelTest.kt, `forgettingTheFamilyThatIsRingingEndsItsCall` (currently asserts immediately after phone.forgetFamily(b.id)): give the callModel-null assertion the same eventually() wait its neighbours use (e.g. callerHangingUpEndsTheRingInAFamilyThatIsNotOnScreen uses eventually("the ring ended") { phone.callModel.value == null }). Keep every other assertion and its strength; do not weaken, delete, @Ignore, or add sleeps/retries.
2. Run that single test class fresh (gradle test, exact command + counts in report), ideally repeated runs to show stability.
3. Write REPORT.md in the worktree root + /tmp/phoneflake.done only when verified complete.

## NO SHORTCUTS (verbatim in substance)
No shortcuts or weak shims — no special cases fitted to one setup, no cross-scope state borrowed because it is nearby, no second writer or second format for a record, no silent fallback masking a broken path, no copy-pasted rule where one owner belongs; if the only way to make it work is a shortcut, the model is wrong — fix the model (ownership, hierarchy, the shared gate) and say so in the report. In particular: no Thread.sleep, no retry annotations, no loosened assertions as a "fix".
