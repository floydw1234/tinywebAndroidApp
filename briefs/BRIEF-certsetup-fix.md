# Fix brief — wt-certsetup: remote-redeem join must learn the published pin BEFORE the invite is consumed

Repo: tinyweb-android · Branch: wt-certsetup (fix on top of 1219ca1) · Backlog: cert-check-audit-all-clients
Trigger: first review BLOCKER, ~/worker-logs/review-certsetup-report.md §4. This brief fixes that blocker only; the learning rule from BRIEF-certsetup.md is unchanged and correct.

## The proven break (verified against the box parser, not assumed)

- `POST /enroll/remote-redeem` success reply carries NO `tls_cert_sha256`. Box source: `remoteinvites/routes.rs` `handle_remote_redeem`, the `PairingCompleteOutcome::Completed` reply is exactly `{status, member_pubkey, device_pubkey, role, membership_kind, sponsor, household_id, remote, remote_added}`.
- So on an untrusted direct-route HTTPS redeem, the branch as reviewed learns nothing from the reply, `RemoteRedeemResult.tlsCertSha256` is null, and `requireSetupPin` throws AFTER the box has completed enrollment and consumed the invite. The phone saves no family; a retry hits "already used". Every direct-route remote join fails. Trusted/tunnel redeems work only because the trusted presented leaf is learned.

## The fix — same published-fingerprint fallback the founder path already has, ordered before consumption

The founder path already has the right shape (JoiningController.kt:72-78): when no pin has been learned yet, it probes `GET /node/info` through the bootstrap client and feeds the published fingerprint through the owner's learning path, and `requireSetupPin` passes BEFORE the founder POST creates box-side state. Give the redeem path that same shape:

1. BEFORE the redeem POST is sent: if the redeem client has not already learned a setup pin from a system-trusted handshake, fetch the box's published fingerprint via `GET /node/info` through that same client and hand it to the one owner (`NodeTlsPin`) as the published input, exactly as the founder path does. The pin must be IN HAND — learned and required — before the invite is consumed.
2. If neither a trusted presented leaf nor a published fingerprint exists, fail plainly BEFORE the redeem POST: the invite stays unconsumed and the user can simply try again. A failed pin step must never strand an already-consumed enrollment — that ordering is the point of this fix, not a side effect.
3. The redeem then proceeds with the learned pin in hand; `requireSetupPin` at the family-construction site resolves from the pre-learned pin (the redeem reply contributes nothing, and the code must not pretend it can — if `RemoteRedeemResult.tlsCertSha256` remains as a field, it is the owner-resolved pre-learned pin, never a parsed reply hash).
4. ONE owner stays: `NodeTlsPin` decides what may be saved; Joining/NodeClient only supply inputs (handshake outcome, published hash) in the same way at both the founder and redeem sites. Do not copy the trust rule into the redeem call site, do not add a redeem-only learning path. If the founder and redeem probe shapes can be one shared step at the existing owner/caller boundary without disturbing the founder path's behavior, prefer that; either way there is exactly one learning rule.

## Hierarchy fit / ownership

- `NodeTlsPin` (wire) remains the single owner of every pin decision, including setup learning; this fix only changes WHEN the redeem flow gathers the owner's published-fingerprint input (before the consuming POST instead of never) — the same input-gathering the founder flow already performs at the same layer.
- State touched: none new. The family's stored pin record keeps its single writer; the redeem reply format is the box's and does not change; no box route changes.

## ROUTES (copied from the box parser, rust/src/api/paths.rs)

- `GET /node/info` — node identity incl. TLS cert pin. (paths.rs:52, Route::NodeInfo) — source of the published fingerprint; fetched BEFORE the redeem POST.
- `POST /enroll/remote-redeem` — joiner redeems with the word key. (paths.rs:91, Route::EnrollRemoteRedeem) — success reply has NO tls_cert_sha256 (remoteinvites/routes.rs handle_remote_redeem); the client must not depend on it for the pin.

## NO SHORTCUTS (standing rule, William Dec 16, 2026)

No shortcuts or weak shims: no special case fitted to the redeem route, no second learning path beside the founder path's shape, no silent fallback that masks a broken path (in particular: do NOT fall back to pinning the untrusted presented leaf when the published fingerprint is missing — that is the behavior William's ruling removed), no copy-pasted rule where one owner belongs. If the only way to make it work is a shortcut, the model is wrong — stop and report instead of shipping a shim.

## Tests required

- NEW test proving the reviewer's broken case now works: a remote redeem whose reply carries no pin, on an untrusted handshake, completes setup with the PUBLISHED fingerprint from /node/info as the saved pin. (Test at the level the existing TlsPinTest / NodeClient / Joining tests support — owner level plus the redeem-flow level if a harness exists; name the test clearly.)
- A test (or owner-level proof) that when no pin can be learned (untrusted handshake AND no published fingerprint), the failure surfaces BEFORE the redeem is treated as final — the invite is not consumed by the phone's flow.
- All pre-existing tests still green, including the 17 TlsPinTest cases and the established-pin/rotation behavior.

## Gate

`./gradlew testDebugUnitTest --console=plain -q` — all green, exact counts in the report (app + wire, failures/errors/skipped).

## Report

Write ~/worker-logs/certsetup-fix-report.md (diff summary, how the published fingerprint reaches the owner before the redeem POST, the new test's name and result, gate counts, risks/unproven paths) and create /tmp/certsetup-fix.done when finished. Do NOT merge, do NOT deploy.
