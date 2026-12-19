package win.tinyweb.tinyweb

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import win.tinyweb.wire.ChoreRepeat
import win.tinyweb.wire.ChoreUpdateAction
import win.tinyweb.wire.Chores
import win.tinyweb.wire.NodeChore
import win.tinyweb.wire.NodeFamilyRole
import win.tinyweb.wire.Identity
import win.tinyweb.wire.HumanError

/** The chore chart: what is on it, and everything this phone sends for it. */
class ChoresController internal constructor(private val host: FeatureHost, private val keepRoles: (List<NodeFamilyRole>) -> Unit) {

    private val state: UiState get() = host.state.value

    /** True when this phone helps run this house (helper membership, P3/P4). */
    fun iAmHelper(): Boolean =
        isHelperMember(state.familyRoles, host.identity()?.memberHex())

    /** The assigned kid's name, from the loaded family members. */
    fun choreKidName(chore: NodeChore): String =
        state.members.firstOrNull { it.pubkeyHex.lowercase() == chore.kidPubkey.lowercase() }?.username
            ?: "Family member"

    fun clearChoreNotice() = host.update { it.copy(choreNotice = null) }

    /**
     * Fetches `GET /chores` and the family's roles. A failure keeps the last-good chart and records
     * `choresError` — never an empty chart that looks like no chores.
     */
    fun loadChores() {
        val id = host.identity() ?: return
        if (!id.enrolled) return
        host.scope.launch { loadChoresInternal(id) }
    }

    private suspend fun loadChoresInternal(id: Identity) {
        try { loadChoresThrowing(id) } catch (e: Exception) { /* choresError already recorded */ }
    }

    /** Chores fetch that rethrows the chart failure (after recording `choresError`), for the house load's Chores step. */
    internal suspend fun loadChoresThrowing(id: Identity) {
        // A neighborhood has roles but no chores route.
        try {
            val roles = withContext(Dispatchers.IO) { host.client().familyRoles(id) }
            keepRoles(roles)
        } catch (e: Exception) {
            android.util.Log.w("TinyWeb", "family roles fetch failed: ${HumanError.detail(e)}")
        }
        if (!ClanSpaces.houseLoaderMayRun(state.isClanSpace())) return
        try {
            val fetched = withContext(Dispatchers.IO) { host.client().chores(id) }
            host.update { it.copy(chores = fetched.rows, choresCan = fetched.can, choresError = null) }
        } catch (e: Exception) {
            android.util.Log.w("TinyWeb", "chores fetch failed: ${HumanError.detail(e)}")
            host.update { it.copy(choresError = HumanError.forThrowable(e)) }
            throw e
        }
    }

    /** Adds a chore for one kid. The box says who may; [onSaved] clears what was typed. */
    fun createChore(title: String, kidPubkeyHex: String, repeat: ChoreRepeat, onSaved: () -> Unit = {}) {
        val trimmed = title.trim()
        if (trimmed.isEmpty()) { host.update { it.copy(choreNotice = "Give the chore a name first.") }; return }
        if (trimmed.toByteArray(Charsets.UTF_8).size > 512) { host.update { it.copy(choreNotice = "That chore name is too long.") }; return }
        if (kidPubkeyHex.isBlank()) { host.update { it.copy(choreNotice = "Choose who the chore is for.") }; return }
        choreRequest("new") { id ->
            withContext(Dispatchers.IO) {
                host.client().submitChoreDefinition(id, Chores.buildDefinitionEnvelope(id, trimmed, kidPubkeyHex, repeat, nowSeconds()))
            }
            onSaved()
        }
    }

    /** Sends one change to the chart, then reads it again. [key] is what waits meanwhile: a chore, or "new". */
    private fun choreRequest(key: String, send: suspend (Identity) -> Unit) {
        if (key in state.chorePostingIds) return
        host.update { it.copy(choreNotice = null, chorePostingIds = it.chorePostingIds + key) }
        host.request(
            failing = { e ->
                android.util.Log.w("TinyWeb", "chore change failed: ${HumanError.detail(e)}")
                host.update { it.copy(choreNotice = HumanError.forThrowable(e)) }
            },
            always = { host.update { it.copy(chorePostingIds = it.chorePostingIds - key) } },
        ) { id ->
            send(id)
            loadChoresInternal(id)
        }
    }

    /** The assigned kid says the chore is done; a parent checks it. */
    fun markChoreDone(chore: NodeChore) = postChoreUpdate(chore, ChoreUpdateAction.MARK_DONE)

    /** A parent confirms a chore that is waiting to be checked. */
    fun confirmChore(chore: NodeChore) = postChoreUpdate(chore, ChoreUpdateAction.CONFIRM)

    /** A parent sends a chore back to "to do". */
    fun reopenChore(chore: NodeChore) = postChoreUpdate(chore, ChoreUpdateAction.REOPEN)

    /** A parent takes a chore off the chart. */
    fun deleteChore(chore: NodeChore) = postChoreUpdate(chore, ChoreUpdateAction.DELETE)

    private fun postChoreUpdate(chore: NodeChore, action: ChoreUpdateAction) = choreRequest(chore.choreId) { id ->
        withContext(Dispatchers.IO) {
            host.client().submitChoreUpdate(id, Chores.buildUpdateEnvelope(id, chore.choreId, action, nowSeconds()))
        }
    }
}
