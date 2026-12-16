# Brief: Row 26 Android half — Approximate.round snaps to nearest (android-audit-partials-p2 row 26)

Backlog item `android-audit-partials-p2` row 26. Wire proof:
`~/worker-logs/partials-row26-proof-report.md` — box half PASS (stores all three
forms verbatim, rejects only out-of-range/non-finite), cross-client FAIL by
design: for one precise fix (lat 39.7392, lon -104.9903) Android floor pins to
(39.73230326985268, -105.00008502525773) while iOS nearest pins to
(39.741286381602585, -104.9904062037454), ~1.3 km apart; joint rule in slice-2
`REPORT.md` row 26. This slice is the Android half only, at its owner: snap
mode floor → nearest in wire `Approximate.round`. No merge, no install.

## Job

Change only the snap mode in `Approximate.round`
(`wire/src/main/kotlin/win/tinyweb/wire/Locations.kt:58-63`) from floor
(cell origin) to nearest grid point — the iOS rule in
`Locations.approximate` (`~/tinywebIosApp/TinyWeb/Protocol/Locations.swift:110-124`,
`(x / step).rounded() * step`, Swift `.rounded()` = round half away from
zero). Keep everything Android already gets right exactly as is:

- `lonStep` math unchanged. Independently rechecked before coding (Dec 16):
  Android `LAT_STEP / max(cos(roundedLat), 0.01)` and iOS
  `1000 / (111320 * max(cos(roundedLat), 0.01))` agree to ~1e-18 (pure fp
  association) at lat 0, 39.74, 60, 89, -33.87; nearest snap then reproduces
  the proof's iOS pin bit-for-bit in an independent python transcription.
  Only the snap mode differs.
- Accuracy widening unchanged: app `LocationPublisher.publish`
  (`LocationSharing.kt:103-107`) still sends `maxOf(acc, 1000.0)` for
  approximate fixes. (iOS not widening is the separate iOS half of the joint
  fix; cross-client PASS still needs that half — see below.)
- Precise pass-through unchanged: `locationPrecise` fixes still send
  lat/lon/acc untouched (`LocationSharing.kt:102`); tombstone path untouched.

## Hierarchy fit / ownership (who owns the state this touches)

- **Wire `Approximate` owns the grid snap — and only the snap.** It is a pure
  function (`Locations.kt:43-64`): no persisted state, no cache, no format.
  This change alters its rounding rule in that one place. No other caller
  copies the rule (sole caller: `LocationPublisher.publish`).
- **App `LocationPublisher` owns the mode branch and the accuracy claim.**
  `publish` decides precise vs approximate vs tombstone, widens approximate
  accuracy to `max(acc, 1000)`, and stores this family's publish-policy state
  (`locLastLat/locLastLon/locLastPublishedAt` = the precise input fix,
  `locationStamp` = monotonic stamp) on the `Family` record through
  `FamilyStore`'s single writer. None of that state, field, or branch
  changes shape or meaning; the stored last-fix stays the precise input, so
  `PublishPolicy` behaviour is untouched.
- **Wire `Locations.buildLocationEnvelope` / `buildTombstoneEnvelope` own
  type-164 signing** over already-rounded coordinates (`Locations.kt:17-34`).
  Unchanged: same record fields, same TWLOC digest, same envelope. The
  signer takes coordinates as given on both clients; it is not a second
  rounding owner.
- **The box owns acceptance only** (`verify_location_envelope_inner`,
  `~/TinywebRust/rust/src/locations.rs` — finite lat ∈ [-90,90], lon ∈
  [-180,180], finite accuracy ≥ 0 on live updates; newest per member stored
  verbatim). No box change, and no box-side rounding: rounding is a pre-sign
  on-device privacy choice, so moving it box-side would create a second
  owner of the same rule. That remains forbidden here.
- **iOS mirror (not touched):** `Locations.approximate` owns the iOS snap;
  iOS still owes the accuracy widening (`max(reported, 1000)`) in its
  envelope build. Until that lands, row 26 is snap-consistent but not fully
  cross-client PASS (an iOS approximate pin can still claim acc 25 on a 1 km
  grid). This brief claims only the Android half, exactly as dispatched.

No persistent state is touched: no `Family` field/format change, no
migration, no second writer, format, fallback, or fitted special case.
Nearest-vs-floor is a pure value rule; rounded output is still signed,
submitted, and stored exactly as before.

## Defect detail (current code, verified Dec 16, 2026, branch wt-row26-android)

- `Approximate.round` floors both axes (`Locations.kt:59,61`:
  `floor(latitude / LAT_STEP) * LAT_STEP`, `floor(longitude / step) * step`
  with `step = lonStep(rLat)`). Any fix in the upper half of its cell snaps
  a full step down (~1 km lat); e.g. the proof fixture lands one lat step
  and one lon step (~828 m at lat 39.74°) below the iOS pin.
- `K4WireTest.approximateRoundingGridMath` currently pins the floor
  contract (`rLat <= lat && lat - rLat < LAT_STEP`, same for lon) — it must
  be updated to the nearest contract at the same owning layer (wire), with
  boundary cases: just below/above half-step on both axes, exact half-step
  ties (away from zero, matching Swift `.rounded()` — not Kotlin
  `round`/rint half-even and not `Math.round` half-up-toward-+∞; both
  disagree with iOS on negative/even ties), negative lat/lon, proof-fixture
  known pin, and idempotence (rounding a rounded fix changes nothing,
  since the lon step derives from the rounded latitude).

## Task

1. `Approximate.round`: snap each axis to the nearest grid point, ties away
   from zero; keep `LAT_STEP` and `lonStep` byte-identical. Update the doc
   comment (floor/cell-origin wording goes away; guarantee becomes
   |result − input| ≤ step/2 per axis).
2. Tests at the owning layer (wire `K4WireTest`): update
   `approximateRoundingGridMath` to the nearest contract and add boundary
   proof that floor and nearest now agree with the iOS rule (proof fixture
   pin, half-step boundaries, ties away from zero, southern/western signs,
   idempotence). No app-layer change; `LocationPublisher` widening/precise
   behaviour is already correct and stays covered by existing suites.
3. Run `:wire:test`, `:app:testDebugUnitTest`, and `assembleDebug`; report
   exact tallies. No live box proof in this slice (unit + independent
   transcription already anchor the iOS pin; box verbatim storage was
   proven by the dispatch proof report).

Hard rules: no shortcuts or weak shims — no special cases fitted to one
setup, no borrowed cross-scope state, no second writer/format for a record,
no silent fallback, no copy-pasted rule where one owner belongs. If the
only way were a shortcut, fix the model (ownership/hierarchy/shared gate)
instead and say so in the report. Every brief states hierarchy fit and
state ownership (above). Do NOT merge, do NOT install. Report to
`~/worker-logs/row26-android-fix-report.md`, marker
`/tmp/row26-android-fix.done`, only when verified complete.

## ROUTES (copied from the box parser in ~/TinywebRust/rust/src/api.rs location routes — verbatim rows, do not invent)

**No wire shape changes.** This slice changes only pre-sign coordinate
values computed on-device. Route, method, content type (164), record
fields, digest, envelope, and response shapes are all unchanged; the table
below is copied so the surface is on record field-by-field. Android
publishes via `NodeClient.submitContent` → `POST /content/submit`
(`NodeClient.kt:983-990`, `application/x-protobuf`) and reads back via
`NodeClient.locations` → `GET /locations` (`NodeClient.kt:1051-1068`). It
does not call `POST /location/update`, `GET /location/:user_id`, or
`GET /location/history/:user_id` for this flow.

Route enum (`pub enum Route`, api.rs:907), location rows verbatim:

```rust
    /// `POST /location/update` (locationApi.c)
    LocationUpdate,
    /// `GET /location/:user_id` (locationApi.c)
    Location { user_id: String },
    /// `GET /location/history/:user_id` (locationApi.c)
    LocationHistory { user_id: String },
    /// `POST /content/submit` (Phase C2, DESIGN.md §5)
    ContentSubmit,
    /// `GET /locations` — current location per sharing member.
    Locations,
```

Path matching, `pub fn route(path: &str) -> Route` (api.rs:1145), location
rows verbatim:

```rust
        "/location/update" => Route::LocationUpdate,
        "/content/submit" => Route::ContentSubmit,
        "/locations" => Route::Locations,
```

```rust
            if let Some(rest) = path.strip_prefix("/location/history/") {
                if !rest.is_empty() && !rest.contains('/') {
                    return Route::LocationHistory {
                        user_id: rest.to_string(),
                    };
                }
            }
            if let Some(rest) = path.strip_prefix("/location/") {
                if !rest.is_empty() && !rest.contains('/') {
                    return Route::Location {
                        user_id: rest.to_string(),
                    };
                }
            }
```

Dispatch methods (verbatim arms): `Route::ContentSubmit` POST →
`handle_content_submit`; `Route::Locations` GET → `handle_list_locations`;
`Route::LocationUpdate` POST → `handle_submit_location_update`;
`Route::Location` GET → `handle_get_location`;
`Route::LocationHistory` GET → `handle_get_location_history`. Box gate
(proof report, `locations.rs` `verify_location_envelope_inner`): live
updates must be finite, lat ∈ [-90,90], lon ∈ [-180,180], accuracy finite
≥ 0; tombstones exempt; newest record per member stored as sent. Nearest
snap can, exactly as iOS `approximate` does, carry a fix within half a step
of ±90/±180 just past the limit, where the box then rejects it — identical
on both clients, no clamping invented here (clamping would diverge from
the iOS rule this slice must match).
