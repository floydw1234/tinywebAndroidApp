# Brief: Android WebRTC terminal ICE/SDP failures surface instead of empty catches (shim-webrtc-failure-surface, audit CL-3)
Audit (shim-audit-2026-12-15.md CL-3): empty catch blocks in AppViewModel.kt (~2294, 2300, 2444, 3200) and LobbySession.kt (~93, 198, 261) swallow ICE/SDP failures; calls spin forever and the family assumes the other side ignored them.
Hierarchy fit / ownership: the call/session layer that owns the peer connection owns failure state; the UI only renders the session owner's terminal-failure state - one failure surface, no per-call-site ad-hoc error strings, no second state holder in the ViewModel duplicating session state.
Task: replace empty/swallowing catches on terminal ICE/SDP paths with (a) a log line naming the operation and error, and (b) propagation to the one existing call-failure/terminal state the session owner already exposes (extend that state if it genuinely cannot represent terminal failure - at the owner, not per site). Non-terminal catches that are intentionally benign must be named as such in a comment + log, not left silent. Add unit tests for the failure propagation where the existing test harness allows. Do not change signaling wire formats or the lobby/call happy path.
ROUTES: copy the exact rows for the lobby/call signaling routes this code uses from ANDROID-ROUTE-AUDIT.md / the box parser (TinywebRust rust/src/api.rs route()) into this brief before coding, commit that brief update separately, and keep all request/response shapes unchanged.
No shortcuts per the rule in the dispatch prompt.

## ROUTES (completed before coding, from ANDROID-ROUTE-AUDIT.md + box `route()`)

Exact lobby/call signaling rows copied from `ANDROID-ROUTE-AUDIT.md` (audit 2026-12-10; checked Android `d1a0972`, iOS `cec4543`, box `6e3d6ca`). All routes ride TWREQUEST member-key signing unless a row says unsigned; request/response shapes below are unchanged by this brief.

### Calls rows (verbatim)

| Route or type | iOS evidence | Android evidence | Box evidence | Verdict |
|---|---|---|---|---|
| Type 168 signal | Calls.swift:34-127, Client.swift:1915-1916 | Calls.kt:102-168, AppViewModel.kt:1833 | calls.rs:40, api.rs:5715 | MATCH |
| GET /calls/signals | Client.swift:1960-1969 | NodeClient.kt:983-988 | api.rs:942,7564 | MATCH |
| Group mesh types 173 and 168 | GroupCalls.swift:224-263,477-495 | GroupCalls.kt:87-101,267-282 | groupcalls.rs and calls.rs dispatch | MATCH |
| TURN credentials | Client.swift:1942-1947 | NodeClient.kt:1006-1012 | api.rs:943,9040 | MATCH |
| POST /calls/stats | CallReliability.swift:295-340 with device key | CallReliability.kt:196-220 without device key | api.rs:944,9095 fallback | PARTIAL |
| Push register | Client.swift:1919-1929 with device key | NodeClient.kt:1028-1035 token only | api.rs:945,9325 fallback | PARTIAL |
| Push unregister | Client.swift:1931-1939 with device key | NodeClient.kt:1037-1043 token only | api.rs:946,9390 | PARTIAL |

### Lobby rows (verbatim)

| Route or type | iOS evidence | Android evidence | Box evidence | Verdict |
|---|---|---|---|---|
| Type 177 presence | Lobby.swift:187-208, LobbySession.swift:60-141 | Absent, group-call facade AppViewModel.kt:330 | lobby.rs:22, api.rs:6446 | KNOWN-GAP |
| GET /lobby/presence | Client.swift:1622-1655 | Absent | api.rs:956,8850 | KNOWN-GAP |
| Type 178 signal | Lobby.swift:210-235, LobbySession.swift:261 | Absent, uses call signals | lobby.rs:23, api.rs:6471 | KNOWN-GAP |
| GET /lobby/signals | Client.swift:1658-1665 | Absent | api.rs:957,8884 | KNOWN-GAP |

### Messaging / sync rows these signals ride (verbatim)

| Route or type | iOS evidence | Android evidence | Box evidence | Verdict |
|---|---|---|---|---|
| Group-call note type 173 parse | GroupCalls.swift:224-263 fields to 10 | GroupCalls.kt:21-67 drops field 10 | groupcalls.rs:28 fields 1-8 | PARTIAL |
| POST /content/submit | Client.swift:1518-1525 protobuf label | NodeClient.kt:776-792 octet-stream label | api.rs:5757-5786 ignores label | PARTIAL |
| Polling via /content/recent | Client.swift:1541-1553 | NodeClient.kt:1046-1059 | api.rs:11803-11885, no changes route | MATCH |

### Box parser (`TinyWebC/rust/src/api.rs`, `pub fn route(path: &str) -> Route`, line 899)

- `"/content/submit" => Route::ContentSubmit` (api.rs:927) — carries signed type 168/173/177/178 envelopes.
- `"/content/recent" => Route::ContentRecent` (api.rs:928)
- `"/calls/signals" => Route::CallSignals` (api.rs:949)
- `"/calls/turn-credentials" => Route::CallTurnCredentials` (api.rs:950)
- `"/calls/stats" => Route::CallStats` (api.rs:951)
- `"/push/register" => Route::PushRegister` (api.rs:952)
- `"/push/unregister" => Route::PushUnregister` (api.rs:953)
- `"/lobby/presence" => Route::LobbyPresence` (api.rs:963)
- `"/lobby/signals" => Route::LobbySignals` (api.rs:964)

Current-code note (does not alter the verbatim audit rows above): this worktree now implements the lobby rows — `LobbySession.kt` drives type 177 presence / type 178 signals over `POST /content/submit`, and `NodeClient.getLobbyPresence` / `getLobbySignals` call `GET /lobby/presence` / `GET /lobby/signals`. This brief changes no wire format and no lobby/call happy path on any route above.
