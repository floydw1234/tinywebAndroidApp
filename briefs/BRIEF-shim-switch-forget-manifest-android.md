# Brief: One per-family state manifest owns switch + forget clearing (shim-switch-forget-manifest, Android slice; shim audit CB-4/CS-7/T6/T9)

Audit CS-7/T6 (dispatch summary, verified against current code Dec 16, 2026):
`UiState.clearedForFamilySwitch` (SettingsScoping.kt:131) resets only the
Settings/Front Door subset. Verified omissions in current code: all
`monitoring*` fields (AppViewModel.kt:303-324), TV/watch fields
(`tvState`, `couchSeats`, `couchChat`, `tv*`, `watchItems`,
`watchProgress`, `posters`, AppViewModel.kt:238-251), game fields
(`games`, `openGameIdHex`, `gameChat`, `gameError`, :282-285), chat-media
fields (`chatMediaByBlob/Images/VideoUris`, `isSendingChatMedia`,
:338-341), plus `badges` (:189), `events`, `chatTitle/ChatContext/
chatPartner/chatGroup/bedroomMember`, `missedNotes`/`voiceNoteOffer`,
call/group-call/lobby projection fields, street fields, and
`neighborhoodMembers/cachedClanConfig`. `switchFamily` papers over only
`call`/`callError` at its own call site (AppViewModel.kt:6244-6247).
Audit CB-4: `forgetFamily` (AppViewModel.kt:6192) does not call
`clearedForFamilySwitch` at all; forgetting the active family leaves the
forgotten family's whole UiState projection in place except
`families/activeFamily/missedCalls/screen/pairingCode`. Audit T9 / CS-7:
caches keyed without a family owner — Crazy Eights salts in global
`eights` prefs as `salt.<gameId>` (:4074-4090), battleship salt+fleet in
global `battleship` prefs as `salt./fleet.<gameId>` (:4202-4224),
in-memory `chatMediaCache` keyed by blob id only (:4589), single-entry
TURN cache with no owner (:2620), decrypted chat-media files
`chatmedia-<blobId>.<ext>` in cacheDir (:4793); game salts/fleets survive
`resetAll` (:6287, which clears only FamilyStore), and forget never
erases the forgotten family's `photos.seen.v1.<familyId>` marker
(prefs already family-keyed at :1827, never erased).

## Hierarchy fit / ownership

One declared per-family state manifest is the single list of what a
family owns. `FamilyStateManifest` (new file) is its one owner:
switch and forget both clear exactly that manifest through it — no
per-call-site clear lists (today there are three: the
`clearedForFamilySwitch` copy list, `switchFamily`'s extra
`.copy(call=...)`, and `forgetFamily`'s minimal copy; `resetAll` has a
fourth teardown list). Every `UiState` field is classified in the
manifest exactly once: per-family projection (reset to its `UiState`
default whenever the active family changes or the active family is
forgotten), re-derived from the target `Family` record (pairing code,
parent invite, household name, missed-call notes, node URL), or global
device state (declared keepers: the families list itself, the
store-fatal gate, and the pre-join scanner/remote-join flow which has
no family owner yet). Durable per-family stores are declared with
owner-keyed names the manifest builds and erases: game secrets
(Crazy Eights salt; battleship salt+fleet) move from global
`salt./fleet.<gameId>` keys to `<kind>.<familyId>.<gameId>` keys;
`photos.seen.v1.<familyId>` was already owner-keyed and gains the
missing erase. In-memory caches gain owners: TURN credentials are
cached per family id, decrypted chat-media bytes and files are keyed
by family id + blob id. Lying still-in-scope owners keep their jobs:
`FamilyStore` stays the single writer of the persisted `Family`
record (forget removes the record through the existing `persist()`);
`PushRegistrar.unregister` stays the push owner (already called on
forget/reset). Engine teardown that is not a state list (stopping
pollers, ending call machines, closing WebRTC engines) stays at the
ViewModel call sites that already do it; the manifest owns the state
lists those sites used to copy by hand. `LobbySession` captures the
identity/client it joined with so its leave record always goes to the
box it joined, even when a switch lands first; its cached ICE servers
die with the session.

Legacy (pre-manifest) game-secret keys: reads adopt a legacy
`salt.<gameId>` / `fleet.<gameId>` value by copying it to the
owner-keyed name and deleting the legacy key (one-way, writes only go
to the new format) so in-flight games keep their committed salt;
`resetAll` clears the whole prefs files including any un-adopted
legacy keys. No other fallback: a missing owner-keyed secret is
missing, exactly as today.

## Task

1. Add `FamilyStateManifest` as above, covering at minimum:
   monitoring, TV/watch, games including salts, chat media, TURN
   cache, badges, game secrets (incl. battleship fleets).
2. Route `clearedForFamilySwitch` (now a one-line delegate to the
   manifest, same signature) and `forgetFamily` through the manifest:
   forget-active clears the UiState projection through the manifest;
   forget of any family erases that family's durable manifest state
   (game secrets, photo-seen marker, family-keyed TURN + chat-media
   cache/files); forget-inactive leaves the active family's
   projection untouched except families-list/index bookkeeping.
   `switchFamily` drops its private `.copy(call=...)` chain (manifest
   owns `call` now). `resetAll` clears all manifest durable state.
3. Tests: seed every UiState field and prove the manifest resets each
   per-family field, re-derives record fields, and keeps declared
   global fields; prove prefs/chat-media/TURN key building and
   per-family erase; source-probe that switch + forget route through
   the manifest and no per-call-site UiState clear list remains.
4. Preserve all wire shapes and happy-path behavior (see ROUTES).

No shortcuts per the rule in the dispatch prompt: no special-case
clear lists at call sites, no cross-family cache borrowing, no second
writer/format for game secrets (one-way legacy adoption deletes the
old key), no silent fallback when a secret is absent.

## ROUTES (copied from the box parser before coding; no wire change)

Source: `~/TinywebRust/rust/src/api.rs` `route()` (line 1038) and the
methods table (lines 1227-1246) + dispatch (lines 4175-4260), read
Dec 16, 2026. Only routes whose response data the manifest caches are
listed. Verdict: **no wire change** — this slice changes only local
clearing/keying on Android; no request/response field, method, or
route is added or altered, and `wire/` is untouched.

Box parser rows (verbatim) for covered data:

- `"/family/visibility" => Route::FamilyVisibility` — `GET, PUT, OPTIONS`
  (`handle_family_visibility_get/put`). Caches `familyVisibility*` UiState.
- `"/monitoring/conversations" => Route::MonitoringConversations`,
  `"/monitoring/thread" => Route::MonitoringThread`,
  `"/monitoring/messages" => Route::MonitoringMessages`,
  `"/monitoring/flags" => Route::MonitoringFlags` — all `GET, OPTIONS`.
  Cache the `monitoring*` UiState fields.
- `"/family/monitoring" => Route::FamilyMonitoring` — `GET, PUT, OPTIONS`.
  Caches `familyMonitoring`.
- `"/watch/items" => Route::WatchItems` (`GET, OPTIONS`),
  `"/watch/items/<id>" => Route::WatchItem` (`DELETE, OPTIONS`),
  `"/watch/progress" => Route::WatchProgress` (`GET, OPTIONS`),
  `"/watch/stream-token" => Route::WatchStreamToken`
  (`POST, OPTIONS`). Cache `watchItems/watchProgress/posters`.
- `"/watch/tv" => Route::WatchTv`, `"/watch/couch" => Route::WatchCouch`,
  `"/watch/chat" => Route::WatchChat` — all `GET, OPTIONS`.
  Cache `tvState/couchSeats/couchChat` and the TV player fields.
- `"/games" => Route::Games`, `"/game-chat" => Route::GameChat` —
  `GET, OPTIONS`. Cache `games/openGameIdHex/gameChat`.
  Game moves/commitments/reveals ride `POST /content/submit`
  (`Route::ContentSubmit`); salts and fleets are never sent except as
  commitments/reveals inside those records.
- `"/calls/turn-credentials" => Route::CallTurnCredentials` —
  `GET, OPTIONS` (`handle_turn_credentials`). Caches TURN credentials
  in memory only (the cache this brief owner-keys).
- Chat data behind `badges` + chat media: `"/messages/recent"`,
  `"/messages/conversations"`, `"/messages/conversation"`,
  `"/messages/submit"` and blob fetch `GET /blobs/<id>`
  (`Route::Blob`). Badges are computed locally from recent messages +
  per-family `lastEntered` in the `Family` record; chat-media bytes
  are decrypted locally from blobs. No shape change.
- `"/photo-posts" => Route::PhotoPosts`,
  `"/photo-comments" => Route::PhotoComments` — `GET, OPTIONS`
  (already cleared on switch today; manifest keeps them declared,
  plus the local-only `photos.seen` marker erase on forget).

Family switching itself has no route (purely local, as established in
`BRIEF-switcher-android`); forget is local sign-in removal
(`FamilyStore` record drop + push unregister), node-side enrollment
untouched. This brief adds no route.
