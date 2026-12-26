package win.tinyweb.tinyweb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import win.tinyweb.wire.Identity
import win.tinyweb.wire.NodeHttpException
import win.tinyweb.wire.RemoteInvite
import java.io.File

/** Remote invite (Front Door founder card + first-run joiner card): wiring and plain-words surface. */
class RemoteInviteUiTest {

    private fun source(fileName: String): String {
        val candidates = listOf(
            File("src/main/java/win/tinyweb/tinyweb/$fileName"),
            File("app/src/main/java/win/tinyweb/tinyweb/$fileName"),
        )
        val file = candidates.firstOrNull { it.isFile }
            ?: error("$fileName not found from ${File("").absolutePath}")
        return file.readText()
    }

    private fun wireSource(fileName: String): String {
        val candidates = listOf(
            File("../wire/src/main/kotlin/win/tinyweb/wire/$fileName"),
            File("wire/src/main/kotlin/win/tinyweb/wire/$fileName"),
        )
        val file = candidates.firstOrNull { it.isFile }
            ?: error("$fileName not found from ${File("").absolutePath}")
        return file.readText()
    }

    @Test
    fun wireClientExposesEveryRemoteInviteRoute() {
        val client = wireSource("NodeClient.kt")
        assertTrue(client.contains("GET\", \"/family/remote-add\""))
        assertTrue(client.contains("PUT\", \"/family/remote-add\""))
        assertTrue(client.contains("POST\", \"/enroll/remote-invite\""))
        assertTrue(client.contains("GET\", \"/enroll/remote-invite\""))
        assertTrue(client.contains("POST\", \"/enroll/remote-invite/cancel\""))
        assertTrue(client.contains("POST\", \"/enroll/remote-redeem\""))
        assertTrue(client.contains("fun remoteAdd("))
        assertTrue(client.contains("fun setRemoteAdd("))
        assertTrue(client.contains("fun issueRemoteInvite("))
        assertTrue(client.contains("fun remoteInviteStatus("))
        assertTrue(client.contains("fun cancelRemoteInvite("))
        assertTrue(client.contains("fun remoteRedeem("))
    }

    @Test
    fun viewModelMirrorsIosFounderAndJoinerFlows() {
        val vm = modelSources()
        assertTrue(vm.contains("fun loadRemoteInviteState()"))
        assertTrue(vm.contains("fun refreshRemoteInviteStatus()"))
        assertTrue(vm.contains("fun setRemoteAdd("))
        assertTrue(vm.contains("fun createRemoteInvite("))
        assertTrue(vm.contains("fun cancelRemoteInvite()"))
        assertTrue(vm.contains("fun hideRemoteInviteWords()"))
        assertTrue(vm.contains("EnrollApproval.pickError(role, kind, sponsorHex"))
        assertFalse(vm.contains("Pick a sponsor for the fledgling first."))
        assertTrue(vm.contains("fun handleRemoteInviteText("))
        assertTrue(vm.contains("fun openInviteLink("))
        assertFalse("a link carries no preview any more", vm.contains("fun previewRemoteJoin("))
        assertTrue(vm.contains("fun submitRemoteRedeem("))
        assertTrue(vm.contains("Enter all three words."))
        assertTrue(vm.contains("That link does not say where the family box is. Paste the whole link and try again."))
        // Redeem enrolls automatically: a fresh enrolled family lands on the House.
        assertTrue(vm.contains("joiner.copy(enrolled = true, nodeBaseUrl = nodeBase)"))
        assertTrue(vm.contains("screen = Screen.HOUSE"))
    }

    @Test
    fun frontDoorShowsTheInviteCardWhenTheBoxAllowsIt() {
        val main = screenSources()
        assertTrue(main.contains("if (Capability.INVITE in s.remoteAddCan) RemoteInviteFounderCard(vm, s)"))
        assertTrue(main.contains("Invite someone remotely"))
        assertTrue(main.contains("Allow remote invites"))
        assertTrue(main.contains("Remote invites are on. Someone with the link and the 3 words can join."))
        assertTrue(main.contains("Remote invites are off. Turn this on to invite someone who is not here."))
        assertTrue(main.contains("Create invite"))
        assertTrue(main.contains("Tell them these 3 words by voice"))
        assertTrue(main.contains("Tell them by voice, never in the link. The words cannot be shown again after you leave this screen — if lost, cancel and reissue."))
        assertTrue(main.contains("Copy Link"))
        assertTrue(main.contains("I have told them — hide words"))
        assertTrue(main.contains("Waiting for them to join"))
        assertTrue(main.contains("Wrong-word attempts so far:"))
        assertTrue(main.contains("Check again"))
        assertTrue(main.contains("Cancel invite"))
        assertTrue(main.contains("vm.remoteInvites.createRemoteInvite(role, kind, sponsorHex.ifEmpty { null })"))
        assertTrue(main.contains("vm.remoteInvites.setRemoteAdd(it)"))
        assertTrue(main.contains("vm.remoteInvites.cancelRemoteInvite()"))
    }

    @Test
    fun firstRunShowsJoinerCard() {
        val main = screenSources()
        assertTrue(main.contains("RemoteJoinCard(vm, s)"))
        assertTrue(main.contains("Join with a link"))
        assertTrue(main.contains("Paste the invite link you were sent, then type the 3 words you were told by voice."))
        assertTrue(main.contains("Use this link"))
        assertTrue(main.contains("Type the 3 words"))
        assertTrue(main.contains("vm.joining.submitRemoteRedeem(JoinWordBoxes.joined(words), name)"))
        assertTrue(main.contains("vm.joining.clearRemoteJoin()"))
        // Its own button at the door, beside Scan a code.
        assertTrue(main.contains("IconText(Icons.Filled.Link, \"Join with a link\")"))
        assertTrue(main.contains("vm.joining.startLinkJoin()"))
        // The box's address is shown; the words field takes them as heard.
        assertTrue(main.contains("Family box: \${link.nodeBase"))
        assertTrue(main.contains("autoCorrectEnabled = false"))
        assertTrue(main.contains("KeyboardCapitalization.None"))
        assertTrue(main.contains("label = { Text(\"Word \${box + 1}\") }"))
        assertTrue(main.contains("onDone = { focusManager.clearFocus() }"))
        assertTrue(main.contains("wordFocus[0].requestFocus()"))
        assertFalse(main.contains("Check invite"))
        // A link opened with the app reaches the same card, once.
        assertTrue(main.contains("handleRemoteIntent"))
        assertTrue(main.contains("joining.openInviteLink(raw)"))
        assertTrue(main.contains("intent.data = null"))
    }

    @Test
    fun uiStateStartsWithNoRemoteInvite() {
        val state = UiState()
        assertNull(state.remoteAddEnabled)
        assertNull(state.remoteInviteStatus)
        assertNull(state.remoteInviteWords)
        assertNull(state.remoteInviteLink)
        assertNull(state.remoteJoinLink)
        assertFalse(state.remoteJoinOpen)
        assertFalse(state.isRemoteInviteBusy)
    }

    @Test
    fun boxRefusalsAreShownVerbatim() {
        // Wrong words are counted server-side; the count text must reach the screen.
        val burned = NodeHttpException(
            "remote redeem", 401,
            """{"error":"Wrong invite words. This invite has been burned after 5 failed attempts; ask the founder to reissue."}""",
        )
        assertEquals(
            "Wrong invite words. This invite has been burned after 5 failed attempts; ask the founder to reissue.",
            remoteBoxMessage(burned),
        )
        val used = NodeHttpException("remote redeem", 400, """{"error":"Remote invite already used"}""")
        assertEquals("Remote invite already used", remoteBoxMessage(used))
    }

    @Test
    fun wordsNeverTravelInTheLink() {
        val founder = Identity.generate("Founder")
        val prepared = RemoteInvite.prepareInvite(
            founder, "user", "resident", null, founder.memberHex(),
            "https://box.example/api", 1_700_000_000L,
            words = listOf("apple", "banana", "cherry"),
        )
        // Words never travel in the link.
        for (word in prepared.words) assertFalse(prepared.link.contains(word))
    }
}
