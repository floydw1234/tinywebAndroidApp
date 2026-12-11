# Brief: Remove the photo wall slideshow (Android)
Backlog: remove-photo-wall-slideshow. William, Dec 11, 2026: remove the slideshow from the phone apps — he is not a fan.
SCOPE: remove the auto-rotating slideshow only — the slideshow composable/screen in PhotoWall.kt, its auto-advance/prefetch logic, and every entry point that opens it (Navigation.kt, MainActivity.kt, AppViewModel.kt, any Living Room tile/button).
KEEP: the static photo wall itself (the photo grid and photo viewing) — that is a designed feature and stays. Remove verifiably dead code left behind (unused state, routes, strings) per the remove-dead-code rule.
Update PhotosUiTest and any other tests that covered the slideshow. Fresh gradle run, all suites green, APK builds.
DELIVER: commits on branch wt-noslideshow, REPORT.md in worktree root (what was removed, what remains of the photo wall, test counts). NO merge, NO install.
