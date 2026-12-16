# Brief: lobby poll propagates the store fatal to the one gate

Follow-up to the lobbyfix review packet (verdict MERGE-WITH-NOTES): the
named note is that a `FamilyStoreOpenException` raised inside
`LobbySession.poll`'s signal ingest is still caught by `LobbySession`'s
own generic catch, so the fatal may not reach the one gate.
(`LobbySession.kt` `ingestSignals()` wraps
`clientProvider().getLobbySignals(identity)` in `catch (e: Exception)`.)

## Hierarchy fit and who owns the fatal state

- **Persisted truth:** `FamilyStore` is the sole owner of the on-disk
  multi-family record; `FamilyStoreOpenException` (`FamilyStore.kt`)
  is the fatal type. Unchanged here — no record, format, or writer is
  touched.
- **Fatal consequence — one gate, one owner:** `AppViewModel` owns the
  consequence solely through `enterStoreFatal` (the sole setter of
  `UiState.storeFatalMessage`; the sole clear is `restoreFromStore`
  after a successful reopen). `client()` throws
  `FamilyStoreOpenException` iff `storeFatalMessage != null` — that
  gated `client()` is what `LobbySession` borrows as `clientProvider`.
  No new gate, no second setter, no new state anywhere in this slice.
- **Lobby-refresh owner:** `refreshLobbyPresenceSuspending` in
  `AppViewModel` borrows the gated `client()` and `lobbySession`, and
  owns only the non-fatal outcome (`lobbyOccupants` on success, log +
  `lobbyError` on ordinary failure). Since the lobbyfix packet it
  applies the one propagation rule — rethrow `FamilyStoreOpenException`
  before its generic catch, exactly as the call poll's nested rethrow
  does for group-notes — so both of its callers (the game loop's lobby
  step and the one-shot `refreshLobbyPresence()` wrapper) route the
  fatal to `enterStoreFatal`. That packet left `lobbySession.poll`
  inside the refresh's try but behind `ingestSignals()`' generic catch.
- **Lobby-session owner:** `LobbySession` owns the mesh/peer state and
  the signal-ingest fetch inside `poll`. It owns no fatal state and
  must not grow a gate: it never names `enterStoreFatal` or
  `storeFatalMessage`. It borrows the gated client through
  `clientProvider` exactly as the refresh borrows `client()`.

**The one propagation rule.** An internal step that runs on a call
stack already routing the fatal to the one gate never swallows
`FamilyStoreOpenException` in a generic catch; it rethrows the fatal
before its generic handling, and the gate-owning caller decides. The
fix applies that rule at the ingest owner — one
`catch (e: FamilyStoreOpenException) { throw e }` before the generic
catch in `ingestSignals()`, the identical shape the refresh owner
already uses — so a fatal from the signals fetch propagates
`poll` → `refreshLobbyPresenceSuspending` (rethrow) → game-loop /
wrapper catch → `enterStoreFatal`. Ordinary failures keep their exact
existing handling (warning log + `onError` + return). No per-call-site
special case in `AppViewModel`, no behavior change for any non-fatal
failure, no silent fallback added.

**Recorded residuals (not this note, not silently claimed fixed).**
`LobbySession`'s detached-launch catches — `sendHeartbeat` (its own
`heartbeatJob` launch) and `sendSignal` (`scope.launch` from the WebRTC
listener) — run on no gate-routing stack: a rethrow there would escape
the launch uncaught instead of reaching `enterStoreFatal`, so closing
them needs a fatal-reporting owner for detached launches, a separate
design decision. Their `client()` fatal can only arise after the gate
is already set (`client()` throws only then; families are cleared, so
`identity()` is null and both return early) — bounded fail-closed,
gate already visible. Same disposition for the adjacent AppViewModel
catches the prior packets enumerated (`leaveLobby`/`leaveLobbyForCall`
around `leave()`, `joinLobby`'s launch catch): unchanged here.

## ROUTES

No server or wire HTTP route changes; no request changes. Copied from
the box parser `pub fn route(path: &str) -> Route` in
`~/TinywebRust/rust/src/api.rs` — the lobby rows this code touches
(content types 177 presence / 178 signals; reads below, writes ride
the existing signed `POST /content/submit`):

```rust
    /// `GET /lobby/presence` — who is in a voice lobby room.
    LobbyPresence,
    /// `GET /lobby/signals` — pending lobby mesh signals.
    LobbySignals,
```
(api.rs:1052–1055, `Route` enum)

```rust
        "/lobby/presence" => Route::LobbyPresence,
        "/lobby/signals" => Route::LobbySignals,
```
(api.rs:1209–1210, `route()`)

```rust
        "/games" | "/game-chat" | "/photo-comments" | "/photo-posts" | "/events/rsvps" | "/lobby/presence"
        | "/lobby/signals" | "/announcements" | "/chores" => {
            "GET, OPTIONS"
        }
```
(api.rs:1353–1356, `allowed_methods_for`)

```rust
        Route::LobbyPresence => match request.method.as_str() {
            "GET" => handle_lobby_presence(state, request),
            _ => Response::json_error(405, "Method Not Allowed"),
        },
        Route::LobbySignals => match request.method.as_str() {
            "GET" => handle_lobby_signals(state, request),
            _ => Response::json_error(405, "Method Not Allowed"),
        },
```
(api.rs:4571–4578, dispatch; handlers at api.rs:13320 `handle_lobby_presence`
— `GET /lobby/presence?room=<name>` — and api.rs:13354 `handle_lobby_signals`
— `GET /lobby/signals?since=<unix seconds>`)

Client call sites on these routes (unchanged requests):
`NodeClient.getLobbyPresence` (`GET /lobby/presence`) and
`NodeClient.getLobbySignals` (`GET /lobby/signals`) in
`wire/.../NodeClient.kt`; presence/signal envelopes
(`ContentTypes.LOBBY_PRESENCE = 177`, `LOBBY_SIGNAL = 178`) submit via
`/content/submit`. This slice changes only in-client propagation of
the fatal between `ingestSignals()` and the existing gate.

Files touched: `app/.../LobbySession.kt` (one rethrow catch in
`ingestSignals()`) and `app/src/test/.../FamilyStoreFatalTest.kt`
(one source-wiring test proving the poll → refresh → gate chain, in
the suite's established style).

## Verification

Fresh `./gradlew :wire:test :app:testDebugUnitTest :app:assembleDebug`
with prior results/APK deleted; JUnit XML tallies reported exactly.
No merge.
