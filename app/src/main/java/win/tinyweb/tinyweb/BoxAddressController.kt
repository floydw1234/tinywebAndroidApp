package win.tinyweb.tinyweb

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import win.tinyweb.wire.BoxPlaces
import win.tinyweb.wire.BoxRoutes
import win.tinyweb.wire.HumanError

/** What Settings shows of the family's address. */
data class BoxAddressState(
    /** What the box says of itself; null on a box too old to say. */
    val places: BoxPlaces? = null,
    /** The address doesn't reach the box now; the home Wi-Fi does. */
    val onHomeWifi: Boolean = false,
    val busy: Boolean = false,
    val message: String? = null,
)

/** The family's address: where it is, and moving it. */
class BoxAddressController internal constructor(private val host: FeatureHost) {

    private fun set(change: (BoxAddressState) -> BoxAddressState) = host.update { it.copy(boxAddress = change(it.boxAddress)) }

    fun load() {
        val family = host.family()?.takeIf { it.identity.enrolled } ?: return
        host.scope.launch {
            val base = family.identity.nodeBaseUrl
            val places = withContext(Dispatchers.IO) {
                BoxRoutes.shared.placesOf(base) ?: try { host.client().boxPlaces() } catch (e: Exception) { null }
            }
            set { it.copy(places = places, onHomeWifi = BoxRoutes.shared.isLocal(base)) }
        }
    }

    /** The founder's change. This phone moves with it, the others when they next open the app. */
    fun change(typed: String) {
        if (host.state.value.boxAddress.busy) return
        set { it.copy(busy = true, message = null) }
        host.request(
            failing = { e -> set { it.copy(message = HumanError.forThrowable(e)) } },
            always = { set { it.copy(busy = false) } },
        ) { id ->
            val places = withContext(Dispatchers.IO) { host.client().changeBoxAddress(id, typed) }
            set { it.copy(places = places, message = "Saved. Your family's phones move over by themselves when they next open TinyWeb.") }
        }
    }
}
