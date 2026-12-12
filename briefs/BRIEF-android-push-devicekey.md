# Brief: Android push + call stats device pubkey (audit P1 #20-22)

## Goal
Android omits the device public key (and, for push register, the environment) that iOS sends. Multi-device members depend on the box fallback for wake delivery, unregister can leave the wrong device registered, and per-device call attribution is lost. Add exactly the fields iOS sends, contract-checked against the box parser.

## ROUTES (from ANDROID-ROUTE-AUDIT.md, verified against box parser in ~/TinywebRust/rust/src/api.rs)
- POST /calls/stats | iOS CallReliability.swift:295-340 with device key | Android CallReliability.kt:196-220 without device key | api.rs:944,9095 fallback | PARTIAL -> fix
- Push register | iOS Client.swift:1919-1929 with device key | Android NodeClient.kt:1028-1035 token only | api.rs:945,9325 fallback | PARTIAL -> fix
- Push unregister | iOS Client.swift:1931-1939 with device key | Android NodeClient.kt:1037-1043 token only | api.rs:946,9390 | PARTIAL -> fix
Before coding, re-verify each row against the CURRENT box parser in ~/TinywebRust (field names/types the parser actually reads for push register/unregister and calls/stats) and against the iOS writers. If a row disagrees with the parser, stop and note it in REPORT.md.

## Scope
- Push register: send device pubkey + environment exactly as iOS does.
- Push unregister: send device pubkey exactly as iOS does.
- POST /calls/stats: send device pubkey exactly as iOS does.
- Regression tests for all three request shapes (fixture/stub level is fine; live-gated tests stay gated).
- No new screens, no new dependencies, no unrelated refactors. Do not merge, do not install.

## Verification
Run gradle in the FOREGROUND only (never background a build/test): ./gradlew :wire:test :app:testDebugUnitTest :app:assembleDebug with ANDROID_HOME=$HOME/sdk/android. Report exact counts parsed from JUnit XML in REPORT.md at the worktree root, with a per-route contract table (field, iOS, Android before/after, box parser) and a plain list of what is NOT live-proven.
