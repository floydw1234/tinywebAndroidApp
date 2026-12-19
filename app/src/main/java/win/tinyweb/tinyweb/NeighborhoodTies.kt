package win.tinyweb.tinyweb

import kotlinx.coroutines.CoroutineScope
import win.tinyweb.wire.HumanError
import win.tinyweb.wire.Identity
import win.tinyweb.wire.NodeClient
import win.tinyweb.wire.NodeFamilyRole

/** Where a family and its neighborhoods meet: the only ways either one's code reaches the other. */
internal interface NeighborhoodTies {
    /** For goodbyes that outlive this neighborhood's place on the phone. */
    val phoneScope: CoroutineScope
    /** The box this family or neighborhood is on. */
    fun baseUrl(): String
    /** The family's own base on that box. */
    fun primaryBase(): String
    fun clientAt(base: String): NodeClient

    /** The founder by whose key neighborhoods know this family; null until its roles have loaded. */
    fun householdFounder(): String?
    fun isFamilyFounder(): Boolean
    fun keepRoles(roles: List<NodeFamilyRole>)

    /** The neighborhoods this family is in, as saved on this phone. */
    fun neighborhoods(): List<NeighborhoodMembership>
    /** What this phone calls the neighborhood at [url]. */
    fun savedName(url: String): String?
    fun reloadMembers(url: String)
    fun reloadFrontDoor()
    /** Takes the neighborhood at [url] off this phone; nothing happens on a family's own model. */
    fun forgetHere(url: String, notice: String)
}

/** Plain words for this screen, from this phone's own checks or the box's answer. */
internal open class NeighborhoodRefusal(override val message: String) : Exception(message)
internal class BoxRefusal(message: String) : NeighborhoodRefusal(message)
internal fun refuse(message: String): Nothing = throw NeighborhoodRefusal(message)
/** [error] is the box's answer. */
internal fun refuseIf(error: String?) { if (error != null) throw BoxRefusal(error) }

/** Founding, inviting, joining and leaving run one at a time, here. */
internal class NeighborhoodActions(private val host: FeatureHost) {
    /** Runs one neighborhood action; [onError] puts a refusal where that action's card shows it. */
    fun run(onError: UiState.(String) -> UiState, work: suspend (Identity) -> Unit) {
        if (host.state.value.isFoundingBusy) return
        host.update {
            it.copy(isFoundingBusy = true, foundingError = null, foundingNotice = null, neighborhoodMembersError = null, neighborhoodMembersNotice = null)
        }
        host.request(
            failing = { e ->
                if (e is NeighborhoodRefusal) {
                    host.update { it.onError(e.message) }
                } else {
                    android.util.Log.w("TinyWeb", "neighborhood action failed: ${HumanError.detail(e)}")
                    host.update { it.onError(remoteBoxMessage(e)) }
                }
            },
            always = { host.update { it.copy(isFoundingBusy = false) } },
            work = work,
        )
    }
}
