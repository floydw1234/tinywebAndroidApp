# Brief: fix chat-media decode strictness (Android wire)
Source defect: ~/worker-logs/chatmedia-crossproof-report.md (steps 4 and 9 FAIL).
Bench protobufjs emits reply_to_timestamp=0 explicitly; Kotlin ProtoWriter omits zero
defaults, so the strict re-encode check in Chat.decodeChatPayload/decodeDirect rejects
valid media payloads (isMedia=false). Fix decode so a valid payload is accepted
regardless of explicit-vs-omitted zero default fields, while still rejecting truly
malformed payloads. Add regression tests using byte shapes matching the bench payload
(explicit zero field present) and the Android payload. Run :wire:test and :app:test.
No server changes. Commit on wt-decodefix. Report to ~/worker-logs/decodefix-android-report.md
and write /tmp/decodefix-android.done only when verified complete.
ROUTES (copied from crossproof / box parser api.rs, no new routes):
- POST /messages/submit (direct message with media_ref)
- POST /content/submit type 165 (blob announce)
- GET /blobs/<id>
