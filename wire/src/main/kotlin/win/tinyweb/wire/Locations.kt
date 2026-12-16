package win.tinyweb.wire

import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Location sharing (content type 164): signed-not-encrypted records,
 * ~1 km approximate rounding, a monotonic version stamper, and the
 * significant-change publish policy. Family coordination only;
 * the node keeps only the newest record per member, no history.
 */
object Locations {

    fun buildLocationEnvelope(
        actor: Identity, latitude: Double, longitude: Double, accuracy: Double,
        updatedAt: Long, sharingOff: Boolean = false,
    ): Envelope {
        val unsigned = MemberLocation(
            latitude, longitude, accuracy, updatedAt,
            actor.memberPubkey, actor.devicePubkey, sharingOff = sharingOff,
        )
        val sig = Crypto.ed25519Sign(Digests.locationDigest(unsigned), actor.deviceSecret)
        val record = unsigned.copy(signature = sig)
        val payload = record.serialize()
        val header = EnvelopeHeader(1, ContentTypes.MEMBER_LOCATION, 1, updatedAt, actor.devicePubkey, emptyList(), ByteArray(0))
        val envSig = Crypto.ed25519Sign(Digests.envelopeDigest(header, payload), actor.deviceSecret)
        return Envelope(header, ByteArray(24), actor.devicePubkey, payload, emptyList(), envSig)
    }

    fun buildTombstoneEnvelope(actor: Identity, updatedAt: Long): Envelope =
        buildLocationEnvelope(actor, 0.0, 0.0, 0.0, updatedAt, sharingOff = true)

    fun verifyLocation(record: MemberLocation): Boolean {
        if (record.actorMemberPubkey.size != 32 || record.actorDevicePubkey.size != 32) return false
        return Crypto.ed25519Verify(record.signature, Digests.locationDigest(record), record.actorDevicePubkey)
    }
}

/** Approximate rounding to a ~1 km grid, done on device before signing. */
object Approximate {
    /** Latitude step: 1000 m in degrees (111320 m per degree). */
    const val LAT_STEP: Double = 1000.0 / 111320.0

    /** Longitude step for an already-rounded latitude: scaled by cos(latitude). */
    fun lonStep(roundedLatitude: Double): Double {
        val c = cos(roundedLatitude * PI / 180.0).coerceAtLeast(0.01)
        return LAT_STEP / c
    }

    /**
     * Snap (lat, lon) to the nearest point of the ~1 km grid on each
     * axis, ties away from zero — the iOS `Locations.approximate` rule
     * (`(x / step).rounded() * step`). The longitude step comes from the
     * already-rounded latitude, so |result - input| <= step / 2 per axis
     * and rounding an already-rounded fix changes nothing.
     */
    fun round(latitude: Double, longitude: Double): Pair<Double, Double> {
        val rLat = snapToNearest(latitude, LAT_STEP)
        val step = lonStep(rLat)
        val rLon = snapToNearest(longitude, step)
        return rLat to rLon
    }

    /** Nearest multiple of [step]; exact halves go away from zero. */
    private fun snapToNearest(value: Double, step: Double): Double {
        val q = value / step
        val nearest = if (q >= 0.0) floor(q + 0.5) else ceil(q - 0.5)
        return nearest * step
    }
}

/** Great-circle distance in meters (haversine, mean earth radius). */
object GeoMath {
    fun distanceMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val dLat = (lat2 - lat1) * PI / 180.0
        val dLon = (lon2 - lon1) * PI / 180.0
        val a = sin(dLat / 2) * sin(dLat / 2) +
            cos(lat1 * PI / 180.0) * cos(lat2 * PI / 180.0) * sin(dLon / 2) * sin(dLon / 2)
        return 6371000.0 * 2 * kotlin.math.atan2(sqrt(a), sqrt(1 - a))
    }
}

/**
 * Strictly increasing version clock: next = max(now, lastUsed + 1).
 * Callers persist [lastUsed] per family and restore it on start.
 */
class MonotonicStamper(initialLastUsed: Long = 0L) {
    var lastUsed: Long = initialLastUsed
        private set

    @Synchronized
    fun next(nowSeconds: Long): Long {
        val v = maxOf(nowSeconds, lastUsed + 1)
        lastUsed = v
        return v
    }
}

/**
 * Significant-change publish policy: publish when the device moved at
 * least [MIN_DISTANCE_METERS] from the last published fix, or at least
 * [MIN_INTERVAL_SECONDS] have passed since it. This mirrors
 * significant-change location updates (no continuous polling).
 */
object PublishPolicy {
    const val MIN_DISTANCE_METERS: Double = 100.0
    const val MIN_INTERVAL_SECONDS: Long = 300L

    fun shouldPublish(
        lastLat: Double?, lastLon: Double?, lastPublishedAt: Long,
        newLat: Double, newLon: Double, nowSeconds: Long,
    ): Boolean {
        if (lastLat == null || lastLon == null || lastPublishedAt == 0L) return true
        if (nowSeconds - lastPublishedAt >= MIN_INTERVAL_SECONDS) return true
        return GeoMath.distanceMeters(lastLat, lastLon, newLat, newLon) >= MIN_DISTANCE_METERS
    }
}
