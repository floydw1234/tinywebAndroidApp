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

    fun update(change: (UiState) -> UiState)
    fun client(): NodeClient
    fun identity(): Identity?
    /** [identity], or the error that says nobody is signed in. */
    fun signedIn(): Identity
    fun family(): Family?

    /** The saved families could not be read: everything stops. */
    fun storeBecameFatal(e: FamilyStoreOpenException)

    /** Does something on the box for a person; a failure shows in the app's banner. */
    fun run(block: suspend () -> Unit)
    /** [run], with the failure shown somewhere of its own. */
    fun runWithError(block: suspend () -> Unit, onError: (Exception) -> Unit)
}
