# Brief — Android presence proof: signature does not verify (wt-presence-sign)

Live failure, Dec 16 22:37 MST, dev box (spark `~/tinyweb-node-dev/node.log`):
the Pixel's in-person join reaches the presence step, the Bluetooth
exchange completes, and the box rejects the approval every time:

```
enroll: begin accepted display_name="android" member=13f17873 device=87cd7ca2 code=b8b755e5 invite_id=9e5c27ed
enroll: presence-challenge issued requester=2d2aaf85 form=by-code_hash code_hash=37125bff member=13f17873
enroll: rejected approve form=by-code_hash code_hash=37125bff member=13f17873 device=87cd7ca2: presence signature rejected: signature does not verify
```

(three identical rejections). The nonce matched — the rejection is the
signature, not the nonce, not expiry. The iPhone's presence answers
verify against the same box code; iOS is the reference. Note there were
TWO enroll begins under the same invite minutes apart (member=8797f82f
code=edca5597, then member=13f17873 code=b8b755e5) and the parent screen
showed two pending "android" entries.

## ROUTES — copied from the box parser (~/TinywebRust/rust/src/api.rs, identity.rs)

- `POST /enroll/presence-challenge` (`handle_enroll_presence_challenge`,
  api.rs ~5902): a signed enrolled parent member mints a single-use
  challenge for a pending enrollment. The box generates a random
  32-byte nonce, stores `SHA256(nonce)` as the challenge's nonce_hash
  keyed by the enrollment's `code_hash`, and responds
  `{ "nonce": <hex>, "expires_at": <epoch> }`.
- `POST /enroll/approve` (`handle_enroll_approve`): the presence proof
  rides in the body as `presence_nonce` (hex → exactly 32 bytes) and
  `presence_signature` (hex → exactly 64 bytes), parsed at
  api.rs:6125-6149. Verification at api.rs:6435-6479, in this order:
  challenge loaded by `code_hash`; status must not be used/expired;
  `SHA256(presented nonce)` must equal the stored nonce_hash; then
  `identity::verify_presence_proof(record.device_pubkey, nonce_bytes,
  &code_hash, approver_device_pubkey, presence_signature)`.
- `identity::verify_presence_proof` (identity.rs:1052) verifies a plain
  Ed25519 signature (identity.rs:163 `verify_signature`: the 32-byte
  digest IS the message) against the joiner **device** pubkey from the
  enroll-begin record, over `presence_digest` (identity.rs:1037):

  ```
  presence_digest = SHA256( "TWPRESENCE\0" || nonce_raw32
                            || enrollment_id_bytes32
                            || parent_device_pubkey_raw32 )
  ```

  `enrollment_id_bytes` is the `code_hash` itself: `SHA256` of the
  normalized (trimmed, lowercased) pairing-code ASCII bytes. The
  approver device pubkey bound in the transcript is the parent device
  key from the approval (`approver_device_pubkey`).

## The iPhone reference (~/tinywebIosApp, field by field)

- `Digests.presenceDigest` (TinyWeb/Protocol/Digests.swift:302):
  `sha256(concat([Data("TWPRESENCE\0".utf8), nonce, enrollmentId,
  parentDevicePubkey]))` — documented byte-identical to the Rust.
- `Presence.enrollmentId(forPairingCode:)` (TinyWeb/Protocol/Presence.swift):
  `SHA256(UTF8 of code.trimmingCharacters(in: .whitespacesAndNewlines).lowercased())`.
- BLE challenge write value (Presence.challengeWriteValue):
  `nonce (32) || parent_device_pubkey (32)`; the joiner splits it back
  with `parseChallengeWrite`.
- `EnrollmentManager.signPresenceProof(nonce:parentDevicePubkey:)`
  (TinyWeb/Protocol/Enrollment.swift:885): **at answer time** it loads
  the current pending pairing meta from the enrollment store, takes
  that pairing's code → `enrollmentId`, builds the digest, and signs
  with the device secret key of the identity that owns that pairing
  (`SodiumKit.signDetached(message: digest, secretKey: device.secretKey)`
  — plain Ed25519 over the digest). The signer is not a snapshot taken
  when advertising started; it resolves the live pairing when the
  challenge arrives.

## Where Android stands (already traced — start here, verify, don't trust)

- Wire layer looks right: `Digests.presenceDigest`
  (wire/.../Digests.kt:167) matches the box; `NodeClient.presenceSign`
  (wire/.../NodeClient.kt:914) signs that digest with
  `joiner.deviceSecret` via `Crypto.ed25519Sign` (BouncyCastle,
  Crypto.kt:63); `JoinerPresenceMachine.onChallenge`
  (wire/.../Presence.kt:384) parses the challenge write the same way.
- Suspect 1 — stale snapshot in the signer closure:
  `AppViewModel.startJoinerPresence()` (app/.../AppViewModel.kt ~1087)
  captures `id` (identity) and `code` in the BLE signer closure when
  advertising starts. If the enrollment is re-begun after that (new
  identity and/or new code — exactly what the live log shows), the
  closure keeps signing with the FIRST begin's key and code while the
  box verifies against the SECOND begin's record. The iPhone reads
  its pairing meta at answer time.
- Suspect 2 — the `code` in the invite flow: the closure's code is
  `_state.value.pairingCode ?: family()?.pairingCode`. This join was
  invite-based (approve form=by-code_hash). Prove the string held
  there is exactly the pairing code whose SHA256 is the record's
  code_hash; if the invite flow stores something else (invite id, a
  stale family record's code), `pairingCodeHash(code)` ≠ code_hash,
  the digest differs, the nonce still matches — the observed failure.
- Suspect 3 — key ownership: prove `id.deviceSecret` in the closure is
  the secret for the device pubkey that the SAME enrollment's begin
  sent to the box (identity regeneration between begin and answer
  breaks the proof the same way as suspect 1).

## The fix

Fix the mismatch in Android's idiom so the presence answer is built
from the enrollment that is actually pending, at answer time, by the
identity that began it — the same ownership the iPhone has: the
pending enrollment owns its code and its device key; the BLE layer
asks that owner to sign when a challenge arrives. Keep the wire
`Digests`/`presenceSign` primitives if they prove correct; the bug is
in what feeds them or which key signs, not in the digest itself
(unless your trace proves otherwise — then say so in the report).

## Tests (required)

- A wire-level test that plays the box: fixed joiner device keypair,
  fixed pairing code, fixed nonce, fixed parent device pubkey → build
  the answer through the SAME code path the BLE signer uses (no
  re-implementation of the digest inside the test) → verify it exactly
  as identity.rs does: Ed25519 verify over
  `SHA256("TWPRESENCE\0" || nonce || SHA256(normalized code) ||
  parentDevicePubkey)` with the joiner device pubkey. This test must
  fail on the pre-fix code for the live scenario.
- A test for the re-begin scenario: advertising started under one
  enrollment, enrollment re-begun (new key/code), challenge answered —
  the answer must track the current enrollment.
- Full suites green: `./gradlew :app:testDebugUnitTest :wire:test`
  (baselines on main 8048dbb: :app 381, :wire 567).

## NO SHORTCUTS (William, Dec 16, 2026)

No shortcuts or weak shims: no special cases fitted to one setup, no
cross-scope state borrowed because it is nearby, no second writer or
second format for a record, no silent fallback that masks a broken
path, no copy-pasted rule where one owner belongs. If the only way to
make it work is a shortcut, the model is wrong — fix the model
(ownership, hierarchy, the shared gate) and say so in the report.
This change fits the existing hierarchy as follows: the pending
enrollment (the record the box created at enroll begin) is the single
owner of the pairing code and the joiner device key for that join;
the presence signer reads from that owner at answer time. It touches
no other family's or enrollment's state.

## Fences

- One branch, `wt-presence-sign`, off Android main 8048dbb, one
  worktree. Commit and push; DO NOT merge.
- No server changes, no signing-format changes, no iOS changes.
- Report: the exact mismatch (what Android signed vs what the box
  verifies, byte for byte), the fix, test counts before/after.
