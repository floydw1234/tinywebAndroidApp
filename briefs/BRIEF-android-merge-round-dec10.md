Android merge round, Dec 10 overnight. Repo: ~/tinyweb-android on spark. Main is afc4835, clean except untracked BRIEF-recorded-line-android.md (leave it).
Merge ONE AT A TIME, in order:
1. feat/android-lobby-ui (3fbe3bf)
2. feat/android-norec-line (f92e300)
After EACH merge: run ./gradlew testDebugUnitTest assembleDebug (foreground, wait to completion). Gate: tests pass and assembleDebug succeeds; if either fails, STOP, do not merge the next branch, do not claim success.
After both merges: run full ./gradlew testDebugUnitTest assembleDebug again, record APK path app/build/outputs/apk/debug/app-debug.apk and its sha256.
Write REPORT-android-merge.md in repo root with: merge commits, test counts/results per run, APK path+sha256, final main HEAD.
Do NOT install on Pixel (parent will do that via Mac adb). Do NOT push unless merges are clean and tests green; if green, push main to origin if a remote exists, and record ls-remote.
Do not delete anything.
