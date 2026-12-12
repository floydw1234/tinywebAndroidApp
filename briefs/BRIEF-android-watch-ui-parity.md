# Brief — Android Watch UI parity (mirror iPhone WatchViews)

Backlog: android-watch-ui-parity (p2). William, Dec 11: Android Watch "looks way worse" than iPhone. The crash fix (wt-watchcrash) is merged to Android main — base this work on current main.

## Rules
- FIRST read the iPhone source: ~/tinywebIosApp WatchViews (Watch player + library/TV screens) on spark's iOS mirror. Mirror layout, room contents, and wording (standing Android-parity rule). Do not design from memory or docs alone.
- Presentation/layout only: do NOT change any wire shape, record field, digest, or route. If a UI element needs data Android doesn't fetch yet, note it in REPORT.md instead of changing the wire.
- Keep the merged crash guards (launchTvAction, seek-thumb clamp) intact.
- Regression: full gradle suites (:wire:test :app:testDebugUnitTest) + :app:assembleDebug, foreground only; update/add UI tests where the existing test style allows.
- Write REPORT.md in the worktree root: screen-by-screen iPhone-vs-Android mapping, exact test counts, what is NOT live-proven (no install, no device proof).
- Do NOT merge, do NOT install. Branch: wt-watchui from Android main.
