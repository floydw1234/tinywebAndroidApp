# Brief: shim-familystore-fatal-visible — Android slice

If the on-disk `FamilyStore` cannot be opened or parsed (stored ciphertext
present but undecryptable, only half of IV/ciphertext present, or a stored
family line malformed), the app must show a blocking visible error and must
NOT fall back to an in-memory/empty store. Today `FamilyStore.decrypt()`
catches every exception and returns null, `loadAll()` reads that as "fresh
install" (empty list or silent legacy migration miss), short/corrupt lines
are silently dropped by `mapNotNull`, `IdentityStore.load()` swallows the
same failures, and `AppViewModel.persist()` catches `loadAll()` failures as
`emptyList()` before overwriting the disk copy with the in-memory one — a
corrupt store is masked, then destroyed by the next save.

## Hierarchy and ownership

- **Persisted truth:** `FamilyStore` (`tinyweb_families` prefs: `iv` + `ct`,
  AES-256-GCM under the Android Keystore alias `tinyweb_identity_key`, plus
  `active` index) is the sole owner of the on-disk multi-family record. One
  encrypted blob, one writer (`saveAll`), one reader (`loadAll`). Legitimate
  absence is exactly: no `iv` and no `ct` (fresh install, or after the
  explicit user `clear()`), which loads as an empty family list. Anything
  present-but-unreadable — partial IV/ciphertext, bad Base64, AEAD failure,
  malformed family line — throws `FamilyStoreOpenException`; it never looks
  like absence.
- **Legacy single identity:** `IdentityStore` (`tinyweb_identity` prefs,
  same Keystore alias) is read only by `FamilyStore.loadAll()` for one-time
  K1 migration when the family blob is absent. Absent legacy identity =
  fresh install; present-but-unreadable legacy identity is the same fatal
  class and throws the same exception instead of migrating to "no identity".
- **Line format:** `FamilyLineCodec` owns the positional `|`-joined family
  line (28 fields written; trailing fields may be absent in older lines and
  load with defaults). Absent trailing fields stay tolerant; present-but-
  malformed fields (too few fields, bad hex keys, bad Base64 own-texts,
  malformed missed-call entries) fail the open. No line is ever dropped.
- **Visible gate (foreground):** `AppViewModel` owns the consequence.
  `UiState.storeFatalMessage` non-null means the store could not be opened:
  `MainActivity` renders a blocking full-screen error (Retry re-opens the
  store; the only erase path is the existing explicit `resetAll()`),
  `persist()` refuses to write over an unreadable store, and `client()`
  refuses wire use while fatal. No screen, poller, or push registration
  proceeds on an empty/assumed identity.
- **Background readers** (`PushRegistrar`, `TinyWebMessagingService`,
  `LocationService`, `LocationPublisher` in `LocationSharing.kt`) borrow
  `FamilyStore` read-only. On `FamilyStoreOpenException` each logs an error
  and refuses to act (no registration, no wake handling, no location
  publish, no service start/stop decision taken from an assumed-empty
  list); none of them catches the fatal as "zero families".
- **No format change:** same prefs keys, same Keystore alias, same line
  format. A store written by the previous build opens identically; a store
  that fails to open now blocks instead of being silently replaced.

Parity: the iOS `FamilyStore` slice is separate and **not in scope** here;
this worker changes Android only.

## ROUTES

No server or wire HTTP route changes. Verified against the box parser:
`pub fn route(path: &str) -> Route` in `~/TinywebRust/rust/src/api.rs`
(line 1038 ff.) — no `route()` row is added, removed, or altered by this
slice, and no client call site that follows a route changes its request.
This is a local-store open/parse failure gate only.

Client call sites touched:

- `app/.../FamilyStore.kt` (new `FamilyStoreOpenException` + blocking
  message, strict `decrypt()`/`loadAll()`, strict `FamilyLineCodec.decode`)
- `app/.../IdentityStore.kt` — absent-vs-corrupt distinction on load
- `app/.../MissedCallNotesCodec.kt` — malformed entry fails the open
- `app/.../AppViewModel.kt` — `storeFatalMessage` state gate, init/retry
  open, `persist()` merge, `client()` gate, `runWithError` fatal routing
- `app/.../MainActivity.kt` — blocking store-error screen (retry / erase)
- `app/.../PushRegistrar.kt`, `TinyWebMessagingService.kt`,
  `LocationService.kt`, `LocationSharing.kt` — fatal = log + refuse, never
  treated as an empty family list
- `app/src/test/.../FamilyStoreFatalTest.kt` (new)

## Addendum — closing review notes 1 and 2 (MERGE-WITH-NOTES follow-up)

Fresh review verdict MERGE-WITH-NOTES, SHORTCUT CHECK no blockers. Two
non-blocking notes close here at the model level — no new owner, no new
state, no new format, no second writer:

**Note 1 — the one fatal gate stops every background loop.**
`enterStoreFatal` already owns the fatal consequence (it alone sets
`storeFatalMessage`, clears families, and stops the two restore-started
pollers plus the while-using listener through their existing stop owners).
It now also stops, through those same existing owners: the TV poll job
(`stopTvPolling`), the game poll job (`stopGamePolling`), the parent-invite
poll job, the TV auto-off timer (`cancelTvAutoOff`), BLE presence both ways
(`stopJoinerPresence` / `stopParentPresence`, the same unconditional stops
`resetAll` already uses), and the Always location service. Symmetrically,
the TV, game, and parent-invite poll loops — the loops whose generic retry
catches could swallow a fatal thrown by `client()` before the gate was ever
entered — route `FamilyStoreOpenException` to the same gate and break,
exactly as the pending-enrollment and call pollers already do, and no poll
loop starts while the gate is set. One gate, one routing rule, applied
uniformly; no per-loop special case and no loop left ticking inert behind
the blocking screen. Retry success reopens through `restoreFromStore()` as
before, which restarts only the loops that flow owns. State touched stays
owned where it already lives: each job/timer/BLE owner in `AppViewModel`
(and `Ble.kt`'s advertiser/scanner) stops itself; the gate only invokes the
existing stops.

**Note 2 — present-but-malformed line fields fail the open.**
`FamilyLineCodec.decode` already owns line parsing and already wraps every
parse failure as `FamilyStoreOpenException`; strictness now covers the
fields it still silently defaulted or skipped. Absent trailing fields
(index beyond the line) keep exactly the brief's tolerance (defaults, as
pinned by `absentTrailingFieldsStillLoadWithDefaults` and the legacy-line
tests). A field that is present must be in the domain `encode` writes:
timestamps/stamps parse as longs (never empty), latitude/longitude parse as
finite doubles (empty still means null, as `encode` writes it), the
`0`/`1` booleans (enrolled, location-precise, joined-lobby) are exactly
`0` or `1`, every `lastEntered` entry is `key=long` with both halves
present, every `ownTexts` entry is `key=base64` with both halves present,
and a missed-call entry's video flag is `0` or `1`. Anything else throws
through the same `FamilyStoreOpenException` owner — no line dropped, no
field sanitized on the next save. `FamilyKind` stays tolerant by its own
tested contract (`fromWireIsTolerant`, `blankKindFieldLoadsAsHome`):
an absent, blank, or future kind value loads as `HOME`, because that field
was designed forward-compatible when it was added. Free-text fields
(display name, device label, node URL, location mode string) carry no
parse domain and are unchanged. No format change: same 28 fields, same
prefs keys, same Keystore alias; every line written by the previous build
still opens identically, and a line that opens today with a garbage numeric
field now blocks instead of being silently rewritten sanitized.

### ROUTES (addendum)

No server or wire HTTP route is touched. This remains a client-store
change only: `pub fn route(path: &str) -> Route` in
`~/TinywebRust/rust/src/api.rs` (line 1145) has no added, removed, or
altered row, no request/response type changes, and no client call site
changes its request — gated paths only stop earlier (poll jobs cancelled,
BLE advertising/scanning stopped, location service stopped) instead of
ticking behind `client()`'s refusal. Files touched by this addendum:
`AppViewModel.kt` (gate stop list, poll-loop fatal routing, start guards),
`FamilyStore.kt` (`FamilyLineCodec.decode` strict present-field parsing),
`MissedCallNotesCodec.kt` (video-flag domain), and
`FamilyStoreFatalTest.kt` (note 1 + note 2 coverage).

## Addendum — lobby refresh propagates the fatal to the one gate

Follow-up to the notes-fix review (MERGE-WITH-NOTES): the game loop's
lobby step already routes `FamilyStoreOpenException` to the gate, but
`refreshLobbyPresenceSuspending` caught generic `Exception` around its
`client()` call, so a fatal arising inside that refresh was swallowed
(log + `lobbyError`) before it could reach the loop's catch.

**Hierarchy fit and state owner.** `refreshLobbyPresenceSuspending` is
the lobby-refresh owner inside `AppViewModel`; it borrows the gated
`client()` and `lobbySession` and owns only the non-fatal outcome
(`lobbyOccupants` on success, log + `lobbyError` on ordinary failure).
The fatal consequence stays owned solely by the one gate,
`enterStoreFatal` (`UiState.storeFatalMessage`, families cleared);
no new state and no second writer is introduced. The fix applies the
one existing rule at this owner — an internal refresh step never
swallows `FamilyStoreOpenException`; it rethrows before its generic
catch, exactly as the call poll's nested rethrow already does for
group-notes — so the game loop's lobby catch (and the one-shot
`refreshLobbyPresence()` wrapper, which routes the same fatal to the
same gate) becomes live with no per-loop special case and no other
behavior change.

### ROUTES (lobby-fix addendum)

No server or wire HTTP route is touched. `pub fn route` in
`~/TinywebRust/rust/src/api.rs` has no added, removed, or altered row,
and no client request changes — the lobby-presence request itself is
unchanged; only the fatal's propagation inside the client changes so
it reaches the existing gate.
