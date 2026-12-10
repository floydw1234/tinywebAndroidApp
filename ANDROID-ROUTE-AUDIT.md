# Android core-functionality route audit

Audit date: 2026-12-10. This audit is read-only, and it changes no app code.

Code checked: Android in this worktree on branch `audit/routes` at `d1a09729ce8cec387bf91624861d5b35e59e8b38`, iPhone in `~/tinywebIosApp` on branch `main` at `cec454356f2969ec7259e15adb32860fd115004c`, and the Rust box in `~/TinyWebC` on branch `rust-port` at `6e3d6ca846ce376a325789cd91960118f55b8d4f`. The second Android checkout at `~/tinyweb-android` is on `main` at the same Android commit, and the checked wire files are identical, so the Android verdicts apply to both checked checkouts.

How to read a verdict: `MATCH` means the checked iPhone, Android and box code agree. `MISSING` means Android has no counterpart. `FACADE` means Android does something else under the same feature name. `DIFFERENT` means the same feature uses a different route, payload or signing rule. `PARTIAL` means only a subset works. `UNVERIFIED` means the audit could not prove the row, so it is never counted as `MATCH`. Lobby rows use `KNOWN-GAP` because the brief marks that gap as known and tells this audit to inventory it only. Both-wrong means iPhone and Android both differ from the box.

Scope and method: Android subject is the audit worktree at d1a0972 on branch audit/routes. Prior result 8 confirmed the second Android checkout on main is identical for the inspected wire files, so the verdicts apply to both checked checkouts. All routes ride TWREQUEST member-key signing unless a row says unsigned. The record digests use the device key unless a row says another key. No files were changed. MATCH means that the inspected iOS, Android and box bodies agree. MISSING means that the Android side has no counterpart. FACADE was not used outside Lobby, where the verdict is KNOWN-GAP as instructed. Both-wrong means that iOS and Android both fail to match the box.

## FINDINGS — every non-MATCH row ranked by customer impact

P0 — family cannot be run from Android, and remote joining is absent:
1. Lobby type 177 presence (KNOWN-GAP) — the Android lobby is a group-call facade and never sends presence, so Android users are invisible in the real lobby.
2. Lobby GET /lobby/presence (KNOWN-GAP) — Android cannot read real lobby occupants.
3. Lobby type 178 signal (KNOWN-GAP) — Android lobby mesh voice uses call signals instead, so it cannot interwork with the real lobby mesh.
4. Lobby GET /lobby/signals (KNOWN-GAP) — Android cannot receive real lobby signals.
5. Remote invite create, status, cancel and remote-add (MISSING) — a founder on Android cannot invite or finish a remote add.
6. Remote redeem (MISSING) — a joiner on Android cannot redeem a remote invite.
7. POST /family/roles (MISSING) — roles cannot be assigned from Android.
8. GET and PUT /family/monitoring (MISSING) — the household monitoring master switch cannot be read or changed from Android, although the embedded dormancy flag still shows.
9. POST /family/remove (MISSING) — a member cannot be removed from Android.
10. GET /household/devices and GET /devices (MISSING) — device lists cannot be viewed from Android.
11. POST /devices/revoke (DIFFERENT, both-wrong) — Android has no revoke at all, and the iOS member and parent modes use field names and roles that the current box rejects because it accepts founder fields only.
12. POST /enroll/approve (DIFFERENT) — Android sends only the legacy v1 approve, so Android can approve a plain user only and cannot approve a role-bound, fledgling or helper enrollment with a signed role.
13. POST /enroll/begin (PARTIAL) — Android cannot begin a fledgling enrollment because it sends no fledgling marker, and its extra invite_code is ignored by the box.

P1 — features that work on iOS but silently do not save or show on Android:
14. Type 167 watch progress submit (PARTIAL) — the Android wire builder matches, but the app never calls it, so solo watch progress is never saved from the shipped app.
15. Type 166 watch item submit (PARTIAL, both-wrong) — neither app submits shelf items. The Android wire builder matches the box, but iOS has no builder, so both shelves are read-only in practice.
16. GET /messages/conversations (MISSING) — Android has no conversation-list call and derives threads from recent and conversation reads instead.
17. GroupMessage payload (PARTIAL) — Android writes fields 1 and 2 only and drops the media reference and reply timestamp on read, so group media and threaded context are lost.
18. Type 173 group-call note parse (PARTIAL) — Android drops the iOS field-10 media extension on start notes.
19. GET /monitoring-related family roles read (PARTIAL, Family admin) — Android drops membership kind, sponsor and remote-added fields that the box sends.
20. Push register (PARTIAL) — Android omits the device public key and environment, so a member with several devices depends on the box fallback for wake delivery.
21. Push unregister (PARTIAL) — the same omission can leave the wrong device registered.
22. POST /calls/stats (PARTIAL) — Android omits the device public key, so per-device call attribution is lost on multi-device members.
23. DELETE /watch/items/:id (MISSING, both-wrong) — neither client can delete a watch item that the box supports.
24. Type 181 chore definition (PARTIAL) — the Android JSON escaper does not escape tab and control characters, so such a title makes invalid JSON that the box parser rejects.

P2 — visible differences that still interwork because the box accepts both sides:
25. Bulletin group selection (DIFFERENT) — Android needs exact member equality and auto-creates a Living Room group. iOS accepts a subset match and does not auto-create in the inspected code. The box has no bulletin concept.
26. Approximate location rounding (DIFFERENT, both-wrong) — Android floors to the cell origin and clamps accuracy. iOS rounds to the nearest grid point and keeps accuracy. The box stores signed values as given and matches neither, so the same fix shows a different pin and accuracy by platform.
27. Type 162 event create (DIFFERENT) — Android creates through the generic submit while iOS uses the direct events route. The box accepts both, so events still work.
28. GET /events (PARTIAL) — Android always asks for the full range and filters deleted rows locally, while iOS asks for a 30-day window.
29. GET /content/recent type 176 photo-comment merge (PARTIAL) — Android lacks the iOS freshness merge path, but the dedicated comments read still works.
30. GET /content/recent type 179 announcement read (PARTIAL) — Android does not resolve the member from the roster on this path, although the main announcements read carries the member.
31. POST /content/submit (PARTIAL) — the body and digests match, but Android labels the body octet-stream while iOS labels it protobuf. The box ignores the label.
32. GET and POST /household/config (PARTIAL) — Android adds a config write that iOS does not have. The box accepts both.

P3 — no user impact today, or not proven:
33. GET /health and POST /auth/login (MISSING) — small discovery and login gaps with no Android counterpart.
34. Legacy location routes (MISSING, both-wrong) — neither client uses the old box location routes. There is no interwork gap.
35. Gossip routes (MISSING, both-wrong) — box-only surface that neither phone calls.
36. Box-to-box sync routes (MISSING, both-wrong) — neither phone calls them, and they are not a phone gap.
37. Datasets, multi-dataset prefix and neighborhood routes (MISSING, both-wrong) — hosted box surface that neither phone calls.
38. Parent-links, box-capabilities and legacy types 33, 34, 40 and 183 (MISSING, both-wrong) — box-only surface. Type 183 is read as JSON through monitoring, not as an envelope.
39. Helper enrollment v3 (UNVERIFIED) — the box requires v3 for helpers, and no v3 builder was found in either inspected client.
40. Type 35 conversation metadata emission (UNVERIFIED) — the iOS emission is inspected, but the Android counterpart was not inspected in this synthesis.
41. GET /events/:id (UNVERIFIED) — the box offers it, and neither inspected client uses it, so it is not scored as a phone gap.

## Counts (checklist rows in the tables below, 94 rows)

| Verdict | Rows |
|---|---:|
| MATCH | 53 |
| PARTIAL | 15 |
| DIFFERENT | 5 |
| MISSING | 14 |
| KNOWN-GAP | 4 |
| UNVERIFIED | 3 |
| FACADE | 0 |
| Total | 94 |

Note: `FACADE` appears only as the Lobby mechanism note inside the `KNOWN-GAP` rows, because the brief tells this audit to mark Lobby `KNOWN-GAP` and move on. Each table row counts once, even when the row names a small route group, and blob rows are counted under Photos and push rows under Calls so Sync plumbing does not count them again.

## Enrollment & identity

| Route or type | iOS evidence | Android evidence | Box evidence | Verdict |
|---|---|---|---|---|
| POST /enroll/begin | Client.swift:1111-1145 with fledgling fields | NodeClient.kt:558-580,375-387 no fledgling, extra invite_code | api.rs:905,3548-3563 ignores invite_code | PARTIAL |
| POST /enroll/approve | Client.swift:1272-1307 v2, Digests.swift:225-248 | NodeClient.kt:640-667 legacy digest Digests.kt:92-101 | api.rs:3974-4090 v1 plain only, v3 for helper | DIFFERENT |
| Presence challenge and TWPRESENCE | Client.swift:1194-1212, Digests.swift:302-316 | NodeClient.kt:613-624,707-711, Digests.kt:127-135 | api.rs:909,3674ff, identity.rs:713-719 | MATCH |
| TWREQUEST scheme | Client.swift:915-940, Digests.swift:71-93 | Identity.kt:27-40, Digests.kt:19-36 | api.rs:211-261 | MATCH |
| Remote invite, cancel and remote-add | Client.swift:2272-2310, RemoteInvite.swift:163-341 | Absent in full wire search | api.rs:911-914,9910-10364 | MISSING |
| POST /enroll/remote-redeem | Client.swift:2313-2329 | Absent | api.rs:913,10153ff | MISSING |
| Backup-key register, read and remove | Client.swift:1346-1374, Digests.swift:255-268 | NodeClient.kt:1369-1392, Digests.kt:104-112 | api.rs:916,1047 | MATCH |
| POST /enroll/backup-approve | Client.swift:1379-1393, Digests.swift:274-289 | NodeClient.kt:1394-1402, Digests.kt:115-124 | api.rs:910, identity.rs:479-492 | MATCH |
| Device add (no dedicated route) | Enrollment.swift:512-535 reuses begin or bless | Identity.kt:20-24, NodeClient.kt:558-667 | api.rs:922-924 has no add route | MATCH |
| GET /health and POST /auth/login | Client.swift:1085,1101 | Absent | api.rs:896,904 | MISSING |
| Node info, setup status and founder | Client.swift:1092,1153,1185 | NodeClient.kt:519,531,551 | api.rs:897,917-918 | MATCH |
| Enroll pending and status | Client.swift:1316-1335,1399 | NodeClient.kt:584,597-604 | api.rs:907-908 | MATCH |
| Helper approval v3 | Digests.swift:225-248 v2 only | Digests.kt:92-101 no v3 | api.rs:4008-4010 requires v3 | UNVERIFIED |

## Messaging

| Route or type | iOS evidence | Android evidence | Box evidence | Verdict |
|---|---|---|---|---|
| POST /messages/submit and type 25 share | Client.swift:1428-1433,1520-1525 | NodeClient.kt:1063-1069,776-782, Chat.kt:15-93 | api.rs:898,920,5757-5776 | MATCH |
| Recent and conversation reads | Client.swift:1436-1463 | NodeClient.kt:1071-1077,1404-1409 | api.rs:899-900 | MATCH |
| GET /messages/conversations | Client.swift:1458-1463 | Absent, threads derived locally | api.rs:901 | MISSING |
| Replies payload v2 | Messaging.swift:144-163 | Records.kt:86-101, AppViewModel.kt:3540-3563 | Opaque payload | MATCH |
| GroupMessage fields | Messages.swift:519-548 fields 1-4 | Messages.kt:344-368 fields 1-2 only | Opaque store | PARTIAL |
| Reactions type 163 and read | Client.swift:1561-1580, Digests.swift:359-394 | Records.kt:7-15, NodeClient.kt:1089-1092 | reactions.rs:45, api.rs:926 | MATCH |
| Missed notes type 172 and read | MissedNotes.swift:37-82, Client.swift:1586-1592 | MissedNotes.kt:68-83, NodeClient.kt:1140-1141 | missed.rs:31, api.rs:950 | MATCH |
| Group-call note type 173 parse | GroupCalls.swift:224-263 fields to 10 | GroupCalls.kt:21-67 drops field 10 | groupcalls.rs:28 fields 1-8 | PARTIAL |
| Type 35 metadata emission | GroupSession.swift:519-560 | Not inspected in this synthesis | sessions.rs:86 | UNVERIFIED |
| Users and group management | Client.swift:1420,1475-1511 | NodeClient.kt:715-769 | api.rs:902,919,1002-1019 | MATCH |

## House

| Route or type | iOS evidence | Android evidence | Box evidence | Verdict |
|---|---|---|---|---|
| Type 179 announcement submit | Client.swift:41,1520-1524, Announcements.swift:56-128 | Announcements.kt:75-80, NodeClient.kt:776-780 | intercom.rs:21, api.rs:6493-6532 | MATCH |
| GET /announcements | Client.swift:1529-1539 | NodeClient.kt:1206-1211 | api.rs:958,8676-8701 | MATCH |
| Recent type 179 read | AppModel.swift:4007-4041 resolves member | AppViewModel.kt:3700-3708 member left empty | api.rs:921 | PARTIAL |
| Bulletin group choice | House.swift:302-313 subset, no auto-create found | AppViewModel.kt:1177-1188 exact and auto-create | api.rs:919 no bulletin concept | DIFFERENT |
| Intercom as distinct route | AppModel.swift:4044-4075 uses 179 | AppViewModel.kt:3724-3742 uses 179 | intercom.rs:1-8 type 179 only | MATCH |

## Events

| Route or type | iOS evidence | Android evidence | Box evidence | Verdict |
|---|---|---|---|---|
| Type 162 create | Client.swift:2005-2012 direct route | AppViewModel.kt:3901-3902 generic submit | api.rs:11450-11467 and 6085-6115 accept both | DIFFERENT |
| GET /events | Client.swift:1974-1982 30-day window | NodeClient.kt:1293-1314 full range | api.rs:925,11603-11630 | PARTIAL |
| PUT /events/:id | Client.swift:2014-2021 | NodeClient.kt:1316-1324 | api.rs:11468-11509 | MATCH |
| DELETE /events/:id | Client.swift:2023-2030 | NodeClient.kt:1332-1339 | api.rs:11511-11560 | MATCH |
| Type 180 RSVP submit | EventRsvps.swift:58-86 | EventRsvps.kt:29-63 | rsvp.rs:22, api.rs:6535-6560 | MATCH |
| GET /events/rsvps | Client.swift:1984-1996 | NodeClient.kt:1154-1160 | api.rs:8714ff | MATCH |
| GET /events/:id | Absent | Absent | api.rs:11563ff exists | UNVERIFIED |

## Photos

| Route or type | iOS evidence | Android evidence | Box evidence | Verdict |
|---|---|---|---|---|
| Type 165 blob announce | PhotoComments.swift:255-324 | Photos.kt:343-374 | blobs.rs:78, api.rs:6177-6200 | MATCH |
| PUT /blobs/:id | Client.swift:1761-1781 | NodeClient.kt:877-905 | api.rs:6951-7003 | MATCH |
| GET /blobs/:id | Client.swift:1841-1858 hash check | NodeClient.kt:907-911, AppViewModel.kt:1345-1346 | api.rs:6951ff | MATCH |
| Photo wall recent 165 | Client.swift:1670-1698 | AppViewModel.kt:1322-1329 | api.rs:921 | MATCH |
| Type 184 photo post | PhotoPosts.swift:105-170 | Photos.kt:98-147 | photoposts.rs:24, api.rs:6421-6445 | MATCH |
| GET /photo-posts | Client.swift:1700-1709 | NodeClient.kt:1183-1188 | api.rs:954,8825-8855 | MATCH |
| Type 176 photo comment | PhotoComments.swift:346-411 | Photos.kt:181-233 | photocomments.rs:23, api.rs:6395-6419 | MATCH |
| GET /photo-comments | Client.swift:1711-1723 | NodeClient.kt:1190-1196 since 0 | api.rs:8760-8823 | MATCH |
| Recent 176 merge | AppModel.swift:5180-5200 | Absent, dedicated read only | api.rs:11803 | PARTIAL |

## Watch together

| Route or type | iOS evidence | Android evidence | Box evidence | Verdict |
|---|---|---|---|---|
| GET /watch/items | Client.swift:1804-1810 | NodeClient.kt:821-843 | api.rs:939,7182 | MATCH |
| Type 166 item submit | No builder found | Wire only Watch.kt:315, no app call | watch.rs:29, api.rs:6206 | PARTIAL |
| DELETE /watch/items/:id | Absent | Absent | api.rs:7266 | MISSING |
| GET /watch/progress | Client.swift:1813-1820 | NodeClient.kt:845-859 | api.rs:940,7433 | MATCH |
| Type 167 progress submit | Watch.swift:174-214, AppModel.swift:3067-3074 | Wire only, app never calls | watch.rs:32, api.rs:6231 | PARTIAL |
| Stream token and blob stream | Client.swift:1823-1838 | NodeClient.kt:862-879 | api.rs:941,6885 | MATCH |
| TV read and type 169 | Client.swift:1868-1896, TV.swift:167-186 | NodeClient.kt:932-934, Tv.kt:187-195 | api.rs:947, tv.rs:38 | MATCH |
| Couch read and type 170 | Client.swift:1873-1902, TV.swift:190-205 | NodeClient.kt:951-953, Tv.kt:204-209 | api.rs:948, tv.rs:41 | MATCH |
| Chat read and type 171 | Client.swift:1883-1908 truncates at 500 | NodeClient.kt:962-965 rejects over 500 | api.rs:949, tv.rs:44 | MATCH |

## Calls

| Route or type | iOS evidence | Android evidence | Box evidence | Verdict |
|---|---|---|---|---|
| Type 168 signal | Calls.swift:34-127, Client.swift:1915-1916 | Calls.kt:102-168, AppViewModel.kt:1833 | calls.rs:40, api.rs:5715 | MATCH |
| GET /calls/signals | Client.swift:1960-1969 | NodeClient.kt:983-988 | api.rs:942,7564 | MATCH |
| Group mesh types 173 and 168 | GroupCalls.swift:224-263,477-495 | GroupCalls.kt:87-101,267-282 | groupcalls.rs and calls.rs dispatch | MATCH |
| TURN credentials | Client.swift:1942-1947 | NodeClient.kt:1006-1012 | api.rs:943,9040 | MATCH |
| POST /calls/stats | CallReliability.swift:295-340 with device key | CallReliability.kt:196-220 without device key | api.rs:944,9095 fallback | PARTIAL |
| Push register | Client.swift:1919-1929 with device key | NodeClient.kt:1028-1035 token only | api.rs:945,9325 fallback | PARTIAL |
| Push unregister | Client.swift:1931-1939 with device key | NodeClient.kt:1037-1043 token only | api.rs:946,9390 | PARTIAL |

## Lobby

| Route or type | iOS evidence | Android evidence | Box evidence | Verdict |
|---|---|---|---|---|
| Type 177 presence | Lobby.swift:187-208, LobbySession.swift:60-141 | Absent, group-call facade AppViewModel.kt:330 | lobby.rs:22, api.rs:6446 | KNOWN-GAP |
| GET /lobby/presence | Client.swift:1622-1655 | Absent | api.rs:956,8850 | KNOWN-GAP |
| Type 178 signal | Lobby.swift:210-235, LobbySession.swift:261 | Absent, uses call signals | lobby.rs:23, api.rs:6471 | KNOWN-GAP |
| GET /lobby/signals | Client.swift:1658-1665 | Absent | api.rs:957,8884 | KNOWN-GAP |

## Games

| Route or type | iOS evidence | Android evidence | Box evidence | Verdict |
|---|---|---|---|---|
| Type 174 record and GET /games | GameEnvelopes.swift:58-125, Client.swift:1596-1604 | Games.kt:122-137, NodeClient.kt:1108-1122 | games.rs:35, api.rs:951,6335-6377 | MATCH |
| Type 175 chat and GET /game-chat | GameEnvelopes.swift:82-99, Client.swift:1606-1615 | Games.kt:154-167, NodeClient.kt:1126-1137 | games.rs:38, api.rs:952,8941-8975 | MATCH |

## Chores

| Route or type | iOS evidence | Android evidence | Box evidence | Verdict |
|---|---|---|---|---|
| Type 181 definition | Chores.swift:40-59,131-214 proper JSON encoding | Chores.kt:77-86 weak escaping, NodeClient.kt:1173-1175 | chores.rs:19,189-224 strict JSON | PARTIAL |
| Type 182 update and GET /chores | Chores.swift:61-187, Client.swift:1739-1759 | Chores.kt:99-130, NodeClient.kt:1166-1179 | chores.rs:21, api.rs:959,8644-8672 | MATCH |

## Location

| Route or type | iOS evidence | Android evidence | Box evidence | Verdict |
|---|---|---|---|---|
| Type 164 submit and tombstone | Locations.swift:198-263 | Locations.kt:17-34, LocationSharing.kt:96-97 | locations.rs:52,280-390 | MATCH |
| GET /locations | Client.swift:1785-1793 | NodeClient.kt:801-816 | api.rs:927,11733-11770 | MATCH |
| Empty keywrap rule | Locations.swift:242-249 and peers | Locations.kt:28-30 and peers | locations.rs:315-323 rejects keywraps | MATCH |
| Approximate rounding | Locations.swift:99-123 nearest point | Locations.kt:42-64 floor and clamp | locations.rs:291-301 stores as given | DIFFERENT |
| Legacy location routes | Absent | Absent | api.rs:903,1024-1031 | MISSING |

## Monitoring

| Route or type | iOS evidence | Android evidence | Box evidence | Verdict |
|---|---|---|---|---|
| GET /monitoring/flags | Client.swift:2235-2241 | NodeClient.kt:1257-1263 | api.rs:11104-11139 | MATCH |
| GET /monitoring/conversations | Client.swift:2202-2208 | NodeClient.kt:1226-1232 | api.rs:10996-11027 | MATCH |
| GET /monitoring/thread | Client.swift:2210-2221 | NodeClient.kt:1234-1245 | api.rs:11029-11077 | MATCH |
| GET /monitoring/messages | Client.swift:2223-2233 | NodeClient.kt:1247-1255 | api.rs:11079-11102 | MATCH |
| Scan inputs (box-only scan) | No phone submit, local search only | No phone submit, local search only | scanner.rs:953-1125 | MATCH |
| Flag jump and local search | Monitoring.swift:432-511 | Monitoring.kt:285-298 | store.rs:571-696 | MATCH |

## Family admin

| Route or type | iOS evidence | Android evidence | Box evidence | Verdict |
|---|---|---|---|---|
| GET /family/roles | Client.swift:2103-2109 | NodeClient.kt:1217-1222 drops extra fields | api.rs:9603-9673 | PARTIAL |
| POST /family/roles | Client.swift:2111-2133 | Absent | api.rs:9675-9720 | MISSING |
| Visibility read and write | Client.swift:2135-2198 | NodeClient.kt:1265-1291 | api.rs:10707-10871 | MATCH |
| Monitoring master switch | Client.swift:2243-2257 | Absent, embedded flag only | api.rs:9827-9862 | MISSING |
| Device lists | Client.swift:2048-2064 | Absent | api.rs:5349-5478 | MISSING |
| POST /devices/revoke | Client.swift:2066-2099 member and parent modes | Absent | api.rs:5496-5644 founder only — both-wrong flag | DIFFERENT |
| POST /family/remove | Client.swift:2259-2267 | Absent | api.rs:10591-10650 | MISSING |
| Household config | Client.swift:2034-2045 read only | NodeClient.kt:1349-1365 read and write | api.rs:928 accepts both | PARTIAL |

## Sync plumbing

| Route or type | iOS evidence | Android evidence | Box evidence | Verdict |
|---|---|---|---|---|
| POST /content/submit | Client.swift:1518-1525 protobuf label | NodeClient.kt:776-792 octet-stream label | api.rs:5757-5786 ignores label | PARTIAL |
| Polling via /content/recent | Client.swift:1541-1553 | NodeClient.kt:1046-1059 | api.rs:11803-11885, no changes route | MATCH |
| GET /sync/status | Client.swift:2331-2338 | NodeClient.kt:1341-1346 | api.rs:8436-8479 | MATCH |
| Gossip routes | Absent | Absent | api.rs:894-895 | MISSING |
| Box-to-box sync routes | Absent except status | Absent except status | api.rs:960-976 | MISSING |
| Datasets and neighborhood | Absent | Absent | api.rs:1501-1504,977-979 | MISSING |
| Parent-links, capabilities, legacy types | Absent as envelopes | Absent as envelopes | api.rs:929,937, gossip.rs:82-88 | MISSING |

Blob upload and download are counted once under Photos and are not repeated here. Push is counted once under Calls and is not repeated here.

## What could not be determined

None of the items below was upgraded to `MATCH`. Each item stays `UNVERIFIED` until the named check is done.

1. Helper enrollment: box requires approval_version 3 + TWENROLLAPPROVE3 (api.rs:4008-4010, identity.rs:385-414) but no v3 builder found in iOS Digests.swift:225-248 or Android Digests.kt:92-101 — UNVERIFIED whether either client can enroll a helper
2. Messaging type 35 conversation metadata: iOS emission GroupSession.swift:519-560 inspected, Android counterpart not inspected — UNVERIFIED
3. Events GET /events/:id: box api.rs:2302-2307 exists, neither client inspected uses it — UNVERIFIED as client feature, not scored MATCH/MISSING as phone gap
4. House bulletin iOS auto-create: House.swift:302-313 selection only inspected, feature-host/house-load path not fully traced — UNVERIFIED (DIFFERENT selection verdict stands on inspected code)
5. Push multi-device: whether box resolve_push_device api.rs:9325-9390 rejects Android device_pubkey-less register for multi-device members; Android PushRegistrar caller not opened — UNVERIFIED
6. Device revoke iOS parent caller: Client.swift:2080-2099 fields read, UI/AppModel parent-revoke site and live box rejection not opened/tested — UNVERIFIED beyond code inference
7. Live network acceptance of Android octet-stream vs iOS x-protobuf on /content/submit not tested; code shows box api.rs:5757-5775 ignores header — UNVERIFIED live
8. Per-field proto equality for all builders (Photos/Watch/Games/Chores vs iOS Wire and box parsers) spot-checked only — UNVERIFIED exhaustive
9. Android app reachability of every NodeClient wire method (dead-code check) not traced for all methods — UNVERIFIED
10. iOS POST /calls/stats device_pubkey inclusion condition beyond CallReliability.swift:295-340 struct read (340+ not fully read) — UNVERIFIED condition
11. Whether iOS app ever submits type 166 watch items from UI (grep absence only, not full UI read) — UNVERIFIED
12. Box-to-box gossip/sync internal agreement beyond route/auth surface (sync.rs/gossip.rs) not audited — UNVERIFIED
13. Box-only low-numbered envelope types e.g. type 100 fixtures and full store.rs fold registry not exhaustively enumerated — UNVERIFIED, not counted as client gaps
14. Intercom vs bulletin distinct type: both clients use single 179, separate bulletin-group type absence not confirmed beyond inspected code — UNVERIFIED
15. Location type164 dispatch through box content-submit inferred from store.rs:737/locations.rs, not live-traced — UNVERIFIED live
