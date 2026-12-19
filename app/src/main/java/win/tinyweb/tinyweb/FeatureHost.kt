package win.tinyweb.tinyweb

import android.app.Application
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import win.tinyweb.wire.Identity
import win.tinyweb.wire.NodeClient

/**
 * The family or neighborhood a feature works in. Each feature's code sits
 * in its own controller and reaches its box, its person and its screen
 * through this.
 */
internal interface FeatureHost {
    val app: Application
    /** Ends when this family leaves the phone. */
    val scope: CoroutineScope
    val state: StateFlow<UiState>
    val isOnScreen: Boolean
    /** Set when this is a neighborhood rather than the family itself. */
    val neighborhoodUrl: String?

    fun update(change: (UiState) -> UiState)
    fun client(): NodeClient
    fun identity(): Identity?
    /** [identity], or the error that says nobody is signed in. */
    fun signedIn(): Identity
    fun family(): Family?
    /** Changes what is saved for this family on the phone. */
    fun updateFamily(change: (Family) -> Family)

    /** The saved families could not be read: everything stops. */
    fun storeBecameFatal(e: FamilyStoreOpenException)

    /** Does something on the box for a person; a failure shows in the app's banner. */
    fun run(block: suspend () -> Unit)
    /** [run], with the failure shown somewhere of its own. */
    fun runWithError(block: suspend () -> Unit, onError: (Exception) -> Unit)
    /**
     * Does something on the box for the signed-in person. A failure, having
     * nobody signed in among them, goes to [failing], or to the app's banner
     * without one; [always] runs last, whatever happened.
     */
    fun request(failing: ((Exception) -> Unit)? = null, always: () -> Unit = {}, work: suspend (Identity) -> Unit)
}

internal fun nowSeconds(): Long = System.currentTimeMillis() / 1000
