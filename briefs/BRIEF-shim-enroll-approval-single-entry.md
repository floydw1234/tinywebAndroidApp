# Brief: Enroll approval - every UI path calls the one wire validator (shim-enroll-approval-single-entry, audit CL-4)
Audit (shim-audit-2026-12-15.md CL-4): fledgling/sponsor/founder approval rules are duplicated in JoinFlow.kt:74 and AppViewModel.kt (~4989, 5461, 5520), while the wire module owns the real rules in EnrollApprove.kt:71 (validator) and Monitoring.kt:232. UI can approve what the box rejects, or reverse.
Hierarchy fit / ownership: the wire module's EnrollApproval validator is the single owner of approval rules; every UI path calls it and owns no copy of the rules. No new validator, no parallel rule table.
Task: delete the duplicated rule logic from the UI paths listed above (and any further copies found by grep - list them in the report) and route every approval decision through the existing wire validator. Where a UI path needs data the validator requires, pass it in - do not re-derive the rule. Preserve all wire shapes and happy-path behavior. Extend wire validator tests to cover the cases the deleted UI copies handled, and add a grep-level proof no duplicate rule remains.
ROUTES: copy the exact enroll/approve route rows from ANDROID-ROUTE-AUDIT.md / the box parser (TinywebRust rust/src/api.rs route()) into this brief before coding, commit that brief update separately, and verify field-by-field that no request/response shape changes.
No shortcuts per the rule in the dispatch prompt.

## ROUTES (added Dec 16, 2026, before coding; verified field-by-field)

Sources: `ANDROID-ROUTE-AUDIT.md` Enrollment & identity table
(`/home/william/tinyweb-android-audit/ANDROID-ROUTE-AUDIT.md:81-82,88`)
and the box parser `~/TinyWebC/rust/src/api.rs` route()/handlers.
Audit rows copied exactly; the audit predates the current wire
builders, so verdicts below describe the audit-time Android state,
not today's `NodeClient.kt` (cited separately as the no-shape-change
baseline). This change must not alter any field below.

### Audit rows (verbatim)

| Route or type | iOS evidence | Android evidence | Box evidence | Verdict |
|---|---|---|---|---|
| POST /enroll/begin | Client.swift:1111-1145 with fledgling fields | NodeClient.kt:558-580,375-387 no fledgling, extra invite_code | api.rs:905,3548-3563 ignores invite_code | PARTIAL |
| POST /enroll/approve | Client.swift:1272-1307 v2, Digests.swift:225-248 | NodeClient.kt:640-667 legacy digest Digests.kt:92-101 | api.rs:3974-4090 v1 plain only, v3 for helper | DIFFERENT |
| POST /enroll/backup-approve | Client.swift:1379-1393, Digests.swift:274-289 | NodeClient.kt:1394-1402, Digests.kt:115-124 | api.rs:910, identity.rs:479-492 | MATCH |
| Presence challenge and TWPRESENCE | Client.swift:1194-1212, Digests.swift:302-316 | NodeClient.kt:613-624,707-711, Digests.kt:127-135 | api.rs:909,3674ff, identity.rs:713-719 | MATCH |
| Enroll pending and status | Client.swift:1316-1335,1399 | NodeClient.kt:584,597-604 | api.rs:907-908 | MATCH |
| Helper approval v3 | Digests.swift:225-248 v2 only | Digests.kt:92-101 no v3 | api.rs:4008-4010 requires v3 | UNVERIFIED |

### Box route dispatch (api.rs `route()`, lines 912-920; dispatch 2210-2214)

- `"/enroll/begin" => Route::EnrollBegin` — `POST` only (`handle_enroll_begin`, api.rs:3528); other methods 405.
- `"/enroll/approve" => Route::EnrollApprove` — `POST` only (`handle_enroll_approve`, api.rs:3848); other methods 405.
- Adjacent enroll routes in the same table (unchanged by this brief):
  `/enroll/status` (GET), `/enroll/pending` (GET),
  `/enroll/presence-challenge` (POST), `/enroll/backup-approve` (POST),
  `/enroll/remote-invite` (GET, POST), `/enroll/remote-invite/cancel` (POST),
  `/enroll/remote-redeem` (POST).

### POST /enroll/begin — request fields the box reads (api.rs:3528ff)

Required: `member_pubkey` (32-byte hex), `device_pubkey` (32-byte hex),
`device_cert` (hex DeviceCertificate protobuf naming the same keys).
Optional: `display_name` (string; default `"Member"` when empty/missing;
400 if over 128 chars, `ENROLL_BEGIN_DISPLAY_NAME_MAX_LEN` api.rs:450),
`invite_id` (32 lowercase hex chars when present; 400 otherwise;
never a capability), `is_fledgling` (bool) +
`fledgling_sponsor_member_pubkey` (32-byte hex, required iff
`is_fledgling:true`) via `parse_fledgling_marker` (api.rs:3378).
Unknown fields (e.g. audit-era `invite_code`) are ignored.
Response 200: `status:"pending"`, `code`, `expires_at`,
`member_pubkey`, `device_pubkey`, `tls_cert_sha256`.
Android baseline builder: `NodeClient.enrollBeginBody`
(wire `NodeClient.kt:482`) — same fields, same optionality.
This brief changes no begin field.

### POST /enroll/approve — request fields the box reads (api.rs:3848ff)

Identity: exactly one of `code` / `code_hash` (64 lowercase hex;
`resolve_pending_code_hash` api.rs:3310, no `pairing_code` alias here).
Required escalation fields: `timestamp` (u64, in window),
`signature` (64-byte hex approver-device signature),
`approver_member_pubkey` + `approver_device_pubkey` (both required;
400 `"Provide approver keys"` otherwise; approver must be enrolled,
admin, on a trusted device — 403s).
Presence (required on current box): `presence_nonce` (32-byte hex) +
`presence_signature` (64-byte hex); either present requires both;
neither → 400 `"Missing presence proof"`.
Versioned role fields: `approval_version` absent/null/1 = v1 legacy
(plain `user`, role/sponsor/body fields ignored; explicit
`membership_kind:"helper"` under v1 → 400); `2` binds role+sponsor;
`3` also binds `membership_kind` (`parse_approval_version` api.rs:3471).
`role`: `user` (default) | `super_user` | `fledgling`
(`parse_enroll_member_role` api.rs:3413); super_user additionally
requires approver role founder (403 otherwise). `fledgling` requires
`fledgling_sponsor_member_pubkey` (32-byte hex, sponsor must be
enrolled). `membership_kind`: `resident` (default) | `helper`
(`parse_membership_kind` api.rs:3394); helper requires
`approval_version:3` (400 otherwise) and helper+fledgling is refused
(`"helper members cannot be fledglings"`).
Response 200: `status:"approved"`, `member_pubkey`, `device_pubkey`,
`approver:"parent"`, `role`, `membership_kind`, `remote:false`,
`remote_added:false`.
Android baseline builder: `NodeClient.enrollApproveBody`
(wire `NodeClient.kt:551`) + `EnrollApproval` in
`wire/EnrollApprove.kt` (validator at line 71: unknown role/kind,
helper+fledgling, fledgling-without-sponsor; `approvalVersionFor`:
helper→3 else 2, never v1 for a signed role/kind).
This brief changes no approve field, version, digest, or response
handling — it only deletes UI-side copies of the rules above so every
UI decision calls `EnrollApproval`.
