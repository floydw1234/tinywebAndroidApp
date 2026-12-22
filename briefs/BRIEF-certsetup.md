# Brief — Wave 8 member 4: Android setup cert learning matches the iPhone rule

Repo: tinyweb-android · Branch: wt-certsetup · Backlog: cert-check-audit-all-clients
Source of truth: ~/workspace/tinywebrust/cert-check-audit-2026-12-22.md, finding A4 (was UNSURE) and the iOS reference behavior I5.
Ruling: William, Dec 22, 2026 — Android first-join certificate learning MATCHES the iPhone rule.

## What Android does today (audit A4, quoted in substance)

- On the very first connection to a box during join/setup, before the phone holds any pin: `JoiningController.kt` builds bootstrap clients with no pin (~lines 70, 97, 193) and learns the pin at ~lines 73–83, ~105–112, ~312. The learning rule lives in `NodeTlsPin` (wire): `pinAfterTlsResponse` / `learnedSetupPin`.
- Today the phone pins WHATEVER leaf it observed: `PinningTrustManager` with no expected pin accepts the presented cert even when system trust fails, and the observed leaf wins (see `NodeTlsPin.kt` ~line 109: the observed pin is the fallback chain's last resort regardless of trust outcome). The box's published hash is only a fallback when nothing was observed.

## The iPhone rule to mirror (audit I5, verified RIGHT)

- A presented leaf is captured ONLY from a handshake that already passed system trust evaluation. If system trust fails, nothing presented is recorded.
- The learned pin is that captured leaf; the box's self-published `tls_cert_sha256` (from `GET /node/info`) is the fallback when no trusted presented leaf exists — and a cross-check, never a replacement for an established pin.
- Reply hashes never create or replace a pin (Android A2 already implements this for established pins — do not break it).

## The change — one rule at the one owner (NodeTlsPin)

1. In the `NodeTlsPin` learning path (`learnedSetupPin` / `pinAfterTlsResponse` and their callers in `JoiningController`): a presented/observed leaf may be SAVED as the setup pin only when the handshake that presented it passed system trust.
2. When system trust fails on that first connection, fall back to the box's published fingerprint (`tls_cert_sha256` from `/node/info`) as the learned pin.
3. When neither exists (untrusted handshake AND no published fingerprint), fail plainly — save no pin and let the join fail honestly rather than pinning an unvetted leaf.
4. Keep the change inside the one learning owner and its existing call sites; do not copy the trust-outcome rule into individual call sites. Established-pin behavior (A1 decision, A2 reply-hash rule, A3 rotation) is unchanged.

## Hierarchy fit / ownership

- `NodeTlsPin` (wire module) is already the single owner of every pin decision in the app, including learning; this narrows its learning rule to match the reference implementation in the same role on iOS (`TlsPinning.learnedSetupPin`). Joining supplies the handshake outcome and the published hash; the owner decides what may be saved.
- State touched: the family's stored pin record (existing writer via the join flow) — same writer, stricter birth rule. No new store.

## ROUTES (copied from rust/src/api/paths.rs)

- `GET /node/info` — node identity incl. TLS cert pin. (Route::NodeInfo) — source of the published fingerprint fallback. No box route changes; this is a client-side learning-rule change.

## NO SHORTCUTS (standing rule, William Dec 16, 2026)

No shortcuts or weak shims: no special cases fitted to one setup, no cross-scope state borrowed because it is nearby, no second writer or second format for a record, no silent fallback masking a broken path, no copy-pasted rule where one owner belongs. If the only way to make something work is a shortcut, the model is wrong — fix the model (ownership, hierarchy, the shared gate) and say so in the report. If you hit that wall, stop and report instead of shipping a shim.

## Tests required

- Presented leaf from a system-trusted handshake → learned as the setup pin.
- Presented leaf from an untrusted handshake → NOT learned; the published fingerprint is learned instead.
- Untrusted handshake and no published fingerprint → no pin saved (plain failure).
- Established-pin flows (reply hash, rotation) unchanged and still green.
- Full gate green.

## Gate

`./gradlew testDebugUnitTest --console=plain -q` — all green, exact counts in the report.

## Report

Write ~/worker-logs/certsetup-report.md (diff summary, how the trust outcome reaches the learning owner, test counts, risks/unproven paths) and create /tmp/certsetup.done when finished. Do NOT merge, do NOT deploy.
