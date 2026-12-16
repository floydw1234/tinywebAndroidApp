# Brief: Android messaging UI review fixes (wt-msgui review 2026-12-15)
From ~/worker-logs/review-msgui-report.md risks 1 and 3 on wt-msgui c0ec420:
1. openDirectChatByHex silent failure: if conversations() returns a partner not yet in members, the click is a silent no-op. Surface a visible error/banner instead (never fail silently).
2. last_message_preview as UTF-8: proto comment says the preview may be encrypted; UI does toString(UTF_8) which may show garbage. Guard: only render the preview when it decodes as plausible printable UTF-8 text, otherwise show an empty/neutral placeholder.
No server changes, no wire/proto changes. Add/extend unit tests for both guards (pure helper where possible). Run gradle :wire:test :app:test foreground, commit on wt-msgui-fixes.
ROUTES: none changed — verified against ~/TinywebRust/rust/src/api.rs route(): GET /messages/conversations is read-only in this slice; GroupMessage fields 3-4 unchanged.
Report to ~/worker-logs/msgui-fixes-report.md and write /tmp/msgui-fixes.done only when verified complete.
