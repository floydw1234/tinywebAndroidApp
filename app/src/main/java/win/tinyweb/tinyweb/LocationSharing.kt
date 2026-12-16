package win.tinyweb.tinyweb

import android.content.Context
import android.location.Geocoder
import android.util.Log
import win.tinyweb.wire.Approximate
import win.tinyweb.wire.Locations
import win.tinyweb.wire.MonotonicStamper
import win.tinyweb.wire.NodeClient
import win.tinyweb.wire.PublishPolicy
import java.util.Locale

/** Per-family location sharing modes, stored on [Family]. */
object LocationModes {
    const val OFF = "off"
    const val WHILE_USING = "while_using"
    const val ALWAYS = "always"
}

/** "just now" / "5 min ago" / "2 h ago" / "3 d ago" for a fix time. */
fun freshnessText(updatedAt: Long, nowSeconds: Long): String {
    val age = (nowSeconds - updatedAt).coerceAtLeast(0)
    return when {
        age < 60 -> "just now"
        age < 3600 -> "${age / 60} min ago"
        age < 86400 -> "${age / 3600} h ago"
        else -> "${age / 86400} d ago"
    }
}

/** Reverse-geocoded place name on this phone, or null when unavailable. */
object PlaceNames {
    @Suppress("DEPRECATION")
    fun reverse(context: Context, latitude: Double, longitude: Double): String? = try {
        val results = Geocoder(context, Locale.getDefault()).getFromLocation(latitude, longitude, 1)
        val a = results?.firstOrNull()
        when {
            a == null -> null
            !a.locality.isNullOrBlank() && !a.adminArea.isNullOrBlank() -> "${a.locality}, ${a.adminArea}"
            !a.locality.isNullOrBlank() -> a.locality
            !a.featureName.isNullOrBlank() -> a.featureName
            !a.adminArea.isNullOrBlank() -> a.adminArea
            else -> null
        }
    } catch (e: Exception) { null }
}

/**
 * Publishes fixes for families whose mode matches [modes]. Owns the
 * per-family monotonic stamp and last-published state on disk, so the
 * ViewModel (while-using) and the foreground service (always) share
 * exactly one publish path. Approximate rounding happens here, on
 * device, before signing — the precise fix is never sent in that mode.
 */
class LocationPublisher(context: Context) {
    private val appContext = context.applicationContext
    private val store = FamilyStore(appContext)

    /** Returns the families that published (with their new stamp/state). */
    fun onFix(latitude: Double, longitude: Double, accuracyMeters: Double, modes: Set<String>): List<Family> {
        val now = System.currentTimeMillis() / 1000
        val families = try {
            store.loadAll()
        } catch (e: FamilyStoreOpenException) {
            // Unreadable store: publish nothing, write nothing.
            Log.e("TinyWebLocation", "family store could not be opened; location publish refused: ${e.cause?.message ?: e.message}", e)
            return emptyList()
        }
        if (families.isEmpty()) return emptyList()
        val updated = mutableListOf<Family>()
        val next = families.map { fam ->
            if (!fam.identity.enrolled || fam.locationMode !in modes) return@map fam
            if (!PublishPolicy.shouldPublish(fam.locLastLat, fam.locLastLon, fam.locLastPublishedAt, latitude, longitude, now)) return@map fam
            val published = publish(fam, latitude, longitude, accuracyMeters, sharingOff = false, now) ?: return@map fam
            updated.add(published); published
        }
        if (updated.isNotEmpty()) store.enqueueSave(next, store.activeIndex())
        return updated
    }

    /** Best-effort tombstone for one family; returns its new state on success, null otherwise. */
    fun publishTombstone(family: Family): Family? {
        val now = System.currentTimeMillis() / 1000
        // Load first, exactly as onFix: on an unreadable store nothing is
        // published and nothing is persisted over the unreadable record.
        val families = try {
            store.loadAll()
        } catch (e: FamilyStoreOpenException) {
            Log.e("TinyWebLocation", "family store could not be opened; tombstone publish refused: ${e.cause?.message ?: e.message}", e)
            return null
        }
        val updated = publish(family, 0.0, 0.0, 0.0, sharingOff = true, now) ?: return null
        store.enqueueSave(families.map { if (it.id == family.id) updated else it }, store.activeIndex())
        return updated
    }

    private fun publish(fam: Family, lat: Double, lon: Double, acc: Double, sharingOff: Boolean, now: Long): Family? {
        val stamper = MonotonicStamper(fam.locationStamp)
        val ts = stamper.next(now)
        val (sendLat, sendLon, sendAcc) = when {
            sharingOff -> Triple(0.0, 0.0, 0.0)
            fam.locationPrecise -> Triple(lat, lon, acc)
            else -> {
                val (rLat, rLon) = Approximate.round(lat, lon)
                // Rounded to ~1 km: never claim a tighter accuracy either.
                Triple(rLat, rLon, maxOf(acc, 1000.0))
            }
        }
        val env = if (sharingOff) Locations.buildTombstoneEnvelope(fam.identity, ts)
            else Locations.buildLocationEnvelope(fam.identity, sendLat, sendLon, sendAcc, ts)
        val url = win.tinyweb.wire.NodeUrlGate.resolvedBaseUrl(fam.identity.nodeBaseUrl) ?: return null
        return try {
            NodeClient(url, BuildConfig.TW_DEV_KEY, fam.tlsCertSha256).submitContent(fam.identity, env)
            fam.copy(locationStamp = ts, locLastLat = if (sharingOff) null else lat, locLastLon = if (sharingOff) null else lon, locLastPublishedAt = if (sharingOff) 0L else now)
        } catch (e: Exception) { null }
    }
}
