# Report: Android route audit

## Task

William asked for a read-only audit in [BRIEF-android-route-audit.md](/home/william/tinyweb-android-audit/BRIEF-android-route-audit.md). The audit builds the checklist from the routes the iPhone uses, and it checks whether Android uses the same routes in the same way. It fixes nothing.

The deliverable checklist is [ANDROID-ROUTE-AUDIT.md](/home/william/tinyweb-android-audit/ANDROID-ROUTE-AUDIT.md).

## How I worked

I read the brief first. I then split the audit across focused agents because the work covers three codebases and 14 feature areas.

Seven agents built the evidence. Five agents each owned a group of feature areas. Two more agents built independent cross-checks, with one inventory from the iPhone and box side and one inventory from the Android side, so routes outside the named areas would still be caught.

Each agent had to open the code it cited. Search results alone were not accepted as evidence, because a search hit shows where a route may live but not what the code does. Each row therefore needed iPhone evidence, Android evidence and box evidence, with a file and line for each side or a plain statement that no counterpart exists.

One critic agent then tried to break the result. It spot-checked the highest-risk claims, such as requests signed under `TWREQUEST`, the generic submit route, Lobby, enrollment approval, event creation, watch progress, device revoke, push registration and household config. The critic corrected three points: event creation is `DIFFERENT` and not `MATCH`, household config is `PARTIAL`, and helper enrollment stays `UNVERIFIED`.

One synthesis agent then merged the rows, removed duplicates and ranked every non-`MATCH` row by customer impact. I checked the merged tables before commit. The synthesis count said 98 rows, but the tables hold 94 rows, so I corrected the count in the audit to the table count and kept the 94-row count here.

No agent changed app code. I also checked the worktree with Git before commit, and only the two deliverables were new.

## Code checked

Android is this worktree on branch `audit/routes` at commit `d1a09729ce8cec387bf91624861d5b35e59e8b38`. The brief names `~/tinyweb-android` on `main` as the Android source, and that checkout is at the same commit. The checked wire files are identical in both checkouts, so the Android verdicts apply to both.

The iPhone reference is `~/tinywebIosApp` on branch `main` at commit `cec454356f2969ec7259e15adb32860fd115004c`. Its protocol and wire code sits under `TinyWeb/Protocol` and `TinyWeb/Wire`, not under a top-level `Protocol` folder.

The box is `~/TinyWebC` on branch `rust-port` at commit `6e3d6ca846ce376a325789cd91960118f55b8d4f`. The route table is in `rust/src/api.rs`, and the per-type parsers sit beside it.

## Rows counted per verdict

The checklist holds 94 rows. Each table row counts once, even when the row names a small group of routes. Blob rows count under Photos and push rows count under Calls, so Sync plumbing does not count them again.

| Verdict | Rows | Meaning |
|---|---:|---|
| MATCH | 53 | iPhone, Android and box agree |
| PARTIAL | 15 | Only a subset works |
| DIFFERENT | 5 | Same feature, different route, payload or signing rule |
| MISSING | 14 | Android has no counterpart |
| KNOWN-GAP | 4 | Lobby only, as the brief directs |
| UNVERIFIED | 3 | Not proved, and never counted as MATCH |
| FACADE | 0 | Used only as the Lobby mechanism note inside KNOWN-GAP rows |
| Total | 94 |  |

The 41 non-`MATCH` rows are the 41 ranked items in the FINDINGS section at the top of the audit.

The highest-impact result is simple. Android cannot run family administration or remote joining, and its Lobby still does not speak the box Lobby protocol. The Lobby gap is already being fixed on a separate branch, so this audit marks it `KNOWN-GAP` and does not re-plan it.

## What I could not determine

I state each gap plainly here. The full list with file and line detail sits at the end of the audit.

Helper enrollment is `UNVERIFIED`. The box needs approval version 3 for helpers, but no version 3 builder was found in either phone client, so I cannot say either client can enroll a helper today.

Type 35 group metadata is `UNVERIFIED`. The iPhone emission was checked, but the Android counterpart was not checked closely enough to score it.

The single-event read is `UNVERIFIED` as a client feature. The box offers it, and neither phone client uses it, so it is not scored as an Android gap.

Bulletin auto-create on iPhone is `UNVERIFIED`. The checked iPhone code only selects a group, but the full house-load path was not traced, so the `DIFFERENT` verdict rests on the checked code only.

Push delivery for a member with several devices is `UNVERIFIED`. Android sends no device public key, and the box fallback for that case was not proved from the Android caller.

Device revoke rejection is inferred from code, not proved by a live request. The iPhone parent caller was also not fully traced.

Live network behaviour was not tested. This is a code audit, so claims such as the box ignoring the submit content-type label rest on the box handler code and not on a running box.

Field-by-field proof for every record builder is not exhaustive. The spot checks passed, but a full protobuf field diff for every builder was not done.

App reachability for every Android wire method is `UNVERIFIED`. The wire methods exist, but not every call chain from the app was traced. Watch progress is the proved case: the wire builder exists and the app never calls it.

Two smaller points stay `UNVERIFIED`. The exact condition for the iPhone call-stats device key was not read to the end, and whether iPhone ever submits watch items from its user interface rests on search absence only.

Box-to-box gossip and sync agreement was not audited, because the brief covers phone-facing routes. Low-numbered box-only envelope types beyond the searched registry were also not listed in full, and they are not counted as phone gaps.

## Limits

This audit reads code only. It does not run the apps, it does not talk to a live box, and it does not test on a phone. A `MATCH` therefore means the code agrees on route, method, payload shape, content type and signing rule. It does not mean the feature was seen working on a device.
