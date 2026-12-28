package win.tinyweb.tinyweb

import android.content.Context
import win.tinyweb.wire.BoxBase
import win.tinyweb.wire.BoxPlaces
import win.tinyweb.wire.BoxRoutes

/**
 * What each box said of where it is, kept on the phone by the address its
 * families are saved under, so the app finds a box whose address has
 * stopped even right after it starts. Nothing here is secret: the box
 * tells anyone who asks.
 */
object BoxMemory {
    const val PREFS: String = "box_places"

    @Volatile private var opened = false

    /** Every process that reads the saved families opens this with them ([FamilyStore]). */
    @Synchronized
    fun open(context: Context, routes: BoxRoutes = BoxRoutes.shared) {
        if (opened && routes === BoxRoutes.shared) return
        val prefs = prefs(context)
        for ((box, line) in prefs.all) {
            (line as? String)?.let(BoxPlaces::fromStored)?.let { routes.know(box, it) }
        }
        routes.keeper = object : BoxRoutes.Keeper {
            override fun learned(box: String, places: BoxPlaces) =
                prefs.edit().putString(box, places.stored()).apply()

            // With the app not running, the next check after it starts moves the family.
            override fun moved(from: String, to: String, pin: String) { PhoneModel.runningOrNull()?.boxMoved(from, to, pin) }
        }
        if (routes === BoxRoutes.shared) opened = true
    }

    /** Drops every box that no family on this phone lives on. */
    fun keepOnly(context: Context, families: List<Family>) {
        val lived = families.map { BoxBase.box(it.identity.nodeBaseUrl) }.toSet()
        val prefs = prefs(context)
        prefs.edit().apply { (prefs.all.keys - lived).forEach { remove(it) } }.apply()
    }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}

/** This family's record once its box is at [to]; its neighborhoods live on the same box and go with it. */
fun Family.movedTo(to: String, pin: String): Family = copy(
    identity = identity.copy(nodeBaseUrl = to + BoxBase.dataset(identity.nodeBaseUrl)),
    tlsCertSha256 = pin,
    neighborhoods = neighborhoods.map { it.copy(hoodBaseUrl = to + BoxBase.dataset(it.hoodBaseUrl)) },
)
