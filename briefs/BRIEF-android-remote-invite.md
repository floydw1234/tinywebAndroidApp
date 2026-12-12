# Brief: Android remote invite (mirror iOS)
Backlog: android-remote-invite (audit P0 #5-6), depends on cf-remote-intro-build (server proven 42/42, iOS merged).
GOAL: Android gains the full remote-invite flow iOS already has: founder creates invite (link + 3 words), checks status, cancels; household remote-add settings; a joiner redeems a link + words and is enrolled automatically.
REFERENCE: read the iOS implementation first (spark mirror of tinywebIosApp — find it under ~/, likely ~/tinywebIosApp) and mirror its screens, wording and request shapes. Server ground truth: ~/TinyWebC rust-port api.rs parser.
ROUTES (copy exact field shapes from api.rs, do not invent):
- POST /enroll/remote-invite (create), GET /enroll/remote-invite (status), POST /enroll/remote-invite/cancel
- POST /enroll/remote-redeem (joiner side)
- GET /family/remote-add, PUT /family/remote-add
RULES: founder-only create/cancel; words never travel in the link; link sealed with key derived from words; 5 wrong word attempts burns the invite (server-side, just surface it); 24h expiry, single use, one outstanding invite.
DELIVER: code + tests in this worktree only, gradle test suites green (force fresh run), APK builds, REPORT.md in worktree root (routes verified vs parser, what is NOT live-proven), commits on branch wt-remoteinvite. NO merge, NO install.
