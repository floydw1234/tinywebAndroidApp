# Brief — Wave 8 member 3: Android cleartext cleanup

Repo: tinyweb-android · Branch: wt-certcleartext · Backlog: cert-check-audit-all-clients
Source of truth: ~/workspace/tinywebrust/cert-check-audit-2026-12-22.md, finding A5 (fix list #5).

## What is wrong today (audit, quoted in substance)

- **A5 (low/hygiene):** `app/src/main/AndroidManifest.xml` line 42 sets `android:usesCleartextTraffic="true"`; entry-code validation accepts `http://` box URLs (`wire/src/main/kotlin/win/tinyweb/wire/Presence.kt` — `isValidNodeUrl`, ~line 305, currently accepts both `http://` and `https://`); `app/.../JoiningController.kt` ~line 297 uses the same acceptance. `NodeClient.usesHttps()` gates all pinning on the URL being https — so an `http://` box address would run ALL API traffic with no certificate check at all: a third route the design does not have (public name → CA trust; direct route → pin; there is no "no check" route).
- It cannot work against a real box today — the box listener is TLS-only (audit S16) — so this is dead surface, not a live hole. But the allowance is broader than the product, and any future plain-HTTP listener would silently inherit it.

## The change

1. Remove `android:usesCleartextTraffic="true"` from the app manifest (drop the attribute/allowance entirely).
2. Reject `http://` box addresses in the ONE entry-code validation owner (`Presence.isValidNodeUrl` in the wire module): only `https://` box addresses are valid.
3. Find every path that accepts a box address (entry code, manual entry, any other caller of the validation) and confirm they all pass through that one validation owner. If some path accepts a node URL without it, route it through the same owner — do NOT copy the check into a second place.

## Hierarchy fit / ownership

- URL validity for box addresses already has one owner (wire `Presence.isValidNodeUrl`); the fix narrows that owner's rule and removes the platform-level allowance that contradicted it. The manifest is app config; the rule is the wire validation. No new validation copies.
- State touched: none.

## ROUTES

None. This is a client-side change only; no box route is touched. (For reference: the box serves TLS only — audit S16, `rust/src/tls.rs` `build_server_config` — which is why nothing working depends on cleartext.)

## NO SHORTCUTS (standing rule, William Dec 16, 2026)

No shortcuts or weak shims: no special cases fitted to one setup, no cross-scope state borrowed because it is nearby, no second writer or second format for a record, no silent fallback masking a broken path, no copy-pasted rule where one owner belongs. If the only way to make something work is a shortcut, the model is wrong — fix the model (ownership, hierarchy, the shared gate) and say so in the report. If you hit that wall, stop and report instead of shipping a shim.

## Tests required

- `isValidNodeUrl` rejects `http://` addresses (including case variants the current code lowercases) and still accepts `https://` addresses.
- Any existing tests that relied on http acceptance are updated to the new rule, with the reason stated in the report.
- Full gate green.

## Gate

`./gradlew testDebugUnitTest --console=plain -q` — all green, exact counts in the report.

## Report

Write ~/worker-logs/certcleartext-report.md (diff summary, every box-address acceptance path you found and which owner it uses, test counts, risks/unproven paths) and create /tmp/certcleartext.done when finished. Do NOT merge, do NOT deploy.
