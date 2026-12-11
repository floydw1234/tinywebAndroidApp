# Brief: Android enroll approve v2/v3 + fledgling begin (audit P0 #12-13, #39)

Work ONLY in this worktree (~/wt-enrollapprove, branch wt-enrollapprove).
Mirror iPhone where it exists; the BOX is ground truth where it does not.
Do NOT merge, do NOT install. Commit on this branch + write REPORT.md.

## ROUTES (copied from ANDROID-ROUTE-AUDIT.md rows 12-13, verified vs box parser Dec 11)

| Route | iOS | Android before | Box (api.rs) | Verdict |
|---|---|---|---|---|
| POST /enroll/approve | Client.swift:1272-1307 v2, Digests.swift:225-248 | NodeClient.kt:640-667 legacy v1 digest Digests.kt:92-101 | api.rs handle_enroll_approve (~3848): v1 plain only; v2 binds role+sponsor; v3 binds membership_kind and is REQUIRED for helper enrollments ("helper enrollment requires approval_version 3"); fledgling requires fledgling_sponsor_member_pubkey | DIFFERENT |
| POST /enroll/begin | Client.swift:1111-1145 with fledgling fields | NodeClient.kt:558-580 no fledgling marker, extra invite_code | api.rs:3548-3563 ignores invite_code | PARTIAL |

Box test reference: approve_v3_as_parent in api.rs tests (approval_version 3 body shape).

## Scope
1. Wire: v2 approve (signed role + sponsor digest, matching iOS Digests v2 field-for-field) and v3 approve (adds membership_kind byte; used when the pending enrollment is a helper). Keep v1 path for plain legacy only if iOS keeps it; otherwise follow iOS.
2. /enroll/begin: send the fledgling marker fields exactly as iOS does; drop the ignored invite_code if iOS does not send it.
3. App: approve flow must pass the pending enrollment's role/kind/sponsor through (approver picks/confirms role as on iOS); a helper pending enrollment must produce a v3 approval, never a v1/v2 that the box rejects.
4. Tests: digest/body shape tests for v1/v2/v3 + begin fledgling; a live-scratch test gated like FamilyAdminLiveScratchTest if feasible (note STUN 3478 constraint from the family-admin report — do not stop the shared lab node).
5. REPORT.md: per-route field tables (box vs iOS vs Android-before vs Android-now), test counts, live-proof status honestly labelled UNPROVEN if not run.

## Contract discipline
Field names, digest inputs and version numbers come from api.rs handle_enroll_approve / parse_approval_version / verify_enrollment_approval_v2|v3 and iOS Digests.swift — read them, do not guess. If iOS lacks v3 (it does per audit), the box + its Rust tests are the spec for v3.
