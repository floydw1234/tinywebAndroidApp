package win.tinyweb.tinyweb

import android.content.Context
import android.util.Log
import com.google.firebase.messaging.FirebaseMessaging
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import win.tinyweb.wire.NodeClient
import win.tinyweb.wire.NodeUrlGate

/**
 * FCM token registration glue (K24). The pure gate/log rules live in
 * [PushRegistrationLogic]; this object only touches Firebase, the
 * encrypted family store and the wire client. A token is registered
 * with every enrolled family's box (each is signed with that family's
 * own identity, through the wire NodeClient's member endpoints).
 * Logs carry the token prefix (first 8) only, never a full token.
 */
object PushRegistrar {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private fun nodeUrlFor(family: Family): String? =
        NodeUrlGate.resolvedBaseUrl(family.identity.nodeBaseUrl)

    /** Null when the on-disk store could not be opened (fatal): refuse, never act as if there are no families. */
    private fun enrolledFamilies(context: Context): List<Family>? =
        try {
            FamilyStore(context.applicationContext).loadAll().filter { it.identity.enrolled }
        } catch (e: FamilyStoreOpenException) {
            Log.e(PUSH_LOG_TAG, "push: family store could not be opened; registration refused: ${e.cause?.message ?: e.message}", e)
            null
        } catch (e: Exception) {
            Log.w(PUSH_LOG_TAG, "push: could not load families for registration: ${e.message}")
            emptyList()
        }

    /** Register [token] with every enrolled family; a no-op when not enrolled. */
    fun registerToken(context: Context, token: String?) {
        val families = enrolledFamilies(context) ?: return
        if (!PushRegistrationLogic.shouldRegister(enrolled = families.isNotEmpty(), token = token)) {
            Log.i(
                PUSH_LOG_TAG,
                "push: registration skipped enrolled=${families.isNotEmpty()} tokenPrefix=${PushRegistrationLogic.tokenPrefix(token)}",
            )
            return
        }
        val tok = token!!
        scope.launch {
            for (family in families) {
                val nodeUrl = nodeUrlFor(family)
                if (nodeUrl == null) {
                    Log.i(PUSH_LOG_TAG, "push: registration skipped — family box URL not set")
                    continue
                }
                try {
                    NodeClient(nodeUrl, BuildConfig.TW_DEV_KEY, family.tlsCertSha256)
                        .pushRegister(family.identity, tok, PushRegistrationLogic.pushEnvironment(BuildConfig.DEBUG))
                    Log.i(PUSH_LOG_TAG, "push: registered token prefix=${PushRegistrationLogic.tokenPrefix(tok)}")
                } catch (e: Exception) {
                    Log.w(PUSH_LOG_TAG, "push: registration failed tokenPrefix=${PushRegistrationLogic.tokenPrefix(tok)}: ${e.message}")
                }
            }
        }
    }

    /**
     * Fetch the current FCM token and register it (app start, and again
     * after enrollment completes so a token that arrived before the
     * phone joined is not stranded).
     */
    fun registerCurrentToken(context: Context) {
        val appContext = context.applicationContext
        try {
            FirebaseMessaging.getInstance().token
                .addOnCompleteListener { task ->
                    if (!task.isSuccessful) {
                        Log.w(PUSH_LOG_TAG, "push: could not fetch the current FCM token: ${task.exception?.message}")
                        return@addOnCompleteListener
                    }
                    registerToken(appContext, task.result)
                }
        } catch (e: Exception) {
            Log.w(PUSH_LOG_TAG, "push: FCM token fetch unavailable: ${e.message}")
        }
    }

    /** Best-effort unregister for the given (still enrolled) families, e.g. on reset. */
    fun unregister(context: Context, families: List<Family>) {
        val enrolled = families.filter { it.identity.enrolled }
        if (enrolled.isEmpty()) return
        scope.launch {
            for (family in enrolled) {
                val nodeUrl = nodeUrlFor(family)
                if (nodeUrl == null) {
                    Log.i(PUSH_LOG_TAG, "push: unregister skipped — family box URL not set")
                    continue
                }
                try {
                    NodeClient(nodeUrl, BuildConfig.TW_DEV_KEY, family.tlsCertSha256)
                        .pushUnregister(family.identity)
                    Log.i(PUSH_LOG_TAG, "push: unregistered this device from a family box")
                } catch (e: Exception) {
                    Log.w(PUSH_LOG_TAG, "push: unregister failed: ${e.message}")
                }
            }
        }
    }
}
