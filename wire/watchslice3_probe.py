#!/usr/bin/env python3
"""Static probe for watch slice 3 Android (Linux, no device)."""
import pathlib
import sys

root = pathlib.Path(__file__).resolve().parents[1]
tv = (root / "wire/src/main/kotlin/win/tinyweb/wire/Tv.kt").read_text()
digests = (root / "wire/src/main/kotlin/win/tinyweb/wire/Digests.kt").read_text()
client = (root / "wire/src/main/kotlin/win/tinyweb/wire/NodeClient.kt").read_text()
player = (root / "app/src/main/java/win/tinyweb/tinyweb/TvPlayerScreen.kt").read_text()
model = (root / "app/src/main/java/win/tinyweb/tinyweb/AppViewModel.kt").read_text()
tests = (root / "wire/src/test/kotlin/win/tinyweb/wire/K6WireTest.kt").read_text()

checks = []


def ck(name, ok):
    checks.append((name, bool(ok)))


ck("proto: TvState playbackRate field", "val playbackRate: Double" in tv and "ProtoWriter.doubleField(12, playbackRate)" in tv)
ck("proto: parse field 12", "12 -> playback = java.lang.Double.longBitsToDouble" in tv)
ck("digest: f64 effective rate", "f64leBytes(TvMath.playbackRateEffective(s.playbackRate))" in digests)
ck("digest: doc mentions field 12", "playback_rate f64le" in digests)
ck("tv: playbackRateEffective", "fun playbackRateEffective(rate: Double)" in tv)
ck("tv: bounds 0.25-4", "PLAYBACK_RATE_MIN: Double = 0.25" in tv and "PLAYBACK_RATE_MAX: Double = 4.0" in tv)
ck("tv: PLAYBACK_RATES presets", "0.5, 0.75, 1.0, 1.25, 1.5, 2.0" in tv)
ck("tv: live position uses rate", "playbackRateEffective(playbackRate)" in tv and "livePositionSeconds(state: TvStateRow" in tv)
ck("tv: buildTvStateEnvelope validates rate", 'playback_rate must be between' in tv)
ck("client: TvStateRow playbackRate", "val playbackRate: Double" in tv and "playback_rate" in client)
ck("client: parse playback_rate key", 'extractJsonDouble(json, "playback_rate")' in client)
ck("app: tvSetPlaybackRate", "fun tvSetPlaybackRate" in model)
ck("ui: speed menu holder transport", "PLAYBACK_RATES.forEach" in player and "tvSetPlaybackRate" in player)
ck("ui: apply ExoPlayer speed", "setPlaybackSpeed" in player and "applyTvPlaybackSpeed" in player)
holder_idx = player.find("if (iHoldRemote)")
speed_idx = player.find("PLAYBACK_RATES.forEach")
ck("ui: speed only in holder branch", holder_idx >= 0 and speed_idx > holder_idx)
for fn in [
    "playbackRateProtoRoundTripAndEnvelope",
    "playbackRateEffectiveLivePositionAndJson",
]:
    ck(f"tests: {fn}", fn in tests)

fails = [n for n, ok in checks if not ok]
for n, ok in checks:
    print(("PASS " if ok else "FAIL ") + n)
print(f"{len(checks) - len(fails)}/{len(checks)} passed")
sys.exit(1 if fails else 0)