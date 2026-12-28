package win.tinyweb.tinyweb

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import win.tinyweb.wire.BoxRoutes
import win.tinyweb.wire.HumanError
import win.tinyweb.wire.Identity
import win.tinyweb.wire.WebPassRow
import win.tinyweb.wire.WebSignin

/**
 * Signing in on a computer with this phone: the computer's QR code is
 * scanned, the person is shown what is asking and says yes, and this phone
 * signs a pass for that computer's key with the member key, for what the
 * computer asked and the person was shown ([WebPassScope]). It lasts
 * thirty days, or until it is signed out here.
 */
/** What the phone says once a computer is in. */
internal object WebSigninWords {
    fun signedIn(request: win.tinyweb.wire.WebSigninRequest): String {
        val who = request.label.ifBlank { "The computer" }
        return when (request.scope) {
            win.tinyweb.wire.WebPassScope.LIVING_ROOM_UPLOADS -> "$who is signed in. It can add to the Living Room for 30 days."
            win.tinyweb.wire.WebPassScope.HOUSEHOLD -> "$who is signed in. It can use the Kitchen, the Game Room, the Living Room and the photo wall for 30 days."
        }
    }
}

class WebSigninController internal constructor(private val host: FeatureHost) {

    /** A scanned sign-in code: kept for the person to confirm, or refused with the reason. */
    fun handleScanned(raw: String) {
        val request = WebSignin.parse(raw)
        val family = host.identity()
        val refusal = when {
            request == null && WebSignin.asksForUnknownScope(raw) ->
                "That computer is asking for something this version of TinyWeb can't give. Update TinyWeb on this phone, then scan again."
            request == null -> "That isn't a complete sign-in code. Show a new one on the computer and scan it again."
            family == null || !family.enrolled -> "Join a family on this phone before signing in on a computer."
            !WebSignin.isForBox(request, family.nodeBaseUrl, BoxRoutes.shared.placesOf(family.nodeBaseUrl)) ->
                "That sign-in is for ${WebSignin.boxHost(request)}, which isn't this family's box. Switch to that family and scan again."
            else -> null
        }
        host.update {
            it.copy(
                screen = Screen.SETTINGS,
                scanMessage = null,
                webSigninRequest = if (refusal == null) request else null,
                webSigninMessage = refusal,
            )
        }
    }

    fun cancel() = host.update { it.copy(webSigninRequest = null) }

    /** The person said yes: sign the pass and give it to the box. */
    fun approve() {
        val request = host.state.value.webSigninRequest ?: return
        host.update { it.copy(webSigninRequest = null, webSigninMessage = null) }
        host.request(
            failing = { e -> host.update { it.copy(webSigninMessage = "The computer was not signed in. ${HumanError.forThrowable(e)}") } },
        ) { id ->
            val body = WebSignin.approveBody(id, request, nowSeconds())
            withContext(Dispatchers.IO) { host.client().approveWebSignin(id, body) }
            host.update { it.copy(notice = WebSigninWords.signedIn(request)) }
            loadNow(id)
        }
    }

    fun load() {
        if (host.identity()?.enrolled != true) return
        host.request(failing = { e -> android.util.Log.w("TinyWeb", "web passes: ${HumanError.detail(e)}") }) { id -> loadNow(id) }
    }

    private suspend fun loadNow(id: Identity) {
        val passes = withContext(Dispatchers.IO) { host.client().webPasses(id) }
        host.update { it.copy(webPasses = passes) }
    }

    fun signOut(pass: WebPassRow) = host.request(
        failing = { e -> host.update { it.copy(webSigninMessage = "That computer was not signed out. ${HumanError.forThrowable(e)}") } },
    ) { id ->
        withContext(Dispatchers.IO) { host.client().revokeWebPass(id, pass.browserPubkeyHex) }
        loadNow(id)
    }
}
