# Brief: shim-no-dev-url-default — Android slice (CB-7)

Blank family box URL must never silently become `https://dev.tinyweb.win/api`. Refuse wire and push until the family's own URL is known (persisted `Identity.nodeBaseUrl` or the scan draft in `UiState.nodeUrl`), and surface that refusal in the UI and logs.

## Hierarchy and ownership

- **Persisted truth:** `Identity.nodeBaseUrl` on each `Family`, written at setup/join/approve and stored by `FamilyStore` / `IdentityStore`. That field owns the enrolled family's box address.
- **Transient draft:** `UiState.nodeUrl` is owned by `AppViewModel` / `JoinFlow.withScannedEntryRoute`; it holds the URL from a scanned entry code until enrollment persists it on the family identity. Default is empty (not dev).
- **Single resolution gate:** `NodeUrlGate` in the `wire` module resolves identity URL then draft URL, or returns absent. All `NodeClient` construction and push registration go through this gate — no `ifBlank { dev… }` elsewhere.
- **Visible refusal:** `NodeUrlMissingException` / `NodeUrlGate.MISSING_MESSAGE` via `HumanError` on interactive actions; house load sets `houseLoadBanner`; push paths log and skip per family.

Parity: local `tinywebIosApp` still falls back to `TinyWebClientConfiguration.defaultBaseURLString` in `Client.swift` / `FamilyStore` — **iOS slice remains owed**; this worker changes Android only.

## ROUTES

No server or wire HTTP route changes.

Client call sites touched:

- `wire/.../NodeUrlGate.kt` (new) — resolution + message
- `wire/.../HumanError.kt` — classify missing URL
- `app/.../AppViewModel.kt` — `nodeUrlFor` / `client()`, defaults, init, `loadHouseInternal`, enrollment flows
- `app/.../PushRegistrar.kt` — skip register/unregister when URL absent
- `app/.../TinyWebMessagingService.kt` — skip call-wake fetch when URL absent
- `app/.../LocationSharing.kt` — skip publish when URL absent
- `app/.../MainActivity.kt` — first-run copy when box URL not scanned yet
- `app/src/test/.../NodeUrlGateTest.kt` (new) + audit tests for removed dev fallback