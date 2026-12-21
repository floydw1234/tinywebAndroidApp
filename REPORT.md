# Report: android-phonemodel-test-flake

Branch: `wt-phoneflake`. Test-only fix for the timing-flaky `PhoneModelTest.forgettingTheFamilyThatIsRingingEndsItsCall` on CI. No production code changed.

## What changed

One line in [PhoneModelTest.kt](/home/william/wt-phoneflake/app/src/test/java/win/tinyweb/tinyweb/PhoneModelTest.kt:253), inside `forgettingTheFamilyThatIsRingingEndsItsCall`:

- Before: `assertNull(phone.callModel.value)` immediately after `phone.forgetFamily(b.id)`.
- After: `eventually("the ring ended") { phone.callModel.value == null }`, using the test file's existing `eventually()` helper (lines 76-82) — the same helper and wording its neighbour `callerHangingUpEndsTheRingInAFamilyThatIsNotOnScreen` already uses for the same condition.

Every other assertion is untouched and kept at full strength: `assertEquals(a.id, phone.current.value.familyId)` still follows, and the timed-out `eventually()` still fails the test if `callModel` never becomes null within 10 s. No assertion was weakened or deleted, and no `@Ignore`, `Thread.sleep`, retry annotation, or new waiting mechanism was added — `eventually()` is the harness's one existing wait helper.

## Why this fixes the flake

Ending the ringing family's call after `forgetFamily` completes asynchronously, so an immediate `assertNull` could run before `callModel` cleared and fail spuriously on a loaded CI runner. Waiting with `eventually()` matches how the neighbouring ring-end test already handles the same asynchronous clearing, rather than inventing a second mechanism.

## Routes

None. No server write path was touched, added, or changed. Verified by inspection: the diff is confined to `app/src/test/java/win/tinyweb/tinyweb/PhoneModelTest.kt` (1 insertion, 1 deletion). No box parser check applies.

## Tests

Exact command (Android SDK at `/home/william/sdk/android`, with the gitignored `app/google-services.json` and `local.properties` copied in from the main Android checkout — neither is committed):

```
ANDROID_HOME=/home/william/sdk/android ./gradlew :app:testDebugUnitTest --tests "win.tinyweb.tinyweb.PhoneModelTest"
```

The first run used `--rerun-tasks` for a fully fresh build; repeats used `:app:cleanTestDebugUnitTest` before the same test task so each run re-executed the tests (confirmed by the test task executing, not UP-TO-DATE, and by the result XML timestamp advancing).

Counts from `app/build/test-results/testDebugUnitTest/TEST-win.tinyweb.tinyweb.PhoneModelTest.xml`, identical on every run:

| Run | Tests | Failures | Errors | Skipped |
|---|---:|---:|---:|---:|
| 1 (fresh, `--rerun-tasks`) | 13 | 0 | 0 | 0 |
| 2 | 13 | 0 | 0 | 0 |
| 3 | 13 | 0 | 0 | 0 |
| 4 | 13 | 0 | 0 | 0 |
| 5 | 13 | 0 | 0 | 0 |

All 13 tests in the class pass on five consecutive fresh runs, including `forgettingTheFamilyThatIsRingingEndsItsCall`.

## Risks and unproven paths

- The flake is timing-dependent on CI load, so five local passes show stability but can't prove the original CI failure mode is gone with certainty; the fix follows the established neighbour pattern for the identical condition, which is the strongest local evidence available.
- Only the single named test class was run, as the brief directed; the full `:app:testDebugUnitTest` suite was not run.
