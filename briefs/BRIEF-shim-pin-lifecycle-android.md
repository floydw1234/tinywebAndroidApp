# Brief: TLS pin lifecycle — verified rotation writes back from traffic (shim-pin-lifecycle, Android slice, audit CS-1/S8)

Audit: shim-audit-2026-12-15.md CS-1 ("Android stores TLS pins but never
writes back from traffic"). The audit file named in the dispatch
(`~/workspace/tinywebrust/shim-audit-2026-12-15.md`) is not reachable on
this host; the same finding is on disk as S8 in
`~/worker-logs/audit-android.md:94-98`, and every evidence line below was
re-derived from current code on branch `wt-pinlife-android`. Line numbers
have shifted since the audit; the structure matches exactly.

## Job

When a connection succeeds against a rotated-but-verifiable pin through
the existing trust path, write the new pin back through the pin owner so
the stored pin tracks verified rotation. A mismatch that does not verify
still refuses — never fail open.

"Rotated-but-verifiable" means precisely the existing trust path's
verifiable case: the handshake passed system trust for the exact peer
hostname (`NodeTlsPin.evaluatePin` ACCEPT via `systemTrustPassed`,
NodeTlsPin.kt:54-66) while the presented leaf fingerprint differs from
the stored pin (public-cert rotation, e.g. the hosted edge cert turns
over). On the direct self-signed route a rotated pin does **not** verify
(`evaluatePin` REJECT_MISMATCH when system trust fails, and
`PinningTrustManager.checkServerTrusted` throws, NodeTlsPin.kt:139-166) —
that refusal stays. Re-learning a self-signed cert from traffic would
make the pin meaningless; direct-route rotation still requires the
existing setup/founding learn path.

## Hierarchy fit / ownership (who owns the state this touches)

- **The per-family pin record has one owner: the existing pin store.**
  The pin is `Family.tlsCertSha256` (FamilyStore.kt:98), one field
  (index 23) of the per-family record owned by `FamilyLineCodec`
  (encode FamilyStore.kt:221, decode :261) and persisted only through
  `FamilyStore`'s single FIFO writer queue (`FamilyWriteQueue`,
  FamilyStore.kt:136-177; `enqueueSave` :444-447). Verified rotation
  updates that one record through that owner — `AppViewModel.persist()`
  (AppViewModel.kt:815-841), the same single writer every other family
  field uses. **No second pin cache**: no in-memory pin map, no separate
  preferences file, no per-client-instance pin store that outlives the
  request.
- **The pure trust/rotation rule has one owner: wire `NodeTlsPin`.**
  `evaluatePin`, `pinAfterReply`, `learnedSetupPin`, and
  `pinAfterTlsResponse` (NodeTlsPin.kt:54-101) decide every pin
  transition. The fix changes the rule in that one place; `NodeClient`
  and `AppViewModel` add no copy of it.
- **Per-connection observation has one owner: `NodeClient`.** Each
  handshake's observed leaf and system-trust result are recorded by the
  pinning trust manager and copied to `NodeClient.lastObservedTlsCertSha256`
  / `lastSystemTrustPassed` (NodeClient.kt:114-119, recorded in all three
  connection paths: `openConnection` :181-186, `putBlob` :1175-1180,
  `rangedBlobGet` :1261-1266). The client surfaces a verified-rotation
  candidate computed through `NodeTlsPin`; it persists nothing itself
  (wire stays pure JVM, no store access).
- **Write-back has one owner: `AppViewModel`.** `client(fam)`
  (AppViewModel.kt:807-813) mints a fresh `NodeClient` per call (~120
  `client()` call sites) carrying that family's stored pin. Steady-state
  traffic discards the client, so the observed pin dies with the request
  (audit S8). The fix wires the client's verified-rotation callback, at
  that one construction site, to update the matching family record by id
  in `UiState` and persist through `persist()` — the existing single
  writer. Background readers (`PushRegistrar`, `TinyWebMessagingService`,
  `LocationSharing`) construct clients from a `loadAll()` snapshot and
  never write pins today; they stay readers for the pin. A rotation they
  verify is re-verified (and written back) by the next foreground
  traffic, and a stale stored pin never blocks a system-trusted route
  (`evaluatePin` ACCEPT). Giving each background site its own
  load-map-save copy would be a second writer for the same record —
  explicitly out.
- Learning a pin where none exists stays at setup/founding only
  (`learnedSetupPin`: presented leaf wins over the published
  `tls_cert_sha256`; used by founder setup, join, remote redeem). Traffic
  write-back covers rotation of an existing stored pin only. The JSON
  reply field `tls_cert_sha256` still never creates or replaces a stored
  pin (`pinAfterReply`, NodeTlsPin.kt:72-73).
- No other format, field, or route shape changes.

## Defect detail (current code, verified Dec 16, 2026)

- Rule layer drops the rotation: `pinAfterTlsResponse`
  (NodeTlsPin.kt:79-97), system-trusted branch, returns the **stale**
  stored pin when `stored != observed` (:90) despite its own comment
  (:76-77, "a stale stored pin must not block learning or persistence").
  `TlsPinTest.publishedObservedMismatchDoesNotFailOnPublicRoute`
  (TlsPinTest.kt:28-37) currently pins that stale result.
- Write-back layer never runs for traffic: `NodeClient.tlsPinFromResponse`
  (NodeClient.kt:128-134) is called for ordinary traffic by nobody.
  Its only callers are setup paths — `AppViewModel.setupFounder`
  (:905, :908, :913), `beginJoin` (:932), remote redeem (:5495) — plus
  internal calls in `nodeInfo()` (NodeClient.kt:683),
  `enrollBegin()` (:736, returned in `BeginResult`), and
  `remoteRedeem()` (:1723, result discarded). All ~120 steady-state
  `client()` call sites discard the client and its observed pin.
- The handshake itself is correct and unchanged: system trust wins;
  unverified mismatch throws `TlsPinException` with the plain-words
  message and `NodeClient` rethrows it in all three paths
  (NodeClient.kt:171-180, :1165-1174, :1251-1260).

## Task

1. Wire rule (`NodeTlsPin`): a system-trusted handshake presenting a
   different valid leaf yields that leaf as the pin to store
   (verified rotation). Unchanged: unverified stored/observed mismatch
   still throws `TlsPinException` (`pinAfterTlsResponse` non-system
   branch and the handshake); missing/invalid observed pin keeps the
   stored pin; the reply's `tls_cert_sha256` never creates or replaces
   a pin by itself.
2. `NodeClient` seam: after a connection exchange completes without a
   TLS refusal, surface the verified-rotation candidate (computed only
   through `NodeTlsPin`) to a callback the owner registers. No callback,
   no write-back; HTTP outcome does not affect the TLS fact. The
   candidate is null unless system trust passed and the observed leaf
   is a valid pin different from the construction pin.
3. `AppViewModel` write-back: `client(fam)` registers the callback for
   a family that has a stored pin, keyed by family id. On verified
   rotation it updates that family's `tlsCertSha256` in `UiState` and
   persists through the existing `persist()` single writer. Repeated
   traffic on one client instance must not re-persist the same pin.
   Setup/founding learn paths keep their current behavior and shapes.
4. Update/add tests: wire rule tests (rotation tracked; same pin no-op;
   unverified mismatch refuses; JSON reply never replaces; missing
   observed keeps stored) and an AppViewModel wiring test in the repo's
   source-assertion style. Run gradle tests + `assembleDebug`
   foreground with exact counts.

Hard rules: no second pin cache/writer/format; no fail-open; no
special-casing one family/route/host; no Mac simulator; never touch
floyd/prod; no merges, no pushes. Report to
`~/worker-logs/pinlife-android-report.md`, marker
`/tmp/pinlife-android.done`, only when verified complete.

## ROUTES (copied from the box parser in ~/TinywebRust/rust/src/api.rs route() — verbatim rows, do not invent)

Every route Android calls rides one of the three pinned connection
paths in `NodeClient` — `openConnection` (NodeClient.kt:136-188),
`putBlob` (:1133-1181), `rangedBlobGet` (:1235-1267) — each installs
`NodeTlsPin.apply` on HTTPS. The routes whose TLS the client pins are
therefore the box routes below. This change alters no route, method,
field, or response shape; the table is copied so the pinned surface is
on record field-by-field.

Route enum anchors (api.rs:800, `pub enum Route`):

```rust
    /// `GET /node/info` — node identity incl. TLS cert pin.
    NodeInfo,
    /// `PUT|GET /blobs/:id` — blob ciphertext transfer (Phase D1).
    Blob { blob_id: String },
```

Path matching, `pub fn route(path: &str) -> Route` (api.rs:1038),
verbatim:

```rust
pub fn route(path: &str) -> Route {
    match path {
        "/gossip/message" => Route::GossipMessage,
        "/gossip/peers" => Route::GossipPeers,
        "/health" => Route::Health,
        "/node/info" => Route::NodeInfo,
        "/messages/submit" => Route::SubmitMessage,
        "/messages/recent" => Route::RecentMessages,
        "/messages/conversation" => Route::Conversation,
        "/messages/conversations" => Route::Conversations,
        "/users" => Route::Users,
        "/location/update" => Route::LocationUpdate,
        "/auth/login" => Route::Login,
        "/enroll/begin" => Route::EnrollBegin,
        "/enroll/approve" => Route::EnrollApprove,
        "/enroll/status" => Route::EnrollStatus,
        "/enroll/pending" => Route::EnrollPending,
        "/enroll/presence-challenge" => Route::EnrollPresenceChallenge,
        "/enroll/backup-approve" => Route::EnrollBackupApprove,
        "/enroll/remote-invite" => Route::EnrollRemoteInvite,
        "/enroll/remote-invite/cancel" => Route::EnrollRemoteInviteCancel,
        "/enroll/remote-redeem" => Route::EnrollRemoteRedeem,
        "/family/remote-add" => Route::FamilyRemoteAdd,
        "/neighborhood/organizer" => Route::NeighborhoodOrganizer,
        "/members/backup-key" => Route::MembersBackupKey,
        "/setup/founder" => Route::SetupFounder,
        "/setup/status" => Route::SetupStatus,
        "/groups" => Route::Groups,
        "/content/submit" => Route::ContentSubmit,
        "/content/recent" => Route::ContentRecent,
        "/devices" => Route::Devices,
        "/devices/revoke" => Route::RevokeDevice,
        "/household/devices" => Route::HouseholdDevices,
        "/events" => Route::Events,
        "/reactions" => Route::Reactions,
        "/locations" => Route::Locations,
        "/household/config" => Route::HouseholdConfig,
        "/family/parent-links" => Route::FamilyParentLinks,
        "/family/roles" => Route::FamilyRoles,
        "/family/visibility" => Route::FamilyVisibility,
        "/monitoring/conversations" => Route::MonitoringConversations,
        "/monitoring/thread" => Route::MonitoringThread,
        "/monitoring/messages" => Route::MonitoringMessages,
        "/monitoring/flags" => Route::MonitoringFlags,
        "/family/monitoring" => Route::FamilyMonitoring,
        "/family/box-capabilities" => Route::FamilyBoxCapabilities,
        "/family/remove" => Route::FamilyRemove,
        "/watch/items" => Route::WatchItems,
        "/watch/progress" => Route::WatchProgress,
        "/watch/stream-token" => Route::WatchStreamToken,
        "/calls/signals" => Route::CallSignals,
        "/calls/turn-credentials" => Route::CallTurnCredentials,
        "/calls/stats" => Route::CallStats,
        "/push/register" => Route::PushRegister,
        "/push/unregister" => Route::PushUnregister,
        "/watch/tv" => Route::WatchTv,
        "/watch/couch" => Route::WatchCouch,
        "/watch/chat" => Route::WatchChat,
        "/missed-notes" => Route::MissedNotes,
        "/games" => Route::Games,
        "/game-chat" => Route::GameChat,
        "/photo-comments" => Route::PhotoComments,
        "/photo-posts" => Route::PhotoPosts,
        "/events/rsvps" => Route::EventRsvps,
        "/lobby/presence" => Route::LobbyPresence,
        "/lobby/signals" => Route::LobbySignals,
        "/announcements" => Route::Announcements,
        "/chores" => Route::Chores,
        "/sync/fingerprint" => Route::SyncFingerprint,
        "/sync/checkin" => Route::SyncCheckin,
        "/sync/digests" => Route::SyncDigests,
        "/sync/pull" => Route::SyncPull,
        "/sync/blob-fingerprint" => Route::SyncBlobFingerprint,
        "/sync/blob-ids" => Route::SyncBlobIds,
        "/sync/blob" => Route::SyncBlob,
        "/sync/status" => Route::SyncStatus,
        "/sync/peers" => Route::SyncPeers,
        "/sync/roster" => Route::SyncRoster,
        "/sync/pair/request" => Route::SyncPairRequest,
        "/sync/pair/pending" => Route::SyncPairPending,
        "/sync/pair/approve" => Route::SyncPairApprove,
        "/sync/pair/deny" => Route::SyncPairDeny,
        "/sync/pair/status" => Route::SyncPairStatus,
        "/sync/message-digests" => Route::SyncMessageDigests,
        "/sync/message-pull" => Route::SyncMessagePull,
        "/neighborhood/members" => Route::NeighborhoodMembers,
        "/neighborhood/admit" => Route::NeighborhoodAdmit,
        "/neighborhood/accept" => Route::NeighborhoodAccept,
        "/neighborhood/found" => Route::NeighborhoodFound,
        "/neighborhood/clan" => Route::NeighborhoodClan,
        "/neighborhood/remove" => Route::NeighborhoodRemove,
        "/neighborhood/withdraw" => Route::NeighborhoodWithdraw,
        "/neighborhood/decline" => Route::NeighborhoodDecline,
        "/neighborhood/invite" => Route::NeighborhoodInvite,
        "/neighborhood/roster" => Route::NeighborhoodRoster,
        "/neighborhood/visit/knock" => Route::NeighborhoodVisitKnock,
        "/neighborhood/visit/admit" => Route::NeighborhoodVisitAdmit,
        "/neighborhood/visit/deny" => Route::NeighborhoodVisitDeny,
        "/neighborhood/visit/leave" => Route::NeighborhoodVisitLeave,
        "/neighborhood/visit/revoke" => Route::NeighborhoodVisitRevoke,
        "/neighborhood/visits" => Route::NeighborhoodVisits,
        "/frontdoor/inbox/deliver" => Route::FrontdoorDeliver,
        "/frontdoor/inbox/redeem" => Route::FrontdoorRedeem,
        "/frontdoor/inbox" => Route::FrontdoorInbox,
        "/frontdoor/inbox/accept" => Route::FrontdoorAccept,
        "/frontdoor/inbox/decline" => Route::FrontdoorDecline,
        "/frontdoor/inbox/declined" => Route::FrontdoorDeclined,
        _ => {
            if let Some(rest) = path.strip_prefix("/blobs/") {
                if !rest.is_empty() && !rest.contains('/') {
                    return Route::Blob {
                        blob_id: rest.to_string(),
                    };
                }
            }
            if let Some(rest) = path.strip_prefix("/events/") {
                if !rest.is_empty() && !rest.contains('/') {
                    return Route::Event {
                        event_id: rest.to_string(),
                    };
                }
            }
            if let Some(rest) = path.strip_prefix("/watch/items/") {
                if !rest.is_empty() && !rest.contains('/') {
                    return Route::WatchItem {
                        item_id: rest.to_string(),
                    };
                }
            }
            if let Some(rest) = path.strip_prefix("/groups/") {
                let parts: Vec<&str> = rest.split('/').collect();
                match parts.as_slice() {
                    [id, "share-recipients"] if !id.is_empty() => {
                        return Route::GroupShareRecipients {
                            group_id: id.to_string(),
                        };
                    }
                    [id, "members"] if !id.is_empty() => {
                        return Route::GroupMembers {
                            group_id: id.to_string(),
                        };
                    }
                    [id, "members", member] if !id.is_empty() && !member.is_empty() => {
                        return Route::GroupMember {
                            group_id: id.to_string(),
                            member: member.to_string(),
                        };
                    }
                    _ => {}
                }
            }
            if let Some(rest) = path.strip_prefix("/location/history/") {
                if !rest.is_empty() && !rest.contains('/') {
                    return Route::LocationHistory {
                        user_id: rest.to_string(),
                    };
                }
            }
            if let Some(rest) = path.strip_prefix("/location/") {
                if !rest.is_empty() && !rest.contains('/') {
                    return Route::Location {
                        user_id: rest.to_string(),
                    };
                }
            }
            Route::NotFound
        }
    }
}
```

Published pin field (unchanged by this brief; the reply pin never
creates/replaces a stored pin — only the verified observed leaf does):

```rust
fn tls_pin_field(state: &ApiState) -> serde_json::Value {
    match &state.tls_cert_sha256 {
        Some(fp) => json!(fp),
        None => serde_json::Value::Null,
    }
}
```

Emitted stamp: `ApiState::with_tls_cert_sha256` (api.rs:1532-1535, "TLS
certificate SHA-256 fingerprint (hex) for API discovery payloads");
`node_info_body` carries `"tls_cert_sha256": tls_pin_field(state)`
(api.rs:1589, route `GET /node/info`); the enroll-begin 200 reply
(api.rs:5580, route `POST /enroll/begin`) and `GET /setup/status`
(api.rs:6739) carry the same field. Android readers:
`NodeClient.nodeInfo()` (wire NodeClient.kt:679-689),
`enrollBegin()` (:719-744), `setupStatus()` (:691-696).
