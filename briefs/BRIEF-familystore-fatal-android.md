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
