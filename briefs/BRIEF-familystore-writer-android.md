# Brief: shim-android-familystore-writer — Android FamilyStore: single-writer queue + field codec hardening (Dec 15 shim audit)

Slice tag (this worktree): `familystore-writer`. Builds on `main`'s current shape in
`wt-familystore-writer`. Two defects from the Dec 15 shim audit:

1. **Concurrent independent writers.** `FamilyStore.saveAll` is public and every caller
   encrypts and `apply()`s on its own thread through its own `FamilyStore` instance
   (`AppViewModel.persist`, `LocationPublisher.onFix`/`publishTombstone`, ad-hoc instances
   in services). Two racing saves can land out of order (older snapshot applied last wins),
   and a read-modify-write caller can clobber a newer record saved in between.
2. **Silent codec damage.** `FamilyLineCodec.decode` drops families (`mapNotNull` on a
   null reject), drops malformed map entries, and defaults malformed numbers/booleans
   (`toLongOrNull() ?: 0`, `!= "0"`, `"1"` checks) instead of rejecting the line.
   `MissedCallNotesCodec.decode` likewise skips malformed entries. Corruption presents
   as a smaller, defaulted record — never as an error.

## Hierarchy and ownership

- **Sole owner of the persisted family record: `FamilyStore`.** The encrypted
  `tinyweb_families` SharedPreferences blob (one Keystore AES-GCM key, `tinyweb_identity_key`)
  is the only persisted form of the family list. `IdentityStore` is legacy: read once to
  migrate a K1 identity into the family record, then never a second format for the record.
  No other component persists family state, and no other component parses or joins the
  persisted lines.
- **One writer queue serializes every save.** A single process-wide writer queue owned by
  `FamilyStore` is the only path that encrypts and writes the blob. Every mutation —
  `AppViewModel.persist`, location publish stamps, the legacy migration, and `clear()` —
  funnels through it FIFO on one writer thread. There is no public direct-save entry point
  left for callers to bypass it with. `loadAll()` barriers on the queue first
  (read-your-writes: a publisher that loads fresh state must see every previously
  enqueued save), and a failed queued write rethrows at that barrier instead of being
  swallowed by the executor.
- **The field codec has one owner for encode and decode: `FamilyLineCodec`.** Encode and
  decode live in the same object and enforce the same contract from both sides: encode
  never emits a line decode would reject, and decode never returns a partial or
  silently-defaulted `Family` for a present-but-malformed field. `MissedCallNotesCodec`
  is the single subordinate owner of field 22's sub-format, held to the same rule.
- **Legacy tolerance is bounded to absence, not malformation.** Lines written before a
  trailing field existed load with that field's documented default (fields 10–27 absent).
  A field that is present must be well-formed; present-but-malformed rejects the line.

### Codec contract

- `decode(line): Family?` — null means reject the whole line. Never a partial family,
  never a defaulted field for a present-but-malformed value. Blank is valid only where
  the encoder itself writes blank (nullable fields, empty maps, absent lat/lon, and the
  legacy blank kind slot); anywhere else a present-but-blank or unparseable numeric,
  boolean, enum mode, hex key, base64 text entry, or missed-call entry rejects.
- `encode(family): String` — throws `FamilyCodecException` (an `IllegalArgumentException`)
  on any value that cannot round-trip: separator characters (`|`, newline, `,`, `=` where
  they are delimiters) in free-text or map keys, non-finite coordinates, negative stamps,
  an unknown location mode, or an empty identity key field. The writer therefore fails
  loud instead of persisting a line its own reader would reject.
- `FamilyStore.loadAll()` — a rejected line fails the whole load with
  `FamilyCodecException`; no family is dropped. Callers must not catch that and write
  over the unreadable store: `persist()` aborts its save, background readers log and
  skip. (Blocking-UI surfacing of an unreadable store is the fatal-visible slice's job;
  see overlap below. This slice owns the queue and the codec, not that UI.)

## ROUTES

No server or wire route changes. Verified read-only against
`~/TinywebRust/rust/src/api.rs` (this slice touches no server or `wire` code): the
family routes remain `GET|PUT /family/remote-add`, `GET|POST|DELETE /family/parent-links`,
`GET|POST /family/roles`, `GET|PUT /family/visibility`, `GET|PUT /family/monitoring`,
`GET|PUT /family/box-capabilities`, `POST /family/remove`. The persisted record below is
device-local storage only; none of its fields are a wire route.

Family-record fields exactly as `FamilyLineCodec` defines them today — one line per
family, fields joined by `|`, 28 fields when fully written (indices 0–27):

| Index | Field | Encoding |
|---|---|---|
| 0 | `identity.memberPubkey` | hex |
| 1 | `identity.memberSecret` | hex |
| 2 | `identity.devicePubkey` | hex |
| 3 | `identity.deviceSecret` | hex |
| 4 | `identity.displayName` | free text (no `\|`/newline) |
| 5 | `identity.deviceLabel` | free text (no `\|`/newline) |
| 6 | `identity.enrolled` | `0` or `1` |
| 7 | `identity.nodeBaseUrl` | free text (no `\|`/newline; blank allowed) |
| 8 | `recoverySecretHex` | free text; blank = null |
| 9 | `lastEntered` | `key=long,...`; blank = empty map |
| 10 | `ownTexts` | `key=base64(utf8),...`; blank = empty map |
| 11 | `pairingCode` | free text; blank = null |
| 12 | `pairingCertHex` | hex-ish free text; blank = null |
| 13 | `locationMode` | `off` \| `while_using` \| `always` |
| 14 | `locationPrecise` | `0` or `1` |
| 15 | `locationStamp` | long ≥ 0 |
| 16 | `locLastLat` | finite double; blank = null |
| 17 | `locLastLon` | finite double; blank = null |
| 18 | `locLastPublishedAt` | long ≥ 0 |
| 19 | `watchStamp` | long ≥ 0 |
| 20 | `parentInviteId` | free text; blank = null |
| 21 | `parentInviteCreatedAt` | long ≥ 0 |
| 22 | `missedCalls` | `MissedCallNotesCodec` sub-format; blank = empty map |
| 23 | `tlsCertSha256` | free text; blank = null |
| 24 | `hasJoinedLobbyOnce` | `0` or `1` |
| 25 | `dismissedAnnouncementId` | free text; blank = null |
| 26 | `kind` | `home` \| `hosted` \| `clan`; absent/blank legacy = `home` |
| 27 | `householdName` | free text; blank = null |

## Overlap with `wt-familystore-android` (named, not merged)

The unmerged branch `wt-familystore-android` (`~/wt-familystore-android`, commits
`0cb25c1` brief + `426bd48` "Block visibly when the family store cannot be opened",
fatal-visible slice) touches the same store: `FamilyStore.kt`,
`MissedCallNotesCodec.kt`, `IdentityStore.kt`, plus `AppViewModel.kt`,
`LocationService.kt`, `LocationSharing.kt`, `PushRegistrar.kt`,
`TinyWebMessagingService.kt`, `MainActivity.kt`. Its approach: `decode` throws
`FamilyStoreOpenException` and the UI blocks visibly on an unreadable store.

This slice builds on `main`'s shape only — it does **not** merge or cherry-pick that
branch. Where the two models differ, merging later must reconcile: decode's
reject signal (nullable return here vs throwing there), the exception type/name, and
who owns the unreadable-store UI. This slice's writer queue and codec strictness are
compatible with that UI landing on top; the fatal-visible branch has no writer queue,
so its saves would still race until this queue is in.

## Scope / non-goals

- In scope: `FamilyStore.kt` (codec + writer queue), `MissedCallNotesCodec.kt`,
  and the write/read call sites that must funnel or handle rejection
  (`AppViewModel.persist` + init load, `LocationSharing` publisher saves,
  `LocationService` loads).
- Out of scope: server/`wire` routes, on-disk format version bump (28-field lines stay
  byte-compatible for valid records), new blocking-error UI (fatal-visible slice),
  `IdentityStore` format (legacy migration source only).
- No shortcuts: no second writer or second format, no per-caller special cases, no
  silent fallback that overwrites an unreadable store. If a valid existing record
  would be rejected, the codec contract above is wrong and gets fixed — not waived
  per caller.

## Verification

Fresh foreground run: `./gradlew :wire:test :app:testDebugUnitTest` and
`./gradlew :app:assembleDebug`, with exact test counts in the report. New durable
tests cover the queue (FIFO serialization, flush/read-your-writes, failure surfacing)
and the codec (each malformed-field class rejects; legacy absent trailing fields
still load; encode rejects unencodable values; valid records round-trip unchanged).
