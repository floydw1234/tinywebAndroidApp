# Brief: Android Settings/Front Door scoping (mirror iOS wt-settings 856d404)
Mirror the iOS settings-frontdoor-scoping slice (~/ios-settings, brief/spec there) on Android: Settings and Front Door act only on the active family/neighborhood; no cross-family actions leak. Read the iOS diff first, mirror wording/gates. No server/wire changes unless the iOS slice made none - it made none.
ROUTES: none changed - verified against ~/TinywebRust/rust/src/api.rs route() (read-only check).
Run gradle :wire:test :app:test foreground, commit on wt-settings-android. Report to ~/worker-logs/settings-android-report.md and write /tmp/settings-android.done only when verified complete.
