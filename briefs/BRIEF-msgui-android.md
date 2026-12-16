# Brief: Android messaging UI wiring (conversations route + mediaRef/replyTo)
Backlog android-messaging-gaps: wire layer merged Dec 12 (packet contract-clean),
but the Dec 15 messaging-liveproof found the Android APP UI does not call
conversations() and does not use GroupMessage mediaRef (field 3) / replyTo
(field 4) yet. This slice wires the app UI to the existing wire functions:
conversation list uses conversations(), group message render/send carries
media_ref + reply_to. Mirror the iPhone messaging UI behavior where it exists.
No server changes. Run gradle :wire:test :app:test foreground, commit on wt-msgui.
ROUTES (copied from box parser rust/src/api.rs / proto):
- GET /conversations (TWREQUEST)
- POST /content/submit type for group messages: GroupMessage fields 3 media_ref, 4 reply_to_timestamp
- POST /content/submit group-call note field 10 (already wired; do not regress)
Report to ~/worker-logs/msgui-android-report.md and write /tmp/msgui-android.done only when verified complete.
