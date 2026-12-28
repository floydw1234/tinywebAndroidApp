package win.tinyweb.wire

import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.UnknownHostException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import javax.net.ssl.SSLHandshakeException

/** One way to a box: its base address, and the certificate to expect there. */
data class BoxPlace(
    val base: String,
    val pin: String?,
    /** At the box's local name nothing but its own certificate will do, whoever else vouches for one. */
    val onlyPin: Boolean = false,
)

/** What came back, and which box said so ([BoxPlaces.HEADER]). */
class BoxReply(
    val code: Int,
    val bytes: ByteArray,
    val boxKey: String?,
    val contentType: String? = null,
    val contentRange: String? = null,
)

/**
 * Finds each family's box: at its address, or by its local name while the
 * address doesn't reach it. The one owner of that choice for every request
 * this phone makes; the choice is never saved, only what the box said.
 */
class BoxRoutes(
    private val clock: () -> Long = System::currentTimeMillis,
    private val background: Executor = Executors.newSingleThreadExecutor { Thread(it, "box-routes").apply { isDaemon = true } },
) {
    /** Keeps what was learned with the family it belongs to. Called off the main thread. */
    interface Keeper {
        fun learned(box: String, places: BoxPlaces)

        /** The box has proved itself at [to]: every family on it at [from] is there now. [pin] is the certificate it showed. */
        fun moved(from: String, to: String, pin: String)
    }

    @Volatile var keeper: Keeper? = null

    private val routes = ConcurrentHashMap<String, Route>()

    /** What this phone knows of the box that [base] is on, read from the family's record. */
    fun know(base: String, places: BoxPlaces) {
        val route = routeOf(base)
        synchronized(route) {
            val known = route.places
            if (known == null) route.places = places else known.after(places)?.let { route.places = it }
        }
    }

    /** The box at [base] just said this itself, as when the founder changes the address: act on it now. */
    fun heard(base: String, said: BoxPlaces) = routeOf(base).hear(said)

    fun placesOf(base: String): BoxPlaces? = routes[BoxBase.box(base)]?.places

    /** Whether requests for [base] go to the box's local name now. */
    fun isLocal(base: String): Boolean = routes[BoxBase.box(base)]?.local == true

    /** Where a request for [base] goes now. [pin] is the certificate saved for the address. */
    fun place(base: String, pin: String?): BoxPlace {
        val route = routes[BoxBase.box(base)]
        return (route?.localPlace()?.takeIf { route.local } ?: route?.address)?.at(base) ?: BoxPlace(base, pin)
    }

    private fun BoxPlace.at(base: String) =
        if (this.base == BoxBase.box(base)) copy(base = base) else copy(base = this.base + BoxBase.dataset(base))

    private fun routeOf(base: String): Route = routes.getOrPut(BoxBase.box(base)) { Route(BoxBase.box(base)) }

    /**
     * Sends one request to the box, wherever it is. If it can't be reached
     * there, or something else answers, the other place is tried, and the
     * request goes again only when it is a plain read ([rereads]) or can't
     * have arrived the first time. [send] signs afresh each time.
     */
    fun carry(base: String, pin: String?, rereads: Boolean, send: (BoxPlace) -> BoxReply): BoxReply {
        val route = routeOf(base)
        val started = clock()
        if (route.local) route.lookForAddress(pin)
        val first = place(base, pin)
        var reply: BoxReply? = null
        var failure: Exception? = null
        try { reply = send(first) } catch (e: Exception) { failure = e }

        val known = route.places
        if (reply != null && (known == null || reply.boxKey == known.boxKeyHex)) {
            if (reply.boxKey != null) route.learnAgain(first)
            return reply
        }
        if (known == null) throw failure!!
        val other = route.choose(pin, started)?.at(base)?.takeIf { it != first }
        if (other != null && (rereads || neverArrived(reply, failure))) return send(other)
        if (reply?.boxKey != null) throw TlsPinException(NodeTlsPin.MISMATCH_PLAIN_MESSAGE)
        return reply ?: throw failure!!
    }

    private inner class Route(val box: String) {
        @Volatile var places: BoxPlaces? = null
        @Volatile var local = false

        /** Where the address proved itself last, when that isn't simply what the family's record says. */
        @Volatile var address: BoxPlace? = null
        private var chosenAt = Long.MIN_VALUE
        private var lostAt = Long.MIN_VALUE
        private var choice: BoxPlace? = null
        @Volatile private var askedAt = Long.MIN_VALUE
        @Volatile private var lookedAt = Long.MIN_VALUE

        fun localPlace(): BoxPlace? = places?.let { p -> p.local?.let { BoxPlace(it, p.tlsCertSha256, onlyPin = true) } }

        /**
         * The place where the box proves itself now, its address first; null
         * when it does nowhere. Requests that fail together share one look,
         * and a box just found nowhere isn't looked for again at once.
         */
        @Synchronized
        fun choose(pin: String?, since: Long): BoxPlace? {
            if (chosenAt != Long.MIN_VALUE && chosenAt >= since) return choice
            if (lostAt != Long.MIN_VALUE && clock() - lostAt < LOST_MS) return null
            val address = provenAddress(pin)
            choice = when {
                address != null -> address
                localPlace()?.let(::proves) == true -> localPlace().also { local = true; lookedAt = clock() }
                else -> null
            }
            chosenAt = clock()
            lostAt = if (choice == null) chosenAt else Long.MIN_VALUE
            return choice
        }

        /**
         * The address, if the box is there: where it moved to, or as the
         * family's record has it, with the certificate saved for it or the
         * box's own.
         */
        private fun provenAddress(pin: String?): BoxPlace? {
            val recorded = BoxPlace(box, pin)
            val there = listOfNotNull(address, recorded, places?.let { BoxPlace(box, it.tlsCertSha256) })
                .distinct().firstOrNull(::proves) ?: return null
            address = there.takeIf { it != recorded }
            local = false
            return there
        }

        /** While the box is reached by its local name: back to its address as soon as that works. */
        fun lookForAddress(pin: String?) {
            val now = clock()
            if (lookedAt != Long.MIN_VALUE && now - lookedAt < LOOK_MS) return
            lookedAt = now
            background.execute { provenAddress(pin) }
        }

        /** The box answered at [place]: ask it now and then where it is. */
        fun learnAgain(place: BoxPlace) {
            val now = clock()
            if (askedAt != Long.MIN_VALUE && now - askedAt < ASK_MS) return
            askedAt = now
            background.execute {
                ask(place.copy(base = BoxBase.box(place.base)))?.let(::hear)
            }
        }

        fun hear(said: BoxPlaces) {
            take(said)
            follow()
        }

        private fun proves(place: BoxPlace): Boolean {
            val said = ask(place) ?: return false
            if (said.boxKeyHex != places?.boxKeyHex) return false
            take(said)
            return true
        }

        /** What the box at [place] says of itself, signed; null when nothing there does. */
        private fun ask(place: BoxPlace): BoxPlaces? = try {
            NodeClient.boxPlacesAt(place)
        } catch (e: Exception) {
            null
        }

        private fun take(said: BoxPlaces) {
            synchronized(this) {
                val known = places
                places = if (known == null) said else known.after(said) ?: return
            }
            keeper?.learned(box, said)
        }

        /** The founder set another address: this phone goes there once the box proves itself there. */
        private fun follow() {
            val known = places ?: return
            val to = known.address?.let(BoxBase::box) ?: return
            if (to.equals(box, ignoreCase = true)) return
            var shown: String? = null
            val there = try {
                // A public certificate, or the box's own on a name of the family's own router.
                NodeClient.boxPlacesAt(BoxPlace(to, known.tlsCertSha256)) { shown = it }
            } catch (e: Exception) { null }
            if (there?.boxKeyHex != known.boxKeyHex) return
            know(to, known)
            keeper?.learned(to, known)
            val at = BoxPlace(to, shown ?: known.tlsCertSha256)
            // Whoever still holds the old address gets there from now on.
            address = at
            local = false
            keeper?.moved(box, to, at.pin ?: known.tlsCertSha256)
        }
    }

    companion object {
        /** The one every request of the app goes through. */
        val shared = BoxRoutes()

        private const val LOST_MS = 20_000L
        private const val LOOK_MS = 60_000L
        private const val ASK_MS = 10 * 60_000L

        /** Cloudflare's own answers for a box it has no connection to: the request went no further. */
        private val NOT_CONNECTED = setOf(521, 522, 523, 525, 526, 530)

        /** Whether the box can't have had the request. */
        fun neverArrived(reply: BoxReply?, failure: Exception?): Boolean {
            if (reply != null) return reply.boxKey == null && reply.code in NOT_CONNECTED
            var cause: Throwable? = failure
            repeat(8) {
                when (cause) {
                    is UnknownHostException, is ConnectException, is NoRouteToHostException,
                    is SSLHandshakeException, is TlsPinException -> return true
                }
                cause = cause?.cause
            }
            return false
        }
    }
}
