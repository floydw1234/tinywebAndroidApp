# Brief: Android chat media in direct threads (mirror iPhone + bench)

Backlog: chatmedia-android. Work ONLY in ~/wt-chatmedia-android (branch
wt-chatmedia-android, off Android main ea2a4b5 in ~/tinyweb-android).
Mirror the iPhone slice and the bench slice; the BOX is ground truth
where they disagree. Do NOT merge, do NOT push, no simulator/emulator
runs, never touch floyd/prod. No live device proof is possible here —
label it unproven.

## Read first (standing rule: iPhone source first)

1. iPhone slice ~/ios-chatmedia at 3ef2765 "Add chat media to iPhone
   direct threads, mirroring bench record":
   - TinyWeb/Protocol/ChatMedia.swift — DirectMessage, caps, blob
     crypto, wraps, announcement envelope, decodeChatPayload,
     resolveMediaState
   - TinyWeb/Protocol/Messaging.swift — makeDirectMessageWithMedia,
     decodeDirect (mediaRefHex)
   - TinyWeb/Protocol/Client.swift — putBlob, fetchChatBlob,
     getBlobAnnouncements, submitContent, submitMessage,
     getConversation
   - TinyWeb/UI/ChatViews.swift — ChatMediaBubbleView, attach flow
   - TinyWeb/UI/AppModel.swift — sendDirectMedia, resolveChatMedia
   - TinyWebTests/ChatMediaTests.swift — the cases to port
2. Bench slice ~/tw-wt-chatmedia-bench at 98bd1fa
   "bench: chat media attach, announce+PUT upload, inline
   four-state render":
   - client/web-ui/src/utils/chatMedia.js — the canonical record
     shape and pure functions mirrored below
   - client/web-ui/src/utils/chatMedia.test.js — the suite to mirror
   - client/web-ui/src/utils/api.js — submitContentEnvelope, putBlob,
     getBlobBytes (404 is a state), getBlobAnnouncements
   - client/web-ui/src/components/ConversationView.js — attach,
     send order, inline render
3. Box parser ~/TinywebRust/rust/src/api.rs + rust/src/blobs.rs +
   src/proto/content.proto — ROUTES copied verbatim below.

## Record shape (mirror exactly; invent nothing)

- Sealed payload of a media direct message is a `DirectMessage`
  protobuf (content.proto):
  - field 1 `text` (string) — the caption, possibly empty
  - field 2 `media_ref` (bytes) — the 32-byte blob id; as hex it is
    the `/blobs/:id` name (lowercase hex, `blob_id hex` in the task)
  - field 3 `reply_to_timestamp` (uint64) — 0 on the send path
- Blob bytes are `nonce(24) || secretbox ciphertext` under a fresh
  per-blob 32-byte key; `blob_id = SHA256(blobBytes)`.
- Type-165 `BlobAnnouncement` (content.proto fields 1-16) announces
  the blob: direct sends use empty `group_id`/`session_id`,
  `library = false`, one `BlobKeyWrap` per recipient MEMBER
  (`recipient_member_pubkey == recipient_device_pubkey ==` the
  member pubkey, matching the bench single-key shape; the wrap is
  crypto_box under a per-wrap ephemeral key). The record is signed
  by the DEVICE key over TWBLOB; the envelope is signed by the same
  key over TWENVELOPE (header sender = actor device, header
  timestamp = record `updated_at`, zero payload nonce, no envelope
  keywraps).
- Send order (bench + iPhone, no reordering): prepare -> encrypt ->
  announce (POST /content/submit, type 165) -> PUT /blobs/:id ->
  POST /messages/submit with the DirectMessage payload above.
- Receive: decrypt the 1:1 payload to bytes, then decode as
  DirectMessage only when it re-encodes byte-identically; anything
  else stays legacy payload text (Android PayloadV2 / plain text).
- Group-thread media is OUT OF SCOPE (bench/iPhone are direct-only).

## ROUTES (copied verbatim from the box parser ~/TinywebRust/rust/src/api.rs)

Route enum (api.rs):

```
    /// `POST /messages/submit` (messagesApi.c)
    SubmitMessage,
    /// `GET /messages/conversation` (userMessagesApi.c)
    Conversation,
    /// `GET /messages/conversations` (userMessagesApi.c)
    Conversations,
    /// `POST /content/submit` (Phase C2, DESIGN.md §5)
    ContentSubmit,
    /// `GET /content/recent` (Phase C2, DESIGN.md §5)
    ContentRecent,
    /// `PUT|GET /blobs/:id` — blob ciphertext transfer (Phase D1).
    Blob { blob_id: String },
```

Dispatch (api.rs `route(path)`):

```
        "/messages/submit" => Route::SubmitMessage,
        "/messages/conversation" => Route::Conversation,
        "/messages/conversations" => Route::Conversations,
        "/content/submit" => Route::ContentSubmit,
        "/content/recent" => Route::ContentRecent,
```

```
            if let Some(rest) = path.strip_prefix("/blobs/") {
                if !rest.is_empty() && !rest.contains('/') {
                    return Route::Blob {
                        blob_id: rest.to_string(),
                    };
                }
            }
```

Blob dispatch (api.rs):

```
        Route::Blob { blob_id } => match request.method.as_str() {
            "PUT" => handle_blob_put(state, request, &blob_id),
            "GET" => handle_blob_get(state, request, &blob_id),
```

Announce type 165 (blobs.rs; handled in api.rs `handle_content_submit`):

```
pub const CONTENT_BLOB_ANNOUNCEMENT: u32 = 165;
/// Domain separator for the blob signing digest.
pub const BLOB_DOMAIN: &[u8] = b"TWBLOB\0";
```

```
/// - 165 (`CONTENT_BLOB_ANNOUNCEMENT`): a blob announcement
///   version, verified in full by
///   [`crate::blobs::verify_blob_envelope`]; the requester
///   must be the record's acting member. The stored envelope
///   is folded into the blobs projection before replying,
///   and a tombstone sweeps the blob's bytes. (Signed but
///   not encrypted, like events/reactions/locations; the
///   blob bytes themselves move via `PUT /blobs/:id`.)
```

```
            crate::blobs::CONTENT_BLOB_ANNOUNCEMENT => {
```

`PUT /blobs/:id` (api.rs `handle_blob_put`, verbatim contract):

```
/// `PUT /blobs/:id` — upload one blob's ciphertext. The id
/// is the SHA-256 of the ciphertext: the node recomputes it,
/// checks the length against the signed announcement, and
/// refuses (logged) a hash mismatch, a size mismatch, an
/// oversize body, an unknown/tombstoned announcement, or a
/// collision with different existing bytes. Re-uploading
/// identical bytes is idempotent. The node never inspects
/// the bytes beyond hashing them.
```

`GET /blobs/:id` (api.rs `handle_blob_get`, verbatim contract):

```
/// `GET /blobs/:id` — download one blob's ciphertext.
/// Enrolled members only; an unknown (or tombstoned, or
/// announced-but-never-uploaded) id is a 404. Possession of
/// a key wrap is the decryption gate, exactly as with
/// messages: the node cannot tell whether the caller can
/// decrypt, and does not try.
```

`POST /messages/submit` (api.rs `handle_submit_message`, verbatim):

```
/// `POST /messages/submit`: signed `Message` protobuf, requester
/// must be the sender, sender/recipients must be registered.
```

`GET /messages/conversation` (api.rs `handle_get_conversation`;
C fixes the limit at 100 and never parses `limit`):

```
    let (Some(user), Some(with)) = (
        query_pubkey(request, "user"),
        query_pubkey(request, "with"),
```

Exact fields (src/proto/content.proto, verbatim):

```
message DirectMessage {
  string text = 1;
  bytes media_ref = 2;             // Optional reference id or small blob
  uint64 reply_to_timestamp = 3;  // Optional: reference to message being replied to
}
```

```
message BlobKeyWrap {
  bytes recipient_member_pubkey = 1; // 32 bytes Ed25519
  bytes recipient_device_pubkey = 2; // 32 bytes Ed25519 (wrap target)
  bytes ephemeral_pubkey = 3;        // 32 bytes, per-wrap ephemeral
  bytes key_nonce = 4;               // 24 bytes nonce for the key box
  bytes wrapped_key = 5;             // Sealed blob key + MAC (48 bytes)
}
```

```
message BlobAnnouncement {
  bytes blob_id = 1;               // 32 bytes: SHA-256 of the ciphertext
  uint64 size = 2;                 // Ciphertext size in bytes
  string kind = 3;                 // "photo" | "video" | "file" (coarse class, not a format)
  string filename = 4;             // Original filename (metadata; may be empty)
  bytes sender_member_pubkey = 5;  // 32 bytes: member who sent the blob
  bytes sender_device_pubkey = 6;  // 32 bytes: device that sent it
  uint64 created_at = 7;           // Seconds since epoch
  uint64 updated_at = 8;           // Seconds since epoch; the version clock
  bool deleted = 9;                // Tombstone: this version deletes the blob
  bytes group_id = 10;             // 16 bytes conversation id, or empty
  bytes session_id = 11;           // 16 bytes sender-session id, or empty
  repeated BlobKeyWrap key_wraps = 12; // Per-device blob-key wraps (empty in session mode)
  bytes signature = 13;            // 64 bytes Ed25519, by the actor device key
  bytes actor_member_pubkey = 14;  // 32 bytes: member issuing this version
  bytes actor_device_pubkey = 15;  // 32 bytes: that member's device (signer)
  bool library = 16;               // Watch library media: raw file bytes, no key wraps
}
```

Caps (blobs.rs + bench/iOS): photo ciphertext 10 MiB
(`MAX_CHAT_PHOTO_BYTES = 10 * 1024 * 1024`), video ciphertext
50 MiB; the box applies the chat cap only to live non-library
announcements that name a conversation (`group_id` non-empty) and
always applies the 2 GiB blob cap. Clients enforce the chat caps
before sending regardless (see Scope).

## Scope (Android)

1. Wire (wire/src/main/kotlin/win/tinyweb/wire/ChatMedia.kt):
   port bench chatMedia.js / iOS ChatMedia.swift exactly —
   DirectMessage (fields 1-3), caps (10 MiB photo / 50 MiB video /
   60 s video), validate + ciphertext-cap checks with visible
   reasons, encryptBlob/decryptBlob (nonce||secretbox,
   blob_id=SHA256), wrapBlobKey/unwrapBlobKey per member,
   buildAnnouncementEnvelope (type 165, TWBLOB + TWENVELOPE),
   decodeChatPayload (byte-identical re-encode gate),
   resolveMediaState + labels for the four states.
   Reuse BlobAnnouncement/BlobKeyWrap (Watch.kt), Digests.blobDigest,
   PayloadCrypto, Crypto — do not duplicate them.
2. Chat (wire/.../Chat.kt): buildDirectMessageWithMedia +
   byte-level decrypt/decode for direct threads (legacy text and
   PayloadV2 keep working unchanged).
3. NodeClient (wire/.../NodeClient.kt): status-aware chat blob
   fetch (404 = pending, never thrown; SHA-256 verified on 200)
   and blob-announcement listing (type 165 via GET /content/recent,
   newest version per blob id). Every new blob path goes through
   the pinned transport: reuse putBlob (NodeTlsPin.apply, the
   merged wt-tlspin pattern) for PUT and openConnection /
   NodeTlsPin for GET — never a plain unpinned connection.
4. App: AppViewModel sendDirectMedia + resolveChatMedia mirroring
   iOS (prepare photos like the photo wall via PhotoWallImagePrep,
   duration-check videos, wrap to partner + self, announce -> PUT
   -> message, visible refusal sends nothing); UiState/ChatLine
   carry mediaRefHex + per-blob resolution; MainActivity
   ChatScreen renders inline (photo image / video player) with
   the four bench states ready/pending/removed/decrypt-failed
   (pending shows "Media not yet available on this box — tap
   Retry." with a Retry action). Direct threads only.
5. Tests: mirror chatMedia.test.js / ChatMediaTests.swift in
   wire tests, cover the app decode/send-state helpers in app
   tests. Run the wire + app suites and assembleDebug; report
   exact counts.
